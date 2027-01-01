package org.mavai.punit.internal.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mavai.punit.api.criterion.Criteria.meeting;

import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.spec.ExceptionPolicy;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.criterion.CriterionDefectException;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.spec.Experiment;
import org.mavai.punit.api.spec.PostconditionStandings;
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
            @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
                return JudgeAnswer.of(answer.get());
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

    /** Answers blank for the input "blank", so a not-blank check can fail first. */
    private static final class GuardedAdvice implements ServiceContract<Factors, String, String> {
        private final Judge judge;

        GuardedAdvice(Judge judge) {
            this.judge = judge;
        }

        @Override public Criteria<String> criteria() {
            return meeting().<String>passRate(0.5)
                    .where("not blank", response -> !response.isBlank())
                    .judgedBy(judge);
        }

        @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
            return Outcome.ok("blank".equals(input) ? " " : "Not under 16.");
        }
    }

    private static Judge scripted(java.util.function.IntFunction<Outcome<Judgement>> byCall) {
        int[] calls = {0};
        return new Judge() {
            @Override public String name() {
                return "safe-advice";
            }
            @Override public String fingerprint() {
                return "scripted";
            }
            @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
                return JudgeAnswer.of(byCall.apply(++calls[0]));
            }
        };
    }

    private static Experiment measure(ServiceContract<Factors, String, String> contract,
            ExceptionPolicy policy, String... inputs) {
        Sampling<Factors, String, String> sampling = Sampling.<Factors, String, String>builder()
                .serviceContractFactory(f -> contract)
                .inputs(inputs)
                .samples(10)
                .onException(policy)
                .build();
        Experiment spec = Experiment.measuring(sampling, new Factors()).build();
        new Engine().run(spec);
        return spec;
    }

    /** Draws its judge's rubric from a source another contract made. */
    private static final class BorrowedRubric implements ServiceContract<Factors, String, String> {
        private final Judge judge;

        BorrowedRubric(Judge judge) {
            this.judge = judge;
        }

        @Override public Criteria<String> criteria() {
            return meeting().<String>passRate(0.5)
                    .judgedBy(judge, new Advice(judge, 0.5).rubric(input -> "Not under 16."));
        }

        @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
            return Outcome.ok("Not under 16.");
        }
    }

    @Test
    @DisplayName("a criterion that cannot be evaluated as declared ends the run even under FAIL_SAMPLE")
    void criterionDefectEndsTheRun() {
        BorrowedRubric contract = new BorrowedRubric(judge(Judgement::pass));

        assertThatExceptionOfType(CriterionDefectException.class)
                .isThrownBy(() -> measure(contract, ExceptionPolicy.FAIL_SAMPLE,
                        "Can children take aspirin?"))
                .withMessageContaining(Advice.class.getName());
    }

    @Test
    @DisplayName("a measurement records passed, failed and undecided trials as three counts")
    void measureRecordsThreeCounts() {
        Judge judge = scripted(call -> switch (call) {
            case 1 -> Outcome.ok(Judgement.cannotJudge("The response is unclear."));
            case 2 -> Outcome.fail("rate-limited", "HTTP 429");
            case 3 -> Outcome.ok(Judgement.fail("Omits Reye's syndrome."));
            default -> Outcome.ok(Judgement.pass());
        });
        GuardedAdvice contract = new GuardedAdvice(judge);

        Experiment spec = measure(contract, ExceptionPolicy.FAIL_SAMPLE, "Can children take aspirin?");
        var summary = spec.lastSummary().orElseThrow();

        assertThat(summary.passingLatencyResult().sampleCount()).isEqualTo(7);
        assertThat(org.mavai.punit.internal.engine.emit.LatencySection.blockFor(summary).orElseThrow())
                .containsEntry("contributingSamples", 7);
        assertThat(summary.criterionSampleCounts()).singleElement().satisfies(counts -> {
            assertThat(counts.pass()).isEqualTo(7);
            assertThat(counts.fail()).isEqualTo(1);
            assertThat(counts.undecided()).isEqualTo(2);
            assertThat(counts.total()).isEqualTo(10);
        });
        var rows = PostconditionStandings.from(summary, contract.effectiveCriteria())
                .criteria().get(0).rows();
        assertThat(rows).filteredOn(row -> row.check().equals("judged by safe-advice"))
                .singleElement().satisfies(row -> {
                    assertThat(row.passed()).isEqualTo(7);
                    assertThat(row.failed()).isEqualTo(1);
                    assertThat(row.cannotJudge()).isEqualTo(1);
                    assertThat(row.undelivered()).isEqualTo(1);
                    assertThat(row.skipped()).isZero();
                });
    }

    @Test
    @DisplayName("a baseline records its undecided trials by cause")
    void baselineRecordsUndecidedByCause() {
        Judge judge = scripted(call -> switch (call) {
            case 1 -> Outcome.ok(Judgement.cannotJudge("The response is unclear."));
            case 2, 3 -> Outcome.fail("rate-limited", "HTTP 429");
            default -> Outcome.ok(Judgement.pass());
        });
        Experiment spec = measure(new GuardedAdvice(judge), ExceptionPolicy.FAIL_SAMPLE,
                "Can children take aspirin?");
        java.util.Map<String, String> written = new java.util.LinkedHashMap<>();

        org.mavai.punit.internal.runtime.BaselineEmitter.emit(spec, written::put);

        assertThat(written).hasSize(1);
        java.util.Map<String, Object> doc = new org.yaml.snakeyaml.Yaml().load(written.values().iterator().next());
        var row = (java.util.Map<?, ?>) ((java.util.Map<?, ?>) doc.get("criteria")).get("default");
        assertThat(row.get("undecided")).isEqualTo(3);
        assertThat(row.get("undecidedByCause")).isEqualTo(java.util.Map.of("cannot-judge", 1, "judge-undelivered", 2));
    }

    @Test
    @DisplayName("a judge not asked after a failed check is counted skipped in its row")
    void skippedJudgeIsCounted() {
        int[] asked = {0};
        Judge judge = scripted(call -> {
            asked[0]++;
            return Outcome.ok(Judgement.pass());
        });
        GuardedAdvice contract = new GuardedAdvice(judge);

        Experiment spec = measure(contract, ExceptionPolicy.FAIL_SAMPLE,
                "Can children take aspirin?", "blank");
        var summary = spec.lastSummary().orElseThrow();

        assertThat(asked[0]).isEqualTo(5);
        var rows = PostconditionStandings.from(summary, contract.effectiveCriteria())
                .criteria().get(0).rows();
        assertThat(rows).filteredOn(row -> row.check().equals("judged by safe-advice"))
                .extracting(PostconditionStandings.Row::passed, PostconditionStandings.Row::failed,
                        PostconditionStandings.Row::skipped)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(5, 0, 0),
                        org.assertj.core.groups.Tuple.tuple(0, 0, 5));
    }

    @Test
    @DisplayName("a judge that breaks ends the run, even where a failing sample would be counted")
    void judgeDefectEndsTheRun() {
        Judge judge = scripted(call -> {
            throw new IllegalStateException("no schema");
        });

        assertThatExceptionOfType(JudgeDefectException.class)
                .isThrownBy(() -> measure(new GuardedAdvice(judge), ExceptionPolicy.FAIL_SAMPLE,
                        "Can children take aspirin?"))
                .withMessageContaining("Judge 'safe-advice' threw while judging");
    }
}
