package org.mavai.punit.lm.mockserver;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * One running {@code mavai-mock-lm} process, and the calls a test makes
 * to it beyond the chat completions punit itself sends.
 *
 * <p>Everything this class assumes about the server's interface beyond
 * the configuration format {@code mavai-mock-lm/1} is here and nowhere
 * else, because the catalog entry that specifies it (DA15) is not yet
 * written: the start command {@code --config <file>}; the first line of
 * output carrying the address as {@code http://127.0.0.1:<port>}; readiness
 * at {@code GET /health}; chat completions at {@code /v1/chat/completions};
 * the request record at {@code GET /__mock/requests?model=<model>}, a JSON
 * array whose entries hold the request body under {@code body} (or are the
 * body); and {@code POST /__mock/reset}. Requirements R1, R7 and R9 of
 * the mock bundle name these; their exact shape is to be confirmed.
 */
public final class MockLmServer implements AutoCloseable {

    private static final Pattern ADDRESS = Pattern.compile("http://127\\.0\\.0\\.1:\\d+");
    private static final Duration START_TIMEOUT = Duration.ofSeconds(20);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Process process;
    private final URI base;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private MockLmServer(Process process, URI base) {
        this.process = process;
        this.base = base;
    }

    /**
     * Starts the server with a configuration file and waits until it
     * answers {@code /health}. The process is stopped by {@link #close()},
     * and stops by itself if this JVM dies, since its standard input then
     * closes.
     */
    public static MockLmServer start(Path binary, Path configuration) throws IOException {
        Objects.requireNonNull(binary, "binary");
        Objects.requireNonNull(configuration, "configuration");
        if (!Files.isExecutable(binary)) {
            throw new IllegalStateException("mavai-mock-lm is not an executable file: " + binary);
        }
        if (!Files.isRegularFile(configuration)) {
            throw new IllegalStateException(
                    "the mock configuration is missing: " + configuration
                            + " (the mavai-R formats archive's mock/judged.yaml)");
        }
        Process process = new ProcessBuilder(
                binary.toString(), "--config", configuration.toString())
                .redirectErrorStream(true)
                .start();
        BufferedReader output = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        String first = CompletableFuture.supplyAsync(() -> {
            try {
                return output.readLine();
            } catch (IOException e) {
                return null;
            }
        }).completeOnTimeout(null, START_TIMEOUT.toSeconds(), TimeUnit.SECONDS).join();
        if (first == null) {
            process.destroyForcibly();
            throw new IllegalStateException("mavai-mock-lm printed no address within "
                    + START_TIMEOUT.toSeconds() + " s"
                    + (process.isAlive() ? "" : " and exited with " + process.exitValue()));
        }
        Matcher address = ADDRESS.matcher(first);
        if (!address.find()) {
            String rest = drain(output);
            process.destroyForcibly();
            throw new IllegalStateException(
                    "mavai-mock-lm's first line names no address: " + first + rest);
        }
        // Keep reading what the server prints, so it never blocks on a full pipe.
        Thread drainer = new Thread(() -> drain(output), "mavai-mock-lm-output");
        drainer.setDaemon(true);
        drainer.start();
        MockLmServer server = new MockLmServer(process, URI.create(address.group()));
        server.awaitHealthy();
        return server;
    }

    private static String drain(BufferedReader output) {
        StringBuilder text = new StringBuilder();
        try {
            String line;
            while ((line = output.readLine()) != null) {
                text.append('\n').append(line);
            }
        } catch (IOException ignored) {
            // the process has gone; what was read is all there is
        }
        return text.toString();
    }

    private void awaitHealthy() {
        Instant deadline = Instant.now().plus(START_TIMEOUT);
        while (Instant.now().isBefore(deadline)) {
            try {
                HttpResponse<Void> answer = http.send(
                        HttpRequest.newBuilder(base.resolve("/health")).GET().build(),
                        HttpResponse.BodyHandlers.discarding());
                if (answer.statusCode() == 200) {
                    return;
                }
            } catch (IOException notYet) {
                // not listening yet
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (!process.isAlive()) {
                break;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        close();
        throw new IllegalStateException("mavai-mock-lm at " + base + " never answered /health");
    }

    /** The chat-completions endpoint punit's language-model client is pointed at. */
    public String endpoint() {
        return base.resolve("/v1/chat/completions").toString();
    }

    /** Clears the request record and every model's call counter. */
    public void reset() {
        HttpResponse<String> answer = send(HttpRequest.newBuilder(base.resolve("/__mock/reset"))
                .POST(HttpRequest.BodyPublishers.noBody()).build());
        if (answer.statusCode() / 100 != 2) {
            throw new IllegalStateException("mavai-mock-lm refused a reset: HTTP "
                    + answer.statusCode() + " " + answer.body());
        }
    }

    /** The request bodies the server received for one model since start or reset, in order. */
    public List<JsonNode> requests(String model) {
        URI uri = base.resolve("/__mock/requests?model="
                + URLEncoder.encode(model, StandardCharsets.UTF_8));
        HttpResponse<String> answer = send(HttpRequest.newBuilder(uri).GET().build());
        if (answer.statusCode() != 200) {
            throw new IllegalStateException("mavai-mock-lm's request record answered HTTP "
                    + answer.statusCode() + " " + answer.body());
        }
        try {
            JsonNode record = MAPPER.readTree(answer.body());
            JsonNode entries = record.isArray() ? record : record.path("requests");
            List<JsonNode> bodies = new ArrayList<>();
            for (JsonNode entry : entries) {
                JsonNode body = entry.has("body") ? entry.get("body") : entry;
                if (model.equals(body.path("model").asText(entry.path("model").asText()))) {
                    bodies.add(body);
                }
            }
            return bodies;
        } catch (IOException e) {
            throw new IllegalStateException("mavai-mock-lm's request record is not JSON: "
                    + answer.body(), e);
        }
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException("mavai-mock-lm did not answer " + request.uri(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted calling " + request.uri(), e);
        }
    }

    @Override
    public void close() {
        process.destroy();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
