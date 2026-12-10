package org.mavai.punit.api.criterion;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

import org.mavai.punit.api.Contract;

/**
 * Where a judge's rubric comes from: a function of the input. A rubric
 * is guidance that belongs to one input, such as a reference answer. A
 * judge given a rubric source is asked only for the inputs it yields a
 * rubric for.
 *
 * <p>A contract makes one with its {@code rubric} method, which the
 * compiler checks against the contract's input type. The source
 * remembers the contract that made it, and a trial run under any other
 * contract refuses it rather than hand it an input of the wrong type.
 */
public final class RubricSource {

    private final Class<?> contract;           // null: made over untyped inputs
    private final Function<Object, String> source;
    private final Predicate<Object> applies;   // null: the inputs that have a rubric

    private RubricSource(Class<?> contract, Function<Object, String> source,
            Predicate<Object> applies) {
        this.contract = contract;
        this.source = source;
        this.applies = applies;
    }

    /**
     * A source over the given contract's inputs, as the contract's
     * {@code rubric} method makes it. Only trials run under that
     * contract use it.
     *
     * @param <I> the contract's input type
     * @param source gives an input's rubric, or {@code null} when the
     *     input has none
     */
    public static <I> RubricSource of(Contract<I, ?> contract, Function<I, String> source) {
        Objects.requireNonNull(contract, "contract");
        Objects.requireNonNull(source, "source");
        return new RubricSource(contract.getClass(), input -> source.apply(typed(input)), null);
    }

    // Safe: a trial hands this source an input only when it runs under
    // the contract that made it (TrialContext.input(check, madeBy)).
    @SuppressWarnings("unchecked")
    private static <I> I typed(Object input) {
        return (I) input;
    }

    /** The contract that made the source; {@code null} for untyped inputs. */
    Class<?> contract() {
        return contract;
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
        return new RubricSource(null, source, null);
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
        return new RubricSource(null, input -> null, inputs);
    }

    /** Whether this source gives rubrics at all. */
    boolean givesRubrics() {
        return applies == null;
    }

    /** Whether a judge given this source is asked about the input. */
    boolean appliesTo(Object input) {
        return applies == null ? rubricFor(input).isPresent() : applies.test(input);
    }

    /** The rubric for the given input; empty when the input has none. */
    Optional<String> rubricFor(Object input) {
        return Optional.ofNullable(source.apply(input));
    }
}
