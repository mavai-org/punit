package org.mavai.punit.lm;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.util.function.Function;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.punit.decl.ContractCheck;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.BindingFactory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.decl.spi.ConfiguredJudge;
import org.mavai.punit.decl.spi.JudgedExchange;

class DecisionJudgeOracleTest {
    static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    static final String REVISION = "sha256:" + "a".repeat(64);
    private final Queue<Reply> replies = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final Queue<String> packets = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private HttpServer server;
    private String oldProfile;

    record Reply(int status, String text) {}

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/v1/systemone", exchange -> {
            packets.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var reply = replies.remove();
            if (reply.status() == 0) {
                try { Thread.sleep(300); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                exchange.close();
                return;
            }
            byte[] bytes = reply.text().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        oldProfile = System.getProperty("mavai.systemone.profiles");
        profile("local-museum", REVISION);
    }

    private void profile(String deployment, String revision) throws Exception {
        var binding = new LinkedHashMap<String, Object>();
        binding.put("url", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/systemone");
        binding.put("deployment", deployment);
        if (revision != null) binding.put("model-revisions", Map.of("museum-v1", revision));
        System.setProperty("mavai.systemone.profiles", JSON.writeValueAsString(Map.of("fixture", binding)));
    }

    @AfterEach void stop() {
        server.stop(0);
        if (oldProfile == null) System.clearProperty("mavai.systemone.profiles");
        else System.setProperty("mavai.systemone.profiles", oldProfile);
    }

    static JsonNode oracle(String name) throws Exception {
        try (var in = DecisionJudgeOracleTest.class.getResourceAsStream("/decision-judge/" + name + ".json")) {
            return JSON.readTree(in);
        }
    }

    Map<String, Object> configuration() throws Exception {
        return JSON.convertValue(oracle("services").at("/services/reference-checker/configuration"),
                new TypeReference<>() {});
    }

    ConfiguredJudge judge(Map<String,Object> configuration) {
        return (ConfiguredJudge) new DecisionModelServiceType().configure("reference-checker", configuration);
    }

    JudgeRequest request(JsonNode exchange) {
        var request = JudgeRequest.of(exchange.required("input").asText(), exchange.required("response").asText());
        return exchange.has("rubric") ? request.withRubric(exchange.get("rubric").asText()) : request;
    }

    static String digest(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test void exactPacketsAndSameQualificationLayout() throws Exception {
        var judge = judge(configuration());
        String wire = oracle("answers").get(0).get("wire").asText();
        for (var vector : oracle("requests")) {
            var request = request(vector.get("exchange"));
            var exchange = JudgedExchange.of(request.input(), request.response());
            if (request.rubric().isPresent()) exchange = exchange.withRubric(request.rubric().get());
            replies.add(new Reply(200, wire));
            replies.add(new Reply(200, wire));
            judge.instrument().judge(request, TokenTracker.create());
            judge.invoke(exchange).getOrThrow();
            String packet = packets.remove();
            assertEquals(packet, packets.remove());
            assertEquals(vector.get("requestSha256").asText(), digest(packet));
            assertEquals(vector.get("stateSha256").asText(), digest(JSON.readTree(packet).get("state").asText()));
        }
    }

    @Test void selectedLabelEvidenceAndExactDecimals() throws Exception {
        var judge = judge(configuration()).instrument();
        for (var vector : oracle("answers")) {
            String id = vector.get("id").asText();
            var expected = vector.has("evidence") ? vector.get("evidence") : JSON.readTree(vector.get("evidenceJson").asText());
            Judgement.Choice choice;
            if (vector.has("canonical")) {
                choice = SystemOneChoice.judgement(JSON.writeValueAsString(Map.of("answers", Map.of("agreement", vector.get("canonical")))), "agreement");
            } else {
                replies.add(new Reply(200, vector.required("wire").asText()));
                var tracker = TokenTracker.create();
                JudgeAnswer answer = judge.judge(JudgeRequest.of("input","response"), tracker);
                assertEquals(1, answer.attempts(), id);
                if ("unusable-response".equals(expected.get("cause").asText())) {
                    var fail = (Outcome.Fail<?>) answer.judgement();
                    assertEquals("unusable-response", fail.failure().id().name(), id);
                    continue;
                }
                choice = answer.choice().orElseThrow();
                assertEquals(23, tracker.totalTokens(), id);
            }
            assertEquals(expected.get("cause").textValue(), choice.cause(), id);
            assertEquals(expected.path("label").textValue(), choice.label(), id);
            if (expected.has("probability")) {
                assertEquals(0, choice.probability().compareTo(expected.get("probability").decimalValue()), id);
            }
        }
    }

    @Test void verifiedEffectiveIdentity() throws Exception {
        for (var row : oracle("identity").get("vectors")) {
            if (row.get("canonical").isNull()) continue;
            var effective = JSON.readTree(row.get("canonical").asText());
            Map<String, Object> config = configuration();
            config.put("questions", JSON.convertValue(effective.get("questions"), Map.class));
            config.put("deadline-ms", effective.get("deadline-ms").asInt());
            profile(effective.get("deployment").asText(), effective.get("revision").asText());
            var fingerprint = judge(config).instrument().fingerprint();
            if (row.get("change").asText().equals("request-layout")) {
                assertNotEquals(row.get("fingerprint").asText(), fingerprint);
            } else {
                assertEquals(row.get("fingerprint").asText(), fingerprint, row.toString());
            }
        }
        profile("local-museum", null);
        assertEquals("unresolved", judge(configuration()).instrument().fingerprint());
    }

    @Test void deliveryPolicyMatchesTheSharedVectors() throws Exception {
        var request = JudgeRequest.of("question", "answer");
        String success = oracle("answers").get(0).get("wire").asText();
        for (var vector : oracle("delivery")) {
            String expected = vector.required("expected").asText();
            if (expected.equals("skipped")) continue; // Covered through the declarative runner.
            replies.clear();
            packets.clear();
            var config = configuration();
            config.put("retry", Map.of("attempts", vector.get("attempts").intValue(), "delay-ms", 0));
            if (expected.equals("undecided:client-deadline")) config.put("deadline-ms", 100);
            var judge = judge(config).instrument();
            for (int i = 0; i < vector.get("prior").intValue(); i++) {
                replies.add(new Reply(200, success));
                judge.judge(request, TokenTracker.create()).judgement().getOrThrow();
            }
            packets.clear();
            for (JsonNode event : vector.get("events")) {
                if (event.isNumber()) replies.add(new Reply(event.intValue(), success));
                else if (event.asText().equals("invalid")) replies.add(new Reply(200, "{"));
                else replies.add(new Reply(0, ""));
            }
            if (expected.startsWith("stop:")) {
                assertThrows(JudgeDefectException.class, () -> judge.judge(request, TokenTracker.create()), vector.toString());
            } else {
                var answer = judge.judge(request, TokenTracker.create());
                assertEquals(vector.get("calls").intValue(), answer.attempts(), vector.toString());
                if (expected.equals("pass")) {
                    assertEquals("pass", (answer.choice().orElseThrow()).label());
                } else {
                    var failure = (Outcome.Fail<?>) answer.judgement();
                    assertEquals(expected, "undecided:" + failure.failure().id().name());
                }
            }
            assertEquals(vector.get("calls").intValue(), packets.size(), vector.toString());
        }
    }

    public static final class Desk {
        @BindingFactory("fixture-desk")
        public Function<String,String> desk() {
            return input -> { throw new AssertionError("admission dispatched a service"); };
        }
    }

    @Test void contextualAdmissionBeforeEitherServiceRuns(@TempDir Path dir) throws Exception {
        for (var row : oracle("admission")) {
            ObjectNode services = (ObjectNode) oracle("services");
            ObjectNode contract = (ObjectNode) oracle(row.get("role").asText().equals("qualification")
                    ? "qualification" : "contract");
            ObjectNode questions = (ObjectNode) services.at("/services/reference-checker/configuration/questions");
            ObjectNode criterion = (ObjectNode) contract.at("/criteria/0");
            ObjectNode labels = (ObjectNode) questions.at("/agreement/labels");
            switch (row.get("change").asText()) {
                case "question-name" -> questions.set("renamed", questions.remove("agreement"));
                case "route-labels" -> {
                    labels.removeAll().put("shop","Shopping").put("account","Account");
                    if (row.get("role").asText().equals("subject")) {
                        contract.put("service","reference-checker");
                        criterion.removeAll().put("name","text").put("contains","answers");
                    }
                }
                case "missing-label" -> labels.remove("fail");
                case "extra-label" -> labels.put("other","Other");
                case "wrong-type" -> criterion.put("judge","museum-desk");
                case "unresolved" -> criterion.put("judge","missing");
                case "unbound" -> ((ObjectNode) contract.at("/inputs/0/values")).remove("reference");
                case "none" -> { }
                default -> fail("unknown vector " + row);
            }
            Path path = dir.resolve("contract.yaml");
            JSON.writeValue(path.toFile(), contract);
            JSON.writeValue(dir.resolve("mavai-services.yaml").toFile(), services);
            org.junit.jupiter.api.function.Executable check = () -> ContractCheck.run(path, Desk.class.getName(), dir);
            if (row.get("valid").asBoolean()) assertDoesNotThrow(check, row.toString());
            else assertThrows(ContractConfigurationException.class, check, row.toString());
            assertTrue(packets.isEmpty());
        }
    }

    @Test void divergentReturnedIdentityStopsJudgement() throws Exception {
        JsonNode success = JSON.readTree(oracle("answers").get(0).required("wire").asText());
        for (var vector : oracle("bindings")) {
            if (!vector.get("dispatch").asBoolean()) continue; // Empirical lookup is checked before the transport.
            profile("local-museum", vector.get("verifiedRevision").asText());
            var wire = (ObjectNode) success.deepCopy();
            wire.put("model", vector.get("returned").asText());
            if (!vector.get("returnedRevision").isNull()) wire.set("revision", vector.get("returnedRevision"));
            replies.add(new Reply(200, wire.toString()));
            var judge = judge(configuration()).instrument();
            var request = JudgeRequest.of("question","answer");
            if (vector.get("result").asText().equals("identity-defect")) {
                assertThrows(JudgeDefectException.class, () -> judge.judge(request, TokenTracker.create()));
            } else {
                assertEquals("pass", judge.judge(request, TokenTracker.create()).choice().orElseThrow().label());
            }
        }
    }
}
