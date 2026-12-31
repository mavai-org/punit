package org.mavai.punit.lm;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SystemOneChoiceTest {
    @Test
    void matchesEverySystemOneWireVector() throws Exception {
        var mapper = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        try (var source = getClass().getResourceAsStream("/system-one-normalisation.json")) {
            for (var vector : mapper.readTree(source).required("cases")) {
                String id = vector.required("id").textValue();
                if (!vector.has("responseJson")) {
                    assertEquals("explicit-abstention", vector.required("event").textValue(), id);
                    continue;
                }
                String raw = vector.required("responseJson").textValue();
                var labels = Set.of("billing", "technical", "account");
                if (vector.has("error")) {
                    assertThrows(ServiceDeliveryException.class,
                            () -> SystemOneChoice.decode(raw, "router-a-v1", "route", labels), id);
                } else {
                    var reply = SystemOneChoice.decode(raw, "router-a-v1", "route", labels);
                    assertEquals(mapper.readTree(vector.required("canonicalJson").textValue()),
                            mapper.readTree(reply.text()), id);
                }
            }
        }
    }
}
