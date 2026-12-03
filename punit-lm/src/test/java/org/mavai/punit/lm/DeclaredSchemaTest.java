package org.mavai.punit.lm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.spi.ConfiguredService;
import org.mavai.punit.runtime.PUnit;

/**
 * A declared {@code response-schema:} is the declaration: it is sent
 * wherever the adapter can encode it, with no capability allowance
 * asked for beside it, and an endpoint that rejects it is reported as
 * the error it is.
 */
@DisplayName("a declared response schema")
class DeclaredSchemaTest {

    private static final String SERVICES = """
            format: mavai-services/1
            services:
              structured-greeter:
                type: language-model
                configuration:
                  system-prompt: "You greet, as JSON."
                  model: stub-model
                  response-schema:
                    type: object
                    properties: { greeting: { type: string } }
            """;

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

    private static Path services(Path directory) throws IOException {
        return Files.writeString(directory.resolve("mavai-services.yaml"), SERVICES);
    }

    @Test
    @DisplayName("loads and is sent on a generic endpoint with no capability declaration")
    void loadsAndIsSent(@TempDir Path directory) throws IOException {
        stub.completeWith("{\"greeting\": \"hello\"}");
        Path services = services(directory);
        assertThatCode(() -> PUnit.declared("greeter-answers-in-the-declared-shape")
                .services(services)
                .samples(10)
                .assertPasses())
                .doesNotThrowAnyException();
        assertThat(stub.lastRequest().at("/response_format/json_schema/schema/type").asText())
                .isEqualTo("object");
    }

    @Test
    @DisplayName("an endpoint that rejects it is reported as an error naming the service")
    void rejectionIsAnError(@TempDir Path directory) throws IOException {
        stub.respond(400, "{\"error\":\"response_format is not supported by this model\"}");
        Path services = services(directory);
        assertThatThrownBy(() -> PUnit.declared("greeter-answers-in-the-declared-shape")
                .services(services)
                .samples(10)
                .assertPasses())
                .hasStackTraceContaining("service 'structured-greeter'")
                .hasStackTraceContaining("HTTP 400")
                .hasStackTraceContaining("response_format is not supported by this model");
        assertThat(stub.requestCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("is sent through a gateway with no capability declaration")
    void gatewayNeedsNoDeclaration() {
        stub.completeWith("{}");
        ConfiguredService service = new LanguageModelServiceType().configure("svc", Map.of(
                "system-prompt", "You greet, as JSON.",
                "provider", "litellm",
                "model", "alias",
                "response-schema", Map.of("type", "object")));
        service.invoke("hi");
        assertThat(stub.lastRequest().at("/response_format/json_schema/schema/type").asText())
                .isEqualTo("object");
    }

    @Test
    @DisplayName("is still refused at load by an adapter with no way to send one")
    void adapterWithoutASchemaFieldRefuses() {
        assertThatThrownBy(() -> new LanguageModelServiceType().configure("svc", Map.of(
                "system-prompt", "You greet, as JSON.",
                "provider", "apertus",
                "response-schema", Map.of("type", "object"))))
                .isInstanceOf(ContractConfigurationException.class)
                .hasMessageContaining("provider 'apertus' has no structured-output support");
    }
}
