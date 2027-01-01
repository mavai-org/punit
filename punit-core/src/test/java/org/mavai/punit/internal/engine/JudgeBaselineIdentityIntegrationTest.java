package org.mavai.punit.internal.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mavai.punit.api.criterion.Criteria.empirical;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.covariate.Covariate;
import org.mavai.punit.api.covariate.CovariateCategory;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.spec.Experiment;
import org.mavai.punit.api.spec.ProbabilisticTest;
import org.mavai.punit.api.spec.ProbabilisticTestResult;
import org.mavai.punit.api.spec.Verdict;
import org.mavai.punit.internal.engine.baseline.PowerAnalysis;
import org.mavai.punit.internal.engine.baseline.YamlBaselineProvider;
import org.mavai.punit.internal.runtime.BaselineEmitter;
import org.mavai.punit.runtime.PUnit;

class JudgeBaselineIdentityIntegrationTest {
    private record Factors() {}

    private record Instrument(String name, String fingerprint, Supplier<Judgement> answer) implements Judge {
        Instrument(String name, String fingerprint) {
            this(name, fingerprint, Judgement::pass);
        }

        @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
            return JudgeAnswer.of(answer.get());
        }
    }

    private static final Instrument SAFETY = new Instrument("safety", "aaaaaaaaaaa1");
    private static final Instrument CLARITY = new Instrument("clarity", "bbbbbbbbbbb2");

    private record Advice(List<Judge> judges) implements ServiceContract<Factors, String, String> {
        @Override public Criteria<String> criteria() {
            var criterion = empirical().<String>passRate().name("advice");
            for (Judge judge : judges) {
                criterion = criterion.judgedBy(judge);
            }
            return criterion;
        }

        @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
            return Outcome.ok("Consult your pharmacist.");
        }
    }

    @TempDir Path directory;

    @Test
    void publicSizingAndSelectionIgnoreALargerSwapAndNeverDispatchOnRejection() throws IOException {
        String previous = System.setProperty("punit.baseline.dir", directory.toString());
        try {
            var current = sampling(SAFETY, CLARITY);
            var swap = sampling(CLARITY, SAFETY);
            Supplier<Experiment> reference = () -> Experiment.measuring(current, new Factors()).build();
            PUnit.measuring(swap.samples(1000), new Factors()).experimentId("other").run();
            AtomicInteger calls = new AtomicInteger();
            var spy = new Instrument("safety", SAFETY.fingerprint(), () -> {
                calls.incrementAndGet();
                return Judgement.pass();
            });
            assertThatThrownBy(() -> PUnit.testing(sampling(spy, CLARITY), new Factors()).assertPasses())
                    .hasMessageContaining("judge:safety");
            assertThat(calls).hasValue(0);
            assertThatThrownBy(() -> PowerAnalysis.sampleSize(directory, reference, 0.2, 0.8))
                    .hasMessageContaining("no baseline");
            PUnit.measuring(current, new Factors()).experimentId("reference").run();
            PUnit.testing(current, new Factors()).assertPasses();
            var oversize = ProbabilisticTest.testing(current.samples(101), new Factors()).build();
            var refused = (ProbabilisticTestResult) new Engine(new YamlBaselineProvider(directory)).run(oversize);
            assertThat(refused.configurationErrors()).containsExactly(
                    org.mavai.punit.statistics.ConfigurationError.TEST_LARGER_THAN_BASELINE);
            assertThat(refused.engineSummary().samplesExecuted()).isZero();
            int required = PowerAnalysis.sampleSize(directory, reference, 0.2, 0.8);
            assertThat(required).isEqualTo(org.mavai.punit.statistics.RegressionSizing
                    .resolvedSizing(100, 100, 0.8, 0.05, 0.8).orElseThrow().requiredSamples());
            if (System.getenv("PUNIT_BINDING_EXPORT") != null) {
                try (var files = Files.list(directory)) {
                    for (Path file : files.toList()) {
                        Files.copy(file, Path.of(System.getenv("PUNIT_BINDING_EXPORT")).resolve(file.getFileName()),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        } finally {
            if (previous == null) System.clearProperty("punit.baseline.dir");
            else System.setProperty("punit.baseline.dir", previous);
        }
    }

    @Test
    void conflictingManualFingerprintIsRejectedBeforeDispatch() {
        var contract = new ServiceContract<Factors, String, String>() {
            @Override public List<Covariate> covariates() {
                return List.of(Covariate.custom("judge:safety", CovariateCategory.CONFIGURATION));
            }
            @Override public Map<String, Supplier<String>> customCovariateResolvers() {
                return Map.of("judge:safety", CLARITY::fingerprint);
            }
            @Override public Criteria<String> criteria() {
                return empirical().<String>passRate().judgedBy(SAFETY);
            }
            @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
                throw new AssertionError("must not dispatch");
            }
        };
        var plan = Sampling.<Factors, String, String>builder().serviceContractFactory(f -> contract)
                .inputs("x").samples(3).build();
        assertThatThrownBy(() -> new Engine().run(Experiment.measuring(plan, new Factors()).build()))
                .hasMessageContaining("judge:safety");
    }

    private Sampling<Factors, String, String> sampling(Judge... judges) {
        return Sampling.<Factors, String, String>builder()
                .serviceContractFactory(f -> new Advice(List.of(judges)))
                .inputs("Can these medicines be taken together?")
                .samples(100)
                .build();
    }

    private void measure(Judge... judges) {
        var experiment = Experiment.measuring(sampling(judges), new Factors()).build();
        new Engine().run(experiment);
        BaselineEmitter.emit(experiment, directory);
    }

    private ProbabilisticTestResult testWith(Judge... judges) {
        var test = ProbabilisticTest.testing(sampling(judges), new Factors()).build();
        return (ProbabilisticTestResult) new Engine(new YamlBaselineProvider(directory)).run(test);
    }

    private void assertNoMatch(Judge... judges) {
        var result = testWith(judges);
        assertThat(result.verdict()).isEqualTo(Verdict.INCONCLUSIVE);
        assertThat(result.engineSummary().samplesExecuted()).isZero();
        assertThat(result.criterionResults().get(0).result().explanation()).containsIgnoringCase("baseline");
    }

    @Test
    void namedOptionalAndRepeatedSitesUseAbsoluteSlotsAndCannotOverwriteASwap() throws IOException {
        for (boolean swapped : List.of(false, true)) {
            var plan = Sampling.<Factors, String, String>builder().serviceContractFactory(f -> new ServiceContract<>() {
                @Override public String id() { return "named"; }
                @Override public Criteria<String> criteria() {
                    return empirical().<String>passRate().name("advice")
                            .judgedBy("first", swapped ? CLARITY : SAFETY, value -> value, java.util.Optional.empty())
                            .where("present", value -> true)
                            .judgedBy("second", swapped ? SAFETY : CLARITY, value -> value, java.util.Optional.empty())
                            .optional().judgedBy(SAFETY);
                }
                @Override public Outcome<String> invoke(String input, TokenTracker tracker) { return Outcome.ok(input); }
            }).inputs("example").samples(3).build();
            var experiment = Experiment.measuring(plan, new Factors()).experimentId("same").build();
            new Engine().run(experiment);
            BaselineEmitter.emit(experiment, directory);
        }
        try (var files = Files.list(directory)) {
            var paths = files.toList();
            assertThat(paths).hasSize(2);
            for (var path : paths) {
                var record = new org.mavai.punit.internal.engine.baseline.BaselineReader().read(path);
                var sites = (List<?>) record.judgeBindings().get("sites");
                assertThat(sites.stream().map(row -> ((Map<?, ?>) row).get("slot")).toList())
                        .isEqualTo(List.of(0, 2, 3));
                assertThat(((Map<?, ?>) sites.get(1)).get("optional")).isEqualTo(true);
            }
        }
    }

    @Test
    void varyingApplicabilityWithoutAnAssessmentStaysDescriptive() throws IOException {
        var contract = new ServiceContract<Factors, String, String>() {
            @Override public String id() { return "conditional"; }
            @Override public Criteria<String> criteria() {
                return empirical().<String>passRate().judgedBy(SAFETY, rubric(i -> i.equals("x") ? "first" : null));
            }
            @Override public Outcome<String> invoke(String input, TokenTracker tracker) { return Outcome.ok(input); }
        };
        var plan = Sampling.<Factors, String, String>builder().serviceContractFactory(f -> contract)
                .inputs("x", "y").samples(4).build();
        var experiment = Experiment.measuring(plan, new Factors()).build();
        new Engine().run(experiment);
        BaselineEmitter.emit(experiment, directory);
        try (var files = Files.list(directory)) {
            var record = new org.mavai.punit.internal.engine.baseline.BaselineReader().read(files.findFirst().orElseThrow());
            assertThat(record.judgeBindings()).containsEntry("ineligibleReason", "unproved-applicability")
                    .doesNotContainKey("sites");
        }
        var result = (ProbabilisticTestResult) new Engine(new YamlBaselineProvider(directory))
                .run(ProbabilisticTest.testing(plan, new Factors()).build());
        assertThat(result.engineSummary().samplesExecuted()).isZero();
        assertThat(result.warnings()).anyMatch(note -> note.contains("descriptive-only"));
    }

    @Test
    void legacyWithoutProofCannotFallbackEvenForAnUnjudgedContract() throws IOException {
        Files.writeString(directory.resolve("old.yaml"), "schemaVersion: punit-baseline-3\nuseCaseId: advice\n");
        assertNoMatch();
        assertThat(testWith(SAFETY).warnings()).anySatisfy(warning ->
                assertThat(warning).contains("old.yaml", "judge:safety", "remeasure"));
        measure();
        assertThat(testWith().verdict()).isEqualTo(Verdict.PASS);
    }

    @Test
    void measurementPersistsTheJudgeFingerprint() throws IOException {
        measure(SAFETY);
        assertFingerprintPersisted(SAFETY);
    }

    private void assertFingerprintPersisted(Judge judge) throws IOException {
        try (var files = Files.list(directory)) {
            assertThat(files.toList()).singleElement().satisfies(file ->
                    assertThat(Files.readString(file)).contains(judge.fingerprint()));
        }
    }

    @Test
    void aSkippedJudgeStillContributesToIdentity() throws IOException {
        Judge first = new Instrument("first", "ccccccccccc3", () -> Judgement.fail("stop here"));
        Judge skipped = new Instrument(CLARITY.name(), CLARITY.fingerprint(), () -> {
            throw new AssertionError("an earlier check failed");
        });
        measure(first, skipped);
        assertFingerprintPersisted(skipped);
    }

    @Test
    void oneJudgeNameCannotDenoteTwoDifferentInstruments() {
        var conflict = new Instrument(SAFETY.name(), CLARITY.fingerprint());
        assertThatThrownBy(() -> measure(SAFETY, conflict)).hasMessageContaining(SAFETY.name());
    }

    @Test
    void unchangedBindingsMatch() {
        measure(SAFETY, CLARITY);
        assertThat(testWith(SAFETY, CLARITY).verdict()).isEqualTo(Verdict.PASS);
    }

    @Test
    void changedFingerprintDoesNotMatch() {
        measure(SAFETY);
        assertNoMatch(new Instrument(SAFETY.name(), CLARITY.fingerprint()));
    }

    @Test
    void renamedJudgeDoesNotMatch() {
        measure(SAFETY);
        assertNoMatch(new Instrument("caution", SAFETY.fingerprint()));
    }

    @Test
    void swappedChecksDoNotMatchEvenWithTheSameJudges() {
        measure(SAFETY, CLARITY);
        assertNoMatch(CLARITY, SAFETY);
    }

    @Test
    void addedJudgeDoesNotMatch() {
        measure(SAFETY);
        assertNoMatch(SAFETY, CLARITY);
    }

    @Test
    void removedJudgeDoesNotMatch() {
        measure(SAFETY);
        assertNoMatch();
    }

    @Test
    void emptyProfileFallbackIsOnlyForUnjudgedRuns() {
        measure();
        assertThat(testWith().verdict()).isEqualTo(Verdict.PASS);
        assertNoMatch(SAFETY);
    }
}
