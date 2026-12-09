package org.mavai.punit.api.spec;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.mavai.punit.api.criterion.Criterion;
import org.mavai.punit.api.criterion.CriterionSampleOutcome;

/**
 * What the judges of a run did: each criterion's judges with their
 * counts, and the trials no criterion failed and a judge left undecided.
 * A run a judge's defect stopped carries its stop in {@link StoppedRun}.
 */
public final class Judging {

    private static final Judging NONE = new Judging(Map.of(), 0);

    private final Map<String, List<JudgeActivity>> byCriterion;
    private final int undecidedTrials;

    private Judging(Map<String, List<JudgeActivity>> byCriterion, int undecidedTrials) {
        this.byCriterion = byCriterion;
        this.undecidedTrials = undecidedTrials;
    }

    /** The judging of a run with no judge. */
    static Judging none() {
        return NONE;
    }

    /** What the judges the criteria name did over the summary's trials. */
    static Judging of(SampleSummary<?> summary, List<? extends Criterion<?>> criteria) {
        Map<String, List<JudgeActivity>> byCriterion = new LinkedHashMap<>();
        for (Criterion<?> criterion : criteria) {
            List<JudgeActivity> judges = JudgeActivity.of(criterion, summary);
            if (!judges.isEmpty()) {
                byCriterion.put(criterion.id(), judges);
            }
        }
        if (byCriterion.isEmpty()) {
            return NONE;
        }
        int undecided = 0;
        for (Trial<?, ?> trial : summary.trials()) {
            if (trial.outcome().value().isOk() && trial.outcome().criterionSampleResults().stream()
                    .anyMatch(result -> result.outcome() == CriterionSampleOutcome.UNDECIDED)) {
                undecided++;
            }
        }
        return new Judging(byCriterion, undecided);
    }

    /**
     * This judging with the request that stopped the run counted against
     * the judge it names, in the criterion it was asked for.
     */
    Judging stoppedBy(JudgeStop stop) {
        Objects.requireNonNull(stop, "stop");
        Map<String, List<JudgeActivity>> withStop = new LinkedHashMap<>(byCriterion);
        withStop.computeIfPresent(stop.criterionId(), (id, judges) -> judges.stream()
                .map(judge -> judge.judge().equals(stop.judge()) ? judge.stoppedBy(stop) : judge)
                .toList());
        return new Judging(withStop, undecidedTrials);
    }

    /** The judges of one criterion, in the order it names them; empty when it names none. */
    public List<JudgeActivity> judges(String criterionId) {
        return byCriterion.getOrDefault(criterionId, List.of());
    }

    /**
     * Trials that failed no criterion and that a judge left undecided:
     * neither successes nor failures of the service.
     */
    public int undecidedTrials() {
        return undecidedTrials;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Judging that
                && byCriterion.equals(that.byCriterion)
                && undecidedTrials == that.undecidedTrials;
    }

    @Override
    public int hashCode() {
        return Objects.hash(byCriterion, undecidedTrials);
    }

    @Override
    public String toString() {
        return "Judging[byCriterion=" + byCriterion + ", undecidedTrials=" + undecidedTrials + "]";
    }
}
