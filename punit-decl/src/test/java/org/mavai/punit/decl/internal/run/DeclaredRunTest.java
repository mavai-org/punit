package org.mavai.punit.decl.internal.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.internal.reporting.VerdictSinkBus;
import org.mavai.punit.runtime.PUnit.Declared;
import org.mavai.punit.runtime.PUnit;
import org.mavai.punit.verdict.ProbabilisticTestVerdict;
import org.opentest4j.AssertionFailedError;

/**
 * End-to-end declarative runs: two YAML files and a bindings class in,
 * punit's standard verdict out — driven through the same
 * {@code PUnit.declared()} entry an author writes, resolved against
 * this package's resources.
 */
@DisplayName("Declarative runs")
class DeclaredRunTest {

    @Nested
    @DisplayName("verdicts")
    class Verdicts {

        @Test
        @DisplayName("a passing contract resolves by the calling method's name and passes")
        void greetingServiceIsPolite() {
            // The method name kebab-cases to the contract name — the
            // zero-strings common case.
            assertThatCode(() -> PUnit.declared().assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a failing contract fails through the standard opentest4j mapping")
        void failingContract() {
            Declared run = PUnit.declared("rude-service-fails-its-bar").samples(20);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(AssertionFailedError.class);
        }

        @Test
        @DisplayName("views, path selection, and per-input expectations pass end to end")
        void basketContract() {
            assertThatCode(() ->
                    PUnit.declared("basket-builder-returns-valid-baskets").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a failing optional check within the slack budget passes the trial")
        void partialCreditForgivesWithinBudget() {
            assertThatCode(() ->
                    PUnit.declared("partial-credit-forgives-within-budget").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("an optional mark alone weakens nothing — the double opt-in binds")
        void partialCreditDoubleOptInBinds() {
            Declared run = PUnit.declared("partial-credit-double-opt-in-binds").samples(20);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(AssertionFailedError.class);
        }

        @Test
        @DisplayName("a contract spelt with the default subject view runs identically")
        void defaultedViewRunsEndToEnd() {
            // The basket contract with every path check's `in: basket`
            // omitted — the criterion's `parses: basket` anchors the
            // default, per-input expectations included.
            assertThatCode(() ->
                    PUnit.declared("defaulted-view-runs-end-to-end").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a wrong per-input expectation fails only its own input's samples — and the bar")
        void wrongExpectation() {
            Declared run = PUnit.declared("basket-builder-disappoints-one-input").samples(30);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(AssertionFailedError.class);
        }

        @Test
        @DisplayName("a transform failure is a per-sample failure, never an abort")
        void brokenJson() {
            Declared run = PUnit.declared("broken-json-fails-per-sample").samples(10);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(AssertionFailedError.class);
        }

        @Test
        @DisplayName("an argument-list input splats across the binding's parameters")
        void tupleInputSplatsAcrossParameters() {
            assertThatCode(() ->
                    PUnit.declared("tuple-input-splats-across-parameters").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("several criteria are several Bernoulli streams over one run")
        void fortuneTellerIsUsuallyEncouraging() {
            assertThatCode(() -> PUnit.declared().assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("an xml view takes XPath selection")
        void receiptCarriesATotal() {
            assertThatCode(() -> PUnit.declared().assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("explicit latency ceilings are judged on the test run")
        void latencyBlockNotYetSupported() {
            // The contract name is historical: explicit ceilings now run.
            // The percentile-existence gate needs 59 samples for p95 at
            // the default confidence, so the budget is explicit; a fast
            // local binding sits well under the 500ms ceiling.
            assertThatCode(() ->
                    PUnit.declared("latency-block-not-yet-supported").samples(60).assertPasses())
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("SMOKE intent on a declared requirement")
    class SmokeIntent {

        private ProbabilisticTestVerdict runCapturing(Runnable run) {
            java.util.List<ProbabilisticTestVerdict> records = new java.util.ArrayList<>();
            VerdictSinkBus.replaceAll(records::add);
            try {
                run.run();
            } finally {
                VerdictSinkBus.reset();
            }
            assertThat(records).hasSize(1);
            return records.get(0);
        }

        @Test
        @DisplayName("an always-passing service runs past the first sample and PASSes at success-guaranteed")
        void smokePassesByItsOwnRule() {
            // 0.99, policy, alpha 0.05, 100 samples: VERIFICATION would
            // refuse (PASS needs 299); SMOKE's required-pass is 97.
            ProbabilisticTestVerdict verdict = runCapturing(() ->
                    PUnit.declared("smoke-guards-a-policy-requirement").samples(100).assertPasses());

            assertThat(verdict.execution().intent()).isEqualTo(org.mavai.punit.api.TestIntent.SMOKE);
            assertThat(verdict.termination().reason())
                    .isEqualTo(org.mavai.punit.verdict.TerminationReason.SUCCESS_GUARANTEED);
            assertThat(verdict.execution().samplesExecuted()).isEqualTo(97);
            assertThat(verdict.punitVerdict().orElseThrow().name()).isEqualTo("PASS");
            var row = verdict.perCriterion().orElseThrow().criteria().get(0);
            assertThat(row.decisionRule().orElseThrow().id())
                    .isEqualTo("compliance/smoke-exact-binomial");
            assertThat(row.requiredPass()).hasValue(97);
        }

        @Test
        @DisplayName("a failing service FAILs at the fourth miss, labelled SMOKE")
        void smokeFailsOnEvidenceOfShortfall() {
            ProbabilisticTestVerdict verdict = runCapturing(() ->
                    assertThatThrownBy(() -> PUnit.declared("smoke-catches-a-policy-shortfall")
                            .samples(100).assertPasses())
                            .isInstanceOf(AssertionFailedError.class)
                            .hasMessageStartingWith("FAIL (SMOKE)")
                            .hasMessageContaining("compliance/smoke-exact-binomial"));

            assertThat(verdict.termination().reason())
                    .isEqualTo(org.mavai.punit.verdict.TerminationReason.IMPOSSIBILITY);
            assertThat(verdict.execution().samplesExecuted()).isEqualTo(4);
            assertThat(verdict.punitVerdict().orElseThrow().name()).isEqualTo("FAIL");
        }
    }

    @Nested
    @DisplayName("zero-failures criteria (amendment 2026-11-03)")
    class ZeroFailures {

        private ProbabilisticTestVerdict runCapturing(Runnable run) {
            java.util.List<ProbabilisticTestVerdict> records = new java.util.ArrayList<>();
            VerdictSinkBus.replaceAll(records::add);
            try {
                run.run();
            } finally {
                VerdictSinkBus.reset();
            }
            assertThat(records).hasSize(1);
            return records.get(0);
        }

        @Test
        @DisplayName("no failure observed: PASS, judged by observation with no decision rule")
        void passesWithNoFailure() {
            ProbabilisticTestVerdict verdict = runCapturing(() ->
                    PUnit.declared("greeting-never-dismisses").samples(10).assertPasses());
            assertThat(verdict.punitVerdict().orElseThrow().name()).isEqualTo("PASS");
            assertThat(verdict.execution().intent())
                    .isEqualTo(org.mavai.punit.api.TestIntent.VERIFICATION);
            var row = verdict.perCriterion().orElseThrow().criteria().get(0);
            assertThat(row.decisionRule()).isEmpty();
            assertThat(row.requiredPass()).isEmpty();
        }

        @Test
        @DisplayName("the record states the criterion observational: no threshold, statistics or sizing approach")
        void recordStatesTheCriterionObservational() {
            ProbabilisticTestVerdict verdict = runCapturing(() ->
                    PUnit.declared("greeting-never-dismisses").samples(10).assertPasses());

            var row = verdict.perCriterion().orElseThrow().criteria().get(0);
            assertThat(row.criterionId()).isEqualTo("never-dismisses");
            assertThat(row.mode()).isEqualTo(org.mavai.punit.verdict.CriterionMode.OBSERVATIONAL);
            assertThat(row.threshold()).isNaN();
            assertThat(row.observedRate()).isNaN();
            assertThat(row.pass()).isEqualTo(10);
            // No inferential criterion: no test-level threshold (never 1.0,
            // never 0.0), so the record carries no <statistics>.
            assertThat(verdict.hasInferentialCriterion()).isFalse();
            assertThat(verdict.execution().minPassRate()).isNaN();
            assertThat(verdict.environmentMetadata())
                    .containsEntry("sizing-declared-samples", "10")
                    .doesNotContainKey("sizing-approach")
                    .doesNotContainKey("sizing-declared-min-pass-rate");
            // A POLICY origin with a contract reference is a compliance
            // context, but a zero-failures criterion has no requirement a
            // design could be too small to demonstrate.
            assertThat(verdict.statistics().caveats()).isEmpty();
            assertThat(verdict.decision().decisionRule()).isEmpty();
            assertThat(verdict.verdictReason()).isEqualTo("no failure in 10 samples");
        }

        @Test
        @DisplayName("one failed trial: FAIL, with the failure counted and no rate claimed")
        void failsOnOneFailure() {
            ProbabilisticTestVerdict verdict = runCapturing(() ->
                    assertThatThrownBy(() -> PUnit.declared("greeting-must-never-greet-bob")
                            .samples(10).assertPasses())
                            .isInstanceOf(AssertionFailedError.class)
                            .hasMessageContaining("never-greets-bob"));
            assertThat(verdict.punitVerdict().orElseThrow().name()).isEqualTo("FAIL");
            var row = verdict.perCriterion().orElseThrow().criteria().get(0);
            assertThat(row.fail()).isGreaterThanOrEqualTo(1);
            assertThat(row.decisionRule()).isEmpty();
        }

        @Test
        @DisplayName("a zero-failures-only test without an explicit sample count is refused")
        void zeroFailuresOnlyNeedsAnExplicitCount() {
            assertThatThrownBy(() -> PUnit.declared("greeting-never-dismisses").assertPasses())
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("zero failures in N trials bounds nothing")
                    .hasMessageContaining(".samples(N)")
                    .hasMessageContaining("-Dpunit.samples.greeting-never-dismisses");
        }

        @Test
        @DisplayName("smoke intent does not lend a zero-failures-only test a default count")
        void smokeIntentDoesNotSizeIt() {
            assertThatThrownBy(() -> PUnit.declared("smoke-never-dismisses").assertPasses())
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("zero failures in N trials bounds nothing");
            assertThatCode(() -> PUnit.declared("smoke-never-dismisses").samples(5).assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a mixed contract sizes from its thresholded criterion; the contract confidence skips the zero-failures one")
        void mixedContractSizesFromItsThreshold() {
            var declaration = org.mavai.punit.decl.internal.parser.ContractParser.parse("""
                    format: mavai-contract/1
                    contract: greeting-polite-and-never-dismissive
                    service: greeting-service
                    confidence: 0.95
                    criteria:
                      - name: greets-politely
                        threshold: 0.9
                        contains: "hello"
                      - name: never-dismisses
                        zero-failures: true
                        not-equals: "go away"
                    inputs: ["Alice", "Bob"]
                    """);
            Sizing.Sized sized = Sizing.resolve(declaration, null);
            assertThat(sized.samples()).isEqualTo(29);
            assertThat(sized.provenance()).contains("greets-politely");
            assertThatCode(() ->
                    PUnit.declared("greeting-polite-and-never-dismissive").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a tolerate override naming a zero-failures criterion is refused")
        void tolerateOverrideRefused() {
            assertThatThrownBy(() -> PUnit.declared("greeting-never-dismisses")
                    .tolerating("never-dismisses", 0.9).assertPasses())
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("zero-failures criterion");
        }
    }

    @Nested
    @DisplayName("per-dimension assertions")
    class PerDimensionAssertions {

        @Test
        @DisplayName("assertContract fails a contract whose functional bar is missed")
        void assertContractFailsOnTheFunctionalDimension() {
            Declared run = PUnit.declared("rude-service-fails-its-bar").samples(20);
            assertThatThrownBy(run::assertContract)
                    .isInstanceOf(AssertionFailedError.class)
                    .hasMessageStartingWith("FAIL (functional dimension, assertContract())");
        }

        @Test
        @DisplayName("assertLatency passes a contract that declares no latency ceiling")
        void assertLatencyPassesWithoutALatencyConstraint() {
            assertThatCode(() ->
                    PUnit.declared("rude-service-fails-its-bar").samples(20).assertLatency())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("both per-dimension terminals pass a contract that meets its bar and its ceiling")
        void bothTerminalsPassAMetContract() {
            assertThatCode(() ->
                    PUnit.declared("latency-block-not-yet-supported").samples(60).assertLatency())
                    .doesNotThrowAnyException();
            assertThatCode(() ->
                    PUnit.declared("latency-block-not-yet-supported").samples(60).assertContract())
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("value-comparison forms")
    class ValueComparisonForms {

        @Test
        @DisplayName("the scalar forms judge decimals, folded text, and null — per input too")
        void quoteServiceExtractsExactValues() {
            // Decimal semantics across spellings (2637.80 vs 2637.8,
            // "500.00" vs "500.00" string subject), equals-ci folding,
            // is-null on a null value and on an absent path.
            assertThatCode(() ->
                    PUnit.declared("quote-service-extracts-exact-values").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("the set forms judge the selection collectively")
        void annotatorReturnsTheGoldSet() {
            // Multiset equality with duplicates, containment across
            // decimal spellings (950.50 vs 950.5), cardinality, and
            // count-equals: 0 over an empty selection.
            assertThatCode(() ->
                    PUnit.declared("annotator-returns-the-gold-set").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("the graded set claim judges membership — a set is a set")
        void annotatorStatesTheGradedSet() {
            // Required membership, distinct-optional floors (count and
            // percent-by-floor), extras refused by default, a duplicated
            // subject element as one member present.
            assertThatCode(() ->
                    PUnit.declared("annotator-states-the-graded-set").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a graded set claim falling short fails per sample")
        void annotatorMissesTheGradedSet() {
            // A missing required member and an undeclared extra — the
            // stated arithmetic fails every trial.
            Declared run = PUnit.declared("annotator-misses-the-graded-set").samples(30);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(AssertionFailedError.class);
        }

        @Test
        @DisplayName("the boolean form judges JSON true/false by identity")
        void annotatorFlagsCoverage() {
            assertThatCode(() ->
                    PUnit.declared("annotator-flags-coverage").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a type mismatch is a per-sample failure, never an abort")
        void textUnderValueFormsFailsPerSample() {
            Declared run = PUnit.declared("text-under-value-forms-fails-per-sample").samples(30);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(AssertionFailedError.class);
        }
    }

    @Nested
    @DisplayName("measure")
    class MeasureVerb {

        @Test
        @DisplayName("a measurement's budget must be typed — never defaulted")
        void budgetRequired() {
            Declared run = PUnit.declared("greeting-service-is-polite");
            assertThatThrownBy(run::measure)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("experimental-design decision")
                    .hasMessageContaining("1,000 is baseline-grade");
        }

        @Test
        @DisplayName("measure output names the artefact and renders no composite verdict")
        void measureOutputIsHonest(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
            System.setProperty("punit.baseline.dir", directory.toString());
            java.io.PrintStream stdout = System.out;
            var captured = new java.io.ByteArrayOutputStream();
            try {
                System.setOut(new java.io.PrintStream(captured));
                PUnit.declared("greeting-service-is-polite").samples(40).measure();
            } finally {
                System.setOut(stdout);
                System.clearProperty("punit.baseline.dir");
            }
            String output = captured.toString();
            // §-honest-output shape: a recording names its persisted
            // artefact, and no composite verdict is rendered — declared
            // bars are noted against the evidence, never judged.
            org.assertj.core.api.Assertions.assertThat(output)
                    .contains("[PUNIT] baseline recorded: ")
                    .doesNotContain("VERDICT:");
        }

        @Test
        @DisplayName("a measure run records and always persists the baseline artefact")
        void measurePersists(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            System.setProperty("punit.baseline.dir", directory.toString());
            try {
                PUnit.declared("greeting-service-is-polite").samples(40).measure();
                try (var files = java.nio.file.Files.walk(directory)) {
                    assertThat(files.filter(java.nio.file.Files::isRegularFile).count())
                            .as("persisted baseline artefacts")
                            .isPositive();
                }
            } finally {
                System.clearProperty("punit.baseline.dir");
            }
        }

        @Test
        @DisplayName("assertMeets records, persists, then asserts the declared bars")
        void assertMeetsPersistsBeforeAsserting(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            System.setProperty("punit.baseline.dir", directory.toString());
            try {
                Declared failing = PUnit.declared("rude-service-fails-its-bar").samples(20);
                assertThatThrownBy(failing::assertMeets)
                        .isInstanceOf(AssertionFailedError.class);
                try (var files = java.nio.file.Files.walk(directory)) {
                    assertThat(files.filter(java.nio.file.Files::isRegularFile).count())
                            .as("the artefact is on disk whatever the outcome")
                            .isPositive();
                }
            } finally {
                System.clearProperty("punit.baseline.dir");
            }
        }

        @Test
        @DisplayName("measure then test: the empirical criterion is judged against the baseline")
        void measureThenTest(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
            System.setProperty("punit.baseline.dir", directory.toString());
            try {
                PUnit.declared("mostly-polite-holds-its-measured-form").samples(100).measure();
                // With the baseline in place the empirical criterion is
                // judged — no INCONCLUSIVE abort, and the always-polite
                // greeter clears both its bars.
                assertThatCode(() ->
                        PUnit.declared("mostly-polite-holds-its-measured-form").samples(100)
                                .assertPasses())
                        .doesNotThrowAnyException();
            } finally {
                System.clearProperty("punit.baseline.dir");
            }
        }

        @Test
        @DisplayName("tolerate and power overrides target the test posture, not measure")
        void overridesRefusedOnMeasure() {
            Declared run = PUnit.declared("greeting-service-is-polite")
                    .samples(50).atPower(0.9);
            assertThatThrownBy(run::measure)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("test posture");
        }
    }

    @Nested
    @DisplayName("sizing")
    class SizingRules {

        @Test
        @DisplayName("a silently derived budget above the gate is a constructive refusal")
        void derivationGate() {
            Declared run = PUnit.declared("demanding-bar-trips-the-gate");
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("derivation gate")
                    .hasMessageContaining("nearly-perfect")
                    .hasMessageContaining(".samples(")
                    .hasMessageContaining("-Dpunit.samples.demanding-bar-trips-the-gate");
        }

        @Test
        @DisplayName("an explicit budget sails through the gate")
        void explicitBudgetLiftsTheGate() {
            assertThatCode(() ->
                    PUnit.declared("demanding-bar-trips-the-gate").samples(300).assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("the per-contract system property outranks everything")
        void perContractProperty() {
            System.setProperty("punit.samples.demanding-bar-trips-the-gate", "300");
            try {
                assertThatCode(() ->
                        PUnit.declared("demanding-bar-trips-the-gate").assertPasses())
                        .doesNotThrowAnyException();
            } finally {
                System.clearProperty("punit.samples.demanding-bar-trips-the-gate");
            }
        }
    }

    @Nested
    @DisplayName("bindings artefact and service definitions")
    class BindingsAndServices {

        @Test
        @DisplayName("a services-file definition configures a user type through its factory signature")
        void triageAssistantRoutesRequests() {
            assertThatCode(() -> PUnit.declared().assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a registered check answers the satisfies form")
        void satisfiesResolvesRegisteredCheck() {
            assertThatCode(() ->
                    PUnit.declared("triage-assistant-routes-requests").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a registered transformation is a view, with a dollar-rooted JSONPath")
        void judgedViewTakesAJsonpath() {
            assertThatCode(() -> PUnit.declared().assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a registered view holding a document takes XPath by expression syntax")
        void registeredViewTakesAnXpath() {
            assertThatCode(() ->
                    PUnit.declared("registered-view-takes-an-xpath").assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a definition wins service resolution over a same-named binding")
        void definitionWinsServiceResolution() {
            assertThatCode(() -> PUnit.declared().assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a built-in type resolves via ServiceLoader")
        void builtInTypeResolvesViaServiceLoader() {
            assertThatCode(() -> PUnit.declared().assertPasses())
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("an unknown type is refused naming the registered types")
        void unknownType(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            java.nio.file.Path services = directory.resolve("mavai-services.yaml");
            java.nio.file.Files.writeString(services, """
                    format: mavai-services/1
                    services:
                      impossible:
                        type: warp-drive
                        configuration:
                          dilithium: high
                    """);
            Declared run = PUnit.declared("greeting-service-is-polite").services(services);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("unknown `type: warp-drive`")
                    .hasMessageContaining("triage");
        }

        @Test
        @DisplayName("a configuration misfit is refused with the factory's rendered signature")
        void configurationMisfit(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            java.nio.file.Path services = directory.resolve("mavai-services.yaml");
            java.nio.file.Files.writeString(services, """
                    format: mavai-services/1
                    services:
                      triage-assistant:
                        type: triage
                        configuration:
                          tone: matter-of-fact
                          certainty: "very"
                    """);
            Declared run = PUnit.declared("triage-assistant-routes-requests").services(services);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("`certainty:` must be a double")
                    .hasMessageContaining("triage(tone: String, certainty: double)");
        }

        @Test
        @DisplayName("a missing configuration key is refused with the signature")
        void missingConfigurationKey(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            java.nio.file.Path services = directory.resolve("mavai-services.yaml");
            java.nio.file.Files.writeString(services, """
                    format: mavai-services/1
                    services:
                      triage-assistant:
                        type: triage
                        configuration:
                          tone: matter-of-fact
                    """);
            Declared run = PUnit.declared("triage-assistant-routes-requests").services(services);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("missing configuration key `certainty:`");
        }

        @Test
        @DisplayName("duplicate resolved grid points are refused naming the colliding entries")
        void duplicateGridPoint(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            java.nio.file.Path services = directory.resolve("mavai-services.yaml");
            java.nio.file.Files.writeString(services, """
                    format: mavai-services/1
                    services:
                      triage-assistant:
                        type: triage
                        configuration:
                          tone: matter-of-fact
                          certainty: 0.9
                        explorations:
                          - certainty: 0.9
                    """);
            Declared run = PUnit.declared("triage-assistant-routes-requests").services(services);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("same configuration as the baseline");
        }

        @Test
        @DisplayName("shadowing a built-in type name is refused")
        void shadowingBuiltInType() {
            Declared run = PUnit.declared("greeting-service-is-polite")
                    .bindings(ShadowingBindings.class);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("shadows the built-in type");
        }
    }

    static class ShadowingBindings {
        @org.mavai.punit.decl.BindingFactory("echo-model")
        java.util.function.Function<String, String> echo(String prefix) {
            return input -> prefix + input;
        }
    }

    @Nested
    @DisplayName("explore")
    class ExploreVerb {

        @Test
        @DisplayName("an explore run emits one descriptive artefact per grid configuration")
        void exploreEmitsPerConfiguration(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            System.setProperty("punit.explorations.outputDir", directory.toString());
            try {
                PUnit.declared("triage-assistant-routes-requests").samplesPerConfig(3).explore();
                try (var files = java.nio.file.Files.walk(directory)) {
                    assertThat(files.filter(java.nio.file.Files::isRegularFile).count())
                            .as("one artefact per grid point: baseline + two explorations")
                            .isEqualTo(3);
                }
            } finally {
                System.clearProperty("punit.explorations.outputDir");
            }
        }

        @Test
        @DisplayName("a bare code binding cannot be explored — it carries no grid")
        void bareBindingRefused() {
            Declared run = PUnit.declared("greeting-service-is-polite");
            assertThatThrownBy(run::explore)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("no configuration grid")
                    .hasMessageContaining("@BindingFactory");
        }

        @Test
        @DisplayName("an exploration is sized per configuration, not per run")
        void samplesRefusedOnExplore() {
            Declared run = PUnit.declared("triage-assistant-routes-requests").samples(50);
            assertThatThrownBy(run::explore)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining(".samplesPerConfig(");
        }
    }

    @Nested
    @DisplayName("optimize")
    class OptimizeVerb {

        @Test
        @DisplayName("a named optimization runs its stepper and records the iteration history")
        void optimizeRunsAndRecords(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            System.setProperty("punit.optimizations.outputDir", directory.toString());
            try {
                PUnit.declared("triage-assistant-routes-requests")
                        .samplesPerIteration(3)
                        .optimize("certainty-sweep");
                try (var files = java.nio.file.Files.walk(directory)) {
                    assertThat(files.filter(java.nio.file.Files::isRegularFile).count())
                            .as("the optimization artefact")
                            .isPositive();
                }
            } finally {
                System.clearProperty("punit.optimizations.outputDir");
            }
        }

        @Test
        @DisplayName("with several optimizations declared, the run must name one")
        void severalEntriesNeedAName() {
            Declared run = PUnit.declared("triage-assistant-routes-requests");
            assertThatThrownBy(run::optimize)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("certainty-sweep, tone-flip");
        }

        @Test
        @DisplayName("an unknown optimization id is refused naming the declared ones")
        void unknownId() {
            Declared run = PUnit.declared("triage-assistant-routes-requests");
            assertThatThrownBy(() -> run.optimize("no-such-run"))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("no optimization 'no-such-run'")
                    .hasMessageContaining("certainty-sweep");
        }

        @Test
        @DisplayName("a definition without optimizations is refused constructively")
        void noOptimizations() {
            Declared run = PUnit.declared("built-in-type-resolves-via-service-loader");
            assertThatThrownBy(run::optimize)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("no `optimizations:` entries");
        }

        @Test
        @DisplayName("an optimization is sized per iteration, not per run")
        void samplesRefusedOnOptimize() {
            Declared run = PUnit.declared("triage-assistant-routes-requests").samples(50);
            assertThatThrownBy(() -> run.optimize("certainty-sweep"))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining(".samplesPerIteration(");
        }

        @Test
        @DisplayName("a stepper-config misfit is refused with the stepper factory's signature")
        void stepperConfigMisfit(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            java.nio.file.Path services = directory.resolve("mavai-services.yaml");
            java.nio.file.Files.writeString(services, """
                    format: mavai-services/1
                    services:
                      triage-assistant:
                        type: triage
                        configuration:
                          tone: matter-of-fact
                          certainty: 0.9
                        optimizations:
                          - stepper: certainty-stepper
                            stepper-config: { step: "wide" }
                            max-iterations: 3
                    """);
            Declared run = PUnit.declared("triage-assistant-routes-requests").services(services);
            assertThatThrownBy(run::optimize)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("certainty-stepper(step: double, stop: double)");
        }
    }

    @Nested
    @DisplayName("risk claims")
    class RiskClaimRules {

        @Test
        @DisplayName("an explicit budget contradicts a tolerate/power override — one sizing source")
        void oneSizingSource() {
            Declared run = PUnit.declared("tolerated-claim-rides-in-the-file")
                    .samples(20).tolerating(0.85);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("one sizing source");
        }

        @Test
        @DisplayName("an explicit budget against file-declared claims is legitimate explicit sizing")
        void explicitBudgetAgainstFileClaims() {
            // The empirical criterion has no baseline, so punit's existing
            // preflight aborts INCONCLUSIVE — the run was sized and driven,
            // never refused at the declarative layer.
            Declared run = PUnit.declared("tolerated-claim-rides-in-the-file").samples(20);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(org.opentest4j.TestAbortedException.class);
        }

        @Test
        @DisplayName("a bare tolerate needs exactly one empirical criterion")
        void bareTolerateNeedsSoleEmpiricalCriterion() {
            Declared run = PUnit.declared("greeting-service-is-polite").tolerating(0.85);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("sole empirical criterion");
        }

        @Test
        @DisplayName("a named tolerate must target an empirical criterion")
        void namedTolerateTargetsEmpirical() {
            Declared run = PUnit.declared("tolerated-claim-rides-in-the-file")
                    .tolerating("clears-its-bar", 0.85);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("no baseline claim to protect");
        }

        @Test
        @DisplayName("power without any tolerate claim is refused")
        void powerWithoutClaims() {
            Declared run = PUnit.declared("greeting-service-is-polite").atPower(0.9);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("risk-driven");
        }

        @Test
        @DisplayName("risk-driven derivation without a budget refuses until the measure phase")
        void riskDrivenDerivationPending() {
            Declared run = PUnit.declared("tolerated-claim-rides-in-the-file");
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("measured baseline")
                    .hasMessageContaining(".samples(");
        }

        @Test
        @DisplayName("a non-default contract confidence binds thresholded criteria")
        void nonDefaultConfidenceWithThresholds() {
            assertThatCode(() -> PUnit.declared("nonstandard-confidence-with-thresholds")
                    .samples(20).assertPasses())
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("contract-level confidence")
    class ContractConfidence {

        /** Every verdict the runs dispatch, in order; cleared per test. */
        private static final java.util.List<ProbabilisticTestVerdict> VERDICTS =
                java.util.Collections.synchronizedList(new java.util.ArrayList<>());

        static {
            VerdictSinkBus.register(VERDICTS::add);
        }

        @org.junit.jupiter.api.BeforeEach
        void clearVerdicts() {
            VERDICTS.clear();
        }

        private ProbabilisticTestVerdict lastVerdict() {
            assertThat(VERDICTS).as("dispatched verdicts").isNotEmpty();
            return VERDICTS.get(VERDICTS.size() - 1);
        }

        private String stdoutOf(Runnable run) {
            java.io.PrintStream stdout = System.out;
            var captured = new java.io.ByteArrayOutputStream();
            try {
                System.setOut(new java.io.PrintStream(captured));
                run.run();
            } finally {
                System.setOut(stdout);
            }
            return captured.toString();
        }

        private String stderrOf(Runnable run) {
            java.io.PrintStream stderr = System.err;
            var captured = new java.io.ByteArrayOutputStream();
            try {
                System.setErr(new java.io.PrintStream(captured));
                run.run();
            } finally {
                System.setErr(stderr);
            }
            return captured.toString();
        }

        @Test
        @DisplayName("the transparent statistics state the declared confidence's alpha")
        void transparentStatsStateTheAlpha() {
            System.setProperty("punit.stats.transparent", "true");
            try {
                String analysis = stderrOf(() ->
                        PUnit.declared("sla-judged-at-ninety-nine").assertPasses());
                assertThat(analysis).contains("[REQUIRED]").contains("alpha 0.01");
            } finally {
                System.clearProperty("punit.stats.transparent");
            }
        }

        @Test
        @DisplayName("a normative contract at 0.99 derives its size and is judged at 0.99")
        void normativeContractAtNinetyNine() {
            String output = stdoutOf(() ->
                    PUnit.declared("sla-judged-at-ninety-nine").assertPasses());

            // The smallest n with 0.95^n ≤ 0.01 is 90 (59 at the default).
            assertThat(output).contains("90 samples")
                    .contains("threshold 0.95 at confidence 0.99");
            assertThat(lastVerdict().execution().plannedSamples()).isEqualTo(90);
            assertThat(lastVerdict().execution().resolvedConfidence()).isEqualTo(0.99);
        }

        @Test
        @DisplayName("the contract's confidence moves the bar: 95 of 100 clears 0.89 at 0.95, not at 0.99")
        void confidenceMovesTheBar() {
            // The tail P(X ≥ 95 | n = 100, p = 0.89) is 0.030: inside
            // alpha 0.05, outside alpha 0.01.
            assertThatCode(() -> PUnit.declared("polite-enough-at-the-default-confidence")
                    .samples(100).assertPasses())
                    .doesNotThrowAnyException();
            assertThat(lastVerdict().execution().resolvedConfidence()).isEqualTo(0.95);

            Declared strict = PUnit.declared("polite-enough-at-ninety-nine").samples(100);
            assertThatThrownBy(strict::assertPasses).isInstanceOf(AssertionFailedError.class);
            assertThat(lastVerdict().execution().resolvedConfidence()).isEqualTo(0.99);
            // Early termination decides at the same confidence: the run
            // stops once 0.99's pass count is out of reach, well before
            // the hundredth sample.
            assertThat(lastVerdict().termination().reason())
                    .isEqualTo(org.mavai.punit.verdict.TerminationReason.IMPOSSIBILITY);
            assertThat(lastVerdict().execution().samplesExecuted()).isLessThan(100);
        }

        @Test
        @DisplayName("the derivation gate refuses a size the higher confidence alone pushes past it")
        void gateAtHigherConfidence() {
            // 0.97 needs 99 samples at 0.95 (under the gate) but 152 at 0.99.
            Declared run = PUnit.declared("sla-trips-the-gate-at-ninety-nine");
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("derived minimum is 152")
                    .hasMessageContaining("confidence 0.99")
                    .hasMessageContaining(".samples(152)");
        }

        @Test
        @DisplayName("a budget below the minimum at 0.99 is refused before any sample runs")
        void budgetBelowMinimumAtNinetyNine() {
            Declared run = PUnit.declared("sla-judged-at-ninety-nine").samples(50);
            assertThatThrownBy(run::assertPasses)
                    .hasMessageContaining("COMPLIANCE_INFEASIBLE")
                    .hasMessageContaining("alpha 0.01")
                    .hasMessageContaining("feasibility minimum 90");
        }

        @Test
        @DisplayName("measure records the declared bar's judgement at the contract's confidence")
        void measureJudgesAtTheContractConfidence(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            System.setProperty("punit.baseline.dir", directory.toString());
            try {
                PUnit.declared("polite-enough-at-ninety-nine").samples(100).measure();
                String baseline;
                try (var files = java.nio.file.Files.walk(directory)) {
                    baseline = java.nio.file.Files.readString(files
                            .filter(java.nio.file.Files::isRegularFile).findFirst().orElseThrow());
                }
                assertThat(baseline).contains("normativeJudgement").contains("0.99");
            } finally {
                System.clearProperty("punit.baseline.dir");
            }
        }

        @Test
        @DisplayName("an empirical criterion takes the contract's confidence by default")
        void empiricalTakesTheContractDefault(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
            System.setProperty("punit.baseline.dir", directory.toString());
            try {
                PUnit.declared("empirical-judged-at-ninety-nine").samples(100).measure();
                assertThatCode(() -> PUnit.declared("empirical-judged-at-ninety-nine")
                        .samples(100).assertPasses())
                        .doesNotThrowAnyException();
                assertThat(lastVerdict().execution().resolvedConfidence()).isEqualTo(0.99);
            } finally {
                System.clearProperty("punit.baseline.dir");
            }
        }

        @Test
        @DisplayName("an empirical criterion's own confidence overrides the contract's")
        void criterionConfidenceOverridesTheContract(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
            System.setProperty("punit.baseline.dir", directory.toString());
            try {
                PUnit.declared("empirical-criterion-keeps-its-own-confidence").samples(100).measure();
                assertThatCode(() -> PUnit.declared("empirical-criterion-keeps-its-own-confidence")
                        .samples(100).assertPasses())
                        .doesNotThrowAnyException();
                assertThat(lastVerdict().execution().resolvedConfidence()).isEqualTo(0.9);
            } finally {
                System.clearProperty("punit.baseline.dir");
            }
        }
    }

    @Nested
    @DisplayName("refusals")
    class Refusals {

        @Test
        @DisplayName("an unresolvable contract name names the searched package and candidates")
        void unresolvableContract() {
            Declared run = PUnit.declared("no-such-contract");
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no-such-contract")
                    .hasMessageContaining(DeclaredRunTest.class.getPackageName())
                    .hasMessageContaining("greeting-service-is-polite");
        }

        @Test
        @DisplayName("an unresolvable service names both populations")
        void unresolvableService(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            java.nio.file.Path services = directory.resolve("mavai-services.yaml");
            java.nio.file.Files.writeString(services, """
                    format: mavai-services/1
                    services:
                      echo-service:
                        type: echo-model
                        configuration:
                          prefix: "echo:"
                    """);
            Declared run = PUnit.declared("greeting-service-is-polite")
                    .bindings(EmptyBindings.class)
                    .services(services);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("greeting-service")
                    .hasMessageContaining("@Binding")
                    .hasMessageContaining("no mavai-services.yaml definition names it");
        }

        @Test
        @DisplayName("the empirical latency shape is refused until its phase arrives")
        void empiricalLatencyShape() {
            Declared run = PUnit.declared("empirical-latency-not-yet-supported");
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("empirical `latency:`");
        }

        @Test
        @DisplayName("refusals never cost a sample")
        void refusalsCostNoSamples() {
            CountingBindings.INVOCATIONS = 0;
            Declared run = PUnit.declared("demanding-bar-trips-the-gate")
                    .bindings(CountingBindings.class);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class);
            assertThat(CountingBindings.INVOCATIONS).isZero();
        }
    }

    @Nested
    @DisplayName("two-tier capability rule")
    class TwoTierCapabilityRule {

        private java.nio.file.Path degradingServices(java.nio.file.Path directory)
                throws java.io.IOException {
            java.nio.file.Path services = directory.resolve("mavai-services.yaml");
            java.nio.file.Files.writeString(services, """
                    format: mavai-services/1
                    services:
                      degrading-service:
                        type: degrading-model
                        configuration:
                          tone: plain
                          boost: true
                        explorations:
                          - tone: warm
                    """);
            return services;
        }

        @Test
        @DisplayName("the strict tier refuses an unhonourable configuration under test")
        void strictTierRefuses(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            Declared run = PUnit.declared("degrading-service-answers")
                    .bindings(EmptyBindings.class)
                    .services(degradingServices(directory))
                    .samples(5);
            assertThatThrownBy(run::assertPasses)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("cannot honour `boost: true`");
        }

        @Test
        @DisplayName("the lenient tier degrades per explore point with an announced note")
        void lenientTierDegradesWithNote(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            System.setProperty("punit.explorations.outputDir",
                    directory.resolve("out").toString());
            java.io.PrintStream stdout = System.out;
            java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
            System.setOut(new java.io.PrintStream(captured, true));
            try {
                PUnit.declared("degrading-service-answers")
                        .bindings(EmptyBindings.class)
                        .services(degradingServices(directory))
                        .samplesPerConfig(2)
                        .explore();
            } finally {
                System.setOut(stdout);
                System.clearProperty("punit.explorations.outputDir");
            }
            assertThat(captured.toString())
                    .contains("[PUNIT] note: service 'degrading-service'")
                    .contains("`boost:` is not honoured");
        }
    }

    @Nested
    @DisplayName("built-in steppers")
    class BuiltInSteppers {

        private java.nio.file.Path echoOptimizeServices(java.nio.file.Path directory,
                String stepperConfig) throws java.io.IOException {
            java.nio.file.Path services = directory.resolve("mavai-services.yaml");
            java.nio.file.Files.writeString(services, """
                    format: mavai-services/1
                    services:
                      echo-service:
                        type: echo-model
                        configuration:
                          prefix: "echo:"
                        optimizations:
                          - stepper: fixed-step
                    %s        max-iterations: 2
                    """.formatted(stepperConfig));
            return services;
        }

        @Test
        @DisplayName("a built-in stepper resolves via the ServiceLoader seam")
        void builtInStepperResolves(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            System.setProperty("punit.optimizations.outputDir",
                    directory.resolve("out").toString());
            try {
                assertThatCode(() -> PUnit.declared("built-in-type-resolves-via-service-loader")
                        .bindings(EmptyBindings.class)
                        .services(echoOptimizeServices(directory, ""))
                        .samplesPerIteration(2)
                        .optimize())
                        .doesNotThrowAnyException();
            } finally {
                System.clearProperty("punit.optimizations.outputDir");
            }
        }

        @Test
        @DisplayName("a built-in stepper validates its own optional-keyed stepper-config")
        void builtInStepperConfigMisfit(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            Declared run = PUnit.declared("built-in-type-resolves-via-service-loader")
                    .bindings(EmptyBindings.class)
                    .services(echoOptimizeServices(directory,
                            "        stepper-config: { pace: 3 }\n"));
            assertThatThrownBy(run::optimize)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("stepper 'fixed-step'")
                    .hasMessageContaining("`pace:`");
        }

        @Test
        @DisplayName("a bindings stepper shadowing a built-in name is refused")
        void shadowingBuiltInStepperRefused(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            Declared run = PUnit.declared("built-in-type-resolves-via-service-loader")
                    .bindings(ShadowingStepperBindings.class)
                    .services(echoOptimizeServices(directory, ""));
            assertThatThrownBy(run::optimize)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("shadows the built-in stepper");
        }

        @Test
        @DisplayName("an unknown stepper refusal names the built-ins alongside the registered")
        void unknownStepperNamesBuiltIns(
                @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
                throws java.io.IOException {
            java.nio.file.Path services = directory.resolve("mavai-services.yaml");
            java.nio.file.Files.writeString(services, """
                    format: mavai-services/1
                    services:
                      echo-service:
                        type: echo-model
                        configuration:
                          prefix: "echo:"
                        optimizations:
                          - stepper: no-such-stepper
                            max-iterations: 2
                    """);
            Declared run = PUnit.declared("built-in-type-resolves-via-service-loader")
                    .bindings(EmptyBindings.class)
                    .services(services);
            assertThatThrownBy(run::optimize)
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("names no registered stepper")
                    .hasMessageContaining("fixed-step (built in)");
        }
    }

    static class ShadowingStepperBindings {

        @org.mavai.punit.decl.Stepper("fixed-step")
        Object shadow() {
            return null;
        }
    }

    static class EmptyBindings {
    }

    static class CountingBindings {
        static int INVOCATIONS;

        @org.mavai.punit.decl.Binding("greeting-service")
        String greet(String name) {
            INVOCATIONS++;
            return "hello " + name + "!";
        }
    }
}
