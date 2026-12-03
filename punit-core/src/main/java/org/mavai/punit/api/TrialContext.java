package org.mavai.punit.api;

import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

import org.mavai.punit.api.judge.Judge;

/**
 * What a criterion may know about a trial beyond the value under check:
 * the input that drove it. An input-aware check reads the input itself;
 * a judged check reads it as the text the service was sent.
 *
 * <p>A contract builds one per trial. A criterion evaluated without one
 * has no input, and its input-aware and judged checks refuse to run.
 */
public final class TrialContext {

    private static final TrialContext NONE = new TrialContext(false, null, null, null);

    private final boolean present;
    private final Object input;
    private final Supplier<String> judgedInput;
    private final Function<Judge, TokenTracker> trackers;

    private TrialContext(boolean present, Object input, Supplier<String> judgedInput,
            Function<Judge, TokenTracker> trackers) {
        this.present = present;
        this.input = input;
        this.judgedInput = judgedInput;
        this.trackers = trackers;
    }

    /**
     * The context of one trial.
     *
     * @param input the trial's input
     * @param judgedInput how the input reads to a judge; called only
     *     when a judge is asked
     * @param trackers each judge's own token account
     */
    public static TrialContext of(Object input, Supplier<String> judgedInput,
            Function<Judge, TokenTracker> trackers) {
        Objects.requireNonNull(judgedInput, "judgedInput");
        Objects.requireNonNull(trackers, "trackers");
        return new TrialContext(true, input, judgedInput, trackers);
    }

    /** The context of an evaluation that has no trial input. */
    public static TrialContext none() {
        return NONE;
    }

    /**
     * The trial's input.
     *
     * @param check the check that asks, named in the refusal
     * @throws IllegalStateException when the evaluation has no input
     */
    public Object input(String check) {
        requirePresent(check);
        return input;
    }

    /**
     * The trial's input as a judge reads it.
     *
     * @param check the check that asks, named in the refusal
     * @throws IllegalStateException when the evaluation has no input
     */
    public String judgedInput(String check) {
        requirePresent(check);
        return Objects.requireNonNull(judgedInput.get(),
                "the contract's judgedInput(input) returned null");
    }

    /** The given judge's own token account. */
    public TokenTracker trackerFor(Judge judge) {
        requirePresent(judge.name());
        return trackers.apply(judge);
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
