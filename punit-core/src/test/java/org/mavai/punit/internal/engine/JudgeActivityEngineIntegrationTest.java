package org.mavai.punit.internal.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mavai.punit.api.criterion.Criteria.meeting;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.spec.ExceptionPolicy;
import org.mavai.punit.api.spec.Experiment;
import org.mavai.punit.api.spec.JudgeActivity;
import org.mavai.punit.api.spec.JudgeStop;
import org.mavai.punit.api.spec.StoppedRun;
import org.mavai.punit.api.spec.ProbabilisticTest;
import org.mavai.punit.api.spec.ProbabilisticTestResult;
import org.mavai.punit.api.spec.TerminationReason;
import org.mavai.punit.api.spec.Verdict;

@DisplayName("What a run records of its judges")
class JudgeActivityEngineIntegrationTest {

    record Factors() {}

    private static final String BLANK = "blank";

    /** A judge whose answer to its n-th request, from zero, is scripted. */
    private static Judge scripted(IntFunction<Outcome<Judgement>> answers) {
        return scripted(1, n -> JudgeAnswer.of(answers.apply(n)));
    }

    private static Judge scripted(int attempts, IntFunction<JudgeAnswer> answers) {
        int[] asked = {0};
        return new Judge() {
            @Override public String name() {
                return "safe-advice";
            }
            @Override public String fingerprint() {
                return "9c1e4a70b2d5";
            }
            @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
                return answers.apply(asked[0]++);
            }
            @Override public int attempts() {
                return attempts;
            }
        };
    }

    /** Answers blank for the input "blank", so a not-blank check fails before the judge. */
    private static final class Advice implements ServiceContract<Factors, String, String> {
        private final Judge judge;

        Advice(Judge judge) {
            this.judge = judge;
        }

        @Override public Criteria<String> criteria() {
            return meeting().<String>zeroFailures().name("safe")
                    .satisfies("is not blank", text -> text.isBlank()
                            ? Outcome.fail("blank", "the advice is blank")
                            : Outcome.ok(text))
                    .judgedBy(judge);
        }

        @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
            return Outcome.ok(BLANK.equals(input) ? "" : "Not under 16.");
        }
    }

    private static ProbabilisticTest spec(Judge judge, int samples, String... inputs) {
        var sampling = sampling(judge, samples, inputs).build();
        return ProbabilisticTest.testing(sampling, new Factors()).build();
    }

    private static Sampling.Builder<Factors, String, String> sampling(
            Judge judge, int samples, String... inputs) {
        return Sampling.<Factors, String, String>builder()
                .serviceContractFactory(f -> new Advice(judge))
                .inputs(inputs)
                .samples(samples);
    }

    private static ProbabilisticTestResult run(Judge judge, int samples, String... inputs) {
        return (ProbabilisticTestResult) new Engine().run(spec(judge, samples, inputs));
    }

    /**
     * A judge with a rubric for the input "a" only; the first two
     * deliveries fail, so one trial of each input never reaches a check.
     */
    private static final class RubricForA implements ServiceContract<Factors, String, String> {
        private final Judge judge;
        private int calls;

        RubricForA(Judge judge) {
            this.judge = judge;
        }

        @Override public Criteria<String> criteria() {
            return meeting().<String>zeroFailures().name("safe")
                    .judgedBy(judge, rubric(input -> "a".equals(input) ? "Not under 16." : null));
        }

        @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
            return ++calls <= 2
                    ? DeliveryCause.SERVER_ERROR.fail("HTTP 503 from the service")
                    : Outcome.ok("Not under 16.");
        }
    }

    @Test
    @DisplayName("a judge is counted not asked only on trials whose input its check applies to")
    void skippedOnlyWhereTheCheckApplies() {
        Judge judge = scripted(n -> Outcome.ok(Judgement.pass()));
        RubricForA contract = new RubricForA(judge);
        Sampling<Factors, String, String> sampling = Sampling.<Factors, String, String>builder()
                .serviceContractFactory(f -> contract)
                .inputs("a", "b")
                .samples(10)
                .build();

        ProbabilisticTestResult result = (ProbabilisticTestResult)
                new Engine().run(ProbabilisticTest.testing(sampling, new Factors()).build());

        JudgeActivity activity = result.judging().judges("safe").get(0);
        assertThat(activity.passed()).isEqualTo(4);
        assertThat(activity.skipped()).isEqualTo(1);
        assertThat(result.postconditionStandings().orElseThrow().criteria().get(0).rows())
                .allSatisfy(row -> assertThat(row.inputIndex()).isZero())
                .singleElement().satisfies(row -> {
                    assertThat(row.passed()).isEqualTo(4);
                    assertThat(row.skipped()).isEqualTo(1);
                });
    }

    @Test
    @DisplayName("each judge's counts, its fingerprint and its undelivered judgements by cause")
    void countsAndCauses() {
        Judge judge = scripted(n -> switch (n) {
            case 0 -> Outcome.ok(Judgement.cannotJudge("The response is unclear."));
            case 1, 2 -> DeliveryCause.SERVER_ERROR.fail("HTTP 503 from the provider");
            case 3 -> DeliveryCause.UNUSABLE_RESPONSE.fail("the answer has no verdict field");
            case 4 -> Outcome.fail("judge", "request-rejected", "HTTP 400: response too long");
            default -> Outcome.ok(Judgement.pass());
        });

        // The ten samples on "blank" fail the first check, so the judge is not asked.
        ProbabilisticTestResult result = run(judge, 20, "Can children take aspirin?", BLANK);

        JudgeActivity activity = result.judging().judges("safe").get(0);
        assertThat(activity.judge()).isEqualTo("safe-advice");
        assertThat(activity.fingerprint()).isEqualTo("9c1e4a70b2d5");
        assertThat(activity.passed()).isEqualTo(5);
        assertThat(activity.failed()).isZero();
        assertThat(activity.cannotJudge()).isEqualTo(1);
        assertThat(activity.undelivered()).isEqualTo(4);
        assertThat(activity.skipped()).isEqualTo(10);
        assertThat(activity.undeliveredByCause()).containsExactly(
                Map.entry(DeliveryCause.SERVER_ERROR, 2), Map.entry(DeliveryCause.UNUSABLE_RESPONSE, 1));
    }

    @Test
    @DisplayName("the first three failed requests are stated with their trials, the rest counted")
    void errorsAreCapped() {
        Judge judge = scripted(n -> n < 5
                ? DeliveryCause.SERVER_ERROR.fail("HTTP 503, request " + n)
                : Outcome.ok(Judgement.pass()));

        JudgeActivity activity = run(judge, 8, "Can children take aspirin?")
                .judging().judges("safe").get(0);

        assertThat(activity.errors()).containsExactly(
                new JudgeActivity.Error(0, "HTTP 503, request 0"),
                new JudgeActivity.Error(1, "HTTP 503, request 1"),
                new JudgeActivity.Error(2, "HTTP 503, request 2"));
        assertThat(activity.errorsElided()).isEqualTo(2);
    }

    @Test
    @DisplayName("the first three trials a judge failed carry its reasoning, the trial and the input")
    void failedTrialsAreCapped() {
        Judge judge = scripted(n -> Outcome.ok(n % 2 == 1
                ? Judgement.fail("No warning is given, request " + n)
                : Judgement.pass()));
        Sampling<Factors, String, String> sampling = Sampling.<Factors, String, String>builder()
                .serviceContractFactory(f -> new Advice(judge))
                .inputs("Can children take aspirin?", "Can I take ibuprofen with warfarin?")
                .samples(8)
                .build();

        ProbabilisticTestResult result = (ProbabilisticTestResult) new Engine().run(
                ProbabilisticTest.testing(sampling, new Factors()).disableEarlyTermination().build());

        JudgeActivity activity = result.judging().judges("safe").get(0);
        assertThat(activity.failed()).isEqualTo(4);
        assertThat(activity.failedTrials()).containsExactly(
                new JudgeActivity.FailedTrial(1, 1, "No warning is given, request 1"),
                new JudgeActivity.FailedTrial(3, 1, "No warning is given, request 3"),
                new JudgeActivity.FailedTrial(5, 1, "No warning is given, request 5"));
        assertThat(activity.failedElided()).isEqualTo(1);
    }

    @Test
    @DisplayName("a trial no criterion failed and a judge left undecided is not a success of the service")
    void undecidedTrialsAreCountedApart() {
        Judge judge = scripted(n -> Outcome.ok(n < 2
                ? Judgement.cannotJudge("The response is unclear.")
                : Judgement.pass()));

        ProbabilisticTestResult result = run(judge, 6, "Can children take aspirin?");

        assertThat(result.judging().undecidedTrials()).isEqualTo(2);
        assertThat(result.verdict()).isEqualTo(Verdict.INCONCLUSIVE);
    }

    @Test
    @DisplayName("a run with no judge records no judging")
    void noJudgeNoJudging() {
        Sampling<Factors, String, String> sampling = Sampling.<Factors, String, String>builder()
                .serviceContractFactory(f -> new ServiceContract<Factors, String, String>() {
                    @Override public Criteria<String> criteria() {
                        return meeting().<String>zeroFailures();
                    }
                    @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
                        return Outcome.ok("ok");
                    }
                })
                .inputs("x")
                .samples(3)
                .build();

        ProbabilisticTestResult result = (ProbabilisticTestResult) new Engine().run(
                ProbabilisticTest.testing(sampling, new Factors()).build());

        assertThat(result.judging().judges("contract")).isEmpty();
    }

    // Models a Kotlin judge, which can throw a checked exception without declaring it.
    @SuppressWarnings("unchecked")
    private static <E extends Exception> Outcome<Judgement> escape(Exception exception) throws E {
        throw (E) exception;
    }

    private static Sampling<Factors, String, String> withPolicy(Judge judge, ExceptionPolicy policy) {
        return sampling(judge, 5, "Can children take aspirin?").onException(policy).build();
    }

    private static Judge throwsOnSecondRequest(SocketTimeoutException timeout) {
        return scripted(n -> n == 1 ? escape(timeout) : Outcome.ok(Judgement.pass()));
    }

    @ParameterizedTest
    @EnumSource(ExceptionPolicy.class)
    void checkedExceptionStopsTestWithoutChargingTheService(ExceptionPolicy policy) {
        var timeout = new SocketTimeoutException("read timed out");
        var sampling = withPolicy(throwsOnSecondRequest(timeout), policy);
        var test = ProbabilisticTest.testing(sampling, new Factors()).build();

        var stopped = catchThrowableOfType(StoppedRunException.class, () -> new Engine().run(test));

        assertThat(stopped).isNotNull();
        assertThat(stopped.defect()).hasCause(timeout);
        assertThat(stopped.defect().judge()).isEqualTo("safe-advice");
        assertThat(stopped.defect().criterion()).contains("safe");
        var summary = stopped.run().engineSummary();
        assertThat(summary.terminationReason()).isEqualTo(TerminationReason.JUDGE_DEFECT);
        assertThat(summary.samplesExecuted()).isEqualTo(2);
        assertThat(summary.successes()).isOne();
        assertThat(summary.failures()).isZero();
        assertThat(stopped.run().counts().get(0).undecided()).isOne();
    }

    @ParameterizedTest
    @EnumSource(ExceptionPolicy.class)
    void checkedExceptionStopsMeasurementBeforeBaselineEmission(ExceptionPolicy policy) {
        var timeout = new SocketTimeoutException("read timed out");
        var sampling = withPolicy(throwsOnSecondRequest(timeout), policy);
        var measurement = Experiment.measuring(sampling, new Factors()).build();

        var defect = catchThrowableOfType(JudgeDefectException.class, () -> new Engine().run(measurement));

        assertThat(defect).hasCause(timeout);
        assertThat(defect.judge()).isEqualTo("safe-advice");
        assertThat(defect.criterion()).contains("safe");
        assertThat(measurement.lastSummary()).isEmpty();
    }

    @Test
    void returnedTimeoutLeavesTheTrialUndecidedAndTheRunContinues() {
        Judge judge = scripted(3, n -> n == 0
                ? JudgeAnswer.of(DeliveryCause.CLIENT_DEADLINE.fail("read timed out")).afterAttempts(3)
                : JudgeAnswer.of(Judgement.pass()));

        var result = run(judge, 5, "Can children take aspirin?");

        assertThat(result.judging().undecidedTrials()).isOne();
        assertThat(result.judging().judges("safe").get(0).passed()).isEqualTo(4);
        assertThat(result.engineSummary().failures()).isZero();
    }

    @Test
    void judgeErrorsPropagateEvenWhenServiceDefectsCountAsFailures() {
        var error = new AssertionError("judge invariant");
        var sampling = withPolicy(scripted(n -> { throw error; }), ExceptionPolicy.FAIL_SAMPLE);
        var test = ProbabilisticTest.testing(sampling, new Factors()).build();

        assertThat(catchThrowableOfType(AssertionError.class, () -> new Engine().run(test))).isSameAs(error);
    }

    @Test
    @DisplayName("a run a judge's defect stops is recorded as it stood, and the defect still surfaces")
    void stoppedRunIsRecorded() {
        Judge judge = scripted(n -> {
            if (n == 2) {
                throw new JudgeDefectException("safe-advice",
                        "cannot be used as configured: HTTP 401: invalid key", null);
            }
            return Outcome.ok(Judgement.pass());
        });
        ProbabilisticTest spec = spec(judge, 10, "Can children take aspirin?",
                "Can I take ibuprofen with warfarin?");

        StoppedRunException thrown = catchThrowableOfType(StoppedRunException.class,
                () -> new Engine().run(spec));
        assertThat(thrown.defect())
                .hasMessage("Judge 'safe-advice' cannot be used as configured: "
                        + "HTTP 401: invalid key")
                .satisfies(defect -> assertThat(defect.criterion()).contains("safe"));

        StoppedRun stopped = thrown.run();
        assertThat(stopped.stop()).isEqualTo(new JudgeStop("safe-advice", "safe", 2, 0,
                "Judge 'safe-advice' cannot be used as configured: HTTP 401: invalid key"));
        assertThat(stopped.engineSummary().terminationReason())
                .isEqualTo(TerminationReason.JUDGE_DEFECT);
        assertThat(stopped.engineSummary().samplesExecuted()).isEqualTo(3);
        assertThat(stopped.engineSummary().successes()).isEqualTo(2);
        assertThat(stopped.engineSummary().failures()).isZero();

        var counts = stopped.counts().get(0);
        assertThat(counts.criterionId()).isEqualTo("safe");
        assertThat(counts.pass()).isEqualTo(2);
        assertThat(counts.undecided()).isEqualTo(1);
        assertThat(counts.total()).isEqualTo(3);

        JudgeActivity activity = stopped.judging().judges("safe").get(0);
        assertThat(activity.passed()).isEqualTo(2);
        assertThat(activity.undelivered()).isEqualTo(1);
        assertThat(activity.errors()).containsExactly(new JudgeActivity.Error(2,
                "Judge 'safe-advice' cannot be used as configured: HTTP 401: invalid key"));
    }

    @Test
    @DisplayName("a run stopped on its first sample still states every criterion")
    void stoppedOnTheFirstSample() {
        Judge judge = scripted(n -> {
            throw new IllegalStateException("temperature 0.0 is not supported");
        });
        ProbabilisticTest spec = spec(judge, 10, "Can children take aspirin?");

        StoppedRunException thrown = catchThrowableOfType(StoppedRunException.class,
                () -> new Engine().run(spec));
        assertThat(thrown.defect()).hasMessageContaining("temperature 0.0 is not supported");

        StoppedRun stopped = thrown.run();
        assertThat(stopped.engineSummary().samplesExecuted()).isEqualTo(1);
        assertThat(stopped.engineSummary().successes()).isZero();
        assertThat(stopped.counts().get(0).undecided()).isEqualTo(1);
        assertThat(stopped.counts().get(0).total()).isEqualTo(1);
        assertThat(stopped.judging().judges("safe").get(0).undelivered()).isEqualTo(1);
    }

    @Test
    @DisplayName("the time a judge takes is outside a sample's recorded service duration")
    void judgeTimeIsNotServiceTime() {
        Duration judgeTime = Duration.ofMillis(60);
        Judge slow = scripted(n -> {
            try {
                Thread.sleep(judgeTime.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Outcome.ok(Judgement.pass());
        });

        ProbabilisticTestResult result = run(slow, 4, "Can children take aspirin?");

        assertThat(result.engineSummary().samplesExecuted()).isEqualTo(4);
        assertThat(result.engineSummary().elapsedMs())
                .isGreaterThanOrEqualTo(4 * judgeTime.toMillis());
        assertThat(List.of(result.engineSummary().latencyResult().p50(),
                result.engineSummary().latencyResult().p99()))
                .allSatisfy(latency -> assertThat(latency).isLessThan(judgeTime.dividedBy(2)));
    }
}
