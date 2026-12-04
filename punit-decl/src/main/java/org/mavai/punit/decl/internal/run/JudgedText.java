package org.mavai.punit.decl.internal.run;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/** How a value reads to a judge: text as it is, structure as its JSON text. */
final class JudgedText {

    private static final ObjectMapper JSON = new ObjectMapper();

    private JudgedText() {}

    static String of(Object value) {
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof org.w3c.dom.Node node) {
            return node.getTextContent();
        }
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException error) {
            return String.valueOf(value);
        }
    }
}
