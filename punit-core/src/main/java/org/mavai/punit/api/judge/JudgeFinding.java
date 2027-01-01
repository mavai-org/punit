package org.mavai.punit.api.judge;

import java.util.Objects;
import java.util.OptionalInt;

import org.mavai.outcome.Failure;

/**
 * What happened when a trial reached a judged check: which judge, and
 * how it ended. A check that is not judged has no finding.
 *
 * <p>How it ended is an {@link Ending}. The endings that need a reason
 * carry it: a judge's fail and its cannot-judge carry the judge's
 * explanation; an undelivered judgement carries the failed delivery.
 * A pass and a skip carry none.
 *
 * @param judge the judge's name
 * @param ending how the judged check ended for this trial
 * @param attempts the requests the judgement took
 * @param httpStatus the HTTP status of the last failed attempt, or
 *     {@link #NO_STATUS}
 * @param tokens the tokens the judge reported for this trial's
 *     judgement, 0 where it reported none
 */
public record JudgeFinding(String judge, Ending ending, int attempts, int httpStatus, long tokens,
        Judgement.Choice choice, JudgeAnswer.Usage usage) {

    public JudgeFinding(String judge, Ending ending, int attempts, int httpStatus, long tokens) {
        this(judge, ending, attempts, httpStatus, tokens, null, null);
    }

    /** The {@link #httpStatus()} of a finding with no failed HTTP attempt. */
    public static final int NO_STATUS = 0;

    public JudgeFinding {
        Objects.requireNonNull(judge, "judge");
        Objects.requireNonNull(ending, "ending");
        if (tokens < 0) {
            throw new IllegalArgumentException("tokens must not be negative: " + tokens);
        }
    }

    /**
     * A finding from one attempt with no failed HTTP status and no
     * tokens, or from none for a judge that was not asked.
     */
    public JudgeFinding(String judge, Ending ending) {
        this(judge, ending, ending instanceof Ending.Skipped ? 0 : 1, NO_STATUS, 0);
    }

    /** The finding of a judge that was not asked. */
    public static JudgeFinding skipped(String judge) {
        return new JudgeFinding(judge, new Ending.Skipped());
    }

    /** How the judged check ended, as a kind. */
    public Kind kind() {
        return switch (ending) {
            case Ending.Passed ignored -> Kind.PASSED;
            case Ending.Failed ignored -> Kind.FAILED;
            case Ending.CannotJudge ignored -> Kind.CANNOT_JUDGE;
            case Ending.Undelivered ignored -> Kind.UNDELIVERED;
            case Ending.Skipped ignored -> Kind.SKIPPED;
        };
    }

    /** The HTTP status of the last failed attempt, where there was one. */
    public OptionalInt status() {
        return httpStatus == NO_STATUS ? OptionalInt.empty() : OptionalInt.of(httpStatus);
    }

    /** The attempts beyond the first. */
    public int retries() {
        return Math.max(0, attempts - 1);
    }

    /** How a judged check ended for one trial. */
    public sealed interface Ending {

        /** The judge answered pass. */
        record Passed() implements Ending { }

        /** The judge answered fail, and said why. */
        record Failed(Failure reason) implements Explained {
            public Failed {
                Objects.requireNonNull(reason, "reason");
            }
        }

        /** The judge answered that it cannot judge this response, and said why. */
        record CannotJudge(Failure reason) implements Explained {
            public CannotJudge {
                Objects.requireNonNull(reason, "reason");
            }
        }

        /** The judge delivered nothing usable; the reason is the failed delivery. */
        record Undelivered(Failure reason) implements Explained {
            public Undelivered {
                Objects.requireNonNull(reason, "reason");
            }
        }

        /** The judge was not asked, because the trial had already failed its criterion. */
        record Skipped() implements Ending { }

        /** An ending that carries its reason. */
        sealed interface Explained extends Ending permits Failed, CannotJudge, Undelivered {

            /** Why the check did not pass. */
            Failure reason();
        }
    }

    /** How a judged check ended, without its reason: the form counted and reported. */
    public enum Kind {

        /** The judge answered pass. */
        PASSED,

        /** The judge answered fail. */
        FAILED,

        /** The judge answered that it cannot judge this response. */
        CANNOT_JUDGE,

        /** The judge delivered nothing usable. */
        UNDELIVERED,

        /**
         * The judge was not asked, because the trial had already failed
         * its criterion.
         */
        SKIPPED;

        /** Whether the judge reached a decision: a pass or a fail. */
        public boolean decided() {
            return this == PASSED || this == FAILED;
        }

        /**
         * Whether the judge was asked and reached no decision. Such a
         * trial counts neither for the service nor against it.
         */
        public boolean undecided() {
            return this == CANNOT_JUDGE || this == UNDELIVERED;
        }
    }
}
