package org.mavai.punit.internal.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mavai.punit.api.criterion.Criteria.empirical;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.spec.Experiment;
import org.mavai.punit.api.spec.ProbabilisticTest;
import org.mavai.punit.api.spec.ProbabilisticTestResult;
import org.mavai.punit.api.spec.Verdict;
import org.mavai.punit.internal.engine.baseline.YamlBaselineProvider;
import org.mavai.punit.internal.runtime.BaselineEmitter;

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
        assertThat(result.criterionResults().get(0).result().explanation()).containsIgnoringCase("baseline");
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
