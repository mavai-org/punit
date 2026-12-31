package org.mavai.punit.lm;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.Comparator;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/**
 * One spelling per JSON value, as RFC 8785 writes it: members sorted by
 * key, no whitespace, numbers in their shortest form ({@code 0.0} is
 * {@code 0}), strings with the minimal escapes and every other character
 * as itself.
 *
 * <p>A judge's fingerprint is taken over this text, so every mavai
 * framework computes the same fingerprint for the same judge, and a
 * verdict's judge can be matched with the judge's own records whichever
 * framework wrote them.
 */
final class CanonicalJson {

    /** The length of a judge's fingerprint, in hexadecimal characters. */
    static final int FINGERPRINT_LENGTH = 12;

    private CanonicalJson() {}

    /**
     * The fingerprint of a judge's content-determining configuration:
     * the first 12 hexadecimal characters of the SHA-256 digest of its
     * canonical text.
     */
    static String fingerprint(Map<String, ?> content) {
        return digest(text(content)).substring(0, FINGERPRINT_LENGTH);
    }

    /** System One signs compact JSON ordered by Unicode scalar values. */
    static String questionFingerprint(Map<?, ?> questions) {
        var out = new StringBuilder();
        write(questions, out, (a, b) -> Arrays.compare(a.codePoints().toArray(), b.codePoints().toArray()));
        return digest(out.toString());
    }

    private static String digest(String canonical) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("SHA-256 is unavailable", absent);
        }
    }

    /** The canonical text of a value made of maps, collections, strings, numbers and booleans. */
    static String text(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out, Comparator.naturalOrder());
        return out.toString();
    }

    private static void write(Object value, StringBuilder out, Comparator<String> order) {
        switch (value) {
            case Boolean flag -> out.append(flag.booleanValue());
            case Integer whole -> out.append(whole.intValue());
            case Long whole -> out.append(whole.longValue());
            case Number number -> out.append(number(number.doubleValue()));
            case String string -> quote(string, out);
            case Collection<?> items -> {
                out.append('[');
                String separator = "";
                for (Object item : items) {
                    out.append(separator);
                    write(item, out, order);
                    separator = ",";
                }
                out.append(']');
            }
            case Map<?, ?> members -> {
                Map<String, Object> sorted = new TreeMap<>(order);
                members.forEach((key, member) -> sorted.put((String) key, member));
                out.append('{');
                String separator = "";
                for (Map.Entry<String, Object> member : sorted.entrySet()) {
                    out.append(separator);
                    quote(member.getKey(), out);
                    out.append(':');
                    write(member.getValue(), out, order);
                    separator = ",";
                }
                out.append('}');
            }
            case null, default -> throw new IllegalArgumentException(
                    "no canonical text for " + (value == null ? "null" : value.getClass().getName()));
        }
    }

    private static String number(double value) {
        double magnitude = Math.abs(value);
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("no canonical text for " + value);
        }
        if (value == Math.rint(value) && magnitude < 1e21) {
            return new BigDecimal(value).toBigInteger().toString();
        }
        if (magnitude < 1e-6 || magnitude >= 1e21) {
            // RFC 8785 writes these with an exponent; no configuration
            // key takes such a value.
            throw new IllegalArgumentException("no canonical text for " + value);
        }
        return new BigDecimal(Double.toString(value)).stripTrailingZeros().toPlainString();
    }

    private static void quote(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
