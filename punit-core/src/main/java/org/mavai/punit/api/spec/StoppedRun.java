package org.mavai.punit.api.spec;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.mavai.punit.api.FactorBundle;
import org.mavai.punit.api.TestIntent;

/**
 * A test run that a judge's defect stopped, as it stood when it stopped.
 * It has no verdict: the stop is a fault in the test's own machinery,
 * never INCONCLUSIVE and never a failure of the service. It is not a
 * {@link ProbabilisticTestResult}, so no reader can take its verdict for
 * one.
 *
 * @param factors the factors the run was made with
 * @param intent the test's intent
 * @param contractRef the contract reference a criterion declares, if any
 * @param engineSummary the execution so far, with termination reason
 *     {@link TerminationReason#JUDGE_DEFECT}
 * @param counts each functional criterion's counts so far, the sample
 *     the run stopped on undecided for the criterion its judge was asked
 *     for
 * @param criterionResults what each registered criterion states of a run
 *     it never decided
 * @param standings the postcondition standings so far
 * @param judging what the judges did, the request that stopped the run
 *     counted against its judge
 * @param stop the defect, the judge and the sample it stopped on
 */
public record StoppedRun(
        FactorBundle factors,
        TestIntent intent,
        Optional<String> contractRef,
        EngineRunSummary engineSummary,
        List<CriterionSampleCounts> counts,
        List<EvaluatedCriterion> criterionResults,
        PostconditionStandings standings,
        Judging judging,
        JudgeStop stop) {

    public StoppedRun {
        Objects.requireNonNull(factors, "factors");
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(contractRef, "contractRef");
        Objects.requireNonNull(engineSummary, "engineSummary");
        counts = List.copyOf(counts);
        criterionResults = List.copyOf(criterionResults);
        Objects.requireNonNull(standings, "standings");
        Objects.requireNonNull(judging, "judging");
        Objects.requireNonNull(stop, "stop");
    }
}
