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
