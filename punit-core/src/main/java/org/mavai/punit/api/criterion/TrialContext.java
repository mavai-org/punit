package org.mavai.punit.api.criterion;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * What a criterion may know about a trial beyond the value under check:
 * the input that drove it. An input-aware check reads the input itself;
 * a judged check reads it as the text the service was sent.
 *
 * <p>A contract builds one per trial and hands it to
 * {@link Criterion#evaluate(Object, java.util.Optional, TrialContext)}.
 * Outside this package a context can be made but not read: only the
 * framework's own criteria read it. A criterion evaluated without one
 * has no input, and its input-aware and judged checks refuse to run.
 */
public final class TrialContext {

    private static final TrialContext NONE = new TrialContext(false, null, null);

    private final boolean present;
    private final Object input;
    private final Supplier<String> judgedInput;

    private TrialContext(boolean present, Object input, Supplier<String> judgedInput) {
        this.present = present;
        this.input = input;
        this.judgedInput = judgedInput;
    }

    /**
     * The context of one trial.
     *
     * @param input the trial's input
     * @param judgedInput how the input reads to a judge; called only
     *     when a judge is asked
     */
    public static TrialContext of(Object input, Supplier<String> judgedInput) {
        Objects.requireNonNull(judgedInput, "judgedInput");
        return new TrialContext(true, input, judgedInput);
    }

    /** The context of an evaluation that has no trial input. */
    static TrialContext none() {
        return NONE;
    }

    /**
     * The trial's input.
     *
     * @param check the check that asks, named in the refusal
     * @throws IllegalStateException when the evaluation has no input
     */
    Object input(String check) {
        requirePresent(check);
        return input;
    }

    /**
     * The trial's input as a judge reads it.
     *
     * @param check the check that asks, named in the refusal
     * @throws IllegalStateException when the evaluation has no input
     */
    String judgedInput(String check) {
        requirePresent(check);
        return Objects.requireNonNull(judgedInput.get(),
                "the contract's judgedInput(input) returned null");
    }

    private void requirePresent(String check) {
        if (!present) {
            throw new IllegalStateException(
                    "The check '" + check + "' needs the trial's input, and this evaluation "
                            + "has none. Evaluate the criterion through its contract, which "
                            + "supplies the input.");
        }
    }
}
