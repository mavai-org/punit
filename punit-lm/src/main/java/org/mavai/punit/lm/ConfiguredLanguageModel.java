package org.mavai.punit.lm;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import org.mavai.outcome.Failure;
import org.mavai.outcome.Outcome;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.spi.ConfiguredService;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.decl.spi.MediaKind;
import org.mavai.punit.lm.api.LmReply;
import org.mavai.punit.lm.providers.LmProvider;
import org.mavai.punit.lm.providers.Media;
import org.mavai.punit.lm.providers.Providers;

/**
 * One resolved language-model service: the per-sample invocation, the
 * resolved configuration's provenance projection and the media
 * capability gate.
 *
 * <p>One invocation is one request, unless the service declares a
 * {@code retry:} policy. A reader never retries on its own initiative:
 * a silently retried failure is a resampled trial. A service with a
 * declared policy is a different service from the raw one, and one
 * trial of it is the whole call, every attempt and every wait
 * included. Only a failed delivery that trying again could cure is
 * retried, with the identical request; a response that arrived is
 * never asked for again, whatever it holds.
 *
 * <p>The delivery taxonomy: a provider <em>rejection</em> (an HTTP 4xx
 * other than 429) is a defect and aborts
 * ({@link ProviderResponseException}); a failed <em>delivery</em> (HTTP
 * 429, HTTP 5xx, an unreachable endpoint, a delivered body not
 * matching the vendor shape) is a failed sample on the {@code Outcome}
 * channel with its cause as the reason.
 *
 * <p>What is worth another attempt is the Outcome library's own
 * classification, which is the family's table:
 *
 * <table>
 *   <caption>Failures and whether a declared policy retries them</caption>
 *   <tr><th>Failure</th><th>Retried</th></tr>
 *   <tr><td>HTTP 429</td><td>yes</td></tr>
 *   <tr><td>HTTP 5xx</td><td>yes</td></tr>
 *   <tr><td>any other 4xx</td><td>no: a rejection</td></tr>
 *   <tr><td>a timeout, this framework's own deadline included</td><td>yes</td></tr>
 *   <tr><td>connection refused; another I/O error</td><td>yes</td></tr>
 *   <tr><td>unknown host</td><td>no</td></tr>
 * </table>
 *
 * <p>A {@code Retry-After} header on a 429 or a 5xx is honoured when it
 * is longer than the declared delay.
 */
public final class ConfiguredLanguageModel implements ConfiguredService {

    /** The peer stating that it stopped waiting — not that we did. */
    private final String serviceName;
    private final LmProvider provider;
    private final LanguageModelParameters parameters;
    private final String endpoint;
    private final String model;
    private final Map<String, String> headers;
    private final ModelTransport transport;

    private ConfiguredLanguageModel(String serviceName, LmProvider provider,
            LanguageModelParameters parameters, String endpoint, String model,
            Map<String, String> headers) {
        this.serviceName = serviceName;
        this.provider = provider;
        this.parameters = parameters;
        this.endpoint = endpoint;
        this.model = model;
        this.headers = headers;
        transport = new ModelTransport(serviceName, provider.name(), endpoint, parameters.deadlineMs(), parameters.retry());
    }

    /**
     * Resolves the environment tier — endpoint, model, credential —
     * and returns the invocable service. Every resolution failure
     * refuses here, at load, so it never costs a sample.
     */
    static ConfiguredLanguageModel of(String serviceName, LanguageModelParameters parameters) {
        LmProvider provider = Providers.resolve(parameters.provider());
        String endpoint = resolveEndpoint(serviceName, provider);
        String model = resolveModel(serviceName, parameters);
        String key = resolveCredential(serviceName, provider);
        return new ConfiguredLanguageModel(
                serviceName, provider, parameters, endpoint, model, provider.headers().apply(key));
    }

    /** The model as resolved: declared, or the environment's default. */
    String model() {
        return model;
    }

    @Override
    public Outcome<String> invoke(Object input) {
        return exchange(input).map(LmReply::text);
    }

    @Override
    public Outcome<String> invoke(Object input, java.util.function.LongConsumer tokenSink) {
        Outcome<LmReply> reply = exchange(input);
        if (reply instanceof Outcome.Ok<LmReply> ok) {
            ok.value().usage().ifPresent(usage -> tokenSink.accept(usage.totalTokens()));
        }
        return reply.map(LmReply::text);
    }

    /**
     * The full exchange — the reply with its reported token usage.
     * The declarative seam collapses this to text ({@link #invoke});
     * the programmatic api surfaces it whole.
     */
    public Outcome<LmReply> exchange(Object input) {
        return exchange(input, new Attempts());
    }

    /**
     * What one exchange took: the attempts made and, where the last
     * failed attempt was answered with an error, its HTTP status.
     */
    static final class Attempts {

        private final AtomicInteger made = new AtomicInteger();
        private volatile int lastStatus;

        void count() { made.incrementAndGet(); }

        void answered(int status) { lastStatus = status; }

        int made() {
            return made.get();
        }

        boolean answeredWithError() {
            return lastStatus != 0;
        }

        int lastStatus() {
            return lastStatus;
        }
    }

    /** The full exchange, counted. */
    Outcome<LmReply> exchange(Object input, Attempts attempts) {
        String body = Json.write(provider.body().build(parameters, model, input));
        Outcome<String> delivered = transport.post(body, headers, attempts);
        if (delivered instanceof Outcome.Fail<String> failure) {
            return Outcome.fail(failure.failure());
        }
        // A 2xx body that does not match the vendor's shape is still a
        // delivered response — counted as a failed sample with the
        // cause, and never asked for again.
        try {
            return Outcome.ok(provider.extract().apply(
                    Json.read(delivered.getOrThrow(), provider.name())));
        } catch (ServiceDeliveryException undelivered) {
            return DeliveryCause.UNUSABLE_RESPONSE.fail(undelivered.getMessage());
        }
    }

    @Override
    public Map<String, String> configurationCovariates() {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("serviceType", "language-model");
        entries.put("provider", provider.name());
        entries.put("systemPrompt", parameters.systemPrompt());
        entries.put("model", model);
        // The capability allowance is part of identity: widening what a
        // service was permitted to send changes what was measured.
        // Recorded sorted for a deterministic fingerprint.
        if (parameters.capabilities() != null && !parameters.capabilities().isEmpty()) {
            entries.put("capabilities",
                    String.join(",", new TreeSet<>(parameters.capabilities())));
        }
        if (parameters.temperature() != null) {
            entries.put("temperature", String.valueOf(parameters.temperature()));
        }
        if (parameters.topP() != null) {
            entries.put("topP", String.valueOf(parameters.topP()));
        }
        if (parameters.thinking() != null) {
            entries.put("thinking", parameters.thinking());
        }
        if (parameters.promptCaching() != null) {
            entries.put("promptCaching", String.valueOf(parameters.promptCaching()));
        }
        if (parameters.responseSchema() != null) {
            entries.put("responseSchemaFingerprint", Json.fingerprint(parameters.responseSchema()));
        }
        // The output ceiling shapes the response as strongly as any
        // sampling parameter, so it is fingerprinted like one.
        entries.put("maxTokens", String.valueOf(parameters.maxTokens()));
        // Unconditional, unlike the declared-or-absent entries above: a
        // deadline moves the boundary between a slow delivery and a
        // failed one, so it is always part of what was measured, and an
        // unrecorded default is exactly the hidden constant the key
        // exists to abolish.
        entries.put("deadlineMs", String.valueOf(parameters.deadlineMs()));
        // A service with a retry policy is a different service from the
        // raw one: one trial of it is the whole call, every attempt
        // included, so its pass rate is not the raw service's.
        if (parameters.retry() != null) {
            entries.put("retry", parameters.retry().spelled());
        }
        return entries;
    }

    /**
     * The media capability gate: a media kind is carried when the
     * adapter's protocol can encode it <em>and</em> the service
     * declared the matching capability — an undeclared capability is
     * never sent silently. The {@code file} kind is deliver-to-binding
     * only; it has no model wire form and is always refused.
     */
    @Override
    public void admit(Object input) {
        for (MediaKind kind : Media.mediaKindsPresent(input)) {
            String token = Media.CAPABILITY_FOR.get(kind);
            if (token == null || !provider.mediaKinds().contains(kind)) {
                throw new ContractConfigurationException(
                        "provider '" + provider.name() + "' cannot carry " + kind.key()
                                + " input to the model — its request protocol has no content "
                                + "block for it. Choose a provider that does, or hand the file "
                                + "to a bound service instead.");
            }
            if (!Providers.honours(provider, parameters.capabilities(), token)) {
                throw new ContractConfigurationException(
                        "provider '" + provider.name() + "' can carry " + kind.key()
                                + " input, but the service has not allowed it — add "
                                + "`capabilities: [" + token + "]` to the service configuration "
                                + "so the media is sent (an undeclared capability is never sent "
                                + "silently).");
            }
        }
    }

    private static String resolveEndpoint(String serviceName, LmProvider provider) {
        String endpoint = LmEnvironment.endpoint();
        if (endpoint != null) {
            return endpoint;
        }
        if (provider.defaultEndpoint() == null) {
            throw new ContractConfigurationException(
                    "service '" + serviceName + "': provider '" + provider.name() + "' has no "
                            + "default endpoint — set " + LmEnvironment.ENDPOINT_VARIABLE
                            + " (an OpenAI-compatible chat-completions endpoint)");
        }
        return provider.defaultEndpoint();
    }

    private static String resolveModel(String serviceName, LanguageModelParameters parameters) {
        if (parameters.model() != null) {
            return parameters.model();
        }
        String model = LmEnvironment.model();
        if (model == null) {
            throw new ContractConfigurationException(
                    "service '" + serviceName + "': no model declared and "
                            + LmEnvironment.MODEL_VARIABLE + " is not set — declare `model:` in "
                            + "the service configuration or set the environment default");
        }
        return model;
    }

    private static String resolveCredential(String serviceName, LmProvider provider) {
        String key = LmEnvironment.apiKey();
        if (key == null && provider.credentialFallbackVariable() != null) {
            key = LmEnvironment.variable(provider.credentialFallbackVariable());
        }
        if (key == null && provider.credentialRequired()) {
            throw new ContractConfigurationException(
                    "service '" + serviceName + "': provider '" + provider.name() + "' needs a "
                            + "credential — set " + LmEnvironment.API_KEY_VARIABLE
                            + (provider.credentialFallbackVariable() == null ? ""
                                    : " or " + provider.credentialFallbackVariable()));
        }
        return key;
    }
}
