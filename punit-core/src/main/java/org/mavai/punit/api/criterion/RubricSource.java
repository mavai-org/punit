package org.mavai.punit.api.criterion;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Where a judge's rubric comes from: a function of the input. A rubric
 * is guidance that belongs to one input, such as a reference answer. A
 * judge given a rubric source is asked only for the inputs it yields a
 * rubric for.
 *
 * <p>A contract makes one with its {@code rubric} method, which the
 * compiler checks against the contract's input type. A source forgets
 * that type once made, so it serves only the criteria of the contract
 * that made it.
 */
public final class RubricSource {

    private final Function<Object, String> source;
    private final Predicate<Object> applies;   // null: the inputs that have a rubric

    private RubricSource(Function<Object, String> source, Predicate<Object> applies) {
        this.source = source;
        this.applies = applies;
    }

    /**
     * A source over untyped inputs, for code that builds criteria
     * before a typed contract exists. A contract's own code uses the
     * contract's {@code rubric} method.
     *
     * @param source gives an input's rubric, or {@code null} when the
     *     input has none
     */
    public static RubricSource forInputs(Function<Object, String> source) {
        Objects.requireNonNull(source, "source");
        return new RubricSource(source, null);
    }

    /**
     * A source that gives no rubric and limits a judge to some inputs,
     * for code that builds criteria before a typed contract exists and
     * states its judged checks per input.
     *
     * @param inputs the inputs the judge is asked about
     */
    public static RubricSource noRubricFor(Predicate<Object> inputs) {
        Objects.requireNonNull(inputs, "inputs");
        return new RubricSource(input -> null, inputs);
    }

    /** Whether this source gives rubrics at all. */
    public boolean givesRubrics() {
        return applies == null;
    }

    /** Whether a judge given this source is asked about the input. */
    public boolean appliesTo(Object input) {
        return applies == null ? rubricFor(input).isPresent() : applies.test(input);
    }

    /** The rubric for the given input; empty when the input has none. */
    public Optional<String> rubricFor(Object input) {
        return Optional.ofNullable(source.apply(input));
    }
}
