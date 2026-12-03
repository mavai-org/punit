package org.mavai.punit.api.judge;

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

    public JudgeDefectException(String judge, String message, Throwable cause) {
        super("Judge '" + judge + "' " + message, cause);
        this.judge = judge;
    }

    /** The name of the judge that broke. */
    public String judge() {
        return judge;
    }
}
