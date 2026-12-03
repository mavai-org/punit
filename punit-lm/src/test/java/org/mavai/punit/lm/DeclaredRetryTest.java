package org.mavai.punit.lm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.spi.ConfiguredService;
import org.mavai.punit.decl.spi.ServiceType;

/**
 * Declared retry: the one retry an invocation ever performs is the one
 * its service declares, it applies to failed deliveries only, and it
 * is part of what the service is.
 */
@DisplayName("declared retry")
class DeclaredRetryTest {

    private final ServiceType type = new LanguageModelServiceType();
    private StubLlm stub;

    @BeforeEach
    void start() {
        stub = StubLlm.start();
        System.setProperty("mavai.llm.endpoint", stub.endpoint());
    }

    @AfterEach
    void stop() {
        stub.close();
        System.clearProperty("mavai.llm.endpoint");
    }

    private ConfiguredService service(Object... pairs) {
        Map<String, Object> configuration = new LinkedHashMap<>();
        configuration.put("system-prompt", "You answer politely.");
        configuration.put("model", "test-model");
        for (int i = 0; i < pairs.length; i += 2) {
            configuration.put((String) pairs[i], pairs[i + 1]);
        }
        return type.configure("svc", configuration);
    }

    private static Map<String, Object> policy(Object... pairs) {
        Map<String, Object> policy = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            policy.put((String) pairs[i], pairs[i + 1]);
        }
        return policy;
    }

    private static void assertCause(Outcome<String> outcome, DeliveryCause cause) {
        assertThat(outcome).isInstanceOf(Outcome.Fail.class);
        var id = ((Outcome.Fail<String>) outcome).failure().id();
        assertThat(id.namespace()).isEqualTo(DeliveryCause.NAMESPACE);
        assertThat(id.name()).isEqualTo(cause.token());
    }

    private static String message(Outcome<String> outcome) {
        return ((Outcome.Fail<String>) outcome).failure().message();
    }

    @Nested
    @DisplayName("the declaration")
    class Declaration {

        @Test
        @DisplayName("no key means no retry, and nothing is recorded")
        void noKey() {
            assertThat(service().configurationCovariates()).doesNotContainKey("retry");
        }

        @Test
        @DisplayName("attempts and a delay are recorded as declared")
        void attemptsAndDelay() {
            assertThat(service("retry", policy("attempts", 3, "delay-ms", 500))
                    .configurationCovariates())
                    .containsEntry("retry", "attempts=3;delay-ms=500");
        }

        @Test
        @DisplayName("the delay is optional: the next attempt then follows at once")
        void delayIsOptional() {
            assertThat(service("retry", policy("attempts", 2)).configurationCovariates())
                    .containsEntry("retry", "attempts=2;delay-ms=0");
        }

        @Test
        @DisplayName("a policy distinguishes two otherwise identical services")
        void partOfIdentity() {
            assertThat(service("retry", policy("attempts", 3)).configurationCovariates())
                    .isNotEqualTo(service().configurationCovariates())
                    .isNotEqualTo(service("retry", policy("attempts", 2))
                            .configurationCovariates());
        }

        static Stream<Arguments> misfits() {
            return Stream.of(
                    Arguments.of(3, "is a mapping of `attempts:`"),
                    Arguments.of(policy("delay-ms", 500), "requires `attempts:`"),
                    Arguments.of(policy("attempts", 0), "a whole number of at least 1"),
                    Arguments.of(policy("attempts", true), "a whole number of at least 1"),
                    Arguments.of(policy("attempts", 2.5), "a whole number of at least 1"),
                    Arguments.of(policy("attempts", 2, "delay-ms", -1), "zero or more"),
                    Arguments.of(policy("attempts", 2, "backoff", 2),
                            "unknown key `backoff:`"));
        }

        @ParameterizedTest(name = "retry: {0}")
        @MethodSource("misfits")
        @DisplayName("a malformed policy is refused at load")
        void refusals(Object declared, String fragment) {
            assertThatThrownBy(() -> service("retry", declared))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("service 'svc'")
                    .hasMessageContaining(fragment);
        }
    }

    @Nested
    @DisplayName("without a policy")
    class WithoutAPolicy {

        @Test
        @DisplayName("one invocation is one request, whatever comes back")
        void oneRequest() {
            stub.respond(503, "overloaded");
            assertCause(service().invoke("hi"), DeliveryCause.SERVER_ERROR);
            assertThat(stub.requestCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("a 429 is a failed delivery with its own cause, not an aborted run")
        void rateLimited() {
            stub.respond(429, "{\"error\":\"slow down\"}");
            Outcome<String> outcome = service().invoke("hi");
            assertCause(outcome, DeliveryCause.RATE_LIMITED);
            assertThat(message(outcome)).contains("HTTP 429").contains("slow down");
            assertThat(stub.requestCount()).isEqualTo(1);
        }

        @ParameterizedTest(name = "HTTP {0}")
        @ValueSource(ints = {400, 401, 403, 404, 422})
        @DisplayName("every other client-side status stays a rejection naming the service")
        void rejection(int status) {
            stub.respond(status, "{\"error\":\"no such model\"}");
            ConfiguredService service = service();
            assertThatThrownBy(() -> service.invoke("hi"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("service 'svc'")
                    .hasMessageContaining("HTTP " + status)
                    .hasMessageContaining("no such model");
        }
    }

    @Nested
    @DisplayName("with a policy")
    class WithAPolicy {

        @ParameterizedTest(name = "HTTP {0}")
        @ValueSource(ints = {429, 500, 503, 504})
        @DisplayName("a delivery failure is tried again with the identical request")
        void triedAgain(int status) {
            stub.first(status, "busy").completeWith("hello");
            Outcome<String> outcome = service("retry", policy("attempts", 2)).invoke("hi");
            assertThat(outcome).isEqualTo(Outcome.ok("hello"));
            assertThat(stub.requestCount()).isEqualTo(2);
            assertThat(stub.request(1)).isEqualTo(stub.request(0));
        }

        @Test
        @DisplayName("a first attempt that delivers is the only one")
        void firstAttemptDelivers() {
            stub.completeWith("hello");
            assertThat(service("retry", policy("attempts", 3)).invoke("hi"))
                    .isEqualTo(Outcome.ok("hello"));
            assertThat(stub.requestCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("the usage of the attempt that delivered is reported")
        void usageSurvives() {
            stub.first(503, "busy").respond(200, StubLlm.completion("hello", 12, 3));
            AtomicLong tokens = new AtomicLong();
            service("retry", policy("attempts", 2)).invoke("hi", tokens::addAndGet);
            assertThat(tokens.get()).isEqualTo(15);
        }

        @Test
        @DisplayName("when the attempts run out the sample fails with the last cause")
        void attemptsRunOut() {
            stub.first(503, "busy").first(503, "busy").respond(429, "slow down");
            Outcome<String> outcome = service("retry", policy("attempts", 3)).invoke("hi");
            assertCause(outcome, DeliveryCause.RATE_LIMITED);
            assertThat(message(outcome)).contains("after 3 attempts");
            assertThat(stub.requestCount()).isEqualTo(3);
        }

        @ParameterizedTest(name = "HTTP {0}")
        @ValueSource(ints = {400, 401, 404})
        @DisplayName("a rejection is never retried")
        void rejectionNotRetried(int status) {
            stub.respond(status, "{\"error\":\"refused\"}");
            ConfiguredService service = service("retry", policy("attempts", 3));
            assertThatThrownBy(() -> service.invoke("hi"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("HTTP " + status);
            assertThat(stub.requestCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("a host that does not resolve is not tried again")
        void unknownHost() {
            System.setProperty("mavai.llm.endpoint", "http://no-such-host.invalid/v1/chat");
            Outcome<String> outcome = service("retry", policy("attempts", 3)).invoke("hi");
            assertCause(outcome, DeliveryCause.UNREACHABLE);
            assertThat(message(outcome)).doesNotContain("attempts");
        }

        @Test
        @DisplayName("a refused connection is tried again")
        void refusedConnection() {
            stub.close();
            Outcome<String> outcome = service("retry", policy("attempts", 2)).invoke("hi");
            assertCause(outcome, DeliveryCause.UNREACHABLE);
            assertThat(message(outcome)).contains("after 2 attempts");
        }

        @Test
        @DisplayName("a response that arrived is never asked for again")
        void arrivedIsFinal() {
            stub.respond(200, "{\"unexpected\":\"shape\"}");
            assertCause(service("retry", policy("attempts", 3)).invoke("hi"),
                    DeliveryCause.UNUSABLE_RESPONSE);
            assertThat(stub.requestCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("Retry-After is honoured when longer than the declared delay")
        void retryAfter() {
            stub.first(429, "slow down", "1").completeWith("hello");
            long before = System.nanoTime();
            Outcome<String> outcome =
                    service("retry", policy("attempts", 2, "delay-ms", 10)).invoke("hi");
            Duration waited = Duration.ofNanos(System.nanoTime() - before);
            assertThat(outcome).isEqualTo(Outcome.ok("hello"));
            assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(950));
        }
    }
}
