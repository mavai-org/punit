package org.mavai.punit.api.judge;

import java.util.Objects;
import java.util.Optional;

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

    public JudgeDefectException(String judge, String message, Throwable cause) {
        super("Judge '" + judge + "' " + message, cause);
        this.judge = judge;
        this.criterion = null;
    }

    private JudgeDefectException(JudgeDefectException defect, String criterion) {
        super(defect.getMessage(), defect.getCause());
        setStackTrace(defect.getStackTrace());
        this.judge = defect.judge;
        this.criterion = criterion;
    }

    /** This defect, naming the criterion whose check the judge was asked for. */
    public JudgeDefectException inCriterion(String criterion) {
        return new JudgeDefectException(this, Objects.requireNonNull(criterion, "criterion"));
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
