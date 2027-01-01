package org.mavai.punit.internal.engine.baseline;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Offline structural validation against the bundled mavai-R interchange schema. */
final class BaselineV2Schema {
    static final String RESOURCE = "mavai-baseline-2.schema.json";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Schema SCHEMA = load();

    private BaselineV2Schema() {}

    private static Schema load() {
        try (var stream = BaselineV2Schema.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) throw new IllegalStateException("Missing bundled " + RESOURCE);
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(stream);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void validate(Map<String, Object> root) {
        if (root.get("judgeBindings") instanceof Map<?, ?> block && block.containsKey("version")
                && !JudgeBindings.VERSION.equals(block.get("version"))) {
            throw new IllegalArgumentException("unsupported-component");
        }
        JsonNode document = MAPPER.valueToTree(root);
        var errors = SCHEMA.validate(document);
        if (!errors.isEmpty()) throw new IllegalArgumentException("invalid-record: " + errors.getFirst());
    }
}
