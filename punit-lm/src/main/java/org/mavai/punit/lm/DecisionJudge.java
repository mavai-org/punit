package org.mavai.punit.lm;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Pacing;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.spec.ModelExchange;
import org.mavai.punit.decl.spi.ConfiguredJudge;
import org.mavai.punit.decl.spi.JudgedExchange;
import org.mavai.punit.lm.api.LmReply;

/** The three-verdict choice profile, as an instrument or a service under qualification. */
final class DecisionJudge implements ConfiguredJudge, Judge {
    private final String name;
    private final ConfiguredDecision decision;
    private final int attempts;
    private final String fingerprint;
    private final Map<String, String> factors;
    private final Map<String, String> identity;
    private volatile boolean answered;
    private long previousDispatch;
    private boolean dispatched;

    DecisionJudge(String name, ConfiguredDecision decision, Map<?, ?> questions, String provider,
            String deployment, int deadline, int attempts) {
        this.name = name;
        this.decision = decision;
        this.attempts = attempts;
        String revision = decision.revision();
        var content = new LinkedHashMap<String, Object>();
        content.put("type", "decision-model");
        content.put("role", "judge");
        content.put("request-layout", "mavai-decision-judge-state/1");
        content.put("selection", "unique-maximum/1");
        content.put("provider", provider);
        content.put("model", decision.model);
        content.put("deadline-ms", deadline);
        content.put("questions", questions);
        if (deployment != null) content.put("deployment", deployment);
        if (revision != null) content.put("revision", revision);
        if (revision == null || deployment == null) {
            identity = Map.of("state", "unresolved");
            fingerprint = "unresolved";
        } else {
            identity = Map.of("state", "verified", "deployment", deployment, "revision", revision);
            fingerprint = CanonicalJson.fingerprint(content);
        }
        var recorded = new LinkedHashMap<String, String>();
        content.forEach((key, value) -> recorded.put(key, value instanceof String text ? text : CanonicalJson.text(value)));
        recorded.put("pacing-ms", decision.configurationCovariates().get("pacing-ms"));
        recorded.put("retry", decision.configurationCovariates().get("retry"));
        factors = Map.copyOf(recorded);
    }

    @Override public Map<String, String> decisionFactors() { return factors; }
    @Override public Judge instrument() { return this; }
    @Override public String name() { return name; }
    @Override public String fingerprint() { return fingerprint; }
    @Override public int attempts() { return attempts; }
    @Override public Map<String, String> decisionIdentity() { return identity; }
    @Override public boolean acceptsTextState() { return true; }
    @Override public Pacing pacing() { return decision.pacing(); }
    @Override public void observeExchanges(Consumer<ModelExchange> observer) { decision.observeExchanges(observer); }

    @Override public Map<String, String> configurationCovariates() {
        return decision.configurationCovariates();
    }

    @Override public void admit(Object input) {
        if (!(input instanceof JudgedExchange)) decision.admit(input);
    }

    @Override public Outcome<String> invoke(Object input) { return invoke(input, ignored -> {}); }

    @Override public Outcome<String> invoke(Object input, LongConsumer usage) {
        if (input instanceof JudgedExchange exchange) {
            return decision.invokeState(state(exchange.input(), exchange.response(), exchange.rubric().orElse(null)),
                    usage, name);
        }
        return decision.invoke(input, usage);
    }

    static String state(String input, String response, String rubric) {
        var exchange = new LinkedHashMap<String, String>();
        exchange.put("input", input);
        exchange.put("response", response);
        if (rubric != null) exchange.put("rubric", rubric);
        return Json.write(Json.node(exchange));
    }

    @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
        if (!answered) {
            synchronized (this) {
                if (!answered) return ask(request, tracker);
            }
        }
        return ask(request, tracker);
    }

    /** The judge's requests have their own start-to-start pacing, independent of service pacing. */
    private synchronized void pace() {
        long delay = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(pacing().effectiveMinDelayMillis());
        if (delay == 0) return;
        if (dispatched) {
            long remaining = delay - (System.nanoTime() - previousDispatch);
            if (remaining > 0) {
                try {
                    java.util.concurrent.TimeUnit.NANOSECONDS.sleep(remaining);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new JudgeDefectException(name, "interrupted while pacing a judge request", ex);
                }
            }
        }
        previousDispatch = System.nanoTime();
        dispatched = true;
    }

    private JudgeAnswer ask(JudgeRequest request, TokenTracker tracker) {
        pace();
        var attempt = new ConfiguredLanguageModel.Attempts();
        Outcome<LmReply> reply;
        try {
            reply = decision.exchange(state(request.input(), request.response(), request.rubric().orElse(null)),
                    attempt, name);
        } catch (ProviderResponseException rejected) {
            if (!answered || Set.of(401, 403, 404).contains(rejected.status())) {
                throw new JudgeDefectException(name, "provider returned HTTP " + rejected.status(), rejected)
                        .withStatus(rejected.status());
            }
            return JudgeAnswer.of(DeliveryCause.UNUSABLE_RESPONSE.fail("judge request rejected"))
                    .afterAttempts(attempt.made()).withStatus(rejected.status());
        }
        if (reply instanceof Outcome.Fail<LmReply> failure) {
            var answer = JudgeAnswer.of(Outcome.fail(failure.failure())).afterAttempts(attempt.made());
            return attempt.answeredWithError() ? answer.withStatus(attempt.lastStatus()) : answer;
        }
        answered = true;
        var decoded = reply.getOrThrow();
        decoded.usage().ifPresent(tokens -> tracker.recordTokens(tokens.totalTokens()));
        var answer = JudgeAnswer.fromChoice(SystemOneChoice.judgement(decoded.text(), decision.question))
                .afterAttempts(attempt.made());
        return decoded.usage().map(tokens -> answer.withUsage(decision.model, tokens.inputTokens(), tokens.outputTokens()))
                .orElse(answer);
    }
}
