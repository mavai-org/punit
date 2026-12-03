package org.mavai.punit.api.spec;

import java.util.Objects;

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
 */
public record JudgeStop(
        String judge, String criterionId, int trial, int inputIndex, String detail) {

    public JudgeStop {
        Objects.requireNonNull(judge, "judge");
        Objects.requireNonNull(criterionId, "criterionId");
        Objects.requireNonNull(detail, "detail");
    }
}
