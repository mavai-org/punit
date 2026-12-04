package org.mavai.punit.api.judge;

import java.util.Objects;
import java.util.OptionalInt;

import org.mavai.outcome.Outcome;

/**
 * What came back from one request to a {@link Judge}: the judgement, or
 * the failure when the judge delivered nothing usable, with the number
 * of attempts the request took and, for a failure that had one, the
 * HTTP status of the last attempt.
 *
 * <p>A judge that neither retries nor speaks HTTP writes
 * {@code JudgeAnswer.of(Judgement.pass())} and nothing more.
 */
public final class JudgeAnswer {

    private static final int NO_STATUS = 0;

    private final Outcome<Judgement> judgement;
    private final int attempts;
    private final int status;

    private JudgeAnswer(Outcome<Judgement> judgement, int attempts, int status) {
        this.judgement = judgement;
        this.attempts = attempts;
        this.status = status;
    }

    /** A judgement delivered at the first attempt. */
    public static JudgeAnswer of(Judgement judgement) {
        return of(Outcome.ok(Objects.requireNonNull(judgement, "judgement")));
    }

    /**
     * A judgement, or the failure of a judge that delivered nothing
     * usable, at the first attempt. A failure leaves the trial
     * undecided; it is never counted against the service.
     */
    public static JudgeAnswer of(Outcome<Judgement> judgement) {
        return new JudgeAnswer(Objects.requireNonNull(judgement, "judgement"), 1, NO_STATUS);
    }

    /** The answer of a judge that delivered nothing usable. */
    public static JudgeAnswer undelivered(String message) {
        return of(Outcome.fail("judge", "undelivered", Objects.requireNonNull(message, "message")));
    }

    /** This answer, reached after {@code attempts} attempts in all. */
    public JudgeAnswer afterAttempts(int attempts) {
        if (attempts < 1) {
            throw new IllegalArgumentException("attempts must be at least 1, was " + attempts);
        }
        return new JudgeAnswer(judgement, attempts, status);
    }

    /** This answer, whose last attempt failed with {@code httpStatus}. */
    public JudgeAnswer withStatus(int httpStatus) {
        if (httpStatus < 100 || httpStatus > 599) {
            throw new IllegalArgumentException("not an HTTP status: " + httpStatus);
        }
        return new JudgeAnswer(judgement, attempts, httpStatus);
    }

    /** The judgement, or the failure when the judge delivered nothing usable. */
    public Outcome<Judgement> judgement() {
        return judgement;
    }

    /** The attempts the request took in all; 1 when nothing was retried. */
    public int attempts() {
        return attempts;
    }

    /** The HTTP status of the last failed attempt, where there was one. */
    public OptionalInt status() {
        return status == NO_STATUS ? OptionalInt.empty() : OptionalInt.of(status);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof JudgeAnswer that
                && judgement.equals(that.judgement)
                && attempts == that.attempts
                && status == that.status;
    }

    @Override
    public int hashCode() {
        return Objects.hash(judgement, attempts, status);
    }

    @Override
    public String toString() {
        return "JudgeAnswer[" + judgement + ", attempts=" + attempts
                + (status == NO_STATUS ? "" : ", status=" + status) + "]";
    }
}
