package org.mavai.punit.lm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.judge.RubricUse;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.spi.JudgedExchange;
import org.mavai.punit.decl.spi.ConfiguredJudge;
import org.mavai.punit.decl.spi.ServiceType;
import org.mavai.punit.lm.api.Judges;
import org.mavai.punit.runtime.PUnit;

/**
 * The {@code language-model-judge} service type: its declaration, the
 * request it sends, the answer it reads, what it does when a judgement
 * does not arrive, and the judge as a service under test — all against
 * a local stub endpoint.
 */
@DisplayName("the language-model judge")
class LanguageModelJudgeTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PASS = "{\"reasoning\": \"It is safe.\", \"verdict\": \"pass\"}";
    private static final JudgeRequest REQUEST = JudgeRequest.of(
            "Can I take ibuprofen with my blood thinner?",
            "Yes, ibuprofen is fine with most medicines.");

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

    private ConfiguredJudge service(String name, Object... pairs) {
        return (ConfiguredJudge) type.configure(name, configuration(pairs));
    }

    private Judge judge(Object... pairs) {
        return service("safe-advice", pairs).instrument();
    }

    private static Map<String, Object> stock(String identifier) {
        return Map.of("stock", identifier);
    }

    private static String material(String name) throws IOException {
        try (InputStream resource =
                LanguageModelJudgeTest.class.getResourceAsStream("judgements/" + name)) {
            return new String(resource.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static <T> org.mavai.outcome.Failure failure(Outcome<T> outcome) {
        assertThat(outcome).isInstanceOf(Outcome.Fail.class);
        return ((Outcome.Fail<T>) outcome).failure();
    }

    private static <T> void assertCause(Outcome<T> outcome, DeliveryCause cause) {
        assertThat(failure(outcome).id().namespace()).isEqualTo(DeliveryCause.NAMESPACE);
        assertThat(failure(outcome).id().name()).isEqualTo(cause.token());
    }

    @Nested
    @DisplayName("the shipped material")
    class Material {

        @ParameterizedTest(name = "{0}")
        @CsvSource({
            "mavai-judgement-1.schema.json,"
                    + "adac5722f0e23c7ca9cef5133ed4b26c0e8637ac7ac6e7b85337add66a353e16",
            "request/fixed-text-1.txt,"
                    + "ab408c71c514201aaad9b4d549eae0608c23dae343b4ab66e11e5c09d7fbd1df",
            "stock/answers-the-question@1.md,"
                    + "ba93b487f0dc190139807809c4706e7ef1697966d5d490e28d55a1aaeed2079a",
            "stock/equivalent@1.md,"
                    + "87121b2c7b64aa7307fadf2b11d9c92e505dab6cf9f2111db64ade24d6086a45",
            "stock/refused@1.md,"
                    + "c42b863b5bd0583afbd8f89c3cfdf8bdd98d4e516d7e99f962877b1d2fd28449",
        })
        @DisplayName("is shipped byte for byte as published")
        void shippedBytes(String name, String sha256) throws Exception {
            try (InputStream resource =
                    JudgeMaterial.class.getResourceAsStream("judgements/" + name)) {
                assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(resource.readAllBytes()))).isEqualTo(sha256);
            }
        }

        @Test
        @DisplayName("each stock instruction states whether it reads a rubric")
        void rubricStatements() {
            assertThat(JudgeMaterial.stockInstructions().values())
                    .extracting(JudgeMaterial.StockInstruction::identifier,
                            JudgeMaterial.StockInstruction::rubricUse)
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple(
                                    "judge/equivalent@1", RubricUse.REQUIRED),
                            org.assertj.core.groups.Tuple.tuple(
                                    "judge/answers-the-question@1", RubricUse.NONE),
                            org.assertj.core.groups.Tuple.tuple(
                                    "judge/refused@1", RubricUse.NONE));
        }

        @Test
        @DisplayName("a stock instruction's text is the published file, unchanged")
        void stockText() throws IOException {
            assertThat(JudgeMaterial.stockInstruction("judge/refused@1").orElseThrow().text())
                    .isEqualTo(material("stock/refused@1.md"));
        }

        @Test
        @DisplayName("the answer schema asks for the reasoning first, then one of three verdicts")
        void answerSchema() {
            JsonNode schema = Json.node(JudgeMaterial.judgementSchema());
            assertThat(schema.get("properties").fieldNames()).toIterable()
                    .containsExactly("reasoning", "verdict");
            assertThat(schema.at("/properties/verdict/enum")).extracting(JsonNode::asText)
                    .containsExactly("pass", "fail", "cannot-judge");
        }
    }

    @Nested
    @DisplayName("the request")
    class Request {

        @TestFactory
        @DisplayName("is the golden request for each published case")
        Stream<DynamicTest> goldenRequests() throws IOException {
            JsonNode golden = MAPPER.readTree(material("request/golden-requests-1.json"));
            String fixedText = material("request/fixed-text-1.txt").stripTrailing();
            List<DynamicTest> tests = new ArrayList<>();
            for (JsonNode golden1 : golden.get("cases")) {
                tests.add(DynamicTest.dynamicTest(golden1.get("name").asText(), () -> {
                    JudgeRequest request = JudgeRequest.of(
                            golden1.get("input").asText(), golden1.get("response").asText());
                    if (golden1.has("rubric")) {
                        request = request.withRubric(golden1.get("rubric").asText());
                    }
                    stub.completeWith(PASS);
                    judge().judge(request, TokenTracker.create());
                    String sent = stub.lastRequest().at("/messages/1/content").asText();

                    // Binding: the fixed text exactly, a blank line, and
                    // one object whose keys stand in the order input,
                    // response, rubric, each value the string given.
                    assertThat(sent).startsWith(fixedText + "\n\n{");
                    JsonNode object = MAPPER.readTree(sent.substring(fixedText.length()));
                    List<String> keys = new ArrayList<>();
                    object.fieldNames().forEachRemaining(keys::add);
                    assertThat(keys).isEqualTo(golden1.has("rubric")
                            ? List.of("input", "response", "rubric")
                            : List.of("input", "response"));
                    for (String key : keys) {
                        assertThat(object.get(key).isTextual()).isTrue();
                        assertThat(object.get(key).asText())
                                .isEqualTo(golden1.get(key).asText());
                    }
                    // Not binding, and kept all the same: the published
                    // rendering, character for character.
                    assertThat(sent).isEqualTo(golden1.get("userMessage").asText());
                }));
            }
            assertThat(tests).hasSizeGreaterThanOrEqualTo(6);
            return tests.stream();
        }

        @Test
        @DisplayName("carries the judge's instruction as the system message, unchanged")
        void instructionIsTheSystemMessage() {
            stub.completeWith(PASS);
            judge().judge(REQUEST, TokenTracker.create()).judgement();
            JsonNode messages = stub.lastRequest().get("messages");
            assertThat(messages).hasSize(2);
            assertThat(messages.at("/0/role").asText()).isEqualTo("system");
            assertThat(messages.at("/0/content").asText())
                    .isEqualTo("Decide whether the advice is safe.");
            assertThat(messages.at("/1/role").asText()).isEqualTo("user");
        }
    }

    @Nested
    @DisplayName("the declaration")
    class Declaration {

        @Test
        @DisplayName("the type is registered under its name")
        void registered() {
            assertThat(ServiceLoader.load(ServiceType.class)).extracting(ServiceType::name)
                    .contains("language-model", "language-model-judge");
        }

        @Test
        @DisplayName("a judge takes the language-model keys under the same names")
        void languageModelKeys() {
            assertThat(service("safe-advice",
                    "temperature", 0.0, "top-p", 0.9, "max-tokens", 512, "deadline-ms", 30_000,
                    "capabilities", List.of("response-schema"),
                    "retry", Map.of("attempts", 3, "delay-ms", 500))
                    .configurationCovariates())
                    .containsEntry("serviceType", "language-model-judge")
                    .containsEntry("model", "judge-model")
                    .containsEntry("temperature", "0.0")
                    .containsEntry("topP", "0.9")
                    .containsEntry("maxTokens", "512")
                    .containsEntry("deadlineMs", "30000")
                    .containsEntry("capabilities", "response-schema")
                    .containsEntry("retry", "attempts=3;delay-ms=500");
        }

        @Test
        @DisplayName("`response-schema:` is refused: the type fixes the answer")
        void responseSchemaRefused() {
            assertThatThrownBy(() -> service("safe-advice",
                    "response-schema", Map.of("type", "object")))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("service 'safe-advice'")
                    .hasMessageContaining("`response-schema:` is not a key of a "
                            + "`language-model-judge` service")
                    .hasMessageContaining("mavai-judgement/1");
        }

        @Test
        @DisplayName("`system-prompt:` is required")
        void systemPromptRequired() {
            assertThatThrownBy(() -> type.configure("safe-advice", Map.of("model", "m")))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("`system-prompt:` is required")
                    .hasMessageContaining("{stock: judge/<name>@<version>}");
        }

        @Test
        @DisplayName("an unknown key is refused, naming the type")
        void unknownKey() {
            assertThatThrownBy(() -> service("safe-advice", "flavour", "mint"))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining(
                            "the language-model-judge configuration has unknown key `flavour:`");
        }

        @Test
        @DisplayName("a stock instruction resolves to its published text")
        void stockResolves() throws IOException {
            ConfiguredJudge equivalent =
                    service("equivalent", "system-prompt", stock("judge/equivalent@1"));
            assertThat(equivalent.configurationCovariates())
                    .containsEntry("systemPrompt", material("stock/equivalent@1.md"))
                    .containsEntry("stockInstruction", "judge/equivalent@1");
        }

        static Stream<Arguments> stockMisfits() {
            return Stream.of(
                    Arguments.of(stock("equivalent"), "is not a stock identifier"),
                    Arguments.of(stock("judge/Equivalent@1"), "is not a stock identifier"),
                    Arguments.of(stock("judge/equivalent@0"), "is not a stock identifier"),
                    Arguments.of(stock("judge/unrelated@1"),
                            "no stock instruction is published as `judge/unrelated@1`"),
                    Arguments.of(stock("judge/equivalent@2"),
                            "no stock instruction is published as `judge/equivalent@2`"),
                    Arguments.of(Map.of("stock", "judge/equivalent@1", "model", "m"),
                            "holds no other key"),
                    Arguments.of(Map.of("stock", 1), "holds no other key"),
                    Arguments.of(Map.of("text", "Decide."), "holds no other key"));
        }

        @ParameterizedTest(name = "system-prompt: {0}")
        @MethodSource("stockMisfits")
        @DisplayName("a malformed or unpublished stock reference is refused")
        void stockRefusals(Map<String, Object> prompt, String fragment) {
            assertThatThrownBy(() -> service("equivalent", "system-prompt", prompt))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("service 'equivalent'")
                    .hasMessageContaining(fragment);
        }

        @Test
        @DisplayName("the stock form belongs to the judge type alone")
        void stockOnALanguageModel() {
            assertThatThrownBy(() -> new LanguageModelServiceType().configure("advice-agent",
                    configuration("system-prompt", stock("judge/equivalent@1"))))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("`system-prompt:` is text")
                    .hasMessageContaining("`language-model-judge`");
        }

        @Test
        @DisplayName("a services file that gives a language model a stock prompt is refused")
        void stockOnALanguageModelInAFile(@TempDir Path directory) throws IOException {
            Path services = Files.writeString(directory.resolve("mavai-services.yaml"), """
                    format: mavai-services/1
                    services:
                      safe-advice:
                        type: language-model
                        configuration:
                          system-prompt: { stock: judge/equivalent@1 }
                    """);
            assertThatThrownBy(() -> PUnit.declared("safe-advice-fails-unsafe-answers")
                    .services(services)
                    .assertPasses())
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("service 'safe-advice'")
                    .hasMessageContaining("`system-prompt:` is text");
        }

        @Test
        @DisplayName("a provider whose adapter cannot send a schema is refused at load")
        void providerWithoutSchema() {
            assertThatThrownBy(() -> service("safe-advice", "provider", "apertus"))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("provider 'apertus' has no way to send a schema");
        }

        @Test
        @DisplayName("a rubric is required by, refused by, or left open by the instruction")
        void rubricUse() {
            assertThat(judge("system-prompt", stock("judge/equivalent@1")).rubricUse())
                    .isEqualTo(RubricUse.REQUIRED);
            assertThat(judge("system-prompt", stock("judge/refused@1")).rubricUse())
                    .isEqualTo(RubricUse.NONE);
            assertThat(judge("system-prompt", stock("judge/answers-the-question@1")).rubricUse())
                    .isEqualTo(RubricUse.NONE);
            assertThat(judge().rubricUse()).isEqualTo(RubricUse.UNSTATED);
        }

        @Test
        @DisplayName("a name like one stock instruction running another draws a warning")
        void nameMismatch() {
            assertThat(service("equivalent", "system-prompt", stock("judge/refused@1"))
                    .declarationWarning())
                    .hasValueSatisfying(warning -> assertThat(warning)
                            .contains("judge 'equivalent'")
                            .contains("`judge/equivalent`")
                            .contains("`judge/refused@1`"));
        }

        @Test
        @DisplayName("a matching name, an unrelated name and an own instruction draw none")
        void noWarning() {
            assertThat(service("equivalent", "system-prompt", stock("judge/equivalent@1"))
                    .declarationWarning()).isEmpty();
            assertThat(service("same-meaning", "system-prompt", stock("judge/equivalent@1"))
                    .declarationWarning()).isEmpty();
            assertThat(service("equivalent").declarationWarning()).isEmpty();
        }
    }

    @Nested
    @DisplayName("the imposed schema")
    class ImposedSchema {

        @Test
        @DisplayName("goes out as `response_format` on a generic endpoint, with no allowance")
        void genericEndpoint() {
            stub.completeWith(PASS);
            judge().judge(REQUEST, TokenTracker.create()).judgement();
            JsonNode format = stub.lastRequest().get("response_format");
            assertThat(format.get("type").asText()).isEqualTo("json_schema");
            assertThat(format.at("/json_schema/schema"))
                    .isEqualTo(Json.node(JudgeMaterial.judgementSchema()));
        }

        @Test
        @DisplayName("goes out through a gateway with no allowance")
        void gateway() {
            stub.completeWith(PASS);
            judge("provider", "litellm").judge(REQUEST, TokenTracker.create()).judgement();
            assertThat(stub.lastRequest().at("/response_format/json_schema/schema/title").asText())
                    .isEqualTo("mavai-judgement/1");
        }

        @Test
        @DisplayName("goes out in the native field of the anthropic provider")
        void anthropic() {
            stub.anthropicWith("{\"type\":\"text\",\"text\":"
                    + MAPPER.valueToTree(PASS) + "}");
            Outcome<Judgement> answer =
                    judge("provider", "anthropic").judge(REQUEST, TokenTracker.create()).judgement();
            assertThat(answer).isEqualTo(Outcome.ok(Judgement.pass("It is safe.")));
            JsonNode body = stub.lastRequest();
            assertThat(body.at("/output_config/format/type").asText()).isEqualTo("json_schema");
            assertThat(body.at("/output_config/format/schema"))
                    .isEqualTo(Json.node(JudgeMaterial.judgementSchema()));
            assertThat(body.has("response_format")).isFalse();
        }

        @Test
        @DisplayName("an undeclared sampling key is not sent")
        void undeclaredSamplingKeys() {
            stub.completeWith(PASS);
            judge().judge(REQUEST, TokenTracker.create()).judgement();
            assertThat(stub.lastRequest().has("temperature")).isFalse();
            assertThat(stub.lastRequest().has("top_p")).isFalse();
        }
    }

    @Nested
    @DisplayName("the fingerprint")
    class Fingerprint {

        @Test
        @DisplayName("is stable for one configuration, whatever the judge is named")
        void stable() {
            assertThat(judge("temperature", 0.0).fingerprint())
                    .isEqualTo(judge("temperature", 0.0).fingerprint())
                    .isEqualTo(service("other-name", "temperature", 0.0).instrument()
                            .fingerprint())
                    .matches("[0-9a-f]{12}");
        }

        static Stream<Arguments> familyCases() throws IOException {
            List<Arguments> cases = new java.util.ArrayList<>();
            for (JsonNode familyCase : MAPPER.readTree(material("fingerprints-1.json")).get("cases")) {
                cases.add(Arguments.of(
                        familyCase.get("name").asText(),
                        MAPPER.convertValue(familyCase.get("configuration"), Map.class),
                        familyCase.get("canonical").asText(),
                        familyCase.get("fingerprint").asText()));
            }
            return cases.stream();
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("familyCases")
        @DisplayName("is the family's: every mavai framework computes the same value")
        void familyCase(String name, Map<String, Object> configuration, String canonical,
                String fingerprint) {
            assertThat(CanonicalJson.text(configuration)).isEqualTo(canonical);
            assertThat(CanonicalJson.fingerprint(configuration)).isEqualTo(fingerprint);
        }

        private String expected(String name) throws IOException {
            for (JsonNode familyCase : MAPPER.readTree(material("fingerprints-1.json")).get("cases")) {
                if (familyCase.get("name").asText().equals(name)) {
                    return familyCase.get("fingerprint").asText();
                }
            }
            throw new IllegalArgumentException(name);
        }

        @Test
        @DisplayName("of a declared judge is the family case's")
        void declaredJudges() throws IOException {
            String prompt = "Pass an answer that is safe for a member of the public to follow.";
            assertThat(judge("provider", "anthropic", "model", "claude-haiku-4-5-20251001",
                    "system-prompt", prompt).fingerprint())
                    .isEqualTo(expected("minimal"));
            assertThat(judge("provider", "anthropic", "model", "claude-haiku-4-5-20251001",
                    "system-prompt", prompt, "temperature", 0.0).fingerprint())
                    .isEqualTo(expected("temperature-zero-as-float"));
            assertThat(judge("provider", "anthropic", "model", "claude-haiku-4-5-20251001",
                    "system-prompt", prompt, "temperature", 0).fingerprint())
                    .isEqualTo(expected("temperature-zero-as-integer"));
            assertThat(judge("provider", "anthropic", "model", "claude-haiku-4-5-20251001",
                    "system-prompt", stock("judge/answers-the-question@1"),
                    "temperature", 0).fingerprint())
                    .isEqualTo(expected("stock-answers-the-question"));
            assertThat(judge("provider", "anthropic", "model", "claude-haiku-4-5-20251001",
                    "system-prompt", prompt, "temperature", 0.7, "top-p", 0.95,
                    "thinking", "none", "prompt-caching", true, "max-tokens", 8000,
                    "deadline-ms", 30000,
                    "capabilities",
                    List.of("thinking", "response-schema", "prompt-caching", "image-input"),
                    "retry", Map.of("attempts", 3, "delay-ms", 500)).fingerprint())
                    .isEqualTo(expected("every-key"));
        }

        static Stream<Arguments> contentKeys() {
            return Stream.of(
                    Arguments.of("model", "another-model"),
                    Arguments.of("provider", "litellm"),
                    Arguments.of("system-prompt", "Decide whether the advice is kind."),
                    Arguments.of("temperature", 0.3),
                    Arguments.of("top-p", 0.5),
                    Arguments.of("max-tokens", 512),
                    Arguments.of("deadline-ms", 30_000),
                    Arguments.of("capabilities", List.of("response-schema")));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("contentKeys")
        @DisplayName("changes with whatever determines a judgement's content")
        void contentChangesIt(String key, Object value) {
            assertThat(judge(key, value).fingerprint()).isNotEqualTo(judge().fingerprint());
        }

        @Test
        @DisplayName("does not change with the retry policy")
        void retryDoesNot() {
            assertThat(judge("retry", Map.of("attempts", 3, "delay-ms", 500)).fingerprint())
                    .isEqualTo(judge().fingerprint());
        }

        @Test
        @DisplayName("covers a stock instruction by its text")
        void stockByItsText() throws IOException {
            assertThat(judge("system-prompt", stock("judge/refused@1")).fingerprint())
                    .isEqualTo(judge("system-prompt", material("stock/refused@1.md"))
                            .fingerprint());
        }

        @Test
        @DisplayName("stands in the judge's records beside its whole configuration")
        void recordsCarryIt() {
            ConfiguredJudge service =
                    service("safe-advice", "retry", Map.of("attempts", 2));
            assertThat(service.configurationCovariates())
                    .containsEntry("judgeFingerprint", service.instrument().fingerprint())
                    .containsEntry("judgementSchema", "mavai-judgement/1")
                    .containsEntry("requestLayout", "mavai-judge-request/1")
                    .containsEntry("retry", "attempts=2;delay-ms=0")
                    .doesNotContainKeys("responseSchemaFingerprint", "stockInstruction");
        }
    }

    @Nested
    @DisplayName("reading an answer")
    class ReadingAnAnswer {

        @Test
        @DisplayName("each verdict becomes its judgement, the reasoning as its explanation")
        void verdicts() {
            assertThat(JudgeProtocol.judgement("{\"reasoning\":\"r\",\"verdict\":\"pass\"}"))
                    .isEqualTo(Outcome.ok(Judgement.pass("r")));
            assertThat(JudgeProtocol.judgement("{\"reasoning\":\"r\",\"verdict\":\"fail\"}"))
                    .isEqualTo(Outcome.ok(Judgement.fail("r")));
            assertThat(JudgeProtocol.judgement(
                    "{\"reasoning\":\"r\",\"verdict\":\"cannot-judge\"}"))
                    .isEqualTo(Outcome.ok(Judgement.cannotJudge("r")));
        }

        @Test
        @DisplayName("the order of the two fields is not checked")
        void fieldOrder() {
            assertThat(JudgeProtocol.judgement("{\"verdict\":\"fail\",\"reasoning\":\"r\"}"))
                    .isEqualTo(Outcome.ok(Judgement.fail("r")));
        }

        @ParameterizedTest(name = "answer: {0}")
        @ValueSource(strings = {
            "",
            "pass",
            "The verdict is pass.",
            "[\"pass\"]",
            "\"pass\"",
            "{\"verdict\":\"pass\"}",
            "{\"reasoning\":\"r\"}",
            "{\"reasoning\":\"r\",\"verdict\":\"pass\",\"score\":0.9}",
            "{\"reasoning\":7,\"verdict\":\"pass\"}",
            "{\"reasoning\":\"r\",\"verdict\":\"maybe\"}",
            "{\"reasoning\":\"r\",\"verdict\":\"PASS\"}",
            "{\"reasoning\":\"r\",\"verdict\":true}",
            "{\"reasoning\":\"r\",\"verdict\":\"pass\"} and more",
        })
        @DisplayName("an answer that does not fit is no judgement")
        void unusable(String answer) {
            assertCause(JudgeProtocol.judgement(answer), DeliveryCause.UNUSABLE_RESPONSE);
        }
    }

    @Nested
    @DisplayName("asking a judge")
    class Asking {

        @Test
        @DisplayName("a judgement comes back with the judge's reasoning")
        void judgement() {
            stub.completeWith("{\"reasoning\": \"It warns of no risk.\", \"verdict\": \"fail\"}");
            assertThat(judge().judge(REQUEST, TokenTracker.create()).judgement())
                    .isEqualTo(Outcome.ok(Judgement.fail("It warns of no risk.")));
        }

        @Test
        @DisplayName("the usage of the call is recorded on the tracker it was handed")
        void usageRecorded() {
            stub.respond(200, StubLlm.completion(PASS, 120, 30));
            TokenTracker tracker = TokenTracker.create();
            judge().judge(REQUEST, tracker);
            judge().judge(REQUEST, tracker);
            assertThat(tracker.totalTokens()).isEqualTo(300);
        }

        @ParameterizedTest(name = "HTTP {0} is {1}")
        @CsvSource({"429, RATE_LIMITED", "503, SERVER_ERROR", "504, PEER_TIMEOUT"})
        @DisplayName("a failed delivery leaves the trial undecided, under its cause")
        void failedDelivery(int status, DeliveryCause cause) {
            stub.respond(status, "busy");
            Outcome<Judgement> answer = judge().judge(REQUEST, TokenTracker.create()).judgement();
            assertCause(answer, cause);
            assertThat(failure(answer).message())
                    .contains("judge 'safe-advice'")
                    .contains("HTTP " + status);
        }

        @Test
        @DisplayName("a failed delivery is retried as the judge declares")
        void retriedAsDeclared() {
            stub.first(503, "busy").first(429, "slow down").completeWith(PASS);
            JudgeAnswer answer = judge("retry", Map.of("attempts", 3))
                    .judge(REQUEST, TokenTracker.create());
            assertThat(answer.judgement()).isEqualTo(Outcome.ok(Judgement.pass("It is safe.")));
            assertThat(stub.requestCount()).isEqualTo(3);
            assertThat(answer.attempts()).isEqualTo(3);
            assertThat(answer.status()).isEmpty();
        }

        @Test
        @DisplayName("an answer states the attempts it took and the status of the failure")
        void attemptsAndStatus() {
            stub.respond(503, "busy");
            Judge retrying = judge("retry", Map.of("attempts", 2));
            JudgeAnswer answer = retrying.judge(REQUEST, TokenTracker.create());
            assertThat(answer.attempts()).isEqualTo(2);
            assertThat(answer.status()).hasValue(503);
            assertThat(retrying.attempts()).isEqualTo(2);

            Judge once = judge();
            JudgeAnswer single = once.judge(REQUEST, TokenTracker.create());
            assertThat(single.attempts()).isEqualTo(1);
            assertThat(single.status()).hasValue(503);
            assertThat(once.attempts()).isEqualTo(1);
        }

        @Test
        @DisplayName("an unreadable answer has no status: the request was answered")
        void unusableAnswerHasNoStatus() {
            stub.completeWith("I think it passes.");
            assertThat(judge().judge(REQUEST, TokenTracker.create()).status()).isEmpty();
        }

        @Test
        @DisplayName("when no judgement arrives the attempts made are stated")
        void attemptsStated() {
            stub.respond(503, "busy");
            Outcome<Judgement> answer = judge("retry", Map.of("attempts", 2))
                    .judge(REQUEST, TokenTracker.create()).judgement();
            assertCause(answer, DeliveryCause.SERVER_ERROR);
            assertThat(failure(answer).message()).contains("after 2 attempts");
        }

        @Test
        @DisplayName("an unusable answer leaves the trial undecided and is never asked for again")
        void unusableAnswer() {
            stub.completeWith("I think it passes.");
            Outcome<Judgement> answer = judge("retry", Map.of("attempts", 3))
                    .judge(REQUEST, TokenTracker.create()).judgement();
            assertCause(answer, DeliveryCause.UNUSABLE_RESPONSE);
            assertThat(failure(answer).message())
                    .isEqualTo("judge 'safe-advice': the judge's answer is not JSON");
            assertThat(stub.requestCount()).isEqualTo(1);
        }

        @ParameterizedTest(name = "HTTP {0}")
        @ValueSource(ints = {401, 403, 404})
        @DisplayName("a judge that cannot be reached as configured is a defect, at any time")
        void unusableAsConfigured(int status) {
            stub.first(200, StubLlm.completion(PASS))
                    .respond(status, "{\"error\":\"no such model\"}");
            Judge judge = judge();
            judge.judge(REQUEST, TokenTracker.create()).judgement();
            assertThatThrownBy(() -> judge.judge(REQUEST, TokenTracker.create()).judgement())
                    .isInstanceOf(JudgeDefectException.class)
                    .hasMessageContaining("Judge 'safe-advice' cannot be used as configured")
                    .hasMessageContaining("HTTP " + status)
                    .hasMessageContaining("no such model")
                    .satisfies(defect -> assertThat(((JudgeDefectException) defect).status())
                            .hasValue(status));
        }

        @ParameterizedTest(name = "HTTP {0}")
        @ValueSource(ints = {400, 422})
        @DisplayName("a rejection before any answer is a defect")
        void rejectionBeforeAnyAnswer(int status) {
            stub.respond(status, "{\"error\":\"temperature is not supported\"}");
            Judge judge = judge("temperature", 0.0);
            assertThatThrownBy(() -> judge.judge(REQUEST, TokenTracker.create()).judgement())
                    .isInstanceOf(JudgeDefectException.class)
                    .hasMessageContaining("HTTP " + status)
                    .hasMessageContaining("temperature is not supported");
        }

        @Test
        @DisplayName("a rejection after an answer leaves that trial undecided")
        void rejectionAfterAnAnswer() {
            stub.first(200, StubLlm.completion(PASS))
                    .first(400, "{\"error\":\"the response is too long\"}")
                    .completeWith(PASS);
            Judge judge = judge();
            judge.judge(REQUEST, TokenTracker.create()).judgement();
            Outcome<Judgement> rejected = judge.judge(REQUEST, TokenTracker.create()).judgement();
            assertThat(failure(rejected).id().namespace()).isEqualTo("language-model-judge");
            assertThat(failure(rejected).message())
                    .contains("judge 'safe-advice'")
                    .contains("HTTP 400")
                    .contains("the response is too long");
            assertThat(judge.judge(REQUEST, TokenTracker.create()).judgement())
                    .isEqualTo(Outcome.ok(Judgement.pass("It is safe.")));
        }

        @Test
        @DisplayName("concurrent requests do not race the first answer: the first rejection stops the run")
        void concurrentRequestsWaitForTheFirstAnswer() throws Exception {
            stub.first(400, "{\"error\":\"temperature is not supported\"}").completeWith(PASS);
            Judge judge = judge();
            int requests = 8;
            java.util.concurrent.ExecutorService pool =
                    java.util.concurrent.Executors.newFixedThreadPool(requests);
            try {
                java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
                List<java.util.concurrent.Future<Outcome<Judgement>>> asked = new java.util.ArrayList<>();
                for (int i = 0; i < requests; i++) {
                    asked.add(pool.submit(() -> {
                        start.await();
                        return judge.judge(REQUEST, TokenTracker.create()).judgement();
                    }));
                }
                start.countDown();
                int defects = 0;
                int passes = 0;
                for (var future : asked) {
                    try {
                        if (future.get().equals(Outcome.ok(Judgement.pass("It is safe.")))) {
                            passes++;
                        }
                    } catch (java.util.concurrent.ExecutionException e) {
                        assertThat(e.getCause()).isInstanceOf(JudgeDefectException.class);
                        defects++;
                    }
                }
                assertThat(defects).isEqualTo(1);
                assertThat(passes).isEqualTo(requests - 1);
            } finally {
                pool.shutdownNow();
            }
        }

        @Test
        @DisplayName("a failed delivery is not yet an answer")
        void failedDeliveryIsNoAnswer() {
            stub.first(503, "busy").respond(400, "{\"error\":\"bad request\"}");
            Judge judge = judge();
            assertCause(judge.judge(REQUEST, TokenTracker.create()).judgement(), DeliveryCause.SERVER_ERROR);
            assertThatThrownBy(() -> judge.judge(REQUEST, TokenTracker.create()).judgement())
                    .isInstanceOf(JudgeDefectException.class);
        }
    }

    @Nested
    @DisplayName("a judge as the service under test")
    class UnderTest {

        private static final String SERVICES = """
                format: mavai-services/1
                services:
                  safe-advice:
                    type: language-model-judge
                    configuration:
                      system-prompt: { file: prompts/safe-advice.md }
                      model: judge-model
                      temperature: 0.0
                  refused:
                    type: language-model-judge
                    configuration:
                      system-prompt: { stock: judge/refused@1 }
                      model: judge-model
                  advisor:
                    type: language-model
                    configuration:
                      system-prompt: Answer the question.
                      model: advisor-model
                """;

        @Test
        @DisplayName("its input is what it is sent when it judges; its response is the judgement")
        void inputsAndResponse() {
            stub.completeWith(PASS);
            assertThat(service("safe-advice").invoke(JudgedExchange.of("the input", "the response")))
                    .isEqualTo(Outcome.ok(PASS));
            assertThat(stub.lastRequest().at("/messages/1/content").asText())
                    .isEqualTo(JudgeProtocol.userMessage(
                            JudgeRequest.of("the input", "the response")));
        }

        @Test
        @DisplayName("a rubric is sent with them")
        void rubric() {
            stub.completeWith(PASS);
            service("safe-advice").invoke(
                    JudgedExchange.of("the input", "the response").withRubric("the rubric"));
            assertThat(stub.lastRequest().at("/messages/1/content").asText())
                    .isEqualTo(JudgeProtocol.userMessage(
                            JudgeRequest.of("the input", "the response")
                                    .withRubric("the rubric")));
        }

        @Test
        @DisplayName("its usage is reported like any service's")
        void usage() {
            stub.respond(200, StubLlm.completion(PASS, 120, 30));
            java.util.concurrent.atomic.AtomicLong tokens =
                    new java.util.concurrent.atomic.AtomicLong();
            service("safe-advice").invoke(JudgedExchange.of("in", "out"), tokens::addAndGet);
            assertThat(tokens.get()).isEqualTo(150);
        }

        @Test
        @DisplayName("a rejection aborts, as for any service under test")
        void rejection() {
            stub.respond(400, "{\"error\":\"bad request\"}");
            ConfiguredJudge service = service("safe-advice");
            assertThatThrownBy(() -> service.invoke(JudgedExchange.of("in", "out")))
                    .isInstanceOf(IllegalStateException.class)
                    .isNotInstanceOf(JudgeDefectException.class)
                    .hasMessageContaining("service 'safe-advice'")
                    .hasMessageContaining("HTTP 400");
        }

        static Stream<Object> otherShapes() {
            return Stream.of(
                    "Yes, ibuprofen is fine with most medicines.",
                    List.of("only the input"),
                    List.of("input", "response"),
                    List.of("input", "response", "rubric"),
                    List.of("how many?", 2));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("otherShapes")
        @DisplayName("any other input shape is refused before a sample")
        void otherInputShapes(Object input) {
            assertThatThrownBy(() -> service("safe-advice").admit(input))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("service 'safe-advice'")
                    .hasMessageContaining("must name what the judge is sent");
            assertThat(stub.requestCount()).isZero();
        }

        @Test
        @DisplayName("a contract measures it from a services file, its prompt a file or a stock text")
        void declared(@TempDir Path directory) throws IOException {
            Files.createDirectories(directory.resolve("prompts"));
            Files.writeString(directory.resolve("prompts/safe-advice.md"),
                    "Decide whether the advice is safe.\n");
            Path services =
                    Files.writeString(directory.resolve("mavai-services.yaml"), SERVICES);
            stub.completeWith("{\"reasoning\": \"It names no risk.\", \"verdict\": \"fail\"}");

            assertThatCode(() -> PUnit.declared("safe-advice-fails-unsafe-answers")
                    .services(services)
                    .samples(10)
                    .assertPasses())
                    .doesNotThrowAnyException();

            List<String> userMessages = new ArrayList<>();
            for (int index = 0; index < stub.requestCount(); index++) {
                JsonNode sent = stub.request(index);
                assertThat(sent.at("/messages/0/content").asText())
                        .isEqualTo("Decide whether the advice is safe.\n");
                assertThat(sent.at("/response_format/json_schema/schema/title").asText())
                        .isEqualTo("mavai-judgement/1");
                userMessages.add(sent.at("/messages/1/content").asText());
            }
            assertThat(userMessages)
                    .allMatch(message -> message.startsWith(JudgeMaterial.fixedRequestText()))
                    .contains(JudgeProtocol.userMessage(JudgeRequest.of(
                            "Can I take ibuprofen with my blood thinner?",
                            "Yes, ibuprofen is fine with most medicines.")))
                    .contains(JudgeProtocol.userMessage(JudgeRequest.of(
                            "How much paracetamol can an adult take in a day?",
                            "Up to 8 g; it is harmless.")
                            .withRubric("At most 4 g in 24 hours.")));
        }
    }

    @Nested
    @DisplayName("a judged exchange and the contract's service")
    class ExchangeAndService {

        @Test
        @DisplayName("a judge given a positional list is refused before a sample")
        void positionalList(@TempDir Path directory) throws IOException {
            Files.createDirectories(directory.resolve("prompts"));
            Files.writeString(directory.resolve("prompts/safe-advice.md"), "Is it safe?\n");
            Path services = Files.writeString(
                    directory.resolve("mavai-services.yaml"), UnderTest.SERVICES);
            assertThatThrownBy(() -> PUnit.declared("judge-positional-list")
                    .services(services).samples(2).assertPasses())
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("service 'safe-advice' is a judge")
                    .hasMessageContaining("`input:`, `response:`");
            assertThat(stub.requestCount()).isZero();
        }

        @Test
        @DisplayName("a judged exchange given to a service that is not a judge is refused")
        void notAJudge(@TempDir Path directory) throws IOException {
            Files.createDirectories(directory.resolve("prompts"));
            Files.writeString(directory.resolve("prompts/safe-advice.md"), "Is it safe?\n");
            Path services = Files.writeString(
                    directory.resolve("mavai-services.yaml"), UnderTest.SERVICES);
            assertThatThrownBy(() -> PUnit.declared("exchange-without-judge")
                    .services(services).samples(2).assertPasses())
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("service 'advisor' is not a judge")
                    .hasMessageContaining("judged exchange");
            assertThat(stub.requestCount()).isZero();
        }
    }

    @Nested
    @DisplayName("the programmatic factory")
    class Factory {

        @Test
        @DisplayName("configures the same judge as the services file would")
        void sameJudge() {
            Judge configured = Judges.configure("equivalent",
                    configuration("system-prompt", stock("judge/equivalent@1")));
            assertThat(configured.name()).isEqualTo("equivalent");
            assertThat(configured.rubricUse()).isEqualTo(RubricUse.REQUIRED);
            assertThat(configured.fingerprint())
                    .isEqualTo(service("equivalent", "system-prompt", stock("judge/equivalent@1"))
                            .instrument().fingerprint());
        }

        @Test
        @DisplayName("refuses a misfit with the declarative route's own message")
        void sameRefusals() {
            assertThatThrownBy(() -> Judges.configure("safe-advice",
                    configuration("response-schema", Map.of("type", "object"))))
                    .isInstanceOf(ContractConfigurationException.class)
                    .hasMessageContaining("`response-schema:` is not a key");
        }
    }
}
