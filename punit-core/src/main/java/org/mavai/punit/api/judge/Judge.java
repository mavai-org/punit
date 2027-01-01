package org.mavai.punit.api.judge;

import org.mavai.punit.api.TokenTracker;

/**
 * An instrument that decides, for one response, something no comparison
 * can: whether advice is safe, whether an answer means the same as a
 * reference, whether a request was refused. A criterion names its judge
 * with {@code judgedBy}.
 *
 * <p>A judge is usually a language model, but nothing here says so: a
 * classifier, or a replay of human review, is a judge too. The
 * language-model judge is in {@code punit-lm}.
 *
 * <p>A judge is part of what a run measures. Its {@link #name()} and
 * {@link #fingerprint()} enter the run's identity, so a baseline made
 * with one judge is never compared with a test that used another.
 */
public interface Judge {

    /**
     * The judge's name, unique among the judges of a contract. It keys
     * the judge in the run's identity and in the verdict.
     */
    String name();

    /**
     * A value that changes whenever something that determines the
     * content of this judge's judgements changes: its model, its
     * instructions, its sampling settings. Two judges with the same
     * fingerprint are the same instrument.
     */
    String fingerprint();

    /** Pre-dispatch binding of a decision judge. Other judge families have no such binding. */
    default java.util.Map<String, String> decisionIdentity() {
        return java.util.Map.of();
    }

    /**
     * Judges one response.
     *
     * @param request the input, the response and, where the input has
     *     one, the rubric
     * @param tracker the judge's own token account; a judge that has a
     *     cost records it here, never against the service under test
     * @return the judgement, or a failure when the judge delivered
     *     nothing usable, with the attempts the request took. A failure
     *     leaves the trial undecided; it is never counted against the
     *     service
     */
    JudgeAnswer judge(JudgeRequest request, TokenTracker tracker);

    /**
     * The attempts this judge allows one request: 1 unless it retries a
     * failed delivery.
     */
    default int attempts() {
        return 1;
    }

    /**
     * Whether this judge's instructions read a rubric. The default
     * leaves it unstated, and a criterion may then give the judge a
     * rubric or not.
     */
    default RubricUse rubricUse() {
        return RubricUse.UNSTATED;
    }
}
