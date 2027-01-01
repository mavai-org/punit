package org.mavai.punit.lm.mockserver.decision;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.punit.api.spec.FactorsStepper;
import org.mavai.punit.api.spec.NextFactor;
import org.mavai.punit.decl.BindingFactory;
import org.mavai.punit.decl.Stepper;
import org.mavai.punit.internal.reporting.VerdictSinkBus;
import org.mavai.punit.lm.mockserver.MockLmServer;
import org.mavai.punit.runtime.PUnit;

/** Public Java consumer of the two shared museum declarations, against the released loopback server. */
class MuseumDecisionJudgeTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MODEL = "mock/museum-v1";
    private static final String REVISION = "sha256:" + "a".repeat(64);
    @TempDir Path temp;

    public static class Desk {
        static List<String> tickets = List.of();
        private final AtomicInteger counter = new AtomicInteger();

        @BindingFactory("fixture-desk")
        public Function<String, String> desk(double precision) {
            return input -> tickets.isEmpty()
                    ? input.startsWith("Wann") ? "Heute um \"sechs\".\nÀ bientôt!" : "Every Monday."
                    : "script-" + tickets.get(counter.getAndIncrement() % tickets.size());
        }

        @Stepper("sweep")
        public FactorsStepper<Map<String, Object>> sweep() {
            return (current, history) -> ((Number) current.get("precision")).intValue() == 0
                    ? NextFactor.next(Map.of("precision", 1.0)) : NextFactor.stop();
        }
    }

    private static JsonNode oracle(String name) throws Exception {
        try (var in = MuseumDecisionJudgeTest.class.getResourceAsStream("/decision-judge/" + name + ".json")) {
            return JSON.readTree(in);
        }
    }

    private static Map<String, Object> rule(String pattern, String label) {
        boolean tie = label.equals("tie");
        Map<String, Double> probabilities = new LinkedHashMap<>();
        for (String key : List.of("pass", "fail", "cannot-judge")) {
            probabilities.put(key, tie && !key.equals("cannot-judge") ? 0.45 : key.equals(label) ? 0.8 : 0.1);
        }
        var answer = Map.of("type", "choice", "choice", tie ? "fail" : label,
                "probabilities", probabilities, "confidence", tie ? 0.45 : 0.8);
        return Map.of("when", Map.of("user-matches", pattern),
                "answer", Map.of("json", Map.of("agreement", answer)));
    }

    private Path scenario() throws Exception {
        var rules = new ArrayList<Map<String,Object>>();
        for (JsonNode vector : oracle("check-order")) {
            var criteria = vector.get("criteria");
            for (int i = 0; i < criteria.size(); i++) {
                var checks = criteria.get(i).get("checks");
                for (int j = 0; j < checks.size(); j++) {
                    var check = checks.get(j);
                    if (check.get("judge").isNull()) continue;
                    String outcome = check.get("outcome").asText();
                    rules.add(rule(rubric(vector, check, i, j), outcome.equals("undecided") ? "cannot-judge" : outcome));
                }
            }
        }
        for (String label : List.of("pass", "fail", "tie")) rules.add(rule("script-" + label, label));
        rules.add(rule("Wann", "pass"));
        rules.add(rule("Monday", "fail"));
        Path config = temp.resolve("mock.json");
        JSON.writeValue(config.toFile(), Map.of("format","mavai-mock-lm/1","models",Map.of(MODEL, Map.of("rules",rules),
                "mock/clarity", Map.of("rules",List.of(Map.of("answer",Map.of("json",
                        Map.of("verdict","fail","reasoning","The wording is unclear."))))))));
        return config;
    }

    private static String rubric(JsonNode vector, JsonNode check, int i, int j) {
        return vector.get("id").asText() + ":" + check.get("source").asText() + ":" + i + ":" + j;
    }

    private void verifyOrder(Path services, MockLmServer server, Path baselineDir) throws Exception {
        for (JsonNode vector : oracle("check-order")) {
            String id = vector.get("id").asText();
            int offset = server.requests(MODEL).size();
            PUnit.declared(id).bindings(Desk.class).services(services).samples(1).measure();
            var packets = server.requests(MODEL);
            var expectedRubrics = new ArrayList<String>();
            try (var files = Files.list(baselineDir)) {
                Path record = files.filter(f -> f.getFileName().toString().startsWith(id + ".")).findFirst().orElseThrow();
                var measured = new org.mavai.punit.internal.engine.baseline.BaselineReader().read(record);
                var rates = (org.mavai.punit.api.spec.PerCriterionPassRateStatistics)
                        measured.statisticsByCriterionName().get("bernoulli-pass-rate");
                for (int i = 0; i < vector.get("criteria").size(); i++) {
                    var criterion = vector.get("criteria").get(i);
                    var rate = rates.byCriterion().get("criterion-" + i);
                    String actual = rate.undecided() == 1 ? "undecided" : rate.observedPassRate() == 1.0 ? "pass" : "fail";
                    assertEquals(criterion.get("result").asText(), actual, id);
                    for (int j = 0; j < criterion.get("checks").size(); j++) {
                        var check = criterion.get("checks").get(j);
                        if (!check.get("judge").isNull() && !criterion.get("outcomes").get(j).asText().equals("skipped")) {
                            expectedRubrics.add(rubric(vector, check, i, j));
                        }
                    }
                }
            }
            List<String> seen = new ArrayList<>();
            for (var packet : packets.subList(offset, packets.size())) {
                seen.add(JSON.readTree(packet.required("state").asText()).required("rubric").asText());
            }
            assertEquals(expectedRubrics, seen, id);
        }
    }

    @Test void qualifiesAndUsesTheSameInstrumentAcrossRunModes() throws Exception {
        String binary = System.getenv().getOrDefault("MAVAI_DECISION_MOCK_BIN", "mavai-mock-lm");
        Process version = new ProcessBuilder(binary, "--version").start();
        assertEquals("mavai-mock-lm 0.2.0", new String(version.getInputStream().readAllBytes()).strip());
        assertEquals(0, version.waitFor());
        if (!Path.of(binary).isAbsolute()) {
            String command = binary;
            binary = java.util.Arrays.stream(System.getenv("PATH").split(java.io.File.pathSeparator))
                    .map(dir -> Path.of(dir, command)).filter(Files::isExecutable).findFirst().orElseThrow().toString();
        }
        var services = (ObjectNode) oracle("services");
        ((ObjectNode) services.at("/services/reference-checker/configuration")).put("model", MODEL);
        ((ObjectNode) services.required("services")).set("second-checker",
                services.at("/services/reference-checker").deepCopy());
        var clarity = ((ObjectNode) services.required("services")).putObject("clarity");
        clarity.put("type","language-model-judge").putObject("configuration")
                .put("model","mock/clarity").put("system-prompt","Assess clarity.");
        var desk = (ObjectNode) services.at("/services/museum-desk");
        desk.putObject("configuration").put("precision", 0.0);
        desk.putArray("explorations").addObject().put("precision", 1.0);
        desk.putArray("optimizations").addObject().put("id", "sweep").put("stepper", "sweep").put("max-iterations", 2);
        var servicePath = temp.resolve("services.yaml");
        JSON.writeValue(servicePath.toFile(), services);
        Path records = System.getenv("MAVAI_DECISION_RECORDS") == null ? temp
                : Files.createDirectories(Path.of(System.getenv("MAVAI_DECISION_RECORDS")));
        var previous = new LinkedHashMap<String,String>();
        try (var server = MockLmServer.start(Path.of(binary), scenario())) {
            String endpoint = URI.create(server.endpoint()).resolve("/v1/systemone").toString();
            for (var property : Map.of(
                    "mavai.llm.endpoint", server.endpoint(),
                    "mavai.llm.api-key", "loopback-only",
                    "mavai.systemone.profiles", JSON.writeValueAsString(Map.of("fixture", Map.of("url", endpoint,
                            "deployment", "local-museum", "model-revisions", Map.of(MODEL, REVISION)))),
                    "punit.baseline.dir", records.resolve("baseline").toString(),
                    "punit.explorations.outputDir", records.resolve("explore").toString(),
                    "punit.optimizations.outputDir", records.resolve("optimize").toString(),
                    "punit.report.dir", records.resolve("verdict").toString()).entrySet()) {
                previous.put(property.getKey(), System.setProperty(property.getKey(), property.getValue()));
            }
            // Bind the lazy XML sink to this test’s report directory, regardless of test order.
            VerdictSinkBus.reset();
            PUnit.declared("qualify-reference-checker").bindings(Desk.class).services(servicePath).samples(2).measure();
            var golden = oracle("requests");
            var packets = server.requests(MODEL);
            assertEquals(2, packets.size());
            for (int i = 0; i < 2; i++) {
                ObjectNode expected = golden.get(i == 0 ? 0 : 3).required("request").deepCopy();
                expected.put("model", MODEL);
                assertEquals(expected, packets.get(i));
            }
            PUnit.declared("museum-hours").bindings(Desk.class).services(servicePath).samples(2).measure();
            assertEquals(packets, server.requests(MODEL).subList(2, 4));

            verifyOrder(servicePath, server, records.resolve("baseline"));
            assertThrows(org.opentest4j.AssertionFailedError.class,
                    () -> PUnit.declared("museum-mixed-judges").bindings(Desk.class).services(servicePath)
                            .disableEarlyTermination().samples(10).assertPasses());
            try (var files = Files.list(records.resolve("verdict"))) {
                var report = files.filter(f -> f.getFileName().toString().contains("museum-mixed")).findFirst().orElseThrow();
                var xml = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report.toFile());
                var judges = xml.getElementsByTagName("judge");
                assertEquals(2, judges.getLength());
                var choice = (org.w3c.dom.Element) judges.item(0);
                var language = (org.w3c.dom.Element) judges.item(1);
                assertEquals("reference-checker", choice.getAttribute("name"));
                assertEquals(1, choice.getElementsByTagName("choice-check").getLength());
                assertEquals(0, choice.getElementsByTagName("reasoning").getLength());
                assertEquals("The wording is unclear.", language.getElementsByTagName("reasoning").item(0).getTextContent());
            }
            Desk.tickets = JSON.readerForListOf(String.class).readValue(oracle("population").required("tickets"));
            PUnit.declared("museum-hours").bindings(Desk.class).services(servicePath).samples(10).measure();
            PUnit.declared("museum-hours").bindings(Desk.class).services(servicePath).samplesPerConfig(10).explore();
            PUnit.declared("museum-hours").bindings(Desk.class).services(servicePath).samplesPerIteration(10).optimize("sweep");
            assertThrows(org.opentest4j.TestAbortedException.class, () -> PUnit.declared("museum-hours-normative")
                    .bindings(Desk.class).services(servicePath).samples(10).assertPasses());
            assertTrue(server.requests(MODEL).size() > 34);
        } finally {
            VerdictSinkBus.reset();
            Desk.tickets = List.of();
            previous.forEach((key, value) -> { if (value == null) System.clearProperty(key); else System.setProperty(key,value); });
        }
    }
}
