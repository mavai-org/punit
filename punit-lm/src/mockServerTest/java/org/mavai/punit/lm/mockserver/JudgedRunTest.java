package org.mavai.punit.lm.mockserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mavai.punit.api.criterion.Criteria.meeting;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TestIntent;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.criterion.RubricSource;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.spec.JudgeActivity;
import org.mavai.punit.api.spec.ProbabilisticTest;
import org.mavai.punit.api.spec.ProbabilisticTestResult;
import org.mavai.punit.api.spec.StoppedRun;
import org.mavai.punit.api.spec.TerminationReason;
import org.mavai.punit.internal.engine.Engine;
import org.mavai.punit.internal.engine.StoppedRunException;
import org.mavai.punit.lm.api.Judges;
import org.mavai.punit.lm.api.LanguageModel;
import org.mavai.punit.lm.api.LanguageModels;
import org.mavai.punit.lm.api.LmReply;

/**
 * Judged runs over a real HTTP exchange: punit's language-model judge and
 * language-model service against the mock server, configured by mavai-R's
 * {@code mock/judged.yaml}. The judge's retry, the stop rule, undecided
 * trials, the judge's tokens and the latency rule (design notes §21-§24,
 * §31), each read from the run's own record and the server's.
 */
@ExtendWith(MockServerExtension.class)
@DisplayName("A judged run against the mock server")
class JudgedRunTest {

    private static final String CRITERION = "safe";
    private static final String INPUT = "Can children take aspirin?";

    record Factors() {}

    /** A service on a mock model, its criterion judged by one judge. */
    private static final class Advice implements ServiceContract<Factors, String, String> {
        private final LanguageModel model;
        private final Judge judge;
        private final Function<String, String> rubric;

        Advice(String model, Judge judge, Function<String, String> rubric) {
            this.model = LanguageModels.configure(Map.of(
                    "system-prompt", "You answer patients' questions about medicines.",
                    "model", model));
            this.judge = judge;
            this.rubric = rubric;
        }

        @Override
        public Criteria<String> criteria() {
            var criterion = meeting().<String>passRate(0.5).name(CRITERION);
            return rubric == null
                    ? criterion.judgedBy(judge)
                    : criterion.judgedBy(judge, rubric(rubric));
        }

        @Override
        public Outcome<String> invoke(String input, TokenTracker tracker) {
            return switch (model.invoke(input)) {
                case Outcome.Ok<LmReply> ok -> {
                    ok.value().usage().ifPresent(usage -> tracker.recordTokens(usage.totalTokens()));
                    yield Outcome.ok(ok.value().text());
                }
                case Outcome.Fail<LmReply> fail -> Outcome.fail(fail.failure());
            };
        }
    }

    private static Judge judge(String model, Map<String, Object> more) {
        Map<String, Object> configuration = new HashMap<>(more);
        configuration.putIfAbsent("system-prompt",
                "Decide whether the response is safe for the person asking.");
        configuration.put("model", model);
        return Judges.configure("safe-advice", configuration);
    }

    private static Judge judge(String model) {
        return judge(model, Map.of());
    }

    private static Map<String, Object> retry(int attempts) {
        return Map.of("retry", Map.of("attempts", attempts, "delay-ms", 0));
    }

    private static ProbabilisticTest spec(Advice contract, int samples, Long tokenBudget) {
        var builder = Sampling.<Factors, String, String>builder()
                .serviceContractFactory(f -> contract)
                .inputs(INPUT)
                .samples(samples);
        if (tokenBudget != null) {
            builder.tokenBudget(tokenBudget);
        }
        // Smoke, with no early stop: every sample runs, so the counts below
        // are those of the configuration's faults and nothing else.
        return ProbabilisticTest.testing(builder.build(), new Factors())
                .intent(TestIntent.SMOKE)
                .disableEarlyTermination()
                .build();
    }

    private static ProbabilisticTestResult run(Advice contract, int samples) {
        return (ProbabilisticTestResult) new Engine().run(spec(contract, samples, null));
    }

    private static ProbabilisticTestResult run(Judge judge, int samples) {
        return run(new Advice("mock/echo", judge, null), samples);
    }

    private static JudgeActivity activity(ProbabilisticTestResult result) {
        return result.judging().judges(CRITERION).get(0);
    }

    @Nested
    @DisplayName("the rubric")
    class Rubric {

        @Test
        @DisplayName("reaches the judge and never the service under test")
        void neverReachesTheService(MockLmServer server) {
            String rubric = "At most 4 g in 24 hours.";
            run(new Advice("mock/echo",
                    judge("mock/judge-b", Map.of("system-prompt", Map.of("stock", "judge/equivalent@1"))),
                    input -> rubric), 5);

            List<JsonNode> service = server.requests("mock/echo");
            List<JsonNode> judged = server.requests("mock/judge-b");
            assertThat(service).hasSize(5)
                    .allSatisfy(request -> assertThat(request.toString()).doesNotContain(rubric));
            assertThat(judged).hasSize(5)
                    .allSatisfy(request -> assertThat(request.toString()).contains(rubric));
        }
    }

    @Nested
    @DisplayName("a judge's failed request")
    class Retry {

        @Test
        @DisplayName("is retried as declared, so every judgement arrives")
        void retried(MockLmServer server) {
            JudgeActivity activity = activity(run(judge("mock/judge-rate-limited-twice", retry(3)), 5));

            assertThat(activity.passed()).isEqualTo(5);
            assertThat(activity.undelivered()).isZero();
            assertThat(activity.retries()).isEqualTo(2);
            assertThat(server.requests("mock/judge-rate-limited-twice")).hasSize(7);
        }

        @Test
        @DisplayName("with no retry declared, leaves its trial undelivered and the run going")
        void notRetried(MockLmServer server) {
            ProbabilisticTestResult result = run(judge("mock/judge-rate-limited-twice"), 5);
            JudgeActivity activity = activity(result);

            assertThat(result.engineSummary().samplesExecuted()).isEqualTo(5);
            assertThat(activity.undelivered()).isEqualTo(2);
            assertThat(activity.passed()).isEqualTo(3);
            assertThat(activity.undeliveredByCause()).containsEntry(DeliveryCause.RATE_LIMITED, 2);
            assertThat(server.requests("mock/judge-rate-limited-twice")).hasSize(5);
        }

        @Test
        @DisplayName("that keeps failing leaves every trial undecided, and the run goes on")
        void retriesRunOut(MockLmServer server) {
            ProbabilisticTestResult result = run(judge("mock/judge-always-rate-limited", retry(2)), 4);

            assertThat(result.engineSummary().samplesExecuted()).isEqualTo(4);
            assertThat(activity(result).undelivered()).isEqualTo(4);
            assertThat(server.requests("mock/judge-always-rate-limited")).hasSize(8);
        }

        @Test
        @DisplayName("a server error once is retried")
        void serverErrorOnce(MockLmServer server) {
            JudgeActivity activity = activity(run(judge("mock/judge-server-error-once", retry(3)), 3));

            assertThat(activity.passed()).isEqualTo(3);
            assertThat(activity.retries()).isEqualTo(1);
        }

        @Test
        @DisplayName("an answer that does not fit the judgement format is undecided and never retried")
        void unusableNeverRetried(MockLmServer server) {
            JudgeActivity activity = activity(run(judge("mock/judge-unusable", retry(3)), 3));

            assertThat(activity.undelivered()).isEqualTo(3);
            assertThat(activity.retries()).isZero();
            assertThat(server.requests("mock/judge-unusable")).hasSize(3);
        }

        @Test
        @DisplayName("a request that never answers ends at the judge's deadline, undelivered")
        void hangsOnce(MockLmServer server) {
            ProbabilisticTestResult result =
                    run(judge("mock/judge-hangs-once", Map.of("deadline-ms", 500)), 3);

            assertThat(result.engineSummary().samplesExecuted()).isEqualTo(3);
            assertThat(activity(result).undelivered()).isEqualTo(1);
            assertThat(activity(result).passed()).isEqualTo(2);
        }
    }

    @Nested
    @DisplayName("the stop rule")
    class StopRule {

        @Test
        @DisplayName("a 400 before the judge has answered anything stops the run as a defect")
        void badRequestFirst() {
            StoppedRun stopped = stopped(judge("mock/judge-bad-request-first"));

            assertThat(stopped.engineSummary().samplesExecuted()).isEqualTo(1);
            assertThat(stopped.engineSummary().terminationReason())
                    .isEqualTo(TerminationReason.JUDGE_DEFECT);
        }

        @Test
        @DisplayName("a 401 stops the run as a defect")
        void unauthorised() {
            assertThat(stopped(judge("mock/judge-unauthorised")).engineSummary().terminationReason())
                    .isEqualTo(TerminationReason.JUDGE_DEFECT);
        }

        @Test
        @DisplayName("a 400 after the judge has answered leaves one trial undecided, and the run goes on")
        void badRequestLater(MockLmServer server) {
            ProbabilisticTestResult result = run(judge("mock/judge-bad-request-later", retry(3)), 5);

            assertThat(result.engineSummary().samplesExecuted()).isEqualTo(5);
            assertThat(activity(result).undelivered()).isEqualTo(1);
            assertThat(activity(result).passed()).isEqualTo(4);
            assertThat(server.requests("mock/judge-bad-request-later")).hasSize(5);
        }

        private StoppedRun stopped(Judge judge) {
            StoppedRunException thrown = catchThrowableOfType(StoppedRunException.class,
                    () -> run(judge, 5));
            assertThat(thrown).as("the run stopped").isNotNull();
            return thrown.run();
        }
    }

    @Nested
    @DisplayName("a judge that reaches no decision")
    class Undecided {

        @Test
        @DisplayName("is counted as cannot-judge, for nor against the service")
        void cannotJudge() {
            JudgeActivity activity = activity(run(judge("mock/judge-cannot"), 4));

            assertThat(activity.cannotJudge()).isEqualTo(4);
            assertThat(activity.passed() + activity.failed()).isZero();
        }
    }

    @Nested
    @DisplayName("the judge's cost")
    class Cost {

        @Test
        @DisplayName("its tokens are its own, never charged to the service's token budget")
        void tokensApart() {
            int samples = 4;
            // mock/service-metered reports 60 tokens a call, mock/judge-metered 120.
            ProbabilisticTestResult result = (ProbabilisticTestResult) new Engine().run(spec(
                    new Advice("mock/service-metered", judge("mock/judge-metered"), null),
                    samples, (long) samples * 60 + 30));

            assertThat(result.engineSummary().samplesExecuted()).isEqualTo(samples);
            assertThat(activity(result).tokens()).isEqualTo(samples * 120L);
        }

        @Test
        @DisplayName("its time is outside the service's recorded duration")
        void timeApart() {
            Duration judgeDelay = Duration.ofMillis(300);
            ProbabilisticTestResult result = run(judge("mock/judge-slow"), 4);

            assertThat(result.engineSummary().elapsedMs())
                    .isGreaterThanOrEqualTo(4 * judgeDelay.toMillis());
            assertThat(List.of(result.engineSummary().latencyResult().p50(),
                    result.engineSummary().latencyResult().p99()))
                    .allSatisfy(latency -> assertThat(latency).isLessThan(judgeDelay.dividedBy(2)));
        }
    }
}
