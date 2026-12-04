package org.mavai.punit.lm;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;
import org.mavai.outcome.Failure;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.judge.RubricUse;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.spi.ConfiguredJudge;
import org.mavai.punit.lm.JudgeMaterial.StockInstruction;
import org.mavai.punit.lm.api.LmReply;
import org.mavai.punit.lm.providers.Providers;

/**
 * One declared language-model judge, in both of its roles.
 *
 * <p>As an instrument it is asked once per judged check and trial. Its
 * failures are faults in the test's machinery and never evidence about
 * the service under test: a judgement that does not arrive, or cannot
 * be read, is returned as a failure and leaves the trial undecided; a
 * judge that cannot be used at all as configured throws, which stops
 * the run.
 *
 * <p>As the service under test it is measured like any other service:
 * its input is the input, the response and, where there is one, the
 * rubric, in that order, and its response is the judgement as the
 * model gave it.
 *
 * <p>A judge remembers one thing: whether it has yet been answered.
 * Its first answer serves as the check of its configuration, so a
 * rejection before it stops the run and a rejection after it is taken
 * to concern that one request.
 */
final class LanguageModelJudge implements Judge, ConfiguredJudge {

    /**
     * Statuses that say the judge cannot be reached at all as
     * configured: bad credentials, no permission, no such model or
     * endpoint. No later request could succeed.
     */
    private static final Set<Integer> UNUSABLE_AS_CONFIGURED = Set.of(401, 403, 404);

    private final String name;
    private final LanguageModelParameters parameters;
    private final ConfiguredLanguageModel model;
    private final StockInstruction stock;
    private final String fingerprint;
    private final AtomicBoolean answered = new AtomicBoolean();

    /**
     * @param stock the stock instruction the system prompt was resolved
     *     from; {@code null} for the author's own instruction
     */
    LanguageModelJudge(String name, LanguageModelParameters parameters, StockInstruction stock) {
        this.name = name;
        this.parameters = parameters;
        this.model = ConfiguredLanguageModel.of(name, parameters);
        this.stock = stock;
        this.fingerprint = CanonicalJson.fingerprint(contentDetermining());
    }

    @Override
    public Judge instrument() {
        return this;
    }

    @Override
    public String name() {
        return name;
    }

    /**
     * The judge's identity over what determines a judgement's content:
     * the provider, the model, the sampling keys, {@code thinking},
     * {@code prompt-caching}, {@code max-tokens}, {@code capabilities},
     * {@code deadline-ms}, the resolved instruction text (a stock text
     * included), the judgement schema's version and the request
     * layout's version.
     *
     * <p>What only decides whether a judgement <em>arrives</em> is left
     * out: the retry policy changes how many judgements arrive and
     * none of what they say, so tuning it invalidates nothing measured
     * with the judge.
     */
    @Override
    public String fingerprint() {
        return fingerprint;
    }

    @Override
    public RubricUse rubricUse() {
        return stock == null ? RubricUse.UNSTATED : stock.rubricUse();
    }

    @Override
    public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
        ConfiguredLanguageModel.Attempts attempts = new ConfiguredLanguageModel.Attempts();
        final Outcome<LmReply> delivered;
        try {
            delivered = model.exchange(JudgeProtocol.userMessage(request), attempts);
        } catch (ProviderResponseException rejection) {
            if (UNUSABLE_AS_CONFIGURED.contains(rejection.status()) || !answered.get()) {
                throw new JudgeDefectException(name, "cannot be used as configured: provider '"
                        + rejection.provider() + "' returned HTTP " + rejection.status()
                        + ". The run stops with no verdict — this is a fault in the test's own "
                        + "machinery, not a finding about the service. The provider said: "
                        + rejection.said(), rejection).withStatus(rejection.status());
            }
            return answer(Outcome.fail(LanguageModelJudgeServiceType.NAME, "request-rejected",
                    "judge '" + name + "': provider '" + rejection.provider()
                            + "' rejected this request with HTTP " + rejection.status()
                            + "; the trial is left undecided. The provider said: "
                            + rejection.said()), attempts);
        }
        if (delivered instanceof Outcome.Fail<LmReply> fail) {
            return answer(undelivered(fail.failure()), attempts);
        }
        answered.set(true);
        LmReply reply = delivered.getOrThrow();
        reply.usage().ifPresent(usage -> tracker.recordTokens(usage.totalTokens()));
        Outcome<Judgement> judgement = JudgeProtocol.judgement(reply.text());
        return answer(judgement instanceof Outcome.Fail<Judgement> unusable
                ? undelivered(unusable.failure())
                : judgement, attempts);
    }

    /** The tries one request is allowed: 1 unless the judge declares {@code retry:}. */
    @Override
    public int attempts() {
        return parameters.retry() == null ? 1 : parameters.retry().attempts();
    }

    /** The judgement or the failure, with what the request took. */
    private static JudgeAnswer answer(
            Outcome<Judgement> judgement, ConfiguredLanguageModel.Attempts attempts) {
        JudgeAnswer answer = JudgeAnswer.of(judgement).afterAttempts(Math.max(1, attempts.made()));
        return judgement instanceof Outcome.Fail<Judgement> && attempts.answeredWithError()
                ? answer.withStatus(attempts.lastStatus())
                : answer;
    }

    /** The failure under its own cause, naming the judge it concerns. */
    private Outcome<Judgement> undelivered(Failure failure) {
        return Outcome.fail(failure.id().namespace(), failure.id().name(),
                "judge '" + name + "': " + failure.message());
    }

    @Override
    public Outcome<String> invoke(Object input) {
        return model.invoke(JudgeProtocol.userMessage(request(input)));
    }

    @Override
    public Outcome<String> invoke(Object input, LongConsumer tokenSink) {
        return model.invoke(JudgeProtocol.userMessage(request(input)), tokenSink);
    }

    /** A judge under test takes texts only, so the gate is the input's shape. */
    @Override
    public void admit(Object input) {
        request(input);
    }

    /**
     * The judge's whole resolved configuration, its retry policy
     * included, beside its fingerprint — so a judge's own records and
     * the contracts it judges can be seen to concern one instrument.
     */
    @Override
    public Map<String, String> configurationCovariates() {
        Map<String, String> entries = new LinkedHashMap<>(model.configurationCovariates());
        entries.put("serviceType", LanguageModelJudgeServiceType.NAME);
        // The imposed schema is the type's, stated by its version, not
        // a per-service declaration to fingerprint.
        entries.remove("responseSchemaFingerprint");
        entries.put("judgementSchema", JudgeMaterial.JUDGEMENT_SCHEMA_VERSION);
        entries.put("requestLayout", JudgeMaterial.REQUEST_LAYOUT_VERSION);
        if (stock != null) {
            entries.put("stockInstruction", stock.identifier());
        }
        entries.put("judgeFingerprint", fingerprint);
        return entries;
    }

    /**
     * A judge named like one stock instruction but running another is
     * legal — stock identifiers are reserved, never service names — and
     * most likely a slip.
     */
    @Override
    public Optional<String> declarationWarning() {
        if (stock == null || stock.shortName().equals(name)) {
            return Optional.empty();
        }
        return JudgeMaterial.stockInstructions().values().stream()
                .filter(other -> other.shortName().equals(name))
                .findFirst()
                .map(other -> "judge '" + name + "' is named like the stock instruction `judge/"
                        + other.shortName() + "` but its `system-prompt:` resolves to `"
                        + stock.identifier() + "` — it will judge by that instruction");
    }

    private JudgeRequest request(Object input) {
        if (!(input instanceof List<?> texts)
                || texts.size() < 2 || texts.size() > 3
                || !texts.stream().allMatch(String.class::isInstance)) {
            throw new ContractConfigurationException("service '" + name + "': a judge under "
                    + "test takes a flat list of two or three texts — the input, the response "
                    + "and, where there is one, the rubric, in that order — which is what it "
                    + "is sent when it judges");
        }
        JudgeRequest request = JudgeRequest.of((String) texts.get(0), (String) texts.get(1));
        return texts.size() == 3 ? request.withRubric((String) texts.get(2)) : request;
    }

    private Map<String, Object> contentDetermining() {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("type", LanguageModelJudgeServiceType.NAME);
        content.put("provider", Providers.resolve(parameters.provider()).name());
        content.put("model", model.model());
        content.put("temperature", parameters.temperature());
        content.put("top-p", parameters.topP());
        content.put("thinking", parameters.thinking());
        content.put("prompt-caching", parameters.promptCaching());
        content.put("max-tokens", parameters.maxTokens());
        content.put("capabilities",
                parameters.capabilities() == null || parameters.capabilities().isEmpty()
                        ? null
                        : new TreeSet<>(parameters.capabilities()));
        content.put("deadline-ms", parameters.deadlineMs());
        content.put("system-prompt", parameters.systemPrompt());
        content.put("judgement-schema", JudgeMaterial.JUDGEMENT_SCHEMA_VERSION);
        content.put("request-layout", JudgeMaterial.REQUEST_LAYOUT_VERSION);
        // An unstated key with no default is absent, never null.
        content.values().removeIf(java.util.Objects::isNull);
        return content;
    }
}
