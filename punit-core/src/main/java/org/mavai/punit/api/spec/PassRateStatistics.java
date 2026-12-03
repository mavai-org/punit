package org.mavai.punit.api.spec;

/**
 * Pass-rate baseline, read by empirical variants of
 * {@code PassRate}.
 *
 * @param observedPassRate the baseline's successes / total
 * @param sampleCount      the baseline's total invocation count
 */
public record PassRateStatistics(
        double observedPassRate,
        @Override int sampleCount,
        int undecided,
        int cannotJudge) implements BaselineStatistics {

    /**
     * The statistics of a criterion whose undecided trials all had no
     * judgement delivered.
     */
    public PassRateStatistics(double observedPassRate, int sampleCount, int undecided) {
        this(observedPassRate, sampleCount, undecided, 0);
    }

    /** The statistics of a criterion whose baseline has no undecided trial. */
    public PassRateStatistics(double observedPassRate, int sampleCount) {
        this(observedPassRate, sampleCount, 0);
    }

    public PassRateStatistics {
        if (undecided < 0 || undecided > sampleCount) {
            throw new IllegalArgumentException(
                    "undecided must be in [0, sampleCount], got " + undecided);
        }
        if (cannotJudge < 0 || cannotJudge > undecided) {
            throw new IllegalArgumentException(
                    "cannotJudge must be in [0, undecided], got " + cannotJudge);
        }
        if (Double.isNaN(observedPassRate)
                || observedPassRate < 0.0
                || observedPassRate > 1.0) {
            throw new IllegalArgumentException(
                    "observedPassRate must be in [0, 1], got " + observedPassRate);
        }
        if (sampleCount < 0) {
            throw new IllegalArgumentException(
                    "sampleCount must be non-negative, got " + sampleCount);
        }
    }

    /** The undecided trials on which no usable judgement arrived. */
    public int judgeUndelivered() {
        return undecided - cannotJudge;
    }
}
