package org.mavai.punit.decl.internal.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.runtime.PUnit;
import org.opentest4j.AssertionFailedError;

/**
 * The judged form at runtime, against judges with no model behind them
 * ({@link ScriptedJudgeServiceType}).
 */
@DisplayName("The judged form at runtime")
class JudgedFormRunTest {

    @BeforeEach
    void forgetEarlierRequests() {
        synchronized (ScriptedJudgeServiceType.ASKED) {
            ScriptedJudgeServiceType.ASKED.clear();
        }
    }

    private static List<String> asked() {
        synchronized (ScriptedJudgeServiceType.ASKED) {
            return List.copyOf(ScriptedJudgeServiceType.ASKED);
        }
    }

    @Nested
    @DisplayName("as a criterion's form")
    class CriterionForm {

        @Test
        @DisplayName("the judge receives the input and the response, and its pass passes the trial")
        void holds() {
            assertThatCode(() -> PUnit.declared("judged-criterion-holds").assertPasses())
                    .doesNotThrowAnyException();

            assertThat(asked()).contains(
                    "mentions-aspirin|Can children take aspirin?|echo: Can children take aspirin?|");
        }

        @Test
        @DisplayName("the judge's fail fails the trial")
        void fails() {
            assertThatThrownBy(() -> PUnit.declared("judged-criterion-fails").samples(30).assertPasses())
                    .isInstanceOf(AssertionFailedError.class)
                    .hasMessageContaining("on-topic");
        }

        @Test
        @DisplayName("a judge that cannot judge leaves the criterion undecided, never passed")
        void undecided() {
            assertThatThrownBy(
                    () -> PUnit.declared("judged-criterion-undecided").samples(30).assertPasses())
                    .hasMessageContaining("INCONCLUSIVE");
        }

        @Test
        @DisplayName("a judge is not asked once an earlier check has failed")
        void skippedAfterFailure() {
            assertThatThrownBy(
                    () -> PUnit.declared("judged-skips-after-failure").samples(30).assertPasses())
                    .isInstanceOf(AssertionFailedError.class);

            assertThat(asked()).isEmpty();
        }

        @Test
        @DisplayName("a path's selection reaches the judge as one value; a path that selects nothing fails the check unasked")
        void pathSelection() {
            assertThatCode(() -> PUnit.declared("judged-path-selection").assertPasses())
                    .doesNotThrowAnyException();

            assertThat(asked()).isNotEmpty().allMatch(
                    request -> request.equals("approves|judge the document|approved|"));
        }
    }

    @Nested
    @DisplayName("under an input's expected")
    class PerInput {

        @Test
        @DisplayName("the judge receives that input's rubric and is asked for no other input")
        void rubric() {
            assertThatCode(() -> PUnit.declared("judged-rubric-per-input").assertPasses())
                    .doesNotThrowAnyException();

            assertThat(asked()).isNotEmpty().allMatch(request -> request.equals(
                    "equivalent|Can children take aspirin?|echo: Can children take aspirin?"
                            + "|children take aspirin"));
        }

        @Test
        @DisplayName("a response that does not meet the rubric fails the trial")
        void rubricNotMet() {
            assertThatThrownBy(
                    () -> PUnit.declared("judged-rubric-per-input-fails").samples(30).assertPasses())
                    .isInstanceOf(AssertionFailedError.class)
                    .hasMessageContaining("correct");
        }
    }

    @Nested
    @DisplayName("refused at load")
    class Refusals {

        @Test
        @DisplayName("a judge no service declares")
        void undeclared() {
            assertThatThrownBy(() -> PUnit.declared("judged-refused-undeclared").assertPasses())
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("`judge: no-such-judge` names no service");
        }

        @Test
        @DisplayName("a service that is not a judge")
        void wrongType() {
            assertThatThrownBy(() -> PUnit.declared("judged-refused-wrong-type").assertPasses())
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("names a service of type 'echo-model', which is not a judge");
        }

        @Test
        @DisplayName("a judge that requires a rubric, used where none can be given")
        void needsRubric() {
            assertThatThrownBy(() -> PUnit.declared("judged-refused-needs-rubric").assertPasses())
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("`judge: equivalent` compares the response with a rubric");
        }

        @Test
        @DisplayName("a rubric given to a judge that reads none")
        void rubricNotRead() {
            assertThatThrownBy(() -> PUnit.declared("judged-refused-rubric-not-read").assertPasses())
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("`judge: reads-no-rubric` reads no rubric");
        }
    }

    @Nested
    @DisplayName("in the run's identity")
    class Identity {

        @Test
        @DisplayName("a test with the judge the baseline was measured with is judged against it")
        void sameJudgeMatches(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
            System.setProperty("punit.baseline.dir", directory.toString());
            try {
                PUnit.declared("judged-empirical").samples(100).measure();

                assertThatCode(() -> PUnit.declared("judged-empirical").samples(100).assertPasses())
                        .doesNotThrowAnyException();
            } finally {
                System.clearProperty("punit.baseline.dir");
            }
        }

        private static void export(Path source, String name) throws java.io.IOException {
            String target = System.getenv("PUNIT_BINDING_EXPORT");
            if (target != null) Files.copy(source, Path.of(target, name), StandardCopyOption.REPLACE_EXISTING);
        }

        private static Path pairServices(Path directory) throws java.io.IOException {
            var services = directory.resolve("services.yaml");
            Files.writeString(services, """
                    format: mavai-services/1
                    services:
                      echo-service: {type: echo-model, configuration: {prefix: "echo:"}}
                      mentions-aspirin: {type: scripted-judge, configuration: {pass-when: aspirin}}
                      approves: {type: scripted-judge, configuration: {pass-when: approved}}
                      confirms: {type: scripted-judge, configuration: {pass-when: approved}}
                    """);
            return services;
        }

        @Test
        void nativeRustPairUsesOnlyTheMatchingTenSamples(@org.junit.jupiter.api.io.TempDir Path directory)
                throws java.io.IOException {
            Path services = pairServices(directory);
            String old = System.setProperty("punit.baseline.dir", directory.toString());
            try {
                for (String name : List.of("reference", "swapped")) {
                    try (var in = getClass().getResourceAsStream("/baselines/feotest/" + name + ".yaml")) {
                        Files.copy(java.util.Objects.requireNonNull(in), directory.resolve(name + ".yaml"));
                    }
                }
                for (var run : List.of(PUnit.declared("judged-pair"),
                        org.mavai.punit.decl.internal.run.changed.ChangedAssessment.swappedJudges())) {
                    int before = asked().size();
                    assertThatThrownBy(() -> run.services(services).samples(11).assertPasses())
                            .hasMessageContaining("TEST_LARGER_THAN_BASELINE");
                    assertThat(asked()).hasSize(before);
                }
                PUnit.declared("judged-pair").services(services).samples(10).assertPasses();
                org.mavai.punit.decl.internal.run.changed.ChangedAssessment.swappedJudges()
                        .services(services).samples(10).assertPasses();
            } finally {
                if (old == null) System.clearProperty("punit.baseline.dir");
                else System.setProperty("punit.baseline.dir", old);
            }
        }

        @Test
        void swappedJudgesCannotReuseTheBaseline(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            String old = System.setProperty("punit.baseline.dir", directory.toString());
            try {
                Path services = pairServices(directory);
                PUnit.declared("judged-pair").services(services).samples(100).measure();
                PUnit.declared("judged-pair").services(services).samples(100).assertPasses();
                Path reference;
                try (var files = Files.list(directory)) {
                    reference = files.filter(f -> !f.equals(services)).findFirst().orElseThrow();
                }
                export(reference, "file.yaml");
                int before = asked().size();

                assertThatThrownBy(() -> org.mavai.punit.decl.internal.run.changed.ChangedAssessment
                        .swappedJudges().services(services).samples(100).assertPasses())
                        .hasMessageContaining("judge:mentions-aspirin");
                for (var variant : List.of(
                        org.mavai.punit.decl.internal.run.renamed.Pair.run(),
                        org.mavai.punit.decl.internal.run.added.Pair.run(),
                        org.mavai.punit.decl.internal.run.removed.Pair.run())) {
                    assertThatThrownBy(() -> variant.services(services).samples(100).assertPasses())
                            .hasMessageContaining("binding-mismatch");
                }
                assertThat(asked()).hasSize(before);

                // A larger measurement with swapped sites cannot lift the original sample limit.
                org.mavai.punit.decl.internal.run.changed.ChangedAssessment.swappedJudges()
                        .services(services).samples(1000).measure();
                try (var files = Files.list(directory)) {
                    var swap = files.filter(f -> !f.equals(services) && !f.equals(reference)).findFirst().orElseThrow();
                    export(swap, "file-swap.yaml");
                }
                int afterSwap = asked().size();
                assertThatThrownBy(() -> PUnit.declared("judged-pair").services(services)
                        .samples(101).assertPasses()).hasMessageContaining("TEST_LARGER_THAN_BASELINE");
                assertThat(asked()).hasSize(afterSwap);
                PUnit.declared("judged-pair").services(services).samples(100).assertPasses();
            } finally {
                if (old == null) System.clearProperty("punit.baseline.dir");
                else System.setProperty("punit.baseline.dir", old);
            }
        }

        @Test
        @DisplayName("a changed judge is a different instrument: its baseline is not used, and the notice names the judge")
        void changedJudgeDoesNotMatch(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
            System.setProperty("punit.baseline.dir", directory.toString());
            try {
                PUnit.declared("judged-empirical").samples(100).measure();
                System.setProperty(ScriptedJudgeServiceType.REVISION_PROPERTY, "-changed");

                assertThatThrownBy(
                        () -> PUnit.declared("judged-empirical").samples(100).assertPasses())
                        .hasMessageContaining("judge:mentions-aspirin");
            } finally {
                System.clearProperty(ScriptedJudgeServiceType.REVISION_PROPERTY);
                System.clearProperty("punit.baseline.dir");
            }
        }
    }
}
