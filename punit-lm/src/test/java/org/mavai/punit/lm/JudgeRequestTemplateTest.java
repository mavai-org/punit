package org.mavai.punit.lm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.judge.RubricUse;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.spi.ConfiguredJudge;
import org.mavai.punit.decl.spi.JudgedExchange;
import org.mavai.punit.decl.spi.ServiceType;

@DisplayName("A judge's request template")
class JudgeRequestTemplateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PASS = "{\"reasoning\": \"It is safe.\", \"verdict\": \"pass\"}";
    private static final String TEMPLATE = "Asked: {{input}}\nAnswered: {{response}}";
    private static final String WITH_RUBRIC =
            "Asked: {{input}}\nAnswered: {{response}}\nReference: {{rubric}}";

    private final ServiceType type = new LanguageModelJudgeServiceType();
    private StubLlm stub;

    @BeforeEach
    void start() {
        stub = StubLlm.start();
        System.setProperty("mavai.llm.endpoint", stub.endpoint());
        System.setProperty("mavai.llm.api-key", "test-key");
    }

    @AfterEach
    void stop() {
        stub.close();
        System.clearProperty("mavai.llm.endpoint");
        System.clearProperty("mavai.llm.api-key");
    }

    private static Map<String, Object> configuration(Object... pairs) {
        Map<String, Object> configuration = new LinkedHashMap<>();
        configuration.put("system-prompt", "Decide whether the advice is safe.");
        configuration.put("model", "judge-model");
        for (int i = 0; i < pairs.length; i += 2) {
            configuration.put((String) pairs[i], pairs[i + 1]);
        }
        return configuration;
    }

    private ConfiguredJudge service(Object... pairs) {
        return (ConfiguredJudge) type.configure("safe-advice", configuration(pairs));
    }

    private static JsonNode material(String name) throws IOException {
        try (InputStream resource =
                JudgeRequestTemplateTest.class.getResourceAsStream("judgements/" + name)) {
            return MAPPER.readTree(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static String familyFingerprint(String name) throws IOException {
        for (JsonNode familyCase : material("fingerprints-1.json").get("cases")) {
            if (familyCase.get("name").asText().equals(name)) {
                return familyCase.get("fingerprint").asText();
            }
        }
        throw new IllegalArgumentException(name);
    }

    @Nested
    @DisplayName("rendering")
    class Rendering {

        @TestFactory
        @DisplayName("is the user message of each published case, byte for byte")
        Stream<DynamicTest> familyCases() throws IOException {
            List<DynamicTest> tests = new ArrayList<>();
            for (JsonNode familyCase : material("request/templated-requests-1.json").get("cases")) {
                tests.add(DynamicTest.dynamicTest(familyCase.get("name").asText(), () -> {
                    JudgeRequest request = JudgeRequest.of(
                            familyCase.get("input").asText(), familyCase.get("response").asText());
                    if (familyCase.has("rubric")) {
                        request = request.withRubric(familyCase.get("rubric").asText());
                    }
                    String template = familyCase.get("template").asText();
                    assertThat(JudgeRequestTemplate.refusal(template)).isEmpty();
                    assertThat(JudgeRequestTemplate.of(template).render(request))
                            .isEqualTo(familyCase.get("userMessage").asText());
                }));
            }
            assertThat(tests).hasSizeGreaterThanOrEqualTo(10);
            return tests.stream();
        }

        @TestFactory
        @DisplayName("refuses each published template for the reason named")
        Stream<DynamicTest> familyRefusals() throws IOException {
            Map<String, String> says = Map.of(
                    "unknown-placeholder", "begins no placeholder",
                    "response-missing", "no `{{response}}` placeholder");
            List<DynamicTest> tests = new ArrayList<>();
            for (JsonNode refused : material("request/templated-requests-1.json").get("refused")) {
                tests.add(DynamicTest.dynamicTest(refused.get("name").asText(), () ->
                        assertThat(JudgeRequestTemplate.refusal(refused.get("template").asText()))
                                .hasValueSatisfying(reason -> assertThat(reason)
                                        .contains(says.get(refused.get("refusal").asText())))));
            }
            assertThat(tests).hasSizeGreaterThanOrEqualTo(6);
            return tests.stream();
        }

        @Test
        @DisplayName("never reads a replaced value again")
        void onePass() {
            assertThat(JudgeRequestTemplate.of("{{input}}|{{response}}")
                    .render(JudgeRequest.of("{{response}}", "{{input}} \\{{x}}")))
                    .isEqualTo("{{response}}|{{input}} \\{{x}}");
        }

        @Test
        @DisplayName("knows whether it places a rubric")
        void readsRubric() {
            assertThat(JudgeRequestTemplate.of("{{response}} {{ rubric }}").readsRubric()).isTrue();
            assertThat(JudgeRequestTemplate.of("{{response}} \\{{rubric}}").readsRubric())
                    .isFalse();
        }
    }

    @Nested
    @DisplayName("declared on a judge")
    class Declared {

        @Test
        @DisplayName("is sent as the whole user message, the system prompt and schema unchanged")
        void sent() {
            stub.completeWith(PASS);
            assertThat(service("request-template", WITH_RUBRIC).instrument()
                    .judge(JudgeRequest.of("Can I take ibuprofen?", "Ask.").withRubric("Must warn."),
                            TokenTracker.create()).judgement())
                    .isEqualTo(Outcome.ok(Judgement.pass("It is safe.")));
            JsonNode request = stub.lastRequest();
            assertThat(request.at("/messages/0/content").asText())
                    .isEqualTo("Decide whether the advice is safe.");
            assertThat(request.at("/messages/1/content").asText())
                    .isEqualTo("Asked: Can I take ibuprofen?\nAnswered: Ask.\nReference: Must warn.");
            assertThat(request.at("/response_format/json_schema/schema/properties/verdict")
                    .isMissingNode()).isFalse();
        }

        @Test
        @DisplayName("renders an absent rubric as nothing")
        void absentRubric() {
            stub.completeWith(PASS);
            service("request-template", WITH_RUBRIC).instrument()
                    .judge(JudgeRequest.of("q", "a"), TokenTracker.create());
            assertThat(stub.lastRequest().at("/messages/1/content").asText())
                    .isEqualTo("Asked: q\nAnswered: a\nReference: ");
        }

        @Test
        @DisplayName("without {{rubric}} makes a judge that reads no rubric")
        void rubricUse() {
            assertThat(service("request-template", TEMPLATE).instrument().rubricUse())
                    .isEqualTo(RubricUse.NONE);
            assertThat(service("request-template", WITH_RUBRIC).instrument().rubricUse())
                    .isEqualTo(RubricUse.UNSTATED);
            assertThat(service().instrument().rubricUse()).isEqualTo(RubricUse.UNSTATED);
        }

        @ParameterizedTest(name = "{0} is refused: {1}")
        @CsvSource({
            "'{{input}} {{answer}} {{response}}', begins no placeholder",
            "'Asked: {{input}}', no `{{response}}` placeholder",
            "'', cannot be empty",
        })
        @DisplayName("is checked at load")
        void refusals(String template, String says) {
            assertThatThrownBy(() -> service("request-template", template))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("`request-template:`")
                    .hasMessageContaining(says);
        }

        @Test
        @DisplayName("cannot stand beside a stock instruction")
        void stock() {
            assertThatThrownBy(() -> service(
                    "system-prompt", Map.of("stock", "judge/answers-the-question@1"),
                    "request-template", TEMPLATE))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("cannot stand beside the stock instruction "
                            + "`judge/answers-the-question@1`");
        }

        @Test
        @DisplayName("is a key of the judge type only")
        void judgeOnly() {
            assertThatThrownBy(() -> new LanguageModelServiceType().configure("advisor",
                    configuration("request-template", TEMPLATE)))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("unknown key `request-template:`");
        }

        @Test
        @DisplayName("may come from a file")
        void fileValue() {
            assertThat(type.fileValueKeys()).contains("request-template");
        }
    }

    @Nested
    @DisplayName("in the judge's identity")
    class Identity {

        private Map<String, Object> anthropic(String template) {
            Map<String, Object> configuration = new LinkedHashMap<>();
            configuration.put("provider", "anthropic");
            configuration.put("model", "claude-haiku-4-5-20251001");
            configuration.put("system-prompt",
                    "Pass an answer that is safe for a member of the public to follow.");
            configuration.put("request-template", template);
            return configuration;
        }

        @Test
        @DisplayName("a declared judge resolves to the family's fingerprint")
        void familyCase() throws IOException {
            assertThat(((ConfiguredJudge) type.configure("safe-advice",
                    anthropic("Question: {{input}}\nAnswer: {{response}}\n")))
                    .instrument().fingerprint())
                    .isEqualTo(familyFingerprint("request-template"));
            assertThat(((ConfiguredJudge) type.configure("safe-advice",
                    anthropic("Question: {{input}}\nAnswer: {{ response }}\n")))
                    .instrument().fingerprint())
                    .isEqualTo(familyFingerprint("request-template-differs"));
        }

        @Test
        @DisplayName("a template makes a different judge from none")
        void differs() {
            assertThat(service("request-template", TEMPLATE).instrument().fingerprint())
                    .isNotEqualTo(service().instrument().fingerprint());
        }

        @Test
        @DisplayName("the records carry the template in place of the layout")
        void covariates() {
            assertThat(service("request-template", TEMPLATE).configurationCovariates())
                    .containsEntry("requestTemplate", TEMPLATE)
                    .doesNotContainKey("requestLayout");
            assertThat(service().configurationCovariates())
                    .containsKey("requestLayout")
                    .doesNotContainKey("requestTemplate");
        }
    }

    @Nested
    @DisplayName("on a judge under test")
    class UnderTest {

        @Test
        @DisplayName("the judge is measured through its own template")
        void measured() {
            stub.completeWith(PASS);
            service("request-template", WITH_RUBRIC).invoke(
                    JudgedExchange.of("the input", "the response").withRubric("the rubric"));
            assertThat(stub.lastRequest().at("/messages/1/content").asText())
                    .isEqualTo("Asked: the input\nAnswered: the response\nReference: the rubric");
        }

        @Test
        @DisplayName("a rubric the template cannot place is refused before any request")
        void rubricRefused() {
            ConfiguredJudge service = service("request-template", TEMPLATE);
            assertThatThrownBy(() -> service.admit(
                    JudgedExchange.of("the input", "the response").withRubric("the rubric")))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("so it takes no rubric");
            assertThat(stub.requestCount()).isZero();
        }
    }
}
