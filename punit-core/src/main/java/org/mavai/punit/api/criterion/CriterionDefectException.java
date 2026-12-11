package org.mavai.punit.api.criterion;

/**
 * A criterion cannot be evaluated as declared: a check made for another
 * contract, a whole value or input sent to a judge that is not text, a
 * matching check with no expected value, a check that needs the trial
 * and has none. This is a defect of the test, not a finding about the
 * service under test, so it ends the run under every exception policy
 * and is never counted as a failed sample.
 *
 * <p>It is an {@link IllegalStateException}, as these refusals were
 * before they had a type of their own.
 */
public final class CriterionDefectException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    public CriterionDefectException(String message) {
        super(message);
    }
}
