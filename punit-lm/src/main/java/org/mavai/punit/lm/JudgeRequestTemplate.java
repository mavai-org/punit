package org.mavai.punit.lm;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.mavai.punit.api.judge.JudgeRequest;

/**
 * A judge's own user message, declared as {@code request-template:}.
 *
 * <p>The template is sent in place of the default layout: the whole
 * user message, with each placeholder replaced. The placeholders are
 * {@code {{input}}}, {@code {{response}}} and {@code {{rubric}}}, with
 * optional spaces or tabs inside the braces. A backslash directly
 * before two opening braces writes the braces literally and is itself
 * not sent. Any other pair of opening braces is refused, and so is a
 * template with no {@code {{response}}}: a judge that is not shown the
 * response judges nothing.
 *
 * <p>The template is read once, when it is declared. A replaced value
 * is never read again, so placeholder syntax inside an input or a
 * response is ordinary text. A value is inserted exactly as given; an
 * absent rubric is the empty string.
 */
final class JudgeRequestTemplate {

    static final String KEY = "request-template";

    /** An escaped pair of braces, a placeholder, or a pair that begins neither. */
    private static final Pattern TOKEN =
            Pattern.compile("\\\\\\{\\{|\\{\\{[ \\t]*([a-z]*)[ \\t]*\\}\\}|\\{\\{");
    private static final String ESCAPED_BRACES = "\\{{";

    private enum Placeholder { INPUT, RESPONSE, RUBRIC }

    /** One piece of the message: literal text, or a placeholder to fill. */
    private record Piece(String text, Placeholder placeholder) {}

    private final String text;
    private final List<Piece> pieces;

    private JudgeRequestTemplate(String text, List<Piece> pieces) {
        this.text = text;
        this.pieces = List.copyOf(pieces);
    }

    /**
     * Why the template is refused; empty for one that is not.
     */
    static Optional<String> refusal(String template) {
        boolean response = false;
        Matcher token = TOKEN.matcher(template);
        while (token.find()) {
            if (token.group().equals(ESCAPED_BRACES)) {
                continue;
            }
            Placeholder placeholder = placeholder(token.group(1));
            if (placeholder == null) {
                String at = template.substring(token.start(),
                        Math.min(template.length(), token.start() + 24)).lines().findFirst()
                        .orElse("{{");
                return Optional.of("`" + at + "` begins no placeholder — the placeholders are "
                        + "`{{input}}`, `{{response}}` and `{{rubric}}`, and `\\{{` writes two "
                        + "literal braces");
            }
            response |= placeholder == Placeholder.RESPONSE;
        }
        return response
                ? Optional.empty()
                : Optional.of("it has no `{{response}}` placeholder — a judge that is not shown "
                        + "the response judges nothing");
    }

    /**
     * The template, read once.
     *
     * @throws IllegalArgumentException if {@link #refusal} refuses it
     */
    static JudgeRequestTemplate of(String template) {
        refusal(template).ifPresent(reason -> {
            throw new IllegalArgumentException("request template refused: " + reason);
        });
        List<Piece> pieces = new ArrayList<>();
        Matcher token = TOKEN.matcher(template);
        int at = 0;
        while (token.find()) {
            pieces.add(new Piece(template.substring(at, token.start()), null));
            pieces.add(token.group().equals(ESCAPED_BRACES)
                    ? new Piece("{{", null)
                    : new Piece("", placeholder(token.group(1))));
            at = token.end();
        }
        pieces.add(new Piece(template.substring(at), null));
        return new JudgeRequestTemplate(template, pieces);
    }

    /** The template's text, exactly as declared: a member of the judge's fingerprint. */
    String text() {
        return text;
    }

    /** Whether the template has a {@code {{rubric}}} placeholder. */
    boolean readsRubric() {
        return pieces.stream().anyMatch(piece -> piece.placeholder() == Placeholder.RUBRIC);
    }

    /** The user message of one judge request. */
    String render(JudgeRequest request) {
        StringBuilder message = new StringBuilder();
        for (Piece piece : pieces) {
            if (piece.placeholder() == null) {
                message.append(piece.text());
                continue;
            }
            message.append(switch (piece.placeholder()) {
                case INPUT -> request.input();
                case RESPONSE -> request.response();
                case RUBRIC -> request.rubric().orElse("");
            });
        }
        return message.toString();
    }

    private static Placeholder placeholder(String name) {
        if (name == null) {
            return null;
        }
        return switch (name) {
            case "input" -> Placeholder.INPUT;
            case "response" -> Placeholder.RESPONSE;
            case "rubric" -> Placeholder.RUBRIC;
            default -> null;
        };
    }
}
