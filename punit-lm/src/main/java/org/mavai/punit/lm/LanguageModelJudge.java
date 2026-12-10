package org.mavai.punit.lm;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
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
import org.mavai.punit.decl.spi.JudgedExchange;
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
 * its input is a {@link JudgedExchange}, naming the input, the
 * response and, where there is one, the rubric, and its response is
 * the judgement as the model gave it.
 *
 * <p>A judge remembers one thing: whether it has yet been answered.
 * Its first answer serves as the check of its configuration, so a
 * rejection before it stops the run and a rejection after it is taken
 * to concern that one request. Until the first answer arrives, requests
 * are made one at a time: each one asked before it is the configuration
 * check, whatever the sample executor, so no two requests race to be
 * classified on either side of it.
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
    private final JudgeRequestTemplate template;
    private final String fingerprint;
    private final Object configurationCheck = new Object();
    private volatile boolean answered;

    /**
     * @param stock the stock instruction the system prompt was resolved
     *     from; {@code null} for the author's own instruction
     * @param template the judge's own user message; {@code null} for a
     *     judge sent the default layout
     */
    LanguageModelJudge(String name, LanguageModelParameters parameters, StockInstruction stock,
            JudgeRequestTemplate template) {
        this.name = name;
        this.parameters = parameters;
        this.model = ConfiguredLanguageModel.of(name, parameters);
        this.stock = stock;
        this.template = template;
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
     * layout's version. A judge with its own request template has the
     * template's text in place of the layout's version: the template
     * is what the judge is sent.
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
        if (template != null) {
            // A rubric the template cannot place would be dropped unsent.
            return template.readsRubric() ? RubricUse.UNSTATED : RubricUse.NONE;
        }
        return stock == null ? RubricUse.UNSTATED : stock.rubricUse();
    }

    /** The user message: the judge's own template's, or the default layout's. */
    private String userMessage(JudgeRequest request) {
        return template == null ? JudgeProtocol.userMessage(request) : template.render(request);
    }

    @Override
    public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
        if (!answered) {
            synchronized (configurationCheck) {
                if (!answered) {
                    return exchange(request, tracker, true);
                }
            }
        }
        return exchange(request, tracker, false);
    }

    /**
     * @param checksConfiguration whether no request has been answered
     *     yet, so that a rejection says the judge cannot be used
     */
    private JudgeAnswer exchange(
            JudgeRequest request, TokenTracker tracker, boolean checksConfiguration) {
        ConfiguredLanguageModel.Attempts attempts = new ConfiguredLanguageModel.Attempts();
        final Outcome<LmReply> delivered;
        try {
            delivered = model.exchange(userMessage(request), attempts);
        } catch (ProviderResponseException rejection) {
            if (UNUSABLE_AS_CONFIGURED.contains(rejection.status()) || checksConfiguration) {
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
        answered = true;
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
        return model.invoke(userMessage(request(input)));
    }

    @Override
    public Outcome<String> invoke(Object input, LongConsumer tokenSink) {
        return model.invoke(userMessage(request(input)), tokenSink);
    }

    /** A judge under test takes judged exchanges only, so the gate is the input's type. */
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
        if (template == null) {
            entries.put("requestLayout", JudgeMaterial.REQUEST_LAYOUT_VERSION);
        } else {
            entries.put("requestTemplate", template.text());
        }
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
        if (!(input instanceof JudgedExchange exchange)) {
            throw new ContractConfigurationException("service '" + name + "' is a judge: each "
                    + "of its inputs must name what the judge is sent, as an entry with "
                    + "`input:`, `response:` and an optional `rubric:`");
        }
        if (exchange.rubric().isPresent() && template != null && !template.readsRubric()) {
            throw new ContractConfigurationException("service '" + name + "' declares a "
                    + "`request-template:` with no `{{rubric}}` placeholder, so it takes no "
                    + "rubric, and an input gives it one — remove the `rubric:`, or add "
                    + "`{{rubric}}` to the template");
        }
        JudgeRequest request = JudgeRequest.of(exchange.input(), exchange.response());
        return exchange.rubric().map(request::withRubric).orElse(request);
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
        content.put("request-layout",
                template == null ? JudgeMaterial.REQUEST_LAYOUT_VERSION : null);
        content.put(JudgeRequestTemplate.KEY, template == null ? null : template.text());
        // An unstated key with no default is absent, never null.
        content.values().removeIf(Objects::isNull);
        return content;
    }
}
