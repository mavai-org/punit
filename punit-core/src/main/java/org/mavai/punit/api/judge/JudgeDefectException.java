package org.mavai.punit.api.judge;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * A judge broke: it threw, or returned nothing at all. This is a defect
 * of the instrument, not a judgement and not evidence about the service
 * under test, so it ends the run.
 *
 * <p>A judge that could not be reached, or whose reply could not be
 * read, is not a defect: it returns a failure, and the trial is left
 * undecided.
 */
public final class JudgeDefectException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String judge;
    private final String criterion;   // null until the criterion is known
    private final int status;         // JudgeFinding.NO_STATUS when no HTTP answer caused it

    public JudgeDefectException(String judge, String message, Throwable cause) {
        super("Judge '" + judge + "' " + message, cause);
        this.judge = judge;
        this.criterion = null;
        this.status = JudgeFinding.NO_STATUS;
    }

    private JudgeDefectException(JudgeDefectException defect, String criterion, int status) {
        super(defect.getMessage(), defect.getCause());
        setStackTrace(defect.getStackTrace());
        this.judge = defect.judge;
        this.criterion = criterion;
        this.status = status;
    }

    /** This defect, naming the criterion whose check the judge was asked for. */
    public JudgeDefectException inCriterion(String criterion) {
        return new JudgeDefectException(
                this, Objects.requireNonNull(criterion, "criterion"), status);
    }

    /** This defect, caused by an answer with {@code httpStatus}. */
    public JudgeDefectException withStatus(int httpStatus) {
        if (httpStatus < 100 || httpStatus > 599) {
            throw new IllegalArgumentException("not an HTTP status: " + httpStatus);
        }
        return new JudgeDefectException(this, criterion, httpStatus);
    }

    /** The HTTP status the judge's provider answered with, where that is what broke it. */
    public OptionalInt status() {
        return status == JudgeFinding.NO_STATUS ? OptionalInt.empty() : OptionalInt.of(status);
    }

    /** The name of the judge that broke. */
    public String judge() {
        return judge;
    }

    /** The criterion the judge was asked for; empty when it was asked outside one. */
    public Optional<String> criterion() {
        return Optional.ofNullable(criterion);
    }
}
