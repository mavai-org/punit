package org.mavai.punit.api.spec;

import java.util.Objects;
import java.util.OptionalInt;

import org.mavai.punit.api.judge.JudgeFinding;

/**
 * A run that a judge's defect stopped. The run has no verdict: the stop
 * is a fault in the test's own machinery, never INCONCLUSIVE and never
 * a failure of the service.
 *
 * @param judge the judge that could not be used
 * @param criterionId the criterion the judge was asked for
 * @param trial the position in the run, from zero, of the sample the
 *     run stopped on
 * @param inputIndex the position of that sample's input in the run's
 *     input list
 * @param detail what stopped the run, naming the judge
 * @param httpStatus the HTTP status the judge's provider answered with,
 *     or {@link JudgeFinding#NO_STATUS} when no answer caused the stop
 */
public record JudgeStop(
        String judge, String criterionId, int trial, int inputIndex, String detail,
        int httpStatus) {

    /** A stop that no HTTP answer caused. */
    public JudgeStop(String judge, String criterionId, int trial, int inputIndex, String detail) {
        this(judge, criterionId, trial, inputIndex, detail, JudgeFinding.NO_STATUS);
    }

    /** The HTTP status the judge's provider answered with, where there was one. */
    public OptionalInt status() {
        return httpStatus == JudgeFinding.NO_STATUS
                ? OptionalInt.empty() : OptionalInt.of(httpStatus);
    }

    public JudgeStop {
        Objects.requireNonNull(judge, "judge");
        Objects.requireNonNull(criterionId, "criterionId");
        Objects.requireNonNull(detail, "detail");
    }
}
