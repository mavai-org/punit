package org.mavai.punit.api.criterion;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

import org.mavai.outcome.Outcome;

/**
 * A deterministic check that sees the trial's input as well as the
 * value under check: "the answer names the product the question asked
 * about".
 *
 * <p>A contract makes one with its {@code perInput} method, which the
 * compiler checks against the contract's input type. A check forgets
 * that type once made, so it serves only the criteria of the contract
 * that made it.
 *
 * @param <T> the type of the value under check
 */
public final class InputCheck<T> {

    private final BiFunction<Object, T, Outcome<?>> check;
    private final boolean statesReason;

    private InputCheck(BiFunction<Object, T, Outcome<?>> check, boolean statesReason) {
        this.check = check;
        this.statesReason = statesReason;
    }

    /**
     * A check over untyped inputs, for code that builds criteria before
     * a typed contract exists. A contract's own code uses the
     * contract's {@code perInput} method.
     */
    public static <T> InputCheck<T> forInputs(BiPredicate<Object, T> check) {
        Objects.requireNonNull(check, "check");
        return new InputCheck<>(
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
        return new InputCheck<>(check, true);
    }

    /** Whether the value holds for the given input. */
    public boolean holds(Object input, T value) {
        return check(input, value).isOk();
    }

    /** The check's outcome for the given input and value. */
    public Outcome<?> check(Object input, T value) {
        return Objects.requireNonNull(check.apply(input, value), "the check returned null");
    }

    /** Whether a failure of this check carries a reason of its own. */
    public boolean statesReason() {
        return statesReason;
    }
}
