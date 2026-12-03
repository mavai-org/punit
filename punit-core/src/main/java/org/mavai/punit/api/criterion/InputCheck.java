package org.mavai.punit.api.criterion;

import java.util.Objects;
import java.util.function.BiPredicate;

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

    private final BiPredicate<Object, T> check;

    private InputCheck(BiPredicate<Object, T> check) {
        this.check = check;
    }

    /**
     * A check over untyped inputs, for code that builds criteria before
     * a typed contract exists. A contract's own code uses the
     * contract's {@code perInput} method.
     */
    public static <T> InputCheck<T> forInputs(BiPredicate<Object, T> check) {
        Objects.requireNonNull(check, "check");
        return new InputCheck<>(check);
    }

    /** Whether the value holds for the given input. */
    public boolean holds(Object input, T value) {
        return check.test(input, value);
    }
}
