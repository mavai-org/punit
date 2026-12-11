package org.mavai.punit.internal.engine.criteria;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mavai.punit.api.criterion.Criteria.meeting;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Contract;
import org.mavai.punit.api.FactorBundle;
import org.mavai.punit.api.LatencyResult;
import org.mavai.punit.api.ServiceContractOutcome;
import org.mavai.punit.api.ThresholdOrigin;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.spec.CriterionResult;
import org.mavai.punit.api.spec.CriterionSampleCounts;
import org.mavai.punit.api.spec.EvaluationContext;
import org.mavai.punit.api.spec.PassRateStatistics;
import org.mavai.punit.api.spec.PerCriterionPassRateStatistics;
import org.mavai.punit.api.spec.SampleSummary;
import org.mavai.punit.api.spec.TerminationReason;
import org.mavai.punit.api.spec.Verdict;

/**
 * A criterion with undecided trials is decided twice by its own rule:
 * with those trials counted as fails, and with them counted as passes.
 * Agreement is the verdict; disagreement is INCONCLUSIVE.
 */
@DisplayName("A pass-rate criterion with undecided trials")
class PassRateUndecidedTrialsTest {

    private static final String ID = "contract";
    private static final String IDENTITY = "sha256:test-identity";

    private record Factors(String x) {}

    private static final Contract<Object, String> STUB_CONTRACT = new Contract<>() {
        @Override public Outcome<String> invoke(Object input, TokenTracker tracker) {
            return Outcome.ok("ok");
        }
        @Override public Criteria<String> criteria() {
            return meeting().<String>zeroFailures();
        }
    };

    /** A summary as the engine builds it: an undecided trial is among the successes. */
    private static SampleSummary<String> summary(int passed, int failed, int undecided) {
        int total = passed + failed + undecided;
        var outcomes = new java.util.ArrayList<ServiceContractOutcome<?, String>>(total);
        for (int i = 0; i < passed + undecided; i++) {
            outcomes.add(stubOutcome(Outcome.ok("ok")));
        }
        for (int i = 0; i < failed; i++) {
            outcomes.add(stubOutcome(Outcome.fail("nope", "msg")));
        }
        return new SampleSummary<>(
                outcomes,
                Duration.ofMillis(1),
                passed + undecided, failed, 0L, 0,
                LatencyResult.empty(),
                TerminationReason.COMPLETED,
                List.of(),
                Map.of(), LatencyResult.empty(),
                List.of(new CriterionSampleCounts(ID, passed, failed, 0, 0, undecided)));
    }

    private static ServiceContractOutcome<Object, String> stubOutcome(Outcome<String> result) {
        return new ServiceContractOutcome<>(result, STUB_CONTRACT, List.of(), 0L, Duration.ZERO);
    }

    private static EvaluationContext<String, PerCriterionPassRateStatistics> ctx(
            SampleSummary<String> summary, Optional<PassRateStatistics> baseline) {
        Optional<PerCriterionPassRateStatistics> wrapped =
                baseline.map(b -> PerCriterionPassRateStatistics.of(ID, b));
        return new EvaluationContext<>() {
            @Override public SampleSummary<String> summary() { return summary; }
            @Override public Optional<PerCriterionPassRateStatistics> baseline() { return wrapped; }
            @Override public FactorBundle factors() { return FactorBundle.of(new Factors("x")); }
            @Override public String testInputsIdentity() { return IDENTITY; }
            @Override public Optional<String> baselineInputsIdentity() {
                return baseline.isPresent() ? Optional.of(IDENTITY) : Optional.empty();
            }
        };
    }

    private static PassRateStatistics baseline(int passed, int failed, int undecided) {
        int trials = passed + failed + undecided;
        return new PassRateStatistics((double) passed / trials, trials, undecided);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> decision(CriterionResult result) {
        var decisions = (Map<String, Map<String, Object>>) result.detail().get("decisionsByCriterion");
        assertThat(decisions).hasSize(1);
        return decisions.values().iterator().next();
    }

    private static void assertBothWays(
            CriterionResult result, Verdict asFails, Verdict asPasses, Verdict verdict) {
        assertThat(result.verdict()).isEqualTo(verdict);
        assertThat(decision(result))
                .containsEntry("verdictUndecidedAsFails", asFails.name())
                .containsEntry("verdictUndecidedAsPasses", asPasses.name());
        if (asFails == asPasses) {
            assertThat(decision(result)).doesNotContainKey("inconclusiveCause");
        } else {
            assertThat(decision(result))
                    .containsEntry("inconclusiveCause", "decided-by-judge-failures");
        }
    }

    @Nested
    @DisplayName("against a declared threshold")
    class Compliance {

        @ParameterizedTest(name = "{0} passed, {1} failed, {2} undecided: {3} as fails, {4} as passes → {5}")
        @CsvSource({
                "197, 0, 3, PASS, PASS, PASS",
                "190, 7, 3, FAIL, FAIL, FAIL",
                "195, 1, 4, FAIL, PASS, INCONCLUSIVE",
                "195, 4, 1, FAIL, PASS, INCONCLUSIVE",
        })
        void decidedBothWays(int passed, int failed, int undecided,
                Verdict asFails, Verdict asPasses, Verdict verdict) {
            PassRate<String> criterion = PassRate.meeting(ThresholdOrigin.SLA, 0.95);

            CriterionResult result = criterion.evaluate(
                    ctx(summary(passed, failed, undecided), Optional.empty()));

            assertBothWays(result, asFails, asPasses, verdict);
            assertThat(decision(result))
                    .containsEntry("undecided", undecided)
                    .containsEntry("successes", passed)
                    .containsEntry("total", 200)
                    .containsEntry("kMin", 196);
        }

        @Test
        @DisplayName("with no undecided trial the rule decides once, as before")
        void noUndecided() {
            PassRate<String> criterion = PassRate.meeting(ThresholdOrigin.SLA, 0.95);

            CriterionResult result = criterion.evaluate(ctx(summary(198, 2, 0), Optional.empty()));

            assertThat(result.verdict()).isEqualTo(Verdict.PASS);
            assertThat(decision(result))
                    .doesNotContainKeys("undecided", "verdictUndecidedAsFails", "inconclusiveCause");
        }

        @Test
        @DisplayName("the explanation of an inconclusive verdict names the judge's failures")
        void explanation() {
            PassRate<String> criterion = PassRate.meeting(ThresholdOrigin.SLA, 0.95);

            CriterionResult result = criterion.evaluate(ctx(summary(195, 1, 4), Optional.empty()));

            assertThat(result.explanation())
                    .contains("INCONCLUSIVE, decided by judge failures")
                    .contains("4 undecided")
                    .contains("FAIL with them counted as fails")
                    .contains("PASS with them counted as passes");
        }
    }

    @Nested
    @DisplayName("under a zero-failures criterion")
    class ZeroFailures {

        @ParameterizedTest(name = "{0} passed, {1} failed, {2} undecided → {3}")
        @CsvSource({
                "200, 0, 0, PASS",
                "196, 1, 3, FAIL",
                "197, 0, 3, INCONCLUSIVE",
        })
        void decided(int passed, int failed, int undecided, Verdict verdict) {
            PassRate<String> criterion = PassRate.forZeroFailures(ThresholdOrigin.POLICY);

            CriterionResult result = criterion.evaluate(
                    ctx(summary(passed, failed, undecided), Optional.empty()));

            assertThat(result.verdict()).isEqualTo(verdict);
            if (verdict == Verdict.INCONCLUSIVE) {
                assertThat(decision(result))
                        .containsEntry("inconclusiveCause", "decided-by-judge-failures")
                        .containsEntry("verdictUndecidedAsFails", "FAIL")
                        .containsEntry("verdictUndecidedAsPasses", "PASS");
            } else {
                assertThat(decision(result)).doesNotContainKey("inconclusiveCause");
            }
        }
    }

    @Nested
    @DisplayName("against a baseline")
    class Regression {

        @ParameterizedTest(name = "test {0}/{1}/{2} against baseline {3}/{4}/{5}: {6} as fails, {7} as passes → {8}")
        @CsvSource({
                "192,  4,  4, 470, 25,  5, PASS, PASS, PASS",
                "160, 36,  4, 470, 25,  5, FAIL, FAIL, FAIL",
                "178, 10, 12, 460, 25, 15, FAIL, PASS, INCONCLUSIVE",
                "184, 16,  0, 440, 20, 40, FAIL, PASS, INCONCLUSIVE",
        })
        void decidedAtTheTwoExtremes(int passed, int failed, int undecided,
                int baselinePassed, int baselineFailed, int baselineUndecided,
                Verdict asFails, Verdict asPasses, Verdict verdict) {
            PassRate<String> criterion = PassRate.empirical();

            CriterionResult result = criterion.evaluate(ctx(
                    summary(passed, failed, undecided),
                    Optional.of(baseline(baselinePassed, baselineFailed, baselineUndecided))));

            assertBothWays(result, asFails, asPasses, verdict);
            assertThat(decision(result)).containsEntry("baselineUndecided", baselineUndecided);
        }

        @Test
        @DisplayName("the count least favourable to the service counts the baseline's undecided as passes")
        void cutoffs() {
            PassRate<String> criterion = PassRate.empirical();

            CriterionResult result = criterion.evaluate(ctx(
                    summary(192, 4, 4), Optional.of(baseline(470, 25, 5))));

            assertThat(decision(result))
                    .containsEntry("cutoff", 183)
                    .containsEntry("baselineSuccesses", 475);
        }

        @Test
        @DisplayName("with no undecided trial on either side the rule decides once, as before")
        void noUndecided() {
            PassRate<String> criterion = PassRate.empirical();

            CriterionResult result = criterion.evaluate(ctx(
                    summary(188, 12, 0), Optional.of(baseline(475, 25, 0))));

            assertThat(result.verdict()).isEqualTo(Verdict.PASS);
            assertThat(decision(result))
                    .containsEntry("cutoff", 183)
                    .doesNotContainKeys("undecided", "verdictUndecidedAsFails");
        }
    }
}
