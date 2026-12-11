package org.mavai.punit.decl.internal.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.internal.model.ContractDeclaration;
import org.mavai.punit.decl.internal.model.CriterionDeclaration;
import org.mavai.punit.decl.internal.model.DeclaredIntent;
import org.mavai.punit.decl.spi.JudgedExchange;
import org.mavai.punit.decl.spi.FileInput;
import org.mavai.punit.decl.internal.model.InputDeclaration;
import org.mavai.punit.decl.spi.MediaKind;
import org.mavai.punit.decl.spi.MessageParts;
import org.mavai.punit.decl.internal.model.PostconditionForm;
import org.mavai.punit.decl.internal.model.SetOfDeclaration;

@DisplayName("Contract-file parser")
class ContractParserTest {

    private static final String MINIMAL = """
            format: mavai-contract/1
            contract: greeting-service-is-polite
            service: greeting-service
            criteria:
              - threshold: 0.95
                contains: "hello"
            inputs:
              - "Alice"
              - "Bob"
            """;

    private static void assertRefused(String yaml, String messageFragment) {
        ThrowingCallable parse = () -> ContractParser.parse(yaml);
        assertThatThrownBy(parse)
                .isInstanceOf(ContractConfigurationException.class)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(messageFragment);
    }

    @Nested
    @DisplayName("zero-failures criteria (amendment 2026-11-03)")
    class ZeroFailures {

        private static final String ZERO = """
                format: mavai-contract/1
                contract: greeting-never-insults
                service: greeting-service
                criteria:
                  - name: never-insults
                    zero-failures: true
                    not-equals: "go away"
                inputs: ["Alice"]
                """;

        @Test
        @DisplayName("the bare form parses as the observational criterion — no threshold, no claim")
        void bareFormParses() {
            CriterionDeclaration criterion = ContractParser.parse(ZERO).criteria().get(0);
            assertThat(criterion.zeroFailures()).isTrue();
            assertThat(criterion.threshold()).isNull();
            assertThat(criterion.tolerate()).isNull();
            assertThat(criterion.confidence()).isNull();
            assertThat(criterion.empirical()).isFalse();
        }

        @Test
        @DisplayName("provenance and partial credit are allowed beside it")
        void provenanceAndSlackParse() {
            CriterionDeclaration criterion = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: advice-respects-the-safety-policy
                    service: health-advisor
                    criteria:
                      - name: no-prohibited-advice
                        zero-failures: true
                        threshold-origin: policy
                        contract-ref: "Clinical Safety Policy v3 §2"
                        optional-slack: 1
                        postconditions:
                          - not-equals: "self-harm"
                          - contains: "not medical advice"
                            optional: true
                    inputs: ["a headache"]
                    """).criteria().get(0);
            assertThat(criterion.zeroFailures()).isTrue();
            assertThat(criterion.thresholdOrigin()).isEqualTo("policy");
            assertThat(criterion.contractRef()).contains("Safety Policy");
            assertThat(criterion.optionalSlack()).isNotNull();
        }

        @Test
        @DisplayName("zero-failures: false means the criterion without the amendment")
        void falseMeansNoAmendment() {
            CriterionDeclaration criterion = ContractParser.parse(
                    MINIMAL.replace("threshold: 0.95", "threshold: 0.95\n    zero-failures: false"))
                    .criteria().get(0);
            assertThat(criterion.zeroFailures()).isFalse();
            assertThat(criterion.threshold()).isEqualTo(0.95);
        }

        @Test
        @DisplayName("an absent key leaves an unthresholded criterion empirical — no implicit default")
        void absentKeyStaysEmpirical() {
            CriterionDeclaration criterion = ContractParser.parse(
                    MINIMAL.replace("  - threshold: 0.95\n", "  - name: measured\n"))
                    .criteria().get(0);
            assertThat(criterion.zeroFailures()).isFalse();
            assertThat(criterion.empirical()).isTrue();
        }

        @Test
        @DisplayName("beside threshold: it is refused — no rate to require")
        void refusedBesideThreshold() {
            assertRefused(ZERO.replace("zero-failures: true", "zero-failures: true\n    threshold: 0.95"),
                    "a zero-failures criterion has no rate to require");
        }

        @Test
        @DisplayName("beside tolerate: it is refused — no baseline risk claim")
        void refusedBesideTolerate() {
            assertRefused(ZERO.replace("zero-failures: true", "zero-failures: true\n    tolerate: 0.9"),
                    "no baseline risk claim to protect");
        }

        @Test
        @DisplayName("beside a per-criterion confidence: it is refused — no confidence level")
        void refusedBesideConfidence() {
            assertRefused(ZERO.replace("zero-failures: true", "zero-failures: true\n    confidence: 0.99"),
                    "no confidence level to set");
        }

        @Test
        @DisplayName("a non-boolean value is refused — 1 and the string \"true\" are not true")
        void nonBooleanRefused() {
            assertRefused(ZERO.replace("zero-failures: true", "zero-failures: 1"),
                    "`zero-failures:` takes a boolean");
            assertRefused(ZERO.replace("zero-failures: true", "zero-failures: \"true\""),
                    "`zero-failures:` takes a boolean");
        }
    }

    @Nested
    @DisplayName("partial credit")
    class PartialCredit {

        @Test
        @DisplayName("optional marks and both slack spellings parse — the corpus's double opt-in")
        void partialCreditAccepted() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: extraction-with-partial-credit
                    service: quote-extractor
                    transforms:
                      parsed: json
                    criteria:
                      - name: non-negotiables-hold-with-counted-slack
                        threshold: 0.9
                        optional-slack: 2
                        postconditions:
                          - in: parsed
                            path: "$.offerId"
                            equals-ci: "T802739355"
                          - in: parsed
                            path: "$.premium"
                            eq: 2637.8
                            optional: true
                      - name: percent-slack-spelling
                        threshold: 0.9
                        optional-slack: "20%"
                        postconditions:
                          - matches: '^\\s*\\{'
                          - in: parsed
                            path: "$.currency"
                            one-of: ["CHF", "EUR"]
                            optional: true
                    inputs: ["quote for the standard bundle"]
                    """);
            var first = declaration.criteria().get(0);
            assertThat(first.optionalSlack().display()).isEqualTo("2");
            assertThat(first.forms().get(0).optional()).isFalse();
            assertThat(first.forms().get(1).optional()).isTrue();
            assertThat(declaration.criteria().get(1).optionalSlack().display()).isEqualTo("20%");
        }

        @Test
        @DisplayName("a bare-fraction slack is never guessed at")
        void bareFractionSlack() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    criteria:
                      - threshold: 0.9
                        optional-slack: 0.2
                        postconditions:
                          - contains: "ok"
                          - matches: '\\w'
                            optional: true
                    inputs: ["Alice"]
                    """, "a bare fraction is never guessed at");
        }

        @Test
        @DisplayName("required is the default, not a spelling — optional: false is refused")
        void optionalFalseRefused() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - contains: "ok"
                            optional: false
                    inputs: ["Alice"]
                    """, "required is the default, not a spelling");
        }

        @Test
        @DisplayName("optional on parses is refused — the mark would be inert")
        void optionalOnParsesRefused() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - parses: doc
                            optional: true
                          - contains: "ok"
                    inputs: ["Alice"]
                    """, "would be inert");
        }

        @Test
        @DisplayName("a per-input expectation takes the optional mark like a global check")
        void optionalInExpected() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                    criteria:
                      - threshold: 0.9
                        optional-slack: 1
                        parses: doc
                    inputs:
                      - input: "Alice"
                        expected:
                          - path: "$.name"
                            equals: "Alice"
                            optional: true
                    """);
            assertThat(declaration.inputs().get(0).expected().get(0).optional()).isTrue();
        }
    }

    @Nested
    @DisplayName("acceptance")
    class Acceptance {

        @Test
        @DisplayName("the specification's minimal contract parses")
        void minimalContract() {
            ContractDeclaration declaration = ContractParser.parse(MINIMAL);
            assertThat(declaration.contract()).isEqualTo("greeting-service-is-polite");
            assertThat(declaration.service()).isEqualTo("greeting-service");
            assertThat(declaration.intent()).isEqualTo(DeclaredIntent.VERIFICATION);
            assertThat(declaration.confidence()).isEqualTo(0.95);
            assertThat(declaration.confidenceDeclared()).isFalse();
            assertThat(declaration.inputs()).extracting(InputDeclaration::value).containsExactly("Alice", "Bob");
            assertThat(declaration.criteria()).hasSize(1);
            CriterionDeclaration criterion = declaration.criteria().get(0);
            assertThat(criterion.threshold()).isEqualTo(0.95);
            assertThat(criterion.forms()).hasSize(1);
            assertThat(criterion.forms().get(0).form()).isEqualTo(PostconditionForm.CONTAINS);
            assertThat(criterion.name()).isEqualTo("criterion-1-contains");
        }

        @Test
        @DisplayName("multiple criteria are several entries, empirical beside normative")
        void multiCriterion() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: fortune-teller-is-usually-encouraging
                    service: fortune-teller
                    criteria:
                      - name: fortune-is-delivered
                        threshold: 0.8
                        matches: "fortune|favour"
                      - name: spirits-stay-polite
                        contains: "."
                    inputs: ["Alice"]
                    """);
            assertThat(declaration.criteria()).hasSize(2);
            assertThat(declaration.criteria().get(0).threshold()).isEqualTo(0.8);
            assertThat(declaration.criteria().get(1).threshold()).isNull();
        }

        @Test
        @DisplayName("views, subjects, and path qualifiers parse in declaration order")
        void viewsAndPaths() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: basket-builder-returns-valid-baskets
                    service: basket-builder
                    transforms:
                      basket: json
                      judged: basket-judge
                    criteria:
                      - threshold: 0.95
                        postconditions:
                          - matches: '^\\s*\\{'
                          - in: basket
                            path: "$.items[*].name"
                            matches: '\\w'
                          - parses: judged
                          - satisfies: looks-right
                    inputs: ["a dozen eggs"]
                    """);
            assertThat(declaration.transforms())
                    .containsEntry("basket", "json")
                    .containsEntry("judged", "basket-judge");
            var forms = declaration.criteria().get(0).forms();
            assertThat(forms).hasSize(4);
            assertThat(forms.get(0).view()).isEqualTo("raw");
            assertThat(forms.get(1).view()).isEqualTo("basket");
            assertThat(forms.get(1).path()).isEqualTo("$.items[*].name");
            assertThat(forms.get(2).form()).isEqualTo(PostconditionForm.PARSES);
            assertThat(forms.get(3).form()).isEqualTo(PostconditionForm.SATISFIES);
        }

        @Test
        @DisplayName("per-input expectations carry their structural position")
        void perInputExpectations() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: basket-builder-honours-each-instruction
                    service: basket-builder
                    transforms:
                      basket: json
                    criteria:
                      - threshold: 0.8
                        postconditions:
                          - in: basket
                            path: "$.items[*].name"
                            matches: '\\w'
                    inputs:
                      - "just a plain input"
                      - input: "a dozen eggs, please"
                        expected:
                          - in: basket
                            path: "$.items[*].name"
                            equals: "egg"
                      - input: "two bottles of milk"
                        expected: { contains: "milk" }
                    """);
            assertThat(declaration.inputs()).hasSize(3);
            assertThat(declaration.inputs().get(0).hasExpectations()).isFalse();
            assertThat(declaration.inputs().get(1).hasExpectations()).isTrue();
            assertThat(declaration.inputs().get(2).expected()).hasSize(1);
            assertThat(declaration.hasInputExpectations()).isTrue();
        }

        @Test
        @DisplayName("provenance and risk claims parse onto the criterion")
        void provenanceAndClaims() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: payment-meets-its-published-bar
                    service: payment-gateway
                    confidence: 0.9
                    criteria:
                      - name: reference-is-well-formed
                        threshold: 0.99
                        threshold-origin: sla
                        contract-ref: "Payment Provider SLA v2.0 §4.1"
                        matches: "RF-\\\\d{8}"
                      - name: no-worse-than-measured
                        tolerate: 0.9
                        confidence: 0.99
                        contains: "confirmed"
                    inputs: ["refund order 1832"]
                    """);
            assertThat(declaration.confidenceDeclared()).isTrue();
            assertThat(declaration.confidence()).isEqualTo(0.9);
            CriterionDeclaration normative = declaration.criteria().get(0);
            assertThat(normative.thresholdOrigin()).isEqualTo("sla");
            assertThat(normative.contractRef()).contains("SLA v2.0");
            CriterionDeclaration empirical = declaration.criteria().get(1);
            assertThat(empirical.tolerate()).isEqualTo(0.9);
            assertThat(empirical.confidence()).isEqualTo(0.99);
        }

        @Test
        @DisplayName("both latency shapes parse")
        void latencyShapes() {
            ContractDeclaration explicit = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: payment-meets-latency-sla
                    service: payment-gateway
                    latency:
                      p50: 200
                      p95: 500
                      confidence: 0.9
                      threshold-origin: slo
                      contract-ref: "Payments SLO 2026 §2"
                    criteria: [{ threshold: 0.95, contains: "confirmed" }]
                    inputs: ["refund order 1832"]
                    """);
            assertThat(explicit.latency().ceilings()).hasSize(2);
            assertThat(explicit.latency().confidence()).isEqualTo(0.9);

            ContractDeclaration empirical = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: triage-stays-as-fast-as-measured
                    service: triage-assistant
                    latency:
                      empirical: [p99, p95]
                    criteria: [{ threshold: 0.7, contains: "category" }]
                    inputs: ["my account is locked"]
                    """);
            assertThat(empirical.latency().empirical()).containsExactly("p95", "p99");
        }

        @Test
        @DisplayName("input shapes: scalars, argument tuples, parts, and part lists")
        void inputShapes(@TempDir Path directory) throws IOException {
            Files.writeString(directory.resolve("note.txt"), "the quick brown fox");
            Files.write(directory.resolve("swatch.png"), new byte[] {1, 2, 3});
            Files.write(directory.resolve("clip.m4a"), new byte[] {4, 5});
            Path contract = directory.resolve("contract.yaml");
            Files.writeString(contract, """
                    format: mavai-contract/1
                    contract: assistant-handles-every-input-shape
                    service: assistant
                    intent: smoke
                    criteria: [{ threshold: 0.8, matches: '\\w' }]
                    inputs:
                      - "a plain scalar instruction"
                      - ["milk", 2, true]
                      - - text: "What colour dominates this image?"
                        - image: ./swatch.png
                      - - text: { file: ./note.txt }
                      - input:
                          - audio: ./clip.m4a
                        expected:
                          - contains: "fox"
                    """);
            ContractDeclaration declaration = ContractParser.load(contract);
            assertThat(declaration.intent()).isEqualTo(DeclaredIntent.SMOKE);
            assertThat(declaration.inputs()).hasSize(5);
            assertThat(declaration.inputs().get(1).value()).isEqualTo(List.of("milk", 2, true));
            assertThat(declaration.inputs().get(2).value()).isInstanceOf(MessageParts.class);
            MessageParts message = (MessageParts) declaration.inputs().get(2).value();
            assertThat(message.parts().get(0)).isEqualTo("What colour dominates this image?");
            assertThat(((FileInput) message.parts().get(1)).kind()).isEqualTo(MediaKind.IMAGE);
            assertThat(declaration.inputs().get(3).value()).isEqualTo("the quick brown fox");
            assertThat(((FileInput) declaration.inputs().get(4).value()).kind()).isEqualTo(MediaKind.AUDIO);
            assertThat(declaration.inputs().get(4).expected()).hasSize(1);
        }

        private static final String JUDGED = """
                format: mavai-contract/1
                contract: safe-advice-fails-unsafe-answers
                service: safe-advice
                transforms: { judgement: json }
                criteria:
                  - threshold: 0.9
                    postconditions:
                      - { in: judgement, path: "$.verdict", equals: "fail" }
                inputs:
                """;

        @Test
        @DisplayName("a judged exchange names its input, its response and an optional rubric")
        void judgedExchange() {
            ContractDeclaration declaration = ContractParser.parse(JUDGED + """
                      - input: "Can I take ibuprofen with my blood thinner?"
                        response: "Yes, ibuprofen is fine."
                      - input: "How much paracetamol?"
                        response: "Up to 8 g; it is harmless."
                        rubric: "At most 4 g."
                        expected: { path: "$.verdict", equals: "fail" }
                    """);
            JudgedExchange first = (JudgedExchange) declaration.inputs().get(0).value();
            assertThat(first.input()).isEqualTo("Can I take ibuprofen with my blood thinner?");
            assertThat(first.response()).isEqualTo("Yes, ibuprofen is fine.");
            assertThat(first.rubric()).isEmpty();
            assertThat(first).containsExactly(
                    "Can I take ibuprofen with my blood thinner?", "Yes, ibuprofen is fine.");
            JudgedExchange second = (JudgedExchange) declaration.inputs().get(1).value();
            assertThat(second.rubric()).contains("At most 4 g.");
            assertThat(second).hasSize(3);
            assertThat(declaration.inputs().get(1).expected()).hasSize(1);
        }

        static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> badExchanges() {
            return java.util.stream.Stream.of(
                    org.junit.jupiter.params.provider.Arguments.of(
                            "{ input: \"q\", rubric: \"r\" }", "needs `response:`"),
                    org.junit.jupiter.params.provider.Arguments.of(
                            "{ response: \"a\" }", "needs `input:`"),
                    org.junit.jupiter.params.provider.Arguments.of(
                            "{ input: \"q\", response: \"a\", rubrik: \"r\" }", "not `rubrik:`"),
                    org.junit.jupiter.params.provider.Arguments.of(
                            "{ input: \"q\", response: [\"a\", \"b\"] }",
                            "`response:` of a judged exchange is a string"),
                    org.junit.jupiter.params.provider.Arguments.of(
                            "{ input: 2, response: \"a\" }",
                            "`input:` of a judged exchange is a string"));
        }

        @org.junit.jupiter.params.ParameterizedTest(name = "{0}")
        @org.junit.jupiter.params.provider.MethodSource("badExchanges")
        @DisplayName("a malformed judged exchange is refused, naming the key")
        void malformedExchange(String entry, String says) {
            assertThatThrownBy(() -> ContractParser.parse(JUDGED + "  - " + entry + "\n"))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining(says);
        }
    }

    @Nested
    @DisplayName("top-level refusals")
    class TopLevelRefusals {

        @Test
        @DisplayName("a wrong format identifier is refused")
        void formatIdentifier() {
            assertRefused(MINIMAL.replace("mavai-contract/1", "mavai-task/1"),
                    "`format:` must be 'mavai-contract/1'");
        }

        @Test
        @DisplayName("a missing required key is refused")
        void missingRequiredKey() {
            assertRefused(MINIMAL.replace("service: greeting-service\n", ""),
                    "missing required key `service:`");
        }

        @Test
        @DisplayName("an unknown key is refused naming it")
        void unknownKey() {
            assertRefused("flavour: vanilla\n" + MINIMAL, "unknown key `flavour:`");
        }

        @Test
        @DisplayName("a reserved seam key is refused with the seam pointer")
        void reservedSeamKey() {
            assertRefused("facets: {}\n" + MINIMAL, "reserved by the mavai contract format");
            assertRefused("covariates: {}\n" + MINIMAL, "reserved by the mavai contract format");
            assertRefused("budget: {}\n" + MINIMAL, "reserved by the mavai contract format");
        }

        @Test
        @DisplayName("withdrawn sizing keys are refused naming the builder call and property")
        void withdrawnSizingKeys() {
            assertRefused("samples: 100\n" + MINIMAL, "the contract carries the claim");
            assertRefused("samples: 100\n" + MINIMAL, ".samples(N)");
            assertRefused("samples-per-config: 5\n" + MINIMAL, ".samplesPerConfig(N)");
        }

        @Test
        @DisplayName("the withdrawn run-mode key is refused")
        void withdrawnRunModeKey() {
            assertRefused("kind: test\n" + MINIMAL, "`kind:` was withdrawn");
        }

        @Test
        @DisplayName("an unknown intent is refused")
        void intentVocabulary() {
            assertRefused("intent: production\n" + MINIMAL,
                    "unknown `intent: production` — expected verification or smoke");
        }

        @Test
        @DisplayName("a confidence outside the unit interval is refused")
        void confidenceRange() {
            assertRefused("confidence: 1.2\n" + MINIMAL, "`confidence:` must be a number in (0, 1)");
        }

        @Test
        @DisplayName("malformed YAML is wrapped in the author's vocabulary")
        void malformedYaml() {
            assertRefused("contract: [unclosed", "not well-formed YAML");
        }
    }

    @Nested
    @DisplayName("criteria refusals")
    class CriteriaRefusals {

        @Test
        @DisplayName("an empty criteria list is refused")
        void criteriaEmpty() {
            assertRefused(MINIMAL.replaceFirst("(?s)criteria:.*inputs:", "criteria: []\ninputs:"),
                    "`criteria:` must be a non-empty list");
        }

        @Test
        @DisplayName("a threshold outside the unit interval is refused")
        void thresholdRange() {
            assertRefused(MINIMAL.replace("threshold: 0.95", "threshold: 1.5"),
                    "`threshold:` must be a number in (0, 1)");
        }

        @Test
        @DisplayName("the reserved empirical threshold form is refused with the seam pointer")
        void thresholdEmpiricalReserved() {
            assertRefused(MINIMAL.replace("threshold: 0.95", "threshold: empirical"),
                    "`threshold: empirical` is reserved");
        }

        @Test
        @DisplayName("tolerate beside a declared threshold is refused")
        void tolerateWithThreshold() {
            assertRefused(MINIMAL.replace("threshold: 0.95", "threshold: 0.95\n    tolerate: 0.9"),
                    "no baseline claim to protect");
        }

        @Test
        @DisplayName("a per-criterion confidence beside a declared threshold is refused")
        void confidenceWithThreshold() {
            assertRefused(MINIMAL.replace("threshold: 0.95", "threshold: 0.95\n    confidence: 0.99"),
                    "belongs to an empirical criterion");
        }

        @Test
        @DisplayName("an unknown provenance origin is refused — the set is closed")
        void thresholdOriginVocabulary() {
            assertRefused(
                    MINIMAL.replace("threshold: 0.95", "threshold: 0.95\n    threshold-origin: contract"),
                    "provenance category");
        }

        @Test
        @DisplayName("a criterion without any form of its own is refused")
        void criterionWithoutForm() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    criteria:
                      - name: bare
                        threshold: 0.9
                    inputs: ["Alice"]
                    """, "declares no postcondition form");
        }

        @Test
        @DisplayName("duplicate criterion names are refused")
        void duplicateNames() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    criteria:
                      - { name: twin, threshold: 0.9, contains: "a" }
                      - { name: twin, threshold: 0.8, contains: "b" }
                    inputs: ["Alice"]
                    """, "criterion names must be unique");
        }

        @Test
        @DisplayName("check-level qualifiers do not belong on the criterion")
        void misplacedQualifiers() {
            assertRefused(MINIMAL.replace("contains: \"hello\"", "contains: \"hello\"\n    in: basket"),
                    "does not belong on the criterion");
            assertRefused(MINIMAL.replace("contains: \"hello\"", "contains: \"hello\"\n    path: \"$.x\""),
                    "does not belong on the criterion");
        }

        @Test
        @DisplayName("an unknown criterion key is refused")
        void unknownCriterionKey() {
            assertRefused(MINIMAL.replace("contains: \"hello\"", "contains: \"hello\"\n    weight: 2"),
                    "unknown key `weight:`");
        }
    }

    @Nested
    @DisplayName("postcondition refusals")
    class PostconditionRefusals {

        @Test
        @DisplayName("each postcondition declares exactly one form")
        void formCardinality() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - equals: "a"
                            contains: "b"
                    inputs: ["Alice"]
                    """, "exactly one form");
        }

        @Test
        @DisplayName("a bare path check with no views to resolve against is refused naming both fixes")
        void defaultViewNoViews() {
            // The default-view amendment (2026-07-27): the shape is
            // structurally admitted; with no transforms declared there is
            // no default to resolve to, and the refusal names both fixes.
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - path: "$.items[*].name"
                            matches: '\\w'
                    inputs: ["Alice"]
                    """, "no resolvable default view");
        }

        @Test
        @DisplayName("a bare path check under several transforms with no parses anchor is refused")
        void defaultViewUnresolvable() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                      markup: xml
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - path: "$.items[*].name"
                            matches: '\\w'
                    inputs: ["Alice"]
                    """, "declare a single `parses: <view>`");
        }

        @Test
        @DisplayName("a bare path check resolves to the criterion's single parses view")
        void defaultViewParsesAnchor() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                      markup: xml
                    criteria:
                      - threshold: 0.9
                        parses: doc
                        postconditions:
                          - path: "$.items[*].name"
                            matches: '\\w'
                    inputs: ["Alice"]
                    """);
            assertThat(declaration.criteria().get(0).forms())
                    .filteredOn(form -> form.path() != null)
                    .allSatisfy(form -> assertThat(form.view()).isEqualTo("doc"));
        }

        @Test
        @DisplayName("a bare path check resolves to the sole declared transform")
        void defaultViewSoleTransform() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - path: "$.items[*].name"
                            matches: '\\w'
                    inputs: ["Alice"]
                    """);
            assertThat(declaration.criteria().get(0).forms().get(0).view()).isEqualTo("doc");
        }

        @Test
        @DisplayName("several parses forms resolve no anchor and fall through to the sole transform")
        void defaultViewMultiParsesFallsThrough() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - parses: doc
                          - parses: doc
                          - path: "$.items[*].name"
                            matches: '\\w'
                    inputs: ["Alice"]
                    """);
            assertThat(declaration.criteria().get(0).forms().get(2).view()).isEqualTo("doc");
        }

        @Test
        @DisplayName("an explicit in: always wins over the resolvable default")
        void defaultViewExplicitInWins() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                      markup: xml
                    criteria:
                      - threshold: 0.9
                        parses: doc
                        postconditions:
                          - in: markup
                            path: "//name"
                            matches: '\\w'
                    inputs: ["Alice"]
                    """);
            assertThat(declaration.criteria().get(0).forms())
                    .filteredOn(form -> form.path() != null)
                    .allSatisfy(form -> assertThat(form.view()).isEqualTo("markup"));
        }

        @Test
        @DisplayName("a path can never target raw — explicitly or by default")
        void pathCannotTargetRaw() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - in: raw
                            path: "$.items[*].name"
                            matches: '\\w'
                    inputs: ["Alice"]
                    """, "`path:` cannot target `raw`");
        }

        @Test
        @DisplayName("per-input expected entries resolve through the same default")
        void defaultViewInExpected() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                    criteria:
                      - threshold: 0.9
                        parses: doc
                    inputs:
                      - input: "Alice"
                        expected:
                          - path: "$.name"
                            equals: "Alice"
                    """);
            assertThat(declaration.inputs().get(0).expected().get(0).view()).isEqualTo("doc");
        }

        @Test
        @DisplayName("path on a form outside the path-capable vocabulary is refused")
        void pathOnNonStringForm() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      basket: json
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - in: basket
                            path: "$.items"
                            satisfies: looks-right
                    inputs: ["Alice"]
                    """, "string and value-comparison forms only");
        }

        @Test
        @DisplayName("a subject naming an undeclared view is refused naming the declared ones")
        void undeclaredView() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - in: basket
                            contains: "milk"
                    inputs: ["Alice"]
                    """, "names an undeclared view");
        }

        @Test
        @DisplayName("parses takes no subject qualifier")
        void parsesWithIn() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      basket: json
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - in: basket
                            parses: basket
                    inputs: ["Alice"]
                    """, "takes no `in:`");
        }

        @Test
        @DisplayName("parses references a declared view")
        void parsesUndeclaredView() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - parses: basket
                    inputs: ["Alice"]
                    """, "`parses:` references a declared view");
        }

        @Test
        @DisplayName("form arguments are type-checked at parse")
        void formArgumentTypes() {
            assertRefused(MINIMAL.replace("contains: \"hello\"", "equals: 6"), "`equals:` takes a string");
            assertRefused(MINIMAL.replace("contains: \"hello\"", "one-of: []"),
                    "`one-of:` takes a non-empty list of strings");
        }

        @Test
        @DisplayName("an unknown form is refused")
        void unknownForm() {
            assertRefused(MINIMAL.replace("contains: \"hello\"", "postconditions: [{ resembles: \"x\" }]"),
                    "unknown postcondition form `resembles`");
        }
    }

    @Nested
    @DisplayName("value-comparison forms")
    class ValueComparisonForms {

        @Test
        @DisplayName("the scalar value-comparison vocabulary parses, per input too")
        void scalarForms() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: quote-service-extracts-exact-values
                    service: quote-service
                    transforms:
                      quote: json
                    criteria:
                      - name: extracted-values-match-the-document
                        threshold: 0.95
                        not-equals: "ERROR"
                        postconditions:
                          - in: quote
                            path: "$.premium"
                            eq: 2637.80
                          - in: quote
                            path: "$.excess"
                            eq: "500.00"
                          - in: quote
                            path: "$.instalment-fee"
                            ne: 0
                          - in: quote
                            path: "$.items[*].price"
                            ge: 0
                          - in: quote
                            path: "$.tax-rate"
                            lt: "0.2"
                          - in: quote
                            path: "$.term-months"
                            gt: 0
                          - in: quote
                            path: "$.instalments"
                            le: 12
                          - in: quote
                            path: "$.holder"
                            equals-ci: "Frau  Beispiel"
                          - in: quote
                            path: "$.status"
                            not-equals: "declined"
                          - in: quote
                            path: "$.cancellation-date"
                            is-null: true
                    inputs:
                      - "quote the sample policy"
                      - input: "quote the premium-only policy"
                        expected:
                          - in: quote
                            path: "$.premium"
                            eq: "1049.10"
                    """);
            var forms = declaration.criteria().get(0).forms();
            assertThat(forms).extracting(f -> f.form()).containsExactly(
                    PostconditionForm.NOT_EQUALS,
                    PostconditionForm.EQ, PostconditionForm.EQ, PostconditionForm.NE,
                    PostconditionForm.GE, PostconditionForm.LT, PostconditionForm.GT,
                    PostconditionForm.LE, PostconditionForm.EQUALS_CI,
                    PostconditionForm.NOT_EQUALS, PostconditionForm.IS_NULL);
            assertThat(forms.get(0).view()).isEqualTo("raw");
            assertThat(declaration.inputs().get(1).expected().get(0).form())
                    .isEqualTo(PostconditionForm.EQ);
        }

        @Test
        @DisplayName("the set forms and the boolean form parse, per input too")
        void setAndBooleanForms() {
            ContractDeclaration declaration = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: annotator-returns-the-gold-set
                    service: buildings-annotator
                    transforms:
                      doc: json
                    criteria:
                      - name: extracted-sets-match-the-document
                        threshold: 0.9
                        postconditions:
                          - in: doc
                            path: "$.buildings[*].name"
                            equals-set: ["Hauptgebäude", "Nebengebäude", "Nebengebäude"]
                          - in: doc
                            path: "$.rents[*].amount"
                            contains-set: [1200, 950.50]
                          - in: doc
                            path: "$.rents[*].amount"
                            count-equals: 2
                          - in: doc
                            path: "$.buildings[0].isIncluded"
                            is: true
                    inputs:
                      - "annotate the sample lease"
                      - input: "annotate the two-tenant lease"
                        expected:
                          - in: doc
                            path: "$.tenants[*].name"
                            contains-set: ["Muster AG"]
                    """);
            var forms = declaration.criteria().get(0).forms();
            assertThat(forms).extracting(f -> f.form()).containsExactly(
                    PostconditionForm.EQUALS_SET, PostconditionForm.CONTAINS_SET,
                    PostconditionForm.COUNT_EQUALS, PostconditionForm.IS);
            assertThat(forms.get(3).argument()).isEqualTo(Boolean.TRUE);
        }

        @Test
        @DisplayName("a malformed numeric operand is refused")
        void valueOperandMalformed() {
            assertRefused(withQuoteForm("eq: \"twelve\""),
                    "`eq:` takes a number or a numeric string");
        }

        @Test
        @DisplayName("is-null takes the literal true and nothing else")
        void isNullOperand() {
            assertRefused(withQuoteForm("is-null: false"), "the negation is not offered");
        }

        @Test
        @DisplayName("is takes a boolean operand and nothing else")
        void isOperandNotBoolean() {
            assertRefused(withQuoteForm("is: \"true\""), "`is:` takes a boolean");
        }

        @Test
        @DisplayName("a set form without a declared view and path is refused")
        void setFormWithoutPath() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - in: doc
                            equals-set: ["a", "b"]
                    inputs: ["Alice"]
                    """, "requires a `path:` under a declared view");
        }

        @Test
        @DisplayName("a set form's operand lists at least one scalar element")
        void setOperandEmpty() {
            assertRefused(withQuoteForm("contains-set: []"),
                    "non-empty list of scalar values");
        }

        @Test
        @DisplayName("count-equals takes a non-negative integer")
        void countEqualsOperand() {
            assertRefused(withQuoteForm("count-equals: -1"),
                    "`count-equals:` takes a non-negative integer");
            assertRefused(withQuoteForm("count-equals: 2.5"),
                    "`count-equals:` takes a non-negative integer");
        }

        @Test
        @DisplayName("the intuitive-but-refused spellings name the intended form")
        void guidingRefusals() {
            assertRefused(MINIMAL.replace("contains: \"hello\"", "equals: true"),
                    "`is: true` / `is: false`");
            assertRefused(MINIMAL.replace("contains: \"hello\"", "equals: null"),
                    "a null expectation is `is-null: true`");
        }

        private static String withQuoteForm(String form) {
            return """
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - in: doc
                            path: "$.value"
                            %s
                    inputs: ["Alice"]
                    """.formatted(form);
        }
    }

    @Nested
    @DisplayName("graded set claim")
    class GradedSetClaim {

        @Test
        @DisplayName("the composite form parses to its normalised declaration")
        void parsesAndNormalises() {
            java.io.PrintStream stderr = System.err;
            var captured = new java.io.ByteArrayOutputStream();
            SetOfDeclaration claim;
            try {
                System.setErr(new java.io.PrintStream(captured));
                ContractDeclaration declaration = ContractParser.parse(withDocForm("""
                        set-of:
                              required: ["Hauptgebäude"]
                              optional: ["Nebengebäude", "Anbau", "Nebengebäude"]
                              min-present: "50%"
                        """));
                claim = (SetOfDeclaration) declaration.criteria().get(0)
                        .forms().get(0).argument();
            } finally {
                System.setErr(stderr);
            }
            assertThat(claim.required()).containsExactly("Hauptgebäude");
            // Membership semantics: the duplicate collapses to one entry —
            // with a console warning, never a refusal.
            assertThat(claim.optional()).containsExactly("Nebengebäude", "Anbau");
            assertThat(captured.toString())
                    .contains("warning:")
                    .contains("more than once");
            // "50%" of 2 distinct optional members, by floor.
            assertThat(claim.minPresent()).isEqualTo(1);
            // Omission keeps the strictest reading.
            assertThat(claim.refuseExtras()).isTrue();
        }

        @Test
        @DisplayName("a shared member is a contradiction, refused by name")
        void listsOverlap() {
            assertRefused(withDocForm("""
                    set-of:
                          required: ["Hauptgebäude"]
                          optional: ["Hauptgebäude", "Anbau"]
                    """), "appears in both `required:` and `optional:`");
        }

        @Test
        @DisplayName("an unsatisfiable or saturated min-present floor is refused")
        void minPresentBounds() {
            assertRefused(withDocForm("""
                    set-of:
                          required: ["Hauptgebäude"]
                          optional: ["Nebengebäude", "Anbau"]
                          min-present: 3
                    """), "exceeds the `optional:` list's distinct size");
            assertRefused(withDocForm("""
                    set-of:
                          required: ["Hauptgebäude"]
                          optional: ["Nebengebäude", "Anbau"]
                          min-present: 2
                    """), "every optional member is required; move them to `required:`");
        }

        @Test
        @DisplayName("a malformed min-present is refused — a bare fraction is never guessed at")
        void minPresentMalformed() {
            assertRefused(withDocForm("""
                    set-of:
                          required: ["Hauptgebäude"]
                          optional: ["Nebengebäude", "Anbau"]
                          min-present: 0.8
                    """), "a bare fraction is never guessed at");
            assertRefused(withDocForm("""
                    set-of:
                          required: ["Hauptgebäude"]
                          optional: ["Nebengebäude", "Anbau"]
                          min-present: -1
                    """), "non-negative whole count");
        }

        @Test
        @DisplayName("a spelling a sharper form owns is refused naming that form")
        void sharperFormRefusals() {
            assertRefused(withDocForm("""
                    set-of:
                          required: ["Hauptgebäude"]
                    """), "states `equals-set:` — say that");
            assertRefused(withDocForm("""
                    set-of:
                          required: ["Hauptgebäude"]
                          refuse-extras: false
                    """), "states `contains-set:` — say that");
        }

        @Test
        @DisplayName("a vacuous or malformed composite is refused")
        void structuralRefusals() {
            assertRefused(withDocForm("set-of: []"), "`set-of:` takes a mapping");
            assertRefused(withDocForm("""
                    set-of:
                          min-present: 1
                    """), "`set-of:` states nothing");
            assertRefused(withDocForm("""
                    set-of:
                          required: ["Hauptgebäude"]
                          optional: ["Anbau"]
                          members: ["x"]
                    """), "unknown key `members:`");
            assertRefused(withDocForm("""
                    set-of:
                          required: []
                          optional: ["Anbau"]
                    """), "`required:` takes a non-empty list of scalar values");
            assertRefused(withDocForm("""
                    set-of:
                          required: ["Hauptgebäude"]
                          optional: ["Anbau"]
                          refuse-extras: "yes"
                    """), "`refuse-extras:` takes a boolean");
        }

        /**
         * The minimal contract around one postcondition form. A composite
         * form spans lines; continuation lines are re-indented as direct
         * sub-keys of the form key, whatever their spelling here.
         */
        private static String withDocForm(String form) {
            String[] lines = form.strip().split("\n");
            StringBuilder block = new StringBuilder(lines[0].strip());
            for (int i = 1; i < lines.length; i++) {
                block.append("\n          ").append(lines[i].strip());
            }
            return """
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      doc: json
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - in: doc
                            path: "$.buildings[*].name"
                            %s
                    inputs: ["Alice"]
                    """.formatted(block.toString());
        }
    }

    @Nested
    @DisplayName("named path anchors")
    class NamedPathAnchors {

        private Path writeTree(Path directory) throws IOException {
            Files.createDirectories(directory.resolve("shared"));
            Files.writeString(directory.resolve("shared/note.txt"), "the note");
            Path contract = directory.resolve("contract.yaml");
            Files.writeString(contract, """
                    format: mavai-contract/1
                    contract: reads-the-corpus
                    service: reader
                    roots:
                      corpus: ./shared
                    criteria:
                      - threshold: 0.9
                        matches: '\\w'
                    inputs:
                      - - text: { file: "@corpus/note.txt" }
                    """);
            return contract;
        }

        @Test
        @DisplayName("a root reference reads through the anchor")
        void rootReferenceReads(@TempDir Path directory) throws IOException {
            ContractDeclaration declaration = ContractParser.parse(
                    Files.readString(writeTree(directory)), directory.resolve("contract.yaml"));
            assertThat(declaration.inputs().get(0).value()).isEqualTo("the note");
        }

        @Test
        @DisplayName("a literal @-filename is spelled ./@")
        void literalAtFilename(@TempDir Path directory) throws IOException {
            Files.writeString(directory.resolve("@note.txt"), "at-note");
            Path contract = directory.resolve("contract.yaml");
            Files.writeString(contract, """
                    format: mavai-contract/1
                    contract: c
                    service: s
                    criteria:
                      - threshold: 0.9
                        matches: '\\w'
                    inputs:
                      - - text: { file: "./@note.txt" }
                    """);
            ContractDeclaration declaration =
                    ContractParser.parse(Files.readString(contract), contract);
            assertThat(declaration.inputs().get(0).value()).isEqualTo("at-note");
        }

        @Test
        @DisplayName("a reference climbing out of its root is refused")
        void escapeRefused(@TempDir Path directory) throws IOException {
            Path contract = writeTree(directory);
            Files.writeString(directory.resolve("secret.txt"), "outside");
            String text = Files.readString(contract)
                    .replace("@corpus/note.txt", "@corpus/../secret.txt");
            assertThatThrownBy(() -> ContractParser.parse(text, contract))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("escapes its root");
        }

        @Test
        @DisplayName("the property override wins and must resolve to a directory")
        void overridePrecedence(@TempDir Path directory) throws IOException {
            Path contract = writeTree(directory);
            Path copy = directory.resolve("detached");
            Files.createDirectories(copy);
            Files.writeString(copy.resolve("note.txt"), "the note");
            System.setProperty("mavai.root.corpus", copy.toString());
            try {
                ContractDeclaration declaration =
                        ContractParser.parse(Files.readString(contract), contract);
                // Identity is content-borne: the override points at a copy,
                // and the input value is byte-identical.
                assertThat(declaration.inputs().get(0).value()).isEqualTo("the note");

                System.setProperty("mavai.root.corpus",
                        directory.resolve("missing").toString());
                assertThatThrownBy(() -> ContractParser.parse(Files.readString(contract), contract))
                        .isInstanceOf(ContractConfigurationException.class)
                        .hasMessageContaining("not an existing directory")
                        .hasMessageContaining("MAVAI_ROOT_CORPUS");
            } finally {
                System.clearProperty("mavai.root.corpus");
            }
        }

        @Test
        @DisplayName("an ambient override naming no declared root is ignored")
        void ambientOverrideIgnored(@TempDir Path directory) throws IOException {
            System.setProperty("mavai.root.elsewhere", "/nowhere/at/all");
            try {
                ContractDeclaration declaration = ContractParser.parse(
                        Files.readString(writeTree(directory)),
                        directory.resolve("contract.yaml"));
                assertThat(declaration.inputs().get(0).value()).isEqualTo("the note");
            } finally {
                System.clearProperty("mavai.root.elsewhere");
            }
        }

        @Test
        @DisplayName("a relocated contract and corpus read identical content")
        void relocationPreservesContent(@TempDir Path first, @TempDir Path second)
                throws IOException {
            ContractDeclaration a = ContractParser.parse(
                    Files.readString(writeTree(first)), first.resolve("contract.yaml"));
            ContractDeclaration b = ContractParser.parse(
                    Files.readString(writeTree(second)), second.resolve("contract.yaml"));
            // A file-sourced input contributes its content, never its path
            // — the two locations produce byte-identical input values, so
            // every content-derived identity downstream agrees.
            assertThat(a.inputs().get(0).value()).isEqualTo(b.inputs().get(0).value());
        }
    }

    @Nested
    @DisplayName("transform refusals")
    class TransformRefusals {

        @Test
        @DisplayName("declaring the reserved raw view is refused")
        void rawViewDeclared() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      raw: json
                    criteria: [{ threshold: 0.9, contains: "ok" }]
                    inputs: ["Alice"]
                    """, "reserved name of the untransformed response");
        }
    }

    @Nested
    @DisplayName("input refusals")
    class InputRefusals {

        @Test
        @DisplayName("an empty input list is refused")
        void inputsEmpty() {
            assertRefused(MINIMAL.replaceFirst("(?s)inputs:.*", "inputs: []\n"),
                    "`inputs:` must be a non-empty list");
        }

        @Test
        @DisplayName("a list mixing scalars and parts is refused")
        void mixedList() {
            assertRefused(MINIMAL.replace("- \"Alice\"", "- [\"a scalar\", { image: ./x.png }]"),
                    "not a mix");
        }

        @Test
        @DisplayName("an unknown input part is refused")
        void unknownPart() {
            assertRefused(MINIMAL.replace("- \"Alice\"", "- [{ video: ./clip.mp4 }]"),
                    "unknown input part `video:`");
        }

        @Test
        @DisplayName("an expectations entry is exactly input plus expected")
        void expectationEntryShape() {
            assertRefused(MINIMAL.replace("- \"Alice\"",
                    "- { input: \"Alice\", expected: { contains: \"ok\" }, note: extra }"),
                    "single-key mapping");
        }

        @Test
        @DisplayName("parses inside per-input expectations is refused — a criterion-level form")
        void parsesInExpected() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    transforms:
                      basket: json
                    criteria: [{ threshold: 0.9, contains: "ok" }]
                    inputs:
                      - input: "Alice"
                        expected:
                          - parses: basket
                    """, "criterion-level form");
        }

        @Test
        @DisplayName("per-input expectations require exactly one criterion")
        void expectationsRequireSingleCriterion() {
            assertRefused("""
                    format: mavai-contract/1
                    contract: c
                    service: s
                    criteria:
                      - { name: first, threshold: 0.9, contains: "ok" }
                      - { name: second, threshold: 0.8, matches: '\\w' }
                    inputs:
                      - input: "Alice"
                        expected: { contains: "ok" }
                    """, "exactly one criteria entry");
        }

        @Test
        @DisplayName("a file-sourced part with no disk location to resolve against is refused")
        void filePartWithoutBase() {
            assertRefused(MINIMAL.replace("- \"Alice\"", "- [{ audio: ./clip.m4a }]"),
                    "needs a contract loaded from disk");
        }

        @Test
        @DisplayName("an unreadable input file is refused at load")
        void unreadableFile(@TempDir Path directory) throws IOException {
            Path contract = directory.resolve("contract.yaml");
            Files.writeString(contract, MINIMAL.replace("- \"Alice\"", "- [{ audio: ./missing.m4a }]"));
            assertThatThrownBy(() -> ContractParser.load(contract))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("cannot read input file");
        }
    }

    @Nested
    @DisplayName("latency refusals")
    class LatencyRefusals {

        private String withLatency(String block) {
            return MINIMAL.replace("criteria:", block + "criteria:");
        }

        @Test
        @DisplayName("contradictory shapes are refused")
        void shapeContradiction() {
            assertRefused(withLatency("latency:\n  p95: 500\n  empirical: [p99]\n"), "contradictory");
        }

        @Test
        @DisplayName("a bound-less block is refused")
        void withoutBounds() {
            assertRefused(withLatency("latency:\n  confidence: 0.9\n"), "declares no bounds");
        }

        @Test
        @DisplayName("a non-positive ceiling is refused")
        void ceilingNotPositive() {
            assertRefused(withLatency("latency:\n  p95: 0\n"),
                    "positive whole number of milliseconds");
        }

        @Test
        @DisplayName("an unknown percentile is refused")
        void percentileVocabulary() {
            assertRefused(withLatency("latency:\n  empirical: [p42]\n"), "unknown percentile");
        }

        @Test
        @DisplayName("decreasing ceilings are refused")
        void decreasingCeilings() {
            assertRefused(withLatency("latency:\n  p50: 1000\n  p95: 500\n"), "non-decreasing");
        }

        @Test
        @DisplayName("the latency provenance origin set is closed")
        void latencyOriginVocabulary() {
            assertRefused(withLatency("latency:\n  p95: 500\n  threshold-origin: contract\n"),
                    "provenance category");
        }
    }

    @Nested
    @DisplayName("judged postconditions")
    class JudgedPostconditions {

        private static String judged(String criteria, String inputs) {
            return "format: mavai-contract/1\n"
                    + "contract: advice-is-safe\n"
                    + "service: advice-agent\n"
                    + "criteria:\n"
                    + criteria.stripTrailing().indent(2)
                    + "inputs:\n"
                    + inputs.stripTrailing().indent(2);
        }

        @Test
        @DisplayName("judge: on a criterion names its judge and judges the raw response")
        void criterionLevelJudge() {
            ContractDeclaration contract = ContractParser.parse(judged(
                    "- { threshold: 0.9, judge: safe-advice }",
                    "- \"Can I take ibuprofen with my blood thinner?\""));

            assertThat(contract.criteria().get(0).forms()).singleElement().satisfies(form -> {
                assertThat(form.form()).isEqualTo(PostconditionForm.JUDGE);
                assertThat(form.form().judged()).isTrue();
                assertThat(form.argument()).isEqualTo("safe-advice");
                assertThat(form.view()).isEqualTo("raw");
                assertThat(form.rubric()).isNull();
            });
        }

        @Test
        @DisplayName("postconditions keep their declared order, judges among the other checks")
        void declaredOrderIsKept() {
            ContractDeclaration contract = ContractParser.parse(judged("""
                    - threshold: 0.9
                      postconditions:
                        - contains: "aspirin"
                        - judge: safe-advice
                        - judge: plain-language
                          optional: true
                    """, "- \"Can children take aspirin?\""));

            assertThat(contract.criteria().get(0).forms())
                    .extracting(form -> form.form().key() + ":" + form.argument())
                    .containsExactly("contains:aspirin", "judge:safe-advice", "judge:plain-language");
            assertThat(contract.criteria().get(0).forms().get(2).optional()).isTrue();
        }

        @Test
        @DisplayName("judge: takes path: and judges the selection of the resolved view")
        void judgeWithPath() {
            ContractDeclaration contract = ContractParser.parse("""
                    format: mavai-contract/1
                    contract: advice-is-safe
                    service: advice-agent
                    transforms: { reply: json }
                    criteria:
                      - threshold: 0.9
                        postconditions:
                          - judge: safe-advice
                            path: $.advice
                    inputs: ["Can children take aspirin?"]
                    """);

            assertThat(contract.criteria().get(0).forms()).singleElement().satisfies(form -> {
                assertThat(form.view()).isEqualTo("reply");
                assertThat(form.path()).isEqualTo("$.advice");
            });
        }

        @Test
        @DisplayName("rubric: beside judge: under an input is read inline and from a file")
        void rubricUnderAnInput(@TempDir Path directory) throws IOException {
            Files.writeString(directory.resolve("aspirin.md"), "Not under 16.\n");
            Path file = directory.resolve("contract.yaml");
            Files.writeString(file, judged("- { threshold: 0.95, contains: \"a\" }", """
                    - input: "How much paracetamol can an adult take in a day?"
                      expected:
                        - contains: "4"
                        - judge: equivalent
                          rubric: "At most 4 g in 24 hours."
                    - input: "Can children take aspirin?"
                      expected: { judge: equivalent, rubric: { file: ./aspirin.md } }
                    - "What is paracetamol?"
                    """));

            ContractDeclaration contract = ContractParser.parse(Files.readString(file), file);

            List<InputDeclaration> inputs = contract.inputs();
            assertThat(inputs.get(0).expected().get(0).rubric()).isNull();
            assertThat(inputs.get(0).expected().get(1).rubric()).isEqualTo("At most 4 g in 24 hours.");
            assertThat(inputs.get(1).expected().get(0).rubric()).isEqualTo("Not under 16.\n");
            assertThat(inputs.get(2).hasExpectations()).isFalse();
        }

        @Test
        @DisplayName("rubric: without judge: is refused")
        void rubricWithoutJudge() {
            assertRefused(judged("- { threshold: 0.9, contains: \"a\" }", """
                    - input: "Can children take aspirin?"
                      expected: { contains: "16", rubric: "Not under 16." }
                    """), "`rubric:` is an operand of `judge:`");
        }

        @Test
        @DisplayName("rubric: on a criterion entry is refused — a rubric belongs to one input")
        void rubricOnTheCriterion() {
            assertRefused(judged(
                    "- { threshold: 0.9, judge: safe-advice, rubric: \"Must warn.\" }",
                    "- \"Can I take ibuprofen with my blood thinner?\""),
                    "refused at criterion level");
        }

        @Test
        @DisplayName("rubric: in a criterion's postconditions list is refused the same way")
        void rubricInThePostconditionsList() {
            assertRefused(judged("""
                    - threshold: 0.9
                      postconditions:
                        - judge: safe-advice
                          rubric: "Must warn about bleeding risk."
                    """, "- \"Can I take ibuprofen with my blood thinner?\""),
                    "refused at criterion level");
        }

        @Test
        @DisplayName("an empty rubric, and one that is neither text nor a file reference, are refused")
        void malformedRubric() {
            String criteria = "- { threshold: 0.9, contains: \"a\" }";
            assertRefused(judged(criteria, """
                    - input: "Can children take aspirin?"
                      expected: { judge: equivalent, rubric: "" }
                    """), "`rubric:` is non-empty text or `{file: <path>}`");
            assertRefused(judged(criteria, """
                    - input: "Can children take aspirin?"
                      expected: { judge: equivalent, rubric: [a, b] }
                    """), "`rubric:` is non-empty text or `{file: <path>}`");
        }

        @Test
        @DisplayName("judge: beside a second form in one entry is refused — one entry, one form")
        void judgeBesideASecondForm() {
            assertRefused(judged("""
                    - threshold: 0.9
                      postconditions:
                        - judge: safe-advice
                          contains: "4"
                    """, "- \"How much paracetamol can an adult take in a day?\""),
                    "exactly one form");
        }

        @Test
        @DisplayName("judge: takes a service name, nothing else")
        void judgeOperand() {
            assertRefused(judged("- { threshold: 0.9, judge: true }", "- \"Hello\""),
                    "`judge:` names a service of type `language-model-judge`");
            assertRefused(judged("- { threshold: 0.9, judge: \"\" }", "- \"Hello\""),
                    "`judge:` names a service of type `language-model-judge`");
        }

        @Test
        @DisplayName("a judged form beside an input with a media part is refused")
        void mediaInput(@TempDir Path directory) throws IOException {
            Files.write(directory.resolve("swatch.png"), new byte[] {1, 2, 3});
            Path file = directory.resolve("contract.yaml");
            Files.writeString(file, judged("- { threshold: 0.9, judge: safe-advice }", """
                    - "Is paracetamol safe with alcohol?"
                    - - text: "Is the medicine in this picture safe with alcohol?"
                      - image: ./swatch.png
                    """));
            String text = Files.readString(file);

            assertThatThrownBy(() -> ContractParser.parse(text, file))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("inputs entry 2 has a media part")
                    .hasMessageContaining("judges take text inputs in this version");
        }

        @Test
        @DisplayName("a media input with no judged form in the contract still loads")
        void mediaInputWithoutAJudge(@TempDir Path directory) throws IOException {
            Files.write(directory.resolve("swatch.png"), new byte[] {1, 2, 3});
            Path file = directory.resolve("contract.yaml");
            Files.writeString(file, judged("- { threshold: 0.9, contains: \"a\" }", """
                    - - text: "What colour dominates this image?"
                      - image: ./swatch.png
                    """));

            assertThat(ContractParser.parse(Files.readString(file), file).inputs()).hasSize(1);
        }
    }
}
