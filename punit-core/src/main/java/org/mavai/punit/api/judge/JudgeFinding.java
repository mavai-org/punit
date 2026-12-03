package org.mavai.punit.api.judge;

import java.util.Objects;

/**
 * What happened when a trial reached a judged check: which judge, and
 * how it ended. A check that is not judged has no finding.
 *
 * @param judge the judge's name
 * @param kind how the judged check ended for this trial
 */
public record JudgeFinding(String judge, Kind kind) {

    /** How a judged check ended for one trial. */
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
    }
}
