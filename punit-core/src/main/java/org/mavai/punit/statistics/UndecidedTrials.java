package org.mavai.punit.statistics;

/**
 * Deciding a pass-rate criterion some of whose trials are undecided: a
 * judge was asked and reached no decision. Such a trial counts neither
 * for the service nor against it, so the criterion's own rule decides
 * twice, with the undecided trials counted as fails and as passes.
 * Where the two decisions agree, that is the verdict; where they
 * differ, the undecided trials decide the outcome and the verdict is
 * INCONCLUSIVE.
 */
public final class UndecidedTrials {

    private UndecidedTrials() {
    }

    /**
     * The verdict of the two decisions.
     *
     * @param asFails the rule's verdict with the undecided trials counted
     *     as fails
     * @param asPasses the rule's verdict with them counted as passes
     * @return the common verdict, or INCONCLUSIVE where they differ
     */
    public static RuleVerdict bothWays(RuleVerdict asFails, RuleVerdict asPasses) {
        return asFails == asPasses ? asFails : RuleVerdict.INCONCLUSIVE;
    }

    /**
     * The zero-failures rule: PASS when no trial failed, FAIL when one
     * did, INCONCLUSIVE with no trials.
     *
     * @param failed the trials counted as failed
     * @param total the trials in all
     */
    public static RuleVerdict zeroFailures(int failed, int total) {
        if (total == 0) {
            return RuleVerdict.INCONCLUSIVE;
        }
        return failed == 0 ? RuleVerdict.PASS : RuleVerdict.FAIL;
    }

    /**
     * A baseline's success count. A baseline's rate counts its undecided
     * trials as fails; the count least favourable to the service under
     * test counts them as passes.
     *
     * @param observedRate the baseline's observed pass rate
     * @param trials the baseline's trials
     * @param undecided the baseline's undecided trials
     * @param undecidedAsPasses whether to count them as passes
     */
    public static int baselineSuccesses(
            double observedRate, int trials, int undecided, boolean undecidedAsPasses) {
        return (int) Math.round(observedRate * trials) + (undecidedAsPasses ? undecided : 0);
    }
}
