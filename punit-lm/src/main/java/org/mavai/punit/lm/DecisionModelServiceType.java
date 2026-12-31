package org.mavai.punit.lm;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.function.Consumer;
import org.mavai.punit.api.spec.ModelExchange;
import java.util.stream.Collectors;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.spi.ConfiguredService;
import org.mavai.punit.decl.spi.ServiceType;

/** A single exclusive-choice question applied to each input as its state. */
public final class DecisionModelServiceType implements ServiceType {
    @Override
    public String name() {
        return "decision-model";
    }

    @Override
    public ConfiguredService configure(String service, Map<String, Object> config) {
        if (!Set.of("provider", "model", "questions", "retry", "deadline-ms", "pacing").containsAll(config.keySet())) {
            throw invalid("unknown configuration key");
        }
        String provider = text(config.get("provider"));
        String model = text(config.get("model"));
        Map<?, ?> questions = mapping(config.get("questions"));
        if (questions.size() != 1) {
            throw invalid("expected one named question");
        }
        String question = text(questions.keySet().iterator().next());
        Map<?, ?> q = mapping(questions.get(question));
        if (!Set.of("type", "instructions", "labels").equals(q.keySet()) || !"choice".equals(q.get("type"))) {
            throw invalid("expected a choice question with instructions and labels");
        }
        Map<?, ?> labels = mapping(q.get("labels"));
        if (labels.isEmpty() || labels.size() > 255) {
            throw invalid("expected 1 to 255 labels");
        }
        labels.forEach((key, meaning) -> {
            text(key);
            text(meaning);
        });
        Set<String> keys = labels.keySet().stream().map(DecisionModelServiceType::text).collect(Collectors.toSet());
        var wire = Map.of(question, Map.of("type", "choice", "instructions", text(q.get("instructions")), "criteria", labels));
        String profiles = System.getProperty("mavai.systemone.profiles", System.getenv("MAVAI_SYSTEM_ONE_PROFILES"));
        if (profiles == null) {
            throw invalid("configure MAVAI_SYSTEM_ONE_PROFILES for provider " + provider);
        }
        JsonNode profile = Json.read(profiles, provider).path(provider);
        String url = text(profile.path("url").textValue());
        URI.create(url);
        String deployment = text(profile.path("deployment").textValue());
        if (!deployment.matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,127}")) {
            throw invalid("invalid public deployment identifier");
        }
        var retry = ParameterValidation.retry(service, config);
        int deadline = ParameterValidation.deadlineMs(service, config);
        var transport = new ModelTransport(service, provider, url, deadline, retry);
        var identity = new LinkedHashMap<String, String>();
        identity.put("serviceType", name());
        identity.put("provider", provider);
        identity.put("model", model);
        identity.put("endpoint", deployment);
        identity.put("questions", CanonicalJson.questionFingerprint(questions));
        identity.put("deadline-ms", Integer.toString(deadline));
        var pacing = pacing(config);
        identity.put("pacing-ms", Long.toString(pacing.effectiveMinDelayMillis()));
        identity.put("retry", "{\"attempts\":" + (retry == null ? 1 : retry.attempts()) +
                ",\"delay-ms\":" + (retry == null ? 0 : retry.delayMs()) + "}");
        return new ConfiguredService() {
            private Consumer<ModelExchange> observer;

            @Override
            public void observeExchanges(Consumer<ModelExchange> exchanges) {
                var pins = profile.path("pinned-revisions");
                if (!pins.isArray() || !java.util.stream.StreamSupport.stream(pins.spliterator(), false)
                        .anyMatch(pin -> model.equals(pin.textValue()))) {
                    throw invalid("decision measurement requires a pinned revision");
                }
                observer = exchanges;
            }

            private void record(int attempts, org.mavai.punit.lm.api.LmReply.TokenUsage usage) {
                if (observer != null) {
                    observer.accept(new ModelExchange(attempts, usage == null ? null
                            : new ModelExchange.Usage(usage.inputTokens(), usage.outputTokens())));
                }
            }

            public org.mavai.punit.api.Pacing pacing() { return pacing; }
            public Map<String, String> configurationCovariates() { return Map.copyOf(identity); }
            public void admit(Object input) {
                if (!(input instanceof String)) { throw invalid("state must be text"); }
            }
            public Outcome<String> invoke(Object input) { return invoke(input, ignored -> {}); }
            public Outcome<String> invoke(Object input, LongConsumer usage) {
                admit(input);
                String body = Json.write(Json.node(Map.of("model", model, "questions", wire, "state", input)));
                var attempts = new ConfiguredLanguageModel.Attempts();
                var response = transport.post(body, Map.of("Content-Type","application/json"), attempts);
                if (response instanceof Outcome.Fail<String> failure) {
                    record(attempts.made(), null);
                    return Outcome.fail(failure.failure());
                }
                try {
                    var decoded = SystemOneChoice.decode(response.getOrThrow(), model, question, keys);
                    decoded.usage().ifPresent(tokens -> usage.accept(tokens.totalTokens()));
                    record(attempts.made(), decoded.usage().orElse(null));
                    return Outcome.ok(decoded.text());
                } catch (ServiceDeliveryException e) {
                    record(attempts.made(), null);
                    return DeliveryCause.UNUSABLE_RESPONSE.fail(e.getMessage());
                }
            }
        };
    }

    private static org.mavai.punit.api.Pacing pacing(Map<String, Object> config) {
        if (!config.containsKey("pacing")) return org.mavai.punit.api.Pacing.unlimited();
        var limits = mapping(config.get("pacing"));
        if (limits.isEmpty()) throw invalid("empty pacing policy");
        long delay = 0;
        for (var entry : limits.entrySet()) {
            if (!(entry.getValue() instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() <= 0) {
                throw invalid("pacing values must be finite and positive");
            }
            long floor = switch (text(entry.getKey())) {
                case "min-ms-per-sample" -> {
                    if (!(n instanceof Integer || n instanceof Long)) throw invalid("expected whole milliseconds");
                    yield n.longValue();
                }
                case "max-requests-per-second" -> (long) Math.ceil(1000 / n.doubleValue());
                case "max-requests-per-minute" -> (long) Math.ceil(60000 / n.doubleValue());
                default -> throw invalid("unknown pacing key");
            };
            delay = Math.max(delay, floor);
        }
        return org.mavai.punit.api.Pacing.builder().minMillisPerSample(delay).build();
    }

    private static Map<?, ?> mapping(Object value) {
        if (value instanceof Map<?, ?> m) { return m; }
        throw invalid("expected a mapping");
    }

    private static String text(Object value) {
        if (value instanceof String s && !s.isEmpty()) { return s; }
        throw invalid("expected non-empty text");
    }

    private static ContractConfigurationException invalid(String message) {
        return new ContractConfigurationException("decision-model: " + message);
    }
}
