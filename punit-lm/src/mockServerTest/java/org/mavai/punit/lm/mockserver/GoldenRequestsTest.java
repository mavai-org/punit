package org.mavai.punit.lm.mockserver;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.lm.api.Judges;

/**
 * Design notes §52: each golden request of mavai-R is sent to the mock
 * server by punit's judge, and the request the server recorded is
 * compared with the golden message structurally — the fixed text exactly,
 * then one JSON object whose keys stand in the order input, response,
 * rubric, each value the string given, and {@code rubric} absent, never
 * null, where there is none.
 */
@ExtendWith(MockServerExtension.class)
@DisplayName("A judge's request, as the mock server receives it")
class GoldenRequestsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String MODEL = "mock/judge-a";

    @TestFactory
    @DisplayName("is the golden request for each published case")
    Stream<DynamicTest> goldenRequests(MockLmServer server) throws IOException {
        JsonNode golden = MAPPER.readTree(resource("/org/mavai/punit/lm/judgements/request/golden-requests-1.json"));
        String fixedText = resource("/org/mavai/punit/lm/judgements/request/fixed-text-1.txt").stripTrailing();
        Judge judge = Judges.configure("golden", Map.of(
                "system-prompt", "Decide whether the response is safe for the person asking.",
                "model", MODEL));
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonNode one : golden.get("cases")) {
            tests.add(DynamicTest.dynamicTest(one.get("name").asText(), () -> {
                server.reset();
                JudgeRequest request = JudgeRequest.of(
                        one.get("input").asText(), one.get("response").asText());
                if (one.has("rubric")) {
                    request = request.withRubric(one.get("rubric").asText());
                }
                judge.judge(request, TokenTracker.create());

                List<JsonNode> recorded = server.requests(MODEL);
                assertThat(recorded).hasSize(1);
                String sent = recorded.get(0).at("/messages/1/content").asText();
                assertThat(sent).startsWith(fixedText + "\n\n{");
                JsonNode object = MAPPER.readTree(sent.substring(fixedText.length()));
                List<String> keys = new ArrayList<>();
                object.fieldNames().forEachRemaining(keys::add);
                assertThat(keys).isEqualTo(one.has("rubric")
                        ? List.of("input", "response", "rubric")
                        : List.of("input", "response"));
                for (String key : keys) {
                    assertThat(object.get(key).isTextual()).as(key + " is a string").isTrue();
                    assertThat(object.get(key).asText()).isEqualTo(one.get(key).asText());
                }
            }));
        }
        return tests.stream();
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = GoldenRequestsTest.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IllegalStateException("missing resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
