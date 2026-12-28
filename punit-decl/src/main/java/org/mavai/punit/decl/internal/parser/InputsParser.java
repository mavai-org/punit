package org.mavai.punit.decl.internal.parser;

import static org.mavai.punit.decl.internal.parser.Yaml.fail;
import static org.mavai.punit.decl.internal.parser.Yaml.requireMapping;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.mavai.punit.decl.spi.FileInput;
import org.mavai.punit.decl.internal.model.FormDeclaration;
import org.mavai.punit.decl.internal.model.InputDeclaration;
import org.mavai.punit.decl.spi.JudgedExchange;
import org.mavai.punit.decl.spi.MediaKind;
import org.mavai.punit.decl.spi.MessageParts;
import org.mavai.punit.decl.internal.model.PostconditionForm;

/**
 * The {@code inputs:} block: scalars, flat argument lists, file-sourced
 * parts, ordered part lists, judged exchanges, and per-input
 * {@code expected:} entries.
 * File-sourced parts resolve relative to the contract file and are read
 * once at load time, so an unreadable file refuses before any
 * invocation.
 */
final class InputsParser {

    private static final String PART_KEYS = "text/audio/image/document/file";

    private InputsParser() {}

    static List<InputDeclaration> parse(Object value, Map<String, String> views, Path baseDir,
            Roots roots) {
        if (!(value instanceof List<?> entries) || entries.isEmpty()) {
            throw fail("`inputs:` must be a non-empty list");
        }
        List<InputDeclaration> inputs = new ArrayList<>();
        int index = 0;
        for (Object entry : entries) {
            index++;
            String where = "inputs entry " + index;
            Set<String> keys = entry instanceof Map<?, ?> mapping
                    ? mapping.keySet().stream().map(String::valueOf).collect(Collectors.toSet())
                    : Set.of();
            // `response:` marks a judged exchange; an entry-level
            // `rubric:` belongs to one and is refused without it.
            boolean exchange = keys.contains("response") || keys.contains("rubric");
            if (exchange && !keys.contains("expected")) {
                inputs.add(InputDeclaration.bare(
                        judgedExchange(requireMapping(entry, where), where)));
            } else if (exchange || (keys.contains("input") && (keys.contains("values") || keys.contains("expected")))) {
                Map<String, Object> pair = requireMapping(entry, where);
                if (!exchange && !Set.of("input", "expected", "values").containsAll(keys)) {
                    throw fail(where + ": invalid input binding shape: unknown ordinary input key");
                }
                Map<String, Object> values = Map.of();
                if (pair.containsKey("values")) {
                    if (!(pair.get("values") instanceof Map<?, ?> mapping)
                            || mapping.keySet().stream().anyMatch(key -> !(key instanceof String s) || s.isEmpty())) {
                        throw fail(where + ": values must be a mapping with non-empty string names");
                    }
                    values = requireMapping(pair.get("values"), where);
                }
                Object inputValue = exchange
                        ? judgedExchange(pair, where)
                        : normalised(pair.get("input"), where, baseDir, roots);
                if (!pair.containsKey("expected")) {
                    inputs.add(new InputDeclaration(inputValue, List.of(), values));
                    continue;
                }
                String expectedWhere = "expected for input '" + display(inputValue) + "'";
                Object expected = pair.get("expected");
                List<?> expectedEntries = expected instanceof Map<?, ?> single
                        ? List.of(single)
                        : expected instanceof List<?> list ? list : null;
                if (expectedEntries == null || expectedEntries.isEmpty()) {
                    throw fail(expectedWhere + ": `expected:` is a form or a non-empty list of forms");
                }
                List<FormDeclaration> forms = new ArrayList<>();
                for (Object formEntry : expectedEntries) {
                    forms.add(FormParser.parseExpected(
                            requireMapping(formEntry, expectedWhere), expectedWhere, views,
                            rubric -> rubricText(rubric, expectedWhere, baseDir, roots)));
                }
                for (FormDeclaration declaration : forms) {
                    if (declaration.form() == PostconditionForm.PARSES) {
                        throw fail(expectedWhere + ": `parses:` is a criterion-level form");
                    }
                }
                inputs.add(new InputDeclaration(inputValue, forms, values));
            } else {
                inputs.add(InputDeclaration.bare(normalised(entry, where, baseDir, roots)));
            }
        }
        return inputs;
    }

    private static final List<String> EXCHANGE_KEYS = List.of("input", "response", "rubric");

    /**
     * An input entry naming what a judge under test is sent:
     * {@code input:}, {@code response:} and an optional
     * {@code rubric:}, each a string, beside an optional
     * {@code expected:}. Whether the contract's service is a judge is
     * settled where the services file is known.
     */
    private static JudgedExchange judgedExchange(Map<String, Object> entry, String where) {
        List<String> unknown = entry.keySet().stream()
                .filter(key -> !EXCHANGE_KEYS.contains(key) && !key.equals("expected"))
                .sorted()
                .map(key -> "`" + key + ":`")
                .toList();
        if (!unknown.isEmpty()) {
            throw fail(where + ": a judged exchange takes `input:`, `response:`, `rubric:` and "
                    + "`expected:`, not " + String.join(", ", unknown));
        }
        if (!entry.containsKey("response")) {
            throw fail(where + ": `rubric:` beside `input:` belongs to a judged exchange, the "
                    + "input of a judge under test, which needs `response:`; a rubric for a "
                    + "judged check is written under `expected:`, beside `judge:`");
        }
        if (!entry.containsKey("input")) {
            throw fail(where + ": a judged exchange needs `input:`, what the judged service "
                    + "was asked");
        }
        for (String key : EXCHANGE_KEYS) {
            if (entry.containsKey(key) && !(entry.get(key) instanceof String)) {
                throw fail(where + ": `" + key + ":` of a judged exchange is a string");
            }
        }
        JudgedExchange exchange = JudgedExchange.of(
                (String) entry.get("input"), (String) entry.get("response"));
        return entry.containsKey("rubric")
                ? exchange.withRubric((String) entry.get("rubric"))
                : exchange;
    }

    /**
     * One input value: a scalar, a flat list of scalars (an argument
     * tuple), a file-sourced part, or a list of parts (an ordered
     * multimodal message; a single-part list is the bare part).
     */
    private static Object normalised(Object entry, String where, Path baseDir, Roots roots) {
        if (isScalar(entry)) {
            return entry;
        }
        if (entry instanceof Map<?, ?>) {
            return part(requireMapping(entry, where), where, baseDir, roots);
        }
        if (entry instanceof List<?> list) {
            if (list.isEmpty()) {
                throw fail(where + ": a list-valued input must be non-empty");
            }
            if (list.stream().allMatch(InputsParser::isScalar)) {
                return List.copyOf(list);
            }
            if (list.stream().allMatch(item -> item instanceof Map<?, ?>)) {
                List<Object> parts = new ArrayList<>();
                for (Object item : list) {
                    parts.add(part(requireMapping(item, where), where, baseDir, roots));
                }
                return parts.size() == 1 ? parts.get(0) : new MessageParts(parts);
            }
            throw fail(where + ": a list-valued input is a flat list of scalars (splatted across "
                    + "the binding's parameters) or a list of parts (text/media), not a mix");
        }
        throw fail(where + ": an input is a scalar, a flat list of scalars, or a file-sourced "
                + "part (" + PART_KEYS + "), got " + typeName(entry));
    }

    /** A single-key input part mapping — text or a media reference. */
    private static Object part(Map<String, Object> mapping, String where, Path baseDir,
            Roots roots) {
        if (mapping.size() != 1) {
            String keys = mapping.keySet().stream().sorted().collect(Collectors.joining(", "));
            throw fail(where + ": an input part is a single-key mapping (" + PART_KEYS + "), got "
                    + "keys {" + keys + "} — an `{input, expected}` entry attaches expectations "
                    + "instead");
        }
        Map.Entry<String, Object> single = mapping.entrySet().iterator().next();
        String key = single.getKey();
        Object value = single.getValue();
        if (key.equals("text")) {
            return textValue(value, "text", where, baseDir, roots);
        }
        MediaKind kind = MediaKind.forKey(key);
        if (kind != null) {
            if (!(value instanceof String rawPath) || rawPath.isEmpty()) {
                throw fail(where + ": `" + key + ":` is a file path string");
            }
            Resolved resolved = resolveAndRead(rawPath, where, baseDir, roots);
            return new FileInput(resolved.path(), kind, resolved.data());
        }
        throw fail(where + ": unknown input part `" + key + ":` — a part is one of " + PART_KEYS
                + ", or an `{input, expected}` entry");
    }

    /** A {@code rubric:} operand — non-empty inline text, or {@code {file: <path>}} read as UTF-8 text. */
    static String rubricText(Object value, String where, Path baseDir, Roots roots) {
        boolean inline = value instanceof String text && !text.isEmpty();
        boolean fileReference = value instanceof Map<?, ?> reference
                && reference.size() == 1
                && reference.get("file") instanceof String;
        if (!inline && !fileReference) {
            throw fail(where + ": `rubric:` is non-empty text or `{file: <path>}`");
        }
        return textValue(value, "rubric", where, baseDir, roots);
    }

    /** A text value under {@code key} — an inline string, or {@code {file: <path>}} decoded as UTF-8 text. */
    private static String textValue(Object value, String key, String where, Path baseDir,
            Roots roots) {
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof Map<?, ?> reference
                && reference.size() == 1
                && reference.containsKey("file")
                && reference.get("file") instanceof String rawPath) {
            Resolved resolved = resolveAndRead(rawPath, where, baseDir, roots);
            try {
                return StandardCharsets.UTF_8.newDecoder()
                        .decode(java.nio.ByteBuffer.wrap(resolved.data()))
                        .toString();
            } catch (CharacterCodingException error) {
                throw fail(where + ": `" + key + ":` file is not valid UTF-8 text: " + error, error);
            }
        }
        throw fail(where + ": `" + key + ":` is a string or a `{file: <path>}` mapping");
    }

    private record Resolved(Path path, byte[] data) {}

    /**
     * Resolves a file-sourced part's path relative to the contract file
     * and reads it — resolution is never against the working directory,
     * and a file that cannot be read is a load-time authoring error.
     */
    private static Resolved resolveAndRead(String rawPath, String where, Path baseDir,
            Roots roots) {
        Path rooted = roots.resolve(rawPath, where);
        Path resolved;
        if (rooted != null) {
            resolved = rooted;
        } else {
            if (baseDir == null) {
                throw fail(where + ": a file-sourced input needs a contract loaded from disk to "
                        + "resolve '" + rawPath + "' relative to it");
            }
            resolved = baseDir.resolve(rawPath).normalize();
        }
        try {
            return new Resolved(resolved, Files.readAllBytes(resolved));
        } catch (IOException error) {
            throw fail(where + ": cannot read input file " + resolved + ": " + error.getMessage(),
                    error);
        }
    }

    private static boolean isScalar(Object value) {
        return value instanceof String || value instanceof Number || value instanceof Boolean;
    }

    private static String typeName(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }

    private static String display(Object inputValue) {
        String text = String.valueOf(inputValue);
        return text.length() <= 80 ? text : text.substring(0, 77) + "...";
    }
}
