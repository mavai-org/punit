package org.mavai.punit.api;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

import org.mavai.outcome.Outcome;
import org.mavai.punit.api.criterion.CriterionSampleOutcome;
import org.mavai.punit.api.criterion.CriterionSampleResult;

/**
 * The artefact assembled by {@link Contract#apply(Object, TokenTracker)}
 * for one sample. Self-sufficient — every recipient (probabilistic test
 * asserter, baseline writer, optimize meta-prompt builder, explore diff
 * renderer) consumes it without reaching back to the service contract for
 * additional state.
 *
 * <h2>Author-side note</h2>
 *
 * <p>Authors do not construct {@code ServiceContractOutcome} directly. They
 * implement {@link Contract#invoke(Object, TokenTracker) invoke}
 * returning {@link Outcome.Ok} or {@link Outcome.Fail}; the framework's
 * {@code apply} default wraps that with timing, cost diff, and
 * postcondition evaluation, then assembles this record.
 *
 * <h2>What it carries</h2>
 *
 * <ul>
 *   <li>{@link #result} — the outcome {@code invoke} returned: an
 *       {@link Outcome.Ok} wrapping the produced value or an
 *       {@link Outcome.Fail} describing an apply-level failure
 *       (transport error, refusal, no value).</li>
 *   <li>{@link #contract} — the {@link Contract} instance that judged
 *       this sample. Recipients consult it for clause descriptions
 *       and metadata; postcondition evaluation has already run, so
 *       the consumer needn't re-evaluate.</li>
 *   <li>{@link #postconditionResults} — the per-clause results of
 *       evaluating the contract against the produced value. Empty
 *       when {@code result} is {@link Outcome.Fail} (no value to
 *       evaluate).</li>
 *   <li>{@link #tokens} — the per-sample cost recorded via
 *       {@link TokenTracker} during {@code invoke}.</li>
 *   <li>{@link #duration} — wall-clock time taken by
 *       {@code invoke}.</li>
 * </ul>
 *
 * @param <I> the per-sample input type (binds {@link Contract}'s
 *            input parameter so {@code Contract<I, O>} can be carried)
 * @param <O> the per-sample output value type
 */
public record ServiceContractOutcome<I, O>(
        Outcome<O> result,
        Contract<I, O> contract,
        List<PostconditionResult> postconditionResults,
        long tokens,
        Duration duration,
        List<CriterionSampleResult> criterionSampleResults) {

    public ServiceContractOutcome {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(contract, "contract");
        Objects.requireNonNull(postconditionResults, "postconditionResults");
        Objects.requireNonNull(duration, "duration");
        Objects.requireNonNull(criterionSampleResults, "criterionSampleResults");
        if (tokens < 0) {
            throw new IllegalArgumentException("tokens must be non-negative, got " + tokens);
        }
        if (duration.isNegative()) {
            throw new IllegalArgumentException("duration must be non-negative, got " + duration);
        }
        postconditionResults = List.copyOf(postconditionResults);
        criterionSampleResults = List.copyOf(criterionSampleResults);
    }

    /**
     * Backward-compatible 5-arg constructor that defaults
     * {@link #criterionSampleResults()} to an empty list. Test fixtures
     * and call sites that don't carry per-criterion sample detail
     * construct via this overload; the framework's contract-apply path
     * constructs via the canonical 6-arg form.
     */
    public ServiceContractOutcome(
            Outcome<O> result,
            Contract<I, O> contract,
            List<PostconditionResult> postconditionResults,
            long tokens,
            Duration duration) {
        this(result, contract, postconditionResults, tokens, duration, List.of());
    }

    /**
     * Whether the trial is undecided: it failed no criterion, and a
     * judge left at least one criterion undecided. Such a trial counts
     * neither for the service nor against it.
     */
    public boolean undecided() {
        return value().isOk() && hasUndecidedCriterion();
    }

    /** Whether the trial delivered a response and passed every applicable criterion. */
    public boolean passed() {
        return value().isOk() && !hasUndecidedCriterion();
    }

    private boolean hasUndecidedCriterion() {
        return criterionSampleResults.stream().anyMatch(c -> c.outcome() == CriterionSampleOutcome.UNDECIDED);
    }

    /**
     * Derives the overall sample {@link Outcome} from the result and the
     * postcondition results. Precedence:
     *
     * <ol>
     *   <li>If {@link #result} is an {@link Outcome.Fail}, returns it
     *       — apply-level failure short-circuits everything.</li>
     *   <li>Else if any entry in {@link #postconditionResults} failed,
     *       returns {@code Outcome.fail(description, reason)} carrying
     *       the first failure.</li>
     *   <li>Else returns {@link Outcome.Ok} wrapping the produced
     *       value.</li>
     * </ol>
     *
     * <p>This is a derivation, not a stored field — the data lives on
     * {@link #result} and {@link #postconditionResults}.
     */
    public Outcome<O> value() {
        if (result instanceof Outcome.Fail<O> f) {
            return f;
        }
        // When per-criterion sample detail is present, the criteria's own
        // acceptance predicates decide the trial — a criterion may accept
        // a sample whose optional checks failed within its declared
        // optional-slack budget (partial credit), so a flat any-failed
        // walk would overrule the criterion's judgement. The flat walk
        // remains the fallback for outcomes constructed without
        // per-criterion detail (the back-compat constructor).
        if (!criterionSampleResults.isEmpty()) {
            for (CriterionSampleResult c : criterionSampleResults) {
                if (c.outcome() == CriterionSampleOutcome.FAIL) {
                    if (c.reason().isPresent()) {
                        return Outcome.fail(c.reason().get().failure());
                    }
                    for (PostconditionResult r : c.postconditionResults()) {
                        if (r.failed()) {
                            return Outcome.fail(r.description(),
                                    r.failureReason().orElse("postcondition failed"));
                        }
                    }
                    return Outcome.fail(c.criterionId(), "criterion failed the sample");
                }
            }
            return result;
        }
        for (PostconditionResult r : postconditionResults) {
            if (r.failed()) {
                return Outcome.fail(r.description(),
                        r.failureReason().orElse("postcondition failed"));
            }
        }
        return result;
    }
}
