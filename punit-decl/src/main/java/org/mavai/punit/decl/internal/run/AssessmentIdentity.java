package org.mavai.punit.decl.internal.run;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.mavai.punit.api.InputSupplier;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.internal.model.ContractDeclaration;
import org.mavai.punit.decl.internal.model.CriterionDeclaration;
import org.mavai.punit.decl.internal.model.FormDeclaration;
import org.mavai.punit.decl.internal.model.InputDeclaration;
import org.mavai.punit.decl.internal.model.NumericValue;
import org.mavai.punit.decl.internal.model.SetOfDeclaration;
import org.mavai.punit.decl.spi.FileInput;
import org.mavai.punit.decl.spi.MessageParts;

/** Family byte encoding of the effective checks associated with each input occurrence. */
final class AssessmentIdentity {
    static final String NAME = "mavai:assessment/1";
    private static final Comparator<String> SCALAR_ORDER = (left, right) ->
            Arrays.compare(left.codePoints().toArray(), right.codePoints().toArray());

    private AssessmentIdentity() {}

    static void add(ContractDeclaration declaration, Map<String, String> profile) {
        if (profile.containsKey(NAME)) {
            throw new ContractConfigurationException("reserved assessment covariate: " + NAME);
        }
        if (declaration.hasBoundOperands()) {
            profile.put(NAME, digest(preimage(declaration)));
        }
    }

    static String preimage(ContractDeclaration declaration) {
        List<Object> rows = new ArrayList<>();
        List<CriterionDeclaration> criteria = declaration.criteria().stream()
                .sorted(Comparator.comparing(CriterionDeclaration::name, SCALAR_ORDER)).toList();
        for (int index = 0; index < declaration.inputs().size(); index++) {
            InputDeclaration input = declaration.inputs().get(index);
            List<Object> checks = new ArrayList<>();
            for (CriterionDeclaration criterion : criteria) {
                int ordinal = 0;
                for (FormDeclaration form : criterion.forms()) {
                    FormDeclaration resolved = form.binding() == null ? form : form.byInput().get(index);
                    checks.add(check(criterion, ordinal++, resolved, form.binding() != null));
                }
                for (FormDeclaration legacy : input.expected()) {
                    checks.add(check(criterion, ordinal++, legacy, false));
                }
            }
            rows.add(List.of(canonicalInput(input.value()), checks));
        }
        rows.sort(Comparator.comparing(AssessmentIdentity::json, SCALAR_ORDER));
        return json(List.of(NAME, rows));
    }

    private static Object check(CriterionDeclaration criterion, int ordinal, FormDeclaration form, boolean bound) {
        var slack = criterion.optionalSlack();
        Object budget = slack == null ? null : slack.count() == null ? slack.display() : slack.count();
        return Arrays.asList(criterion.name(), ordinal, form.form().key(), form.view(), form.path(),
                form.form().judged() ? form.argument() : null, form.optional(), budget, operand(form, bound));
    }

    private static Object operand(FormDeclaration form, boolean bound) {
        Object value = form.argument();
        if (form.form().numeric()) {
            return NumericValue.of(value).stripTrailingZeros().toPlainString();
        }
        return switch (form.form()) {
            case JUDGE -> form.rubric();
            case EQUALS_SET -> bound ? members((List<?>) value, true)
                    : List.of("multiset", members((List<?>) value, false));
            case CONTAINS_SET -> {
                List<?> counted = members((List<?>) value, false);
                yield counted.stream().distinct().count() == counted.size() ? counted : List.of("multiset", counted);
            }
            case ONE_OF -> ((List<?>) value).stream().distinct()
                    .sorted(Comparator.comparing(AssessmentIdentity::json, SCALAR_ORDER)).toList();
            case SET_OF -> {
                SetOfDeclaration set = (SetOfDeclaration) value;
                yield List.of(members(set.required(), true), members(set.optional(), true), set.minPresent(), set.refuseExtras());
            }
            default -> value;
        };
    }

    private static List<?> members(List<?> values, boolean distinct) {
        var typed = values.stream().map(value -> {
            if (value == null) return Arrays.asList("null", null);
            if (value instanceof Boolean) return List.of("boolean", value);
            if (value instanceof Number) return List.of("number", NumericValue.of(value).stripTrailingZeros().toPlainString());
            return List.of("string", value);
        });
        return (distinct ? typed.distinct() : typed)
                .sorted(Comparator.comparing(AssessmentIdentity::json, SCALAR_ORDER)).toList();
    }

    static InputSupplier<Object> supplier(ContractDeclaration declaration, List<Object> samples) {
        if (!declaration.hasBoundOperands()) return InputSupplier.from(() -> samples);
        String identity = corpus(declaration);
        return new InputSupplier<>() {
            public List<Object> all() { return samples; }
            public String identity() { return identity; }
        };
    }

    static String corpus(ContractDeclaration declaration) {
        List<Object> inputs = declaration.inputs().stream().map(input -> canonicalInput(input.value())).toList();
        boolean text = inputs.stream().allMatch(String.class::isInstance);
        List<String> sorted = inputs.stream().map(value -> text ? (String) value : json(value)).sorted(SCALAR_ORDER).toList();
        return digest(json(text ? sorted : Map.of("typed-inputs", sorted)));
    }

    private static Object canonicalInput(Object value) {
        if (value instanceof FileInput file) {
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("kind", file.kind().key());
            properties.put("sha256", digest(file.data()));
            return Map.of("file", properties);
        }
        if (value instanceof MessageParts message) {
            return Map.of("parts", message.parts().stream().map(AssessmentIdentity::canonicalInput).toList());
        }
        if (value instanceof List<?> tuple) return tuple.stream().map(AssessmentIdentity::canonicalInput).toList();
        return value;
    }

    private static String digest(String value) {
        return digest(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String json(Object value) {
        if (value instanceof List<?> list) return list.stream().map(AssessmentIdentity::json)
                .collect(Collectors.joining(", ", "[", "]"));
        if (value instanceof Map<?, ?> map) return map.entrySet().stream()
                .map(entry -> json(entry.getKey()) + ": " + json(entry.getValue()))
                .collect(Collectors.joining(", ", "{", "}"));
        if (value instanceof Double || value instanceof Float) {
            double number = ((Number) value).doubleValue();
            if (!Double.isFinite(number)) throw new ContractConfigurationException("non-finite input number");
            if (number == 0) return Double.toString(number);
            BigDecimal decimal = new BigDecimal(value.toString()).stripTrailingZeros();
            int exponent = decimal.precision() - decimal.scale() - 1;
            if (exponent < -4 || exponent >= 16) {
                return decimal.movePointLeft(exponent).toPlainString() + "e"
                        + String.format(java.util.Locale.ROOT, "%+03d", exponent);
            }
            return decimal.toPlainString() + (decimal.scale() <= 0 ? ".0" : "");
        }
        if (!(value instanceof String text)) return String.valueOf(value);
        StringBuilder out = new StringBuilder().append('"');
        text.codePoints().forEach(cp -> {
            switch (cp) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (cp < 32) out.append(String.format("\\u%04x", cp));
                    else out.appendCodePoint(cp);
                }
            }
        });
        return out.append('"').toString();
    }
}
