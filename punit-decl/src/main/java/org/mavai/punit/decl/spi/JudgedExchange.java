package org.mavai.punit.decl.spi;

import java.util.AbstractList;
import java.util.Objects;
import java.util.Optional;

/**
 * The input of a judge under test: what a judge is sent when it
 * judges. A contract file names the values ({@code input:},
 * {@code response:} and an optional {@code rubric:}).
 *
 * <p>As a list it holds those values in that order, two or three of
 * them, so the entry is displayed, fingerprinted and recorded like any
 * argument list. The type records that the file named them: a judge
 * under test admits nothing else, and no other service admits one.
 */
public final class JudgedExchange extends AbstractList<String> {

    private final String input;
    private final String response;
    private final String rubric;

    private JudgedExchange(String input, String response, String rubric) {
        this.input = input;
        this.response = response;
        this.rubric = rubric;
    }

    /** An exchange with no rubric. */
    public static JudgedExchange of(String input, String response) {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(response, "response");
        return new JudgedExchange(input, response, null);
    }

    /** This exchange with the guidance for its case. */
    public JudgedExchange withRubric(String rubric) {
        Objects.requireNonNull(rubric, "rubric");
        return new JudgedExchange(input, response, rubric);
    }

    /** What the judged service was asked. */
    public String input() {
        return input;
    }

    /** The answer the judge must assess. */
    public String response() {
        return response;
    }

    /** The guidance for this case; empty when the case has none. */
    public Optional<String> rubric() {
        return Optional.ofNullable(rubric);
    }

    @Override
    public String get(int index) {
        return switch (index) {
            case 0 -> input;
            case 1 -> response;
            case 2 -> {
                if (rubric == null) {
                    throw new IndexOutOfBoundsException(index);
                }
                yield rubric;
            }
            default -> throw new IndexOutOfBoundsException(index);
        };
    }

    @Override
    public int size() {
        return rubric == null ? 2 : 3;
    }
}
