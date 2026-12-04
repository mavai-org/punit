package org.mavai.punit.lm;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.mavai.punit.api.judge.RubricUse;

/**
 * The judge material shipped with this module: the schema of a judge's
 * answer, the fixed text that opens every judge request, and the stock
 * instructions. Each is versioned and byte-identical in every
 * framework of the family. A published identifier's text never
 * changes; an improved text is a new version beside the old one.
 */
final class JudgeMaterial {

    /** The version of the answer every judge gives. */
    static final String JUDGEMENT_SCHEMA_VERSION = "mavai-judgement/1";

    /** The version of the request every judge is sent. */
    static final String REQUEST_LAYOUT_VERSION = "mavai-judge-request/1";

    private static final Pattern STOCK_IDENTIFIER =
            Pattern.compile("judge/[a-z0-9]+(?:-[a-z0-9]+)*@[1-9][0-9]*");

    private static final Map<String, Object> JUDGEMENT_SCHEMA =
            Json.object(read("mavai-judgement-1.schema.json"));

    private static final String FIXED_REQUEST_TEXT =
            read("request/fixed-text-1.txt").stripTrailing();

    private static final Map<String, StockInstruction> STOCK = stock();

    private JudgeMaterial() {}

    /**
     * One stock instruction.
     *
     * @param identifier its published identifier, {@code judge/<name>@<version>}
     * @param text its text, as published
     * @param rubricUse what the text states about the rubric
     */
    record StockInstruction(String identifier, String text, RubricUse rubricUse) {

        /** The name between {@code judge/} and the version. */
        String shortName() {
            return identifier.substring("judge/".length(), identifier.indexOf('@'));
        }
    }

    /** The answer every judge gives: {@code reasoning}, then {@code verdict}. */
    static Map<String, Object> judgementSchema() {
        return JUDGEMENT_SCHEMA;
    }

    /** The explanatory text that opens the user message of every judge request. */
    static String fixedRequestText() {
        return FIXED_REQUEST_TEXT;
    }

    /** Whether the text has the shape {@code judge/<name>@<version>}. */
    static boolean isStockIdentifier(String value) {
        return STOCK_IDENTIFIER.matcher(value).matches();
    }

    /** The stock instruction published under this identifier, if this release carries it. */
    static Optional<StockInstruction> stockInstruction(String identifier) {
        return Optional.ofNullable(STOCK.get(identifier));
    }

    /** The stock instructions of this release, by identifier. */
    static Map<String, StockInstruction> stockInstructions() {
        return STOCK;
    }

    private static Map<String, StockInstruction> stock() {
        Map<String, StockInstruction> stock = new LinkedHashMap<>();
        publish(stock, "judge/equivalent@1", RubricUse.REQUIRED);
        publish(stock, "judge/answers-the-question@1", RubricUse.NONE);
        publish(stock, "judge/refused@1", RubricUse.NONE);
        return Map.copyOf(stock);
    }

    private static void publish(
            Map<String, StockInstruction> stock, String identifier, RubricUse rubricUse) {
        String file = "stock/" + identifier.substring("judge/".length()) + ".md";
        stock.put(identifier, new StockInstruction(identifier, read(file), rubricUse));
    }

    private static String read(String name) {
        try (InputStream resource = JudgeMaterial.class.getResourceAsStream("judgements/" + name)) {
            if (resource == null) {
                throw new IllegalStateException("judge material '" + name + "' is missing "
                        + "from the punit-lm module");
            }
            return new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new IllegalStateException(
                    "cannot read judge material '" + name + "': " + error.getMessage(), error);
        }
    }
}
