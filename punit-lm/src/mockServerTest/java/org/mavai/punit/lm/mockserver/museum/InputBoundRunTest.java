package org.mavai.punit.lm.mockserver.museum;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.punit.api.spec.PassRateStatistics;
import org.mavai.punit.api.spec.PerCriterionPassRateStatistics;
import org.mavai.punit.internal.engine.baseline.BaselineReader;
import org.mavai.punit.lm.mockserver.MockLmServer;
import org.mavai.punit.lm.mockserver.museum.repeat.RepeatedDeclarations;
import org.mavai.punit.runtime.PUnit;

/** Exercises the pinned declarations through their normal measurement entry point. */
class InputBoundRunTest {
    @TempDir Path baselineDir;
    private Path services;
    private MockLmServer server;
    private final java.util.Properties previous = new java.util.Properties();

    @BeforeEach
    void start() throws Exception {
        Path mock = Path.of(System.getProperty("punit.mockserver.config")).resolveSibling("museum.yaml");
        services = mock.getParent().getParent().resolve("corpus/valid/services-museum.yaml");
        server = MockLmServer.start(Path.of(System.getProperty("punit.mockserver.binary")), mock);
        setProperty("punit.baseline.dir", baselineDir.toString());
        setProperty("mavai.llm.endpoint", server.endpoint());
        setProperty("mavai.llm.api-key", "loopback-only");
    }

    private void setProperty(String key, String value) {
        String old = System.setProperty(key, value);
        if (old != null) previous.setProperty(key, old);
    }

    @AfterEach
    void stop() {
        for (String key : List.of("punit.baseline.dir", "mavai.llm.endpoint", "mavai.llm.api-key")) {
            if (previous.containsKey(key)) System.setProperty(key, previous.getProperty(key));
            else System.clearProperty(key);
        }
        if (server != null) server.close();
    }

    @Test
    void boundRetrieval() throws Exception {
        assertRetrieval(PUnit.declared("retrieved-passages"), false);
    }

    @Test
    void legacyRetrieval() throws Exception {
        assertRetrieval(RepeatedDeclarations.declared("retrieved-passages"), true);
    }

    private void assertRetrieval(PUnit.Declared declaration, boolean legacy) throws Exception {
        var scores = measure(declaration, legacy);
        assertRate(scores, "expected-passages", 0.5);
        assertThat(server.requests("mock/catalogue")).hasSize(2);
        assertThat(server.requests("mock/museum-judge")).isEmpty();
    }

    @Test
    void repeatedJudgeKeepsSeparateOrdinalRowsAndPrivateRubrics() throws Exception {
        measure(PUnit.declared("two-judge-checks"), false);
        try (var paths = Files.walk(baselineDir)) {
            String yaml = Files.readString(paths.filter(Files::isRegularFile).findFirst().orElseThrow());
            assertThat(yaml).contains("postconditions[0].judge", "postconditions[1].judge")
                    .doesNotContain("Opening time is 10 am.", "Opening time is 6 pm.");
        }
        assertThat(server.requests("mock/museum-judge")).hasSize(4);
    }

    @Test
    void mixedSparse() throws Exception {
        assertRate(measure(PUnit.declared("museum-comparison"), true), "correct", 0.5);
    }

    @Test
    void visitor() throws Exception {
        assertVisitor(PUnit.declared("desk-visitor-questions"), List.of(
                "When does the gallery open?", "When is entry free?"),
                List.of("Opening time is 10 am.", "There is no admission charge on Tuesdays."));
    }

    @Test
    void repeatedQuestionWithTwoDifferentReferences() throws Exception {
        assertVisitor(RepeatedDeclarations.declared("desk-visitor-questions"),
                List.of("When does the gallery open?", "When does the gallery open?"),
                List.of("Opening time is 10 am.", "Opening time is 6 pm."));
    }

    private void assertVisitor(PUnit.Declared declaration, List<String> questions, List<String> references)
            throws Exception {
        var scores = measure(declaration, false);
        assertRate(scores, "answered", 1.0);
        assertRate(scores, "equivalent", 0.5);
        assertThat(server.requests("mock/visitor-desk"))
                .extracting(request -> request.at("/messages/1/content").asText())
                .containsExactlyElementsOf(questions);

        List<String> equivalentReferences = new ArrayList<>();
        List<String> answeredInputs = new ArrayList<>();
        for (JsonNode request : server.requests("mock/museum-judge")) {
            String content = request.at("/messages/1/content").asText();
            JsonNode fields = new ObjectMapper().readTree(content.substring(content.lastIndexOf("\n{") + 1));
            if (request.at("/messages/0/content").asText().contains("provides what the input asked for")) {
                assertThat(fields.has("rubric")).isFalse();
                answeredInputs.add(fields.get("input").asText());
            } else {
                equivalentReferences.add(fields.get("rubric").asText());
            }
        }
        assertThat(answeredInputs).containsExactlyElementsOf(questions);
        assertThat(equivalentReferences).containsExactlyElementsOf(references);
    }

    private Map<String, PassRateStatistics> measure(PUnit.Declared declaration, boolean legacy) throws Exception {
        var errors = new ByteArrayOutputStream();
        var original = System.err;
        try (var captured = new PrintStream(errors, true, StandardCharsets.UTF_8)) {
            System.setErr(captured);
            declaration.services(services).samples(2).measure();
        } finally {
            System.setErr(original);
        }
        assertThat(errors.toString(StandardCharsets.UTF_8).lines().filter(s -> s.contains(".expected is deprecated")))
                .hasSize(legacy ? 1 : 0);
        try (var paths = Files.walk(baselineDir)) {
            Path file = paths.filter(Files::isRegularFile).findFirst().orElseThrow();
            var record = new BaselineReader().parse(Files.readString(file));
            var stats = (PerCriterionPassRateStatistics) record.statisticsByCriterionName().get("bernoulli-pass-rate");
            return stats.byCriterion();
        }
    }

    private static void assertRate(Map<String, PassRateStatistics> scores, String name, double rate) {
        assertThat(scores.get(name).sampleCount()).isEqualTo(2);
        assertThat(scores.get(name).observedPassRate()).isEqualTo(rate);
    }
}
