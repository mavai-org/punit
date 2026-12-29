package org.mavai.punit.decl.internal.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.punit.decl.BindingFactory;
import org.mavai.punit.decl.internal.parser.ContractParser;
import org.mavai.punit.internal.reporting.VerdictSinkBus;
import org.mavai.punit.report.ReportConfiguration;
import org.mavai.punit.report.VerdictXmlSink;
import org.mavai.punit.runtime.PUnit;

/** Exercises family identities and the four on-disk records through the declarative API. */
class AssessmentExchangeTest {
    @TempDir Path directory;

    static class Bindings {
        @org.mavai.punit.decl.Binding("echo-input")
        String echo(String input) {
            return input;
        }

        static boolean verdictRun;
        static int witnessCalls;
        static boolean varied;
        @org.mavai.punit.decl.Binding("witness")
        String witness(String input) {
            int index = witnessCalls++;
            String value = !varied || index == 0 ? "expected" : "🌿".repeat(300) + index;
            if (varied && index > 1) value = index + value;
            return "{\"id\":\"" + value + "\",\"private\":\"UNRELATED_FIELD\"}";
        }
        private int combined;
        @org.mavai.punit.decl.Binding("catalogue")
        String measured(String input) {
            return answer(input);
        }
        private String answer(String input) {
            if (verdictRun && input.contains("free") && ++combined > 2) return "[\"tickets\", \"hours\"]";
            return "[\"hours\"]";
        }

        @BindingFactory("local-catalogue")
        Function<String, String> catalogue(double temperature) {
            return this::answer;
        }
    }

    @Test
    void publishedIdentityVectors() throws Exception {
        Path corpus = Path.of(System.getProperty("punit.formats.dir"), "corpus");
        var identity = new ObjectMapper().readTree(corpus.resolve("bindings/identity.json").toFile());
        for (var vector : identity.get("vectors")) {
            boolean set = vector.get("kind").asText().equals("set");
            Path file = corpus.resolve(set ? "valid/contract-bound-passages.yaml" : "valid/contract-bound-visitor.yaml");
            String yaml = Files.readString(file);
            String key = set ? "passage-ids" : "reference-answer";
            ObjectMapper json = new ObjectMapper();
            var inputs = new java.util.ArrayList<>();
            for (var row : vector.get("resolvedEntries")) {
                Object operand = json.convertValue(row.get(1), Object.class);
                if (!set) {
                    Path rubric = directory.resolve(vector.get("rubricFile").asText());
                    Files.writeString(rubric, (String) operand);
                    operand = Map.of("file", rubric.getFileName().toString());
                }
                inputs.add(Map.of("input", row.get(0).asText(), "values", Map.of(key, operand)));
            }
            var contract = ContractParser.parse(yaml.substring(0, yaml.indexOf("inputs:"))
                    + "inputs: " + json.writeValueAsString(inputs), directory.resolve("contract.yaml"));
            assertThat(AssessmentIdentity.preimage(contract)).as(vector.get("name").asText())
                    .isEqualTo(vector.get("preimage").asText());
            Map<String, String> covariates = new LinkedHashMap<>();
            AssessmentIdentity.add(contract, covariates);
            assertThat(covariates).containsEntry(AssessmentIdentity.NAME, vector.get("digest").asText());
        }
    }

    @Test
    void empiricalSizingAndBoundedEvidence() throws Exception {
        String old = System.setProperty("punit.baseline.dir", directory.toString());
        Path plain = directory.resolve("plain-services.yml");
        Files.writeString(plain, "format: mavai-services/1\nservices: {spare: {type: local-catalogue, configuration: {temperature: 0.5}}}\n");
        try {
            Bindings.varied = true;
            Bindings.witnessCalls = 0;
            empirical(plain).samples(7).measure();
            Path record;
            try (var paths = Files.list(directory)) {
                record = paths.filter(path -> path.toString().endsWith(".yaml")).findFirst().orElseThrow();
            }
            String yaml = Files.readString(record);
            assertThat(yaml).doesNotContain("UNRELATED_FIELD");
            var document = (Map<?, ?>) new org.snakeyaml.engine.v2.api.Load(
                    org.snakeyaml.engine.v2.api.LoadSettings.builder().build()).loadFromString(yaml);
            var rows = ((List<?>) ((Map<?, ?>) ((Map<?, ?>) ((Map<?, ?>) document.get("criteria"))
                    .get("matches")).get("standings")).get("rows"));
            Map<?, ?> evidence = (Map<?, ?>) rows.get(1);
            assertThat(evidence.get("elided")).isEqualTo(3);
            List<?> observed = (List<?>) evidence.get("observed");
            assertThat(observed).hasSize(4);
            for (Object item : observed) {
                var value = (Map<?, ?>) item;
                assertThat(value.get("held")).isEqualTo(false);
                String text = (String) value.get("excerpt");
                assertThat(text.codePointCount(0, text.length())).isEqualTo(256);
                assertThat(text).endsWith("…");
            }
            Bindings.varied = false;
            empirical(plain).samples(200).measure();
            Bindings.witnessCalls = 0;
            empirical(plain).samples(2).assertPasses();
            assertThat(Bindings.witnessCalls).isGreaterThan(2);
            Bindings.witnessCalls = 0;
            assertThatThrownBy(() -> org.mavai.punit.decl.internal.run.changed.ChangedAssessment.run()
                    .services(plain).bindings(Bindings.class).samples(2).assertPasses())
                    .isInstanceOfAny(org.opentest4j.TestAbortedException.class, AssertionError.class);
            assertThat(Bindings.witnessCalls).isZero();
        } finally {
            Bindings.varied = false;
            if (old == null) System.clearProperty("punit.baseline.dir");
            else System.setProperty("punit.baseline.dir", old);
        }
    }

    private static PUnit.Declared empirical(Path services) {
        return PUnit.declared("empirical-assessment").services(services).bindings(Bindings.class);
    }

    @Test
    void boundSetIgnoresRepeatedMembersAndPreservesLiteralAndLegacyCounts() throws Exception {
        Path services = directory.resolve("services.yml");
        Files.writeString(services, "format: mavai-services/1\nservices: {spare: {type: local-catalogue, configuration: {temperature: 0.5}}}");
        String old = System.setProperty("punit.baseline.dir", directory.toString());
        try {
            PUnit.declared("bound-set-equality").services(services).bindings(Bindings.class).samples(8).measure();
            Path file;
            try (var paths = Files.list(directory)) {
                file = paths.filter(path -> path.toString().endsWith(".yaml")).findFirst().orElseThrow();
            }
            var document = (Map<?, ?>) new org.snakeyaml.engine.v2.api.Load(
                    org.snakeyaml.engine.v2.api.LoadSettings.builder().build()).loadFromString(Files.readString(file));
            var criteria = (Map<?, ?>) document.get("criteria");
            var standings = (Map<?, ?>) ((Map<?, ?>) criteria.get("typed-members")).get("standings");
            var rows = (List<?>) standings.get("rows");
            for (int i = 0; i < 8; i++) {
                assertThat(passCount(rows, i, "postconditions[1].equals-set")).isEqualTo(i < 3 ? 1 : 0);
            }
            assertThat(passCount(rows, 0, "postconditions[2].equals-set")).isZero();
            assertThat(passCount(rows, 1, "postconditions[2].equals-set")).isEqualTo(1);
            assertThat(passCount(rows, 0, "postconditions[3].contains-set")).isZero();
            assertThat(passCount(rows, 1, "postconditions[3].contains-set")).isEqualTo(1);
            assertThat(passCount(rows, 0, "input 0:")).isZero();
            assertThat(passCount(rows, 1, "input 1:")).isEqualTo(1);
        } finally {
            if (old == null) System.clearProperty("punit.baseline.dir");
            else System.setProperty("punit.baseline.dir", old);
        }
    }

    private static int passCount(List<?> rows, int index, String checkPrefix) {
        return rows.stream().map(row -> (Map<?, ?>) row).filter(row -> row.get("inputIndex").equals(index)
                && row.get("check").toString().startsWith(checkPrefix)).mapToInt(row -> (int) row.get("passed"))
                .findFirst().orElseThrow();
    }

    @Test
    void fingerprintsDistinguishSetAndMultisetOperationsInMixedContracts() throws Exception {
        String yaml;
        try (var resource = getClass().getResourceAsStream("bound-set-equality.yaml")) {
            yaml = new String(resource.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        String original = assessment(yaml);
        // Repeating one bound equality operand changes neither its score nor its identity.
        assertThat(assessment(yaml.replace("expected: [1, 1]", "expected: [1]"))).isEqualTo(original);
        // Literal criterion, legacy expectation and containment changes independently invalidate the baseline.
        assertThat(assessment(yaml.replace("- {path: \"$[*]\", equals-set: [1, 1]}",
                "- {path: \"$[*]\", equals-set: [1]}"))).isNotEqualTo(original);
        assertThat(assessment(yaml.replace("expected: {in: doc, path: \"$[*]\", equals-set: [1, 1]}",
                "expected: {in: doc, path: \"$[*]\", equals-set: [1]}"))).isNotEqualTo(original);
        assertThat(assessment(yaml.replace("required: [1, 1]", "required: [1]"))).isNotEqualTo(original);
        // Even a unique literal operand and its unique bound counterpart differ on repeated actual members.
        String common = """
                format: mavai-contract/1
                contract: same-input
                service: echo-input
                transforms: {doc: json}
                criteria:
                  - name: checked
                    postconditions:
                      - parses: doc
                      - {path: "$[*]", contains-set: {from-input: anchor}}
                      - {path: "$[*]", equals-set: %s}
                inputs:
                  - input: '[1, 1]'
                    values: {anchor: [1], members: [1]}
                """;
        assertThat(assessment(common.formatted("[1]"))).isNotEqualTo(assessment(common.formatted("{from-input: members}")));
    }

    private record SetIdentity(String operator, String source, String members, String digest) {}

    @Test
    void sharedSetIdentityVectors() throws Exception {
        // Retain these expected digests under the current published format pin. When the
        // newer oracle is supplied, compare the declarations against its vectors directly.
        List<SetIdentity> vectors = List.of(
                new SetIdentity("equals-set", "bound", "[\"a\"]", "05f255b5e7b51285bff1ff8f2d0e6ecc8f8edf680abf2ee79c26b57d39783701"),
                new SetIdentity("equals-set", "bound", "[\"a\", \"a\"]", "05f255b5e7b51285bff1ff8f2d0e6ecc8f8edf680abf2ee79c26b57d39783701"),
                new SetIdentity("equals-set", "literal", "[\"a\"]", "d0b953a6dc6a7aaa1a3147b7ed166967226fe26f6a5cac9b3789fecaa00c7c24"),
                new SetIdentity("equals-set", "literal", "[\"a\", \"a\"]", "01461e1216fa8349a01e899526fb980061852815b7d599d97c142a9293c207a5"),
                new SetIdentity("equals-set", "legacy", "[\"a\"]", "d0b953a6dc6a7aaa1a3147b7ed166967226fe26f6a5cac9b3789fecaa00c7c24"),
                new SetIdentity("contains-set", "bound", "[\"a\", \"a\"]", "69a989de24876bc721c0fe1a4dd5738e803b36968c2cb24ad32d578f84b33afc"),
                new SetIdentity("contains-set", "bound", "[\"a\"]", "75d8db01eb71976a475ef0629c9ea355f8f09d1110230e14aa9d0c13e2ee74aa"));
        Path shared = Path.of(System.getProperty("punit.formats.dir"), "corpus/bindings/set-equality.json");
        if (Files.isRegularFile(shared)) {
            var external = new java.util.ArrayList<SetIdentity>();
            for (var vector : new ObjectMapper().readTree(shared.toFile()).get("identity")) {
                if (vector.get("operator").asText().equals("contains-set")
                        && vector.get("comparison").asText().equals("membership")) continue;
                external.add(new SetIdentity(vector.get("operator").asText(), vector.get("source").asText(),
                        vector.get("expected").toString(), vector.get("digest").asText()));
            }
            assertThat(external).hasSameSizeAs(vectors);
            vectors = external;
        }
        for (SetIdentity vector : vectors) {
            String operand = vector.source().equals("bound") ? "{from-input: members}" : vector.members();
            String check = "{in: ids, path: '$[*]', " + vector.operator() + ": " + operand + "}";
            String yaml = """
                    format: mavai-contract/1
                    contract: matching
                    service: catalogue
                    transforms: {ids: json}
                    criteria:
                      - name: correct
                        postconditions:
                          - contains: {from-input: anchor}
                    """ + (vector.source().equals("legacy") ? "" : "      - " + check + "\n")
                    + "inputs:\n  - input: question\n    values: {anchor: a, members: " + vector.members() + "}\n"
                    + (vector.source().equals("legacy") ? "    expected: " + check + "\n" : "");
            assertThat(assessment(yaml)).as("%s %s %s", vector.operator(), vector.source(), vector.members())
                    .isEqualTo(vector.digest());
        }
    }

    private static String assessment(String yaml) {
        var profile = new LinkedHashMap<String, String>();
        AssessmentIdentity.add(ContractParser.parse(yaml), profile);
        return profile.get(AssessmentIdentity.NAME);
    }

    @Test
    void fourModes() throws Exception {
        Path services = directory.resolve("services.yaml");
        Files.writeString(services, """
                format: mavai-services/1
                services:
                  catalogue:
                    type: local-catalogue
                    configuration: {temperature: 0.5}
                    optimizations:
                      - stepper: fixed-step
                        max-iterations: 2
                """);
        Map<String, String> old = new LinkedHashMap<>();
        Map<String, String> dirs = Map.of("punit.baseline.dir", "baseline",
                "punit.explorations.outputDir", "explore", "punit.optimizations.outputDir", "optimize");
        dirs.forEach((key, name) -> old.put(key, System.setProperty(key, directory.resolve(name).toString())));
        try {
            VerdictSinkBus.register(new VerdictXmlSink(ReportConfiguration.of(directory.resolve("verdict"), true)));
            Path plain = directory.resolve("plain.yaml");
            Files.writeString(plain, "format: mavai-services/1\nservices: {spare: {type: local-catalogue, configuration: {temperature: 0.5}}}\n");
            run(plain).samples(2).measure();
            run(services).samplesPerConfig(2).explore();
            run(services).samplesPerIteration(2).optimize();
            Bindings.verdictRun = true;
            run(services).samples(200).disableEarlyTermination().assertPasses();
            for (String mode : List.of("baseline", "explore", "optimize", "verdict")) {
                boolean xml = mode.equals("verdict");
                try (var paths = Files.walk(directory.resolve(mode))) {
                    var record = paths.filter(Files::isRegularFile)
                            .filter(path -> path.toString().endsWith(xml ? ".xml" : ".yaml")).findFirst().orElseThrow();
                    assertThat(Files.readString(record)).as(mode)
                            .contains("postconditions[1].equals-set", "tickets", "expected", "observed", "hours");
                    String exchange = System.getenv("PUNIT_ASSESSMENT_EXPORT");
                    if (exchange != null) {
                        Path output = Files.createDirectories(Path.of(exchange));
                        Files.copy(record, output.resolve(mode + (xml ? ".xml" : ".yaml")), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        } finally {
            Bindings.verdictRun = false;
            VerdictSinkBus.reset();
            old.forEach((key, value) -> {
                if (value == null) System.clearProperty(key);
                else System.setProperty(key, value);
            });
        }
    }

    private static PUnit.Declared run(Path services) {
        return PUnit.declared("retrieved-passages").bindings(Bindings.class).services(services);
    }
}
