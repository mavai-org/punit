package org.mavai.punit.api.criterion;

import java.util.Objects;
import java.util.function.Function;

import org.mavai.punit.api.Postcondition;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.RubricUse;

/**
 * Builds the checks of a criterion: judged checks, refusing a judge
 * misused, and the optional form of any check.
 */
final class JudgedChecks {

    private JudgedChecks() {
    }

    static <T> Postcondition.Judged<T> withoutRubric(Judge judge, Function<T, String> response) {
        Objects.requireNonNull(judge, "judge");
        Objects.requireNonNull(response, "response");
        if (judge.rubricUse() == RubricUse.REQUIRED) {
            throw new IllegalArgumentException(
                    "Judge '" + judge.name() + "' compares the response with a rubric, and "
                            + "this criterion gives it none. Use judgedBy(judge, rubric(...)).");
        }
        return Postcondition.Judged.by(judge, response);
    }

    static <T> Postcondition.Judged<T> withRubric(
            Judge judge, Function<T, String> response, RubricSource rubric) {
        Objects.requireNonNull(judge, "judge");
        Objects.requireNonNull(response, "response");
        Objects.requireNonNull(rubric, "rubric");
        if (judge.rubricUse() == RubricUse.REQUIRED && !rubric.givesRubrics()) {
            throw new IllegalArgumentException(
                    "Judge '" + judge.name() + "' compares the response with a rubric, and "
                            + "this criterion gives it none. Use judgedBy(judge, rubric(...)).");
        }
        if (judge.rubricUse() == RubricUse.NONE && rubric.givesRubrics()) {
            throw new IllegalArgumentException(
                    "Judge '" + judge.name() + "' reads no rubric, and this criterion gives "
                            + "it one. Use judgedBy(judge) without a rubric.");
        }
        return Postcondition.Judged.by(judge, response, rubric);
    }

    /** The check as an optional check of its criterion. */
    static <T> Postcondition<T> optional(Postcondition<T> check) {
        return switch (check) {
            case Postcondition.Leaf<T> leaf ->
                    new Postcondition.Leaf<>(leaf.description(), leaf.check(), false);
            case Postcondition.Matching<T> matching ->
                    new Postcondition.Matching<>(matching.description(), matching.matcher(), false);
            case Postcondition.InputAware<T> aware ->
                    new Postcondition.InputAware<>(aware.description(), aware.check(), false);
            case Postcondition.Judged<T> judged ->
                    Postcondition.Judged.of(judged.judge(), judged.response(), judged.rubric(), false);
        };
    }

    /** The whole value as the judged text: a String as it is. */
    static <T> Function<T, String> wholeValue(Judge judge) {
        return value -> {
            if (value instanceof String text) {
                return text;
            }
            throw new IllegalStateException(
                    "Judge '" + judge.name() + "' is sent the response as text, and this "
                            + "criterion's value is "
                            + (value == null ? "null" : "a " + value.getClass().getSimpleName())
                            + ". Use judgedBy(judge, value -> text) to say which part of it "
                            + "the judge is sent.");
        };
    }
}
