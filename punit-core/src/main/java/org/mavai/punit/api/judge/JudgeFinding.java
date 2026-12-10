package org.mavai.punit.api.judge;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * What happened when a trial reached a judged check: which judge, and
 * how it ended. A check that is not judged has no finding.
 *
 * @param judge the judge's name
 * @param kind how the judged check ended for this trial
 * @param attempts the requests the judgement took
 * @param httpStatus the HTTP status of the last failed attempt, or
 *     {@link #NO_STATUS}
 * @param tokens the tokens the judge reported for this trial's
 *     judgement, 0 where it reported none
 */
public record JudgeFinding(String judge, Kind kind, int attempts, int httpStatus, long tokens) {

    /** The {@link #httpStatus()} of a finding with no failed HTTP attempt. */
    public static final int NO_STATUS = 0;

    /** A finding from one attempt, or from none for a judge that was not asked. */
    public JudgeFinding(String judge, Kind kind) {
        this(judge, kind, kind == Kind.SKIPPED ? 0 : 1, NO_STATUS, 0);
    }

    /** A finding for which the judge reported no tokens. */
    public JudgeFinding(String judge, Kind kind, int attempts, int httpStatus) {
        this(judge, kind, attempts, httpStatus, 0);
    }

    /** The HTTP status of the last failed attempt, where there was one. */
    public OptionalInt status() {
        return httpStatus == NO_STATUS ? OptionalInt.empty() : OptionalInt.of(httpStatus);
    }

    /** The attempts beyond the first. */
    public int retries() {
        return Math.max(0, attempts - 1);
    }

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

    public JudgeFinding {
        Objects.requireNonNull(judge, "judge");
        Objects.requireNonNull(kind, "kind");
        if (tokens < 0) {
            throw new IllegalArgumentException("tokens must not be negative: " + tokens);
        }
    }
}
