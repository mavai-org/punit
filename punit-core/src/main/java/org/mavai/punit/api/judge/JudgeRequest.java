package org.mavai.punit.api.judge;

import java.util.Objects;
import java.util.Optional;

/**
 * What a judge is asked: the input the service was sent, the response
 * to judge, and the rubric where the input has one. All three are text;
 * a structured value is given as its JSON text.
 */
public final class JudgeRequest {

    private final String input;
    private final String response;
    private final String rubric;

    private JudgeRequest(String input, String response, String rubric) {
        this.input = input;
        this.response = response;
        this.rubric = rubric;
    }

    /** A request with no rubric. */
    public static JudgeRequest of(String input, String response) {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(response, "response");
        return new JudgeRequest(input, response, null);
    }

    /** This request with the rubric that belongs to its input. */
    public JudgeRequest withRubric(String rubric) {
        Objects.requireNonNull(rubric, "rubric");
        return new JudgeRequest(input, response, rubric);
    }

    /** The input, as it was sent to the service. */
    public String input() {
        return input;
    }

    /** The response, or the part of it, to judge. */
    public String response() {
        return response;
    }

    /** The rubric for this input; empty when the input has none. */
    public Optional<String> rubric() {
        return Optional.ofNullable(rubric);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof JudgeRequest that
                && input.equals(that.input)
                && response.equals(that.response)
                && Objects.equals(rubric, that.rubric);
    }

    @Override
    public int hashCode() {
        return Objects.hash(input, response, rubric);
    }

    @Override
    public String toString() {
        return "JudgeRequest[input=" + input + ", response=" + response
                + (rubric == null ? "" : ", rubric=" + rubric) + "]";
    }
}
