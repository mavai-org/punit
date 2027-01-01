package org.mavai.punit.lm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.stream.StreamSupport;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Pacing;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.spec.ModelExchange;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.spi.ConfiguredService;
import org.mavai.punit.lm.api.LmReply;

/** A named choice question and its transport, shared by ordinary and judge roles. */
final class ConfiguredDecision implements ConfiguredService {
    final String model;
    final String question;
    private final Set<String> labels;
    private final Map<String, ?> questions;
    private final Map<String, ?> judgeQuestions;
    private final ModelTransport transport;
    private final Map<String, String> covariates;
    private final Pacing pacing;
    private final String revision;
    private Consumer<ModelExchange> observer;

    ConfiguredDecision(String model, String question, Set<String> labels, Map<String, Map<String, Object>> questions,
            ModelTransport transport, Map<String, String> covariates, Pacing pacing, JsonNode profile) {
        this.model = model;
        this.question = question;
        this.labels = labels;
        this.questions = questions;
        if (labels.equals(Set.of("pass", "fail", "cannot-judge"))) {
            var wireQuestion = new LinkedHashMap<>(questions.get(question));
            var meanings = (Map<?, ?>) wireQuestion.get("criteria");
            var ordered = new LinkedHashMap<String, Object>();
            for (String label : java.util.List.of("pass", "fail", "cannot-judge")) {
                ordered.put(label, meanings.get(label));
            }
            wireQuestion.put("criteria", ordered);
            this.judgeQuestions = Map.of(question, wireQuestion);
        } else {
            this.judgeQuestions = Map.of();
        }
        this.transport = transport;
        this.covariates = Map.copyOf(covariates);
        this.pacing = pacing;
        this.revision = bindingRevision(profile, model);
    }

    String revision() {
        return revision;
    }

    private static String bindingRevision(JsonNode profile, String model) {
        var pins = profile.path("pinned-revisions");
        if (!pins.isMissingNode() && (!pins.isArray() || StreamSupport.stream(pins.spliterator(), false)
                .anyMatch(pin -> !pin.isTextual() || pin.textValue().isBlank()))) {
            throw new ContractConfigurationException("pinned-revisions must list immutable model names");
        }
        JsonNode revisions = profile.path("model-revisions");
        if (!revisions.isMissingNode() && (!revisions.isObject() || StreamSupport.stream(revisions.spliterator(), false)
                .anyMatch(pin -> !pin.isTextual() || pin.textValue().isBlank()))) {
            throw new ContractConfigurationException("model-revisions must map names to immutable revisions");
        }
        JsonNode revision = revisions.path(model);
        if (!revision.isMissingNode()) {
            return revision.textValue();
        }
        return pins.isArray() && StreamSupport.stream(pins.spliterator(), false)
                .anyMatch(pin -> model.equals(pin.textValue())) ? model : null;
    }

    @Override public void observeExchanges(Consumer<ModelExchange> exchanges) {
        if (revision() == null) {
            throw new ContractConfigurationException("decision measurement requires a pinned revision");
        }
        observer = exchanges;
    }

    @Override public Pacing pacing() { return pacing; }
    @Override public Map<String, String> configurationCovariates() { return covariates; }

    @Override public void admit(Object input) {
        if (!(input instanceof String)) {
            throw new ContractConfigurationException("decision-model: state must be text");
        }
    }

    @Override public Outcome<String> invoke(Object input) { return invoke(input, ignored -> {}); }

    @Override public Outcome<String> invoke(Object input, LongConsumer usage) {
        admit(input);
        return invokeState((String) input, usage, null);
    }

    Outcome<String> invokeState(String state, LongConsumer usage, String judge) {
        var attempts = new ConfiguredLanguageModel.Attempts();
        var result = exchange(state, attempts, judge);
        LmReply.TokenUsage tokens = null;
        if (result instanceof Outcome.Ok<LmReply> ok) {
            tokens = ok.value().usage().orElse(null);
            if (tokens != null) usage.accept(tokens.totalTokens());
        }
        if (observer != null) {
            observer.accept(new ModelExchange(attempts.made(), tokens == null ? null
                    : new ModelExchange.Usage(tokens.inputTokens(), tokens.outputTokens())));
        }
        return result.map(LmReply::text);
    }

    Outcome<LmReply> exchange(String state, ConfiguredLanguageModel.Attempts attempts, String judge) {
        Map<String, Object> packet = new LinkedHashMap<>();
        packet.put("model", model);
        packet.put("state", state);
        packet.put("questions", judge == null ? questions : judgeQuestions);
        var response = transport.post(Json.write(Json.node(packet)), Map.of("Content-Type", "application/json"), attempts);
        if (response instanceof Outcome.Fail<String> failure) return Outcome.fail(failure.failure());
        try {
            return Outcome.ok(SystemOneChoice.decode(response.getOrThrow(), model, question, labels, judge, revision));
        } catch (ServiceDeliveryException invalid) {
            return DeliveryCause.UNUSABLE_RESPONSE.fail(invalid.getMessage());
        }
    }
}
