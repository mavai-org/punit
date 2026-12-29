package org.mavai.punit.api.criterion;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Contract;

/**
 * A deterministic check that sees the trial's input as well as the
 * value under check: "the answer names the product the question asked
 * about".
 *
 * <p>A contract makes one with its {@code perInput} method, which the
 * compiler checks against the contract's input type. The check
 * remembers the contract that made it, and a trial run under any other
 * contract refuses it rather than hand it an input of the wrong type.
 *
 * @param <T> the type of the value under check
 */
public final class InputCheck<T> {

    public record Observation(Outcome<?> outcome, org.mavai.punit.api.PostconditionResult.Evidence evidence) {}

    private final BiFunction<Object, T, Observation> observe;
    private final Class<?> contract;   // null: made over untyped inputs
    private final BiFunction<Object, T, Outcome<?>> check;
    private final boolean statesReason;
    private final Predicate<Object> applies;

    private InputCheck(Class<?> contract, BiFunction<Object, T, Outcome<?>> check,
            boolean statesReason) {
        this(contract, check, statesReason, input -> true);
    }

    private InputCheck(Class<?> contract, BiFunction<Object, T, Outcome<?>> check,
            boolean statesReason, Predicate<Object> applies) {
        this.observe = null;
        this.applies = applies;
        this.contract = contract;
        this.check = check;
        this.statesReason = statesReason;
    }

    /**
     * A check over the given contract's inputs, as the contract's
     * {@code perInput} method makes it. Only trials run under that
     * contract use it.
     *
     * @param <I> the contract's input type
     */
    public static <I, T> InputCheck<T> of(Contract<I, ?> contract, BiPredicate<I, T> check) {
        Objects.requireNonNull(contract, "contract");
        Objects.requireNonNull(check, "check");
        return new InputCheck<>(contract.getClass(),
                (input, value) -> check.test(typed(input), value)
                        ? Outcome.ok()
                        : Outcome.fail("input-check", "returned false"),
                false);
    }

    // Safe: a trial hands this check an input only when it runs under
    // the contract that made it (TrialContext.input(check, madeBy)).
    @SuppressWarnings("unchecked")
    private static <I> I typed(Object input) {
        return (I) input;
    }

    /** The contract that made the check; {@code null} for untyped inputs. */
    Class<?> contract() {
        return contract;
    }

    /**
     * A check over untyped inputs, for code that builds criteria before
     * a typed contract exists. A contract's own code uses the
     * contract's {@code perInput} method.
     */
    public static <T> InputCheck<T> forInputs(BiPredicate<Object, T> check) {
        Objects.requireNonNull(check, "check");
        return new InputCheck<>(null,
                (input, value) -> check.test(input, value)
                        ? Outcome.ok()
                        : Outcome.fail("input-check", "returned false"),
                false);
    }

    /**
     * A check over untyped inputs that states its own reason on
     * failure, for code that builds criteria before a typed contract
     * exists.
     *
     * @param check gives a pass, or a failure carrying the reason
     */
    public static <T> InputCheck<T> satisfying(BiFunction<Object, T, Outcome<?>> check) {
        Objects.requireNonNull(check, "check");
        return new InputCheck<>(null, check, true);
    }

    /** A reason-bearing check evaluated only for the inputs selected by the predicate. */
    public static <T> InputCheck<T> satisfyingWhen(Predicate<Object> applies,
            BiFunction<Object, T, Outcome<?>> check) {
        return new InputCheck<>(null, Objects.requireNonNull(check), true, Objects.requireNonNull(applies));
    }

    private InputCheck(BiFunction<Object, T, Observation> observe) {
        this.observe = Objects.requireNonNull(observe);
        this.check = (input, value) -> observe.apply(input, value).outcome();
        this.applies = input -> true;
        this.statesReason = true;
        this.contract = null;
    }

    /** Returns the selected value and check result from the same evaluation. */
    public static <T> InputCheck<T> observing(BiFunction<Object, T, Observation> observe) {
        return new InputCheck<>(observe);
    }

    Observation observe(Object input, T value) {
        return observe == null ? new Observation(check(input, value), null) : observe.apply(input, value);
    }

    boolean appliesTo(Object input) {
        return applies.test(input);
    }

    /** Whether the value holds for the given input. */
    boolean holds(Object input, T value) {
        return check(input, value).isOk();
    }

    /** The check's outcome for the given input and value. */
    Outcome<?> check(Object input, T value) {
        return Objects.requireNonNull(check.apply(input, value), "the check returned null");
    }

    /** Whether a failure of this check carries a reason of its own. */
    boolean statesReason() {
        return statesReason;
    }
}
