package org.mavai.punit.api;

import java.util.Objects;
import java.util.Optional;

import org.mavai.outcome.Failure;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.judge.JudgeFinding;

/**
 * The result of evaluating one postcondition against a service contract's raw
 * result.
 *
 * <p>A result is one of two kinds. A {@link Checked} result is that of a
 * check that is not judged: its outcome says whether it held. A
 * {@link Judged} result is that of a check put to a judge: the judge's
 * {@link JudgeFinding finding} says how it ended, and carries a reason
 * only where the ending calls for one. Each kind has one source for its
 * {@link Status}.
 */
public sealed interface PostconditionResult
        permits PostconditionResult.Checked, PostconditionResult.Judged {

    /** How a check ended for one trial. */
    enum Status {

        /** The check held. */
        PASSED,

        /** The check did not hold. */
        FAILED,

        /**
         * A judge was asked and reached no decision: it answered that
         * it cannot judge, or delivered nothing usable.
         */
        UNDECIDED,

        /** A judge was not asked, the trial having already failed. */
        SKIPPED
    }

    /** Human-readable description of what was checked. */
    String description();

    /** Whether the check is required; an optional check counts against its criterion's slack. */
    boolean required();

    /** How the check ended. */
    Status status();

    /**
     * The failure, for a check that failed; empty otherwise. For a check
     * that is not judged this is the failure its {@link Outcome.Fail}
     * carried; for a judged check, the judge's explanation.
     */
    Optional<Failure> failure();

    /** The judge's finding; empty for a check that is not judged. */
    default Optional<JudgeFinding> judge() {
        return Optional.empty();
    }

    default boolean passed() {
        return status() == Status.PASSED;
    }

    /**
     * Whether the check failed. A judged check fails only on its
     * judge's fail: a judge that reached no decision, or was not asked,
     * has not failed the check.
     */
    default boolean failed() {
        return status() == Status.FAILED;
    }

    /**
     * Whether a judge was asked and reached no decision: it answered
     * that it cannot judge, or delivered nothing usable.
     */
    default boolean undecided() {
        return status() == Status.UNDECIDED;
    }

    /** Whether a judge was not asked, the trial having already failed. */
    default boolean skipped() {
        return status() == Status.SKIPPED;
    }

    /**
     * @return the failure reason, or empty if the check did not fail
     */
    default Optional<String> failureReason() {
        return failure().map(Failure::message);
    }

    /**
     * The failure's symbolic name. For a check that is not judged this
     * is the {@code name} field of the {@link Outcome.Fail} it returned —
     * typically a stable identifier the author supplied when
     * constructing {@code Outcome.fail(name, message)} (e.g.
     * {@code "unknown-action"}, {@code "empty-actions"}).
     *
     * <p>Aggregators can bucket on the name to distinguish multiple
     * failure modes within a single clause description: one clause
     * called {@code "All actions known"} may emit several distinct
     * named failures across a run.
     *
     * @return the failure name, or empty if the check did not fail
     */
    default Optional<String> failureName() {
        return failure().map(f -> f.id().name());
    }

    /**
     * @return {@code "{description}: {reason}"} when failed,
     *         just {@code description} otherwise
     */
    default String failureMessage() {
        return failureReason()
                .map(reason -> description() + ": " + reason)
                .orElse(description());
    }

    /**
     * The result of a check that is not judged.
     *
     * @param description human-readable description of what was checked
     * @param outcome {@link Outcome.Ok} if the postcondition held,
     *                {@link Outcome.Fail} otherwise (the failure carries
     *                the reason)
     * @param required whether the check is required
     */
    record Evidence(String form, String path, String expected, String observed) {
        public Evidence {
            expected = excerpt(expected);
            observed = excerpt(observed);
            path = excerpt(path);
        }

        private static String excerpt(String text) {
            if (text == null || text.codePointCount(0, text.length()) <= 256) return text;
            return text.substring(0, text.offsetByCodePoints(0, 255)) + "…";
        }
    }

    record Checked(String description, Outcome<?> outcome, boolean required, Evidence evidence)
            implements PostconditionResult {

        public Checked(String description, Outcome<?> outcome, boolean required) {
            this(description, outcome, required, null);
        }

        public Checked {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(outcome, "outcome");
        }

        @Override
        public Status status() {
            return outcome.isOk() ? Status.PASSED : Status.FAILED;
        }

        @Override
        public Optional<Failure> failure() {
            return switch (outcome) {
                case Outcome.Fail<?> f -> Optional.of(f.failure());
                case Outcome.Ok<?> ignored -> Optional.empty();
            };
        }
    }

    /**
     * The result of a judged check. Its finding's
     * {@link JudgeFinding.Ending ending} decides its status, and carries
     * the reason where there is one: the judge's explanation for a fail
     * or a cannot-judge, the failed delivery for an undelivered
     * judgement.
     *
     * @param description human-readable description of what was checked
     * @param required whether the check is required
     * @param finding which judge, and how the check ended
     */
    record Judged(String description, boolean required, JudgeFinding finding, int checkIndex)
            implements PostconditionResult {

        public Judged(String description, boolean required, JudgeFinding finding) {
            this(description, required, finding, -1);
        }

        public Judged {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(finding, "finding");
        }

        @Override
        public Status status() {
            return switch (finding.ending()) {
                case JudgeFinding.Ending.Passed ignored -> Status.PASSED;
                case JudgeFinding.Ending.Failed ignored -> Status.FAILED;
                case JudgeFinding.Ending.CannotJudge ignored -> Status.UNDECIDED;
                case JudgeFinding.Ending.Undelivered ignored -> Status.UNDECIDED;
                case JudgeFinding.Ending.Skipped ignored -> Status.SKIPPED;
            };
        }

        /** The judge's explanation, for a judge's fail; empty otherwise. */
        @Override
        public Optional<Failure> failure() {
            return finding.ending() instanceof JudgeFinding.Ending.Failed failed
                    ? Optional.of(failed.reason())
                    : Optional.empty();
        }

        /**
         * Why the check did not pass: the judge's explanation for a fail
         * or a cannot-judge, the failed delivery for an undelivered
         * judgement; empty for a pass or a skip.
         */
        public Optional<Failure> reason() {
            return finding.ending() instanceof JudgeFinding.Ending.Explained explained
                    ? Optional.of(explained.reason())
                    : Optional.empty();
        }

        @Override
        public Optional<JudgeFinding> judge() {
            return Optional.of(finding);
        }
    }

    /** A passing result of a required check that is not judged. */
    static PostconditionResult passed(String description) {
        return new Checked(description, Outcome.ok(), true);
    }

    /** A passing result carrying the check's required/optional standing. */
    static PostconditionResult passed(String description, boolean required) {
        return new Checked(description, Outcome.ok(), required);
    }

    /**
     * Construct a failed result with a synthetic failure (name is the
     * description). Used for results that don't originate from an
     * author-supplied {@link Outcome.Fail} — for example, derivation
     * exceptions caught by the framework, or skipped-children entries
     * where the parent derivation failed.
     */
    static PostconditionResult failed(String description, String reason) {
        Objects.requireNonNull(reason, "reason");
        return new Checked(description, Outcome.fail(description, reason), true);
    }

    /** A failed result carrying the check's required/optional standing. */
    static PostconditionResult failed(String description, String reason, boolean required) {
        Objects.requireNonNull(reason, "reason");
        return new Checked(description, Outcome.fail(description, reason), required);
    }

    /**
     * Construct a failed result that preserves an author-supplied
     * {@link Outcome.Fail}. Both the failure's name and its message
     * survive into {@link #failureName()} and {@link #failureReason()}
     * unchanged.
     */
    static PostconditionResult failed(String description, Outcome.Fail<?> failure) {
        Objects.requireNonNull(failure, "failure");
        return new Checked(description, failure, true);
    }

    /** A failed result preserving the author's failure and the check's standing. */
    static PostconditionResult failed(
            String description, Outcome.Fail<?> failure, boolean required) {
        Objects.requireNonNull(failure, "failure");
        return new Checked(description, failure, required);
    }
}
