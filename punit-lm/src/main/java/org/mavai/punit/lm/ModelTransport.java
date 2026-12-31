package org.mavai.punit.lm;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.util.Map;
import org.mavai.outcome.Failure;
import org.mavai.outcome.Outcome;
import org.mavai.outcome.boundary.Boundary;
import org.mavai.outcome.boundary.HttpResponses;
import org.mavai.outcome.boundary.HttpStatusException;
import org.mavai.outcome.retry.Retrier;
import org.mavai.outcome.retry.RetryPolicy;
import org.mavai.punit.api.spec.DeliveryCause;

/** HTTP delivery shared by text and choice model protocols. */
final class ModelTransport {
    private static final int GATEWAY_TIMEOUT = 504;

    /** The one client-side status that says nothing against the request. */
    private static final int TOO_MANY_REQUESTS = 429;

    /** Classifies what an attempt threw; reporting stays with the run. */
    private static final Boundary BOUNDARY = Boundary.silent();

    private final String serviceName;
    private final String provider;
    private final String endpoint;
    private final Duration deadline;
    private final HttpClient client;
    private final Retrier retrier;

    ModelTransport(String serviceName, String provider, String endpoint, int deadlineMs,
            LanguageModelParameters.Retry retry) {
        this.serviceName = serviceName;
        this.provider = provider;
        this.endpoint = endpoint;
        this.deadline = Duration.ofMillis(deadlineMs);
        // Both levels, because Java separates them and the failure this
        // guards against connected perfectly and then went silent: a
        // connect-only deadline satisfies the letter of `deadline-ms:`
        // and none of its purpose.
        this.client = HttpClient.newBuilder().connectTimeout(deadline).build();
        this.retrier = Retrier.builder()
                .policy(retry == null
                        ? RetryPolicy.noRetry()
                        : RetryPolicy.fixed(retry.attempts(), Duration.ofMillis(retry.delayMs())))
                .build();
    }

    Outcome<String> post(String body, Map<String, String> headers, ConfiguredLanguageModel.Attempts attempts) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(deadline)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(builder::header);
        HttpRequest request = builder.build();
        Outcome<String> delivered = retrier.execute(() -> {
            attempts.count();
            return BOUNDARY.call(provider, () -> send(request));
        });
        if (delivered instanceof Outcome.Fail<String> fail) {
            return undelivered(fail.failure(), attempts);
        }
        return delivered;
    }
    /**
     * One attempt: the body of a delivered response, or the exception
     * that says why nothing was delivered.
     */
    private String send(HttpRequest request) throws IOException, HttpStatusException {
        final HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (ConnectException refused) {
            // The JDK client reports a name that does not resolve as a
            // refused connection. It is the one delivery failure another
            // attempt cannot cure, so it is stated as what it is.
            for (Throwable cause = refused; cause != null; cause = cause.getCause()) {
                if (cause instanceof UnresolvedAddressException) {
                    throw new UnknownHostException(
                            "unknown host " + request.uri().getHost());
                }
            }
            throw refused;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "interrupted while awaiting the " + provider + " response",
                    interrupted);
        }
        if (response.statusCode() >= 400) {
            try {
                HttpResponses.requireSuccess(response);
            } catch (HttpStatusException status) {
                throw new AnsweredWithError(status, response.body());
            }
        }
        return response.body();
    }

    /**
     * The last attempt's failure in the delivery vocabulary — or, for a
     * rejection, the defect it is.
     */
    private Outcome<String> undelivered(Failure failure, ConfiguredLanguageModel.Attempts attempts) {
        String after = attempts.made() > 1 ? " (after " + attempts.made() + " attempts)" : "";
        Throwable thrown = failure.exception().orElseThrow();
        if (thrown instanceof AnsweredWithError answered) {
            int status = answered.statusCode();
            attempts.answered(status);
            String detail = Json.excerpt(answered.body, 200);
            String said = detail.isEmpty() ? "" : " — " + detail;
            if (status == TOO_MANY_REQUESTS) {
                return DeliveryCause.RATE_LIMITED.fail("service refused the request as too "
                        + "frequent: " + provider + " answered HTTP " + status + " at "
                        + endpoint + after + said);
            }
            if (status >= 500) {
                // The service answered that it is failing: a failed
                // delivery. A 504 is the peer stating that *it* timed
                // out waiting on something further upstream — a
                // different fact from our own deadline elapsing, and
                // stated as one.
                DeliveryCause cause = status == GATEWAY_TIMEOUT
                        ? DeliveryCause.PEER_TIMEOUT
                        : DeliveryCause.SERVER_ERROR;
                return cause.fail("service failed to deliver: " + provider
                        + " answered HTTP " + status + " at " + endpoint + after + said);
            }
            throw new ProviderResponseException(
                    serviceName, provider, status, Json.excerpt(answered.body, 2000));
        }
        if (thrown instanceof HttpTimeoutException) {
            // The deadline this framework set, elapsed. Stating it as
            // its own cause is what separates "we stopped waiting" from
            // "the service is unreachable": both are failed deliveries,
            // and only one of them is a statement about the service.
            // HttpConnectTimeoutException arrives here as a subtype —
            // correctly, since it is the same fact at the other level.
            return DeliveryCause.CLIENT_DEADLINE.fail(
                    "service did not answer within the " + deadline.toMillis()
                            + "ms deadline at " + endpoint + after);
        }
        // No response at all — DNS, refused connection, broken pipe:
        // the service did not deliver, a failed sample with its cause.
        return DeliveryCause.UNREACHABLE.fail(
                "service unreachable at " + endpoint + after + ": " + thrown.getMessage());
    }

    /** An error status, with the body the peer sent beside it. */
    private static final class AnsweredWithError extends HttpStatusException {

        private static final long serialVersionUID = 1L;

        private final String body;

        AnsweredWithError(HttpStatusException status, String body) {
            super(status.statusCode(), status.getMessage(), status.retryAfter());
            this.body = body;
        }
    }

}
