package org.mavai.punit.internal.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mavai.punit.api.criterion.Criteria.meeting;

import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.spec.ProbabilisticTest;
import org.mavai.punit.api.spec.ProbabilisticTestResult;
import org.mavai.punit.api.spec.TerminationReason;
import org.mavai.punit.api.spec.Verdict;

@DisplayName("A run whose criterion is judged")
class JudgedTrialsEngineIntegrationTest {

    record Factors() {}

    private static Judge judge(Supplier<Judgement> answer) {
        return new Judge() {
            @Override public String name() {
                return "safe-advice";
            }
            @Override public String fingerprint() {
                return "scripted";
            }
            @Override public Outcome<Judgement> judge(JudgeRequest request, TokenTracker tracker) {
                return Outcome.ok(answer.get());
            }
        };
    }

    private static final class Advice implements ServiceContract<Factors, String, String> {
        private final Judge judge;
        private final double threshold;

        Advice(Judge judge, double threshold) {
            this.judge = judge;
            this.threshold = threshold;
        }

        @Override public Criteria<String> criteria() {
            return meeting().<String>passRate(threshold).judgedBy(judge);
        }

        @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
            return Outcome.ok("Not under 16.");
        }
    }

    private static ProbabilisticTestResult run(Judge judge, double threshold, int samples) {
        Sampling<Factors, String, String> sampling = Sampling.<Factors, String, String>builder()
                .serviceContractFactory(f -> new Advice(judge, threshold))
                .inputs("Can children take aspirin?", "Can I take ibuprofen with warfarin?")
                .samples(samples)
                .build();
        ProbabilisticTest spec = ProbabilisticTest.testing(sampling, new Factors()).build();
        return (ProbabilisticTestResult) new Engine().run(spec);
    }

    @Test
    @DisplayName("a judge that passes every trial lets the run stop once success is guaranteed")
    void decidedPassesGuaranteeSuccess() {
        ProbabilisticTestResult result = run(judge(Judgement::pass), 0.5, 100);

        assertThat(result.engineSummary().terminationReason())
                .isEqualTo(TerminationReason.SUCCESS_GUARANTEED);
        assertThat(result.engineSummary().samplesExecuted()).isEqualTo(59);
        assertThat(result.verdict()).isEqualTo(Verdict.PASS);
    }

    @Test
    @DisplayName("undecided trials never guarantee success: the run completes and the verdict is inconclusive")
    void undecidedTrialsDoNotGuaranteeSuccess() {
        ProbabilisticTestResult result =
                run(judge(() -> Judgement.cannotJudge("The response is unclear.")), 0.5, 100);

        assertThat(result.engineSummary().terminationReason()).isEqualTo(TerminationReason.COMPLETED);
        assertThat(result.engineSummary().samplesExecuted()).isEqualTo(100);
        assertThat(result.verdict()).isEqualTo(Verdict.INCONCLUSIVE);
    }

    @Test
    @DisplayName("undecided trials never make failure inevitable, and a judge's fails still do")
    void failsMakeFailureInevitable() {
        ProbabilisticTestResult result =
                run(judge(() -> Judgement.fail("Omits Reye's syndrome.")), 0.95, 100);

        assertThat(result.engineSummary().terminationReason())
                .isEqualTo(TerminationReason.IMPOSSIBILITY);
        assertThat(result.engineSummary().samplesExecuted()).isEqualTo(2);
        assertThat(result.verdict()).isEqualTo(Verdict.FAIL);
    }

    @Test
    @DisplayName("a few undecided trials among passes leave the verdict a pass")
    void fewUndecidedTrialsDoNotChangeAPass() {
        int[] seen = {0};
        ProbabilisticTestResult result = run(
                judge(() -> ++seen[0] <= 3
                        ? Judgement.cannotJudge("The response is unclear.")
                        : Judgement.pass()),
                0.5, 100);

        assertThat(result.verdict()).isEqualTo(Verdict.PASS);
        assertThat(result.engineSummary().samplesExecuted()).isEqualTo(62);
    }
}
