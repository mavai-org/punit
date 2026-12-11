package org.mavai.punit.lm.mockserver;

import java.nio.file.Path;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;

/**
 * Starts one {@code mavai-mock-lm} for the whole test run and points
 * punit's language-model client at it ({@code mavai.llm.endpoint}); each
 * test starts from an empty request record and fresh call counters, so a
 * fault by call number counts from that test's first call.
 *
 * <p>The build hands the binary and the configuration over as the system
 * properties {@code punit.mockserver.binary} and
 * {@code punit.mockserver.config}. A run without them fails: these tests
 * are never skipped.
 */
public final class MockServerExtension
        implements BeforeAllCallback, BeforeEachCallback, ParameterResolver {

    private static final ExtensionContext.Namespace NAMESPACE =
            ExtensionContext.Namespace.create(MockServerExtension.class);

    @Override
    public void beforeAll(ExtensionContext context) {
        server(context);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        server(context).reset();
    }

    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
        return parameter.getParameter().getType() == MockLmServer.class;
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
        return server(context);
    }

    private static MockLmServer server(ExtensionContext context) {
        return context.getRoot().getStore(NAMESPACE)
                .getOrComputeIfAbsent("server", key -> start(), Running.class)
                .server();
    }

    private static Running start() {
        String binary = required("punit.mockserver.binary");
        String configuration = required("punit.mockserver.config");
        try {
            MockLmServer server = MockLmServer.start(Path.of(binary), Path.of(configuration));
            System.setProperty("mavai.llm.endpoint", server.endpoint());
            System.setProperty("mavai.llm.api-key", "mock-server-needs-no-key");
            return new Running(server);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("could not start mavai-mock-lm " + binary, e);
        }
    }

    private static String required(String property) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("system property " + property + " is not set: "
                    + "run these tests through the mockServerTest task");
        }
        return value;
    }

    /** Stops the server when the run's root context closes (a stored AutoCloseable is closed). */
    private record Running(MockLmServer server) implements AutoCloseable {
        @Override
        public void close() {
            System.clearProperty("mavai.llm.endpoint");
            System.clearProperty("mavai.llm.api-key");
            server.close();
        }
    }
}
