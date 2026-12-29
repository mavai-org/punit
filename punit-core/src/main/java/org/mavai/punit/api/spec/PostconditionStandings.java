package org.mavai.punit.api.spec;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeFinding;
import org.mavai.punit.api.PostconditionResult;
import org.mavai.punit.api.ServiceContractOutcome;
import org.mavai.punit.api.criterion.Criterion;
import org.mavai.punit.api.criterion.CriterionSampleResult;

/**
 * The postcondition standings: per {@code (input, check)}, how many
 * trials passed, failed, or were skipped, with the observed pass
 * fraction — the per-check tally the evaluator already computes per
 * sample and previously discarded once the criterion's statistics were
 * taken.
 *
 * <p><strong>Descriptive only, by design.</strong> No interval, no
 * threshold, no per-check verdict: the run is sized to support the
 * criterion's claim, not one claim per check, and postconditions on one
 * response are correlated. The criterion remains the only judged unit;
 * the standings say <em>which</em> checks miss and how often. Each
 * check carries its required/optional standing and each criterion its
 * declared optional-slack budget verbatim, so a consumer can flag
 * partial credit from the stated data alone.
 *
 * <p>Derived post-hoc from a {@link SampleSummary}'s full trial
 * history — a pure aggregation of recorded per-check outcomes, which
 * stay true even when the acceptance predicate softened the trial.
 */
// mavai-ref: JVI-N9ZEY24 — do not remove (resolves in mavai-orchestrator)
public record PostconditionStandings(List<CriterionStandings> criteria) {

    public PostconditionStandings {
        criteria = List.copyOf(Objects.requireNonNull(criteria, "criteria"));
    }

    /** Whether any criterion states any rows. */
    public boolean isEmpty() {
        return criteria.stream().allMatch(criterion -> criterion.rows().isEmpty());
    }

    /**
     * One criterion's standings: its declared optional-slack budget —
     * verbatim, exactly as the author spelled it, absent iff
     * undeclared — and one row per {@code (input, check)}.
     */
    public record CriterionStandings(
            String criterionId, Optional<String> optionalSlack, List<Row> rows) {

        public CriterionStandings {
            Objects.requireNonNull(criterionId, "criterionId");
            Objects.requireNonNull(optionalSlack, "optionalSlack");
            rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
        }
    }

    /**
     * One {@code (input, check)} tally. A skip records a trial the
     * check was applicable to but never judged — the criterion's chain
     * did not run (a transform failure, or no delivered value).
     */
    public record Observed(String excerpt, int count, boolean held) {}
    public record Evidence(String form, String path, String expected, List<Observed> observed, int elided) {
        public Evidence {
            observed = List.copyOf(observed);
        }
    }

    public record Row(
            int inputIndex, String check, boolean optional,
            int passed, int failed, int skipped,
            int cannotJudge, int undelivered, Evidence evidence) {

        public Row(int inputIndex, String check, boolean optional, int passed, int failed,
                int skipped, int cannotJudge, int undelivered) {
            this(inputIndex, check, optional, passed, failed, skipped, cannotJudge, undelivered, null);
        }

        /** The row of a check that is not judged. */
        public Row(int inputIndex, String check, boolean optional,
                int passed, int failed, int skipped) {
            this(inputIndex, check, optional, passed, failed, skipped, 0, 0);
        }

        /**
         * Trials on which a judge was asked and reached no decision: it
         * answered that it cannot judge, or delivered nothing usable.
         */
        public int undecided() {
            return cannotJudge + undelivered;
        }

        /** Trials this check was applicable to. */
        public int trials() {
            return passed + failed + skipped + cannotJudge + undelivered;
        }

        /** The observed pass fraction over the check's applicable trials. */
        public double observedFraction() {
            int total = trials();
            return total == 0 ? 0.0 : (double) passed / total;
        }
    }

    /**
     * Derives the standings from a summary's trial history, grouped by
     * the given criteria (which carry each criterion's declared slack).
     * A criterion whose chain never ran on any trial states no rows —
     * there is nothing to stand.
     */
    public static PostconditionStandings from(
            SampleSummary<?> summary, List<? extends Criterion<?>> criteria) {
        Map<String, Map<RowKey, MutableTally>> tallies = new LinkedHashMap<>();
        Map<String, Set<CheckIdentity>> knownChecks = new LinkedHashMap<>();
        for (Criterion<?> criterion : criteria) {
            tallies.put(criterion.id(), new LinkedHashMap<>());
            knownChecks.put(criterion.id(), new LinkedHashSet<>());
        }
        // First pass: judged trials — true per-check outcomes, and the
        // check vocabulary each criterion actually exercises.
        for (Trial<?, ?> trial : summary.trials()) {
            for (CriterionSampleResult result : trial.outcome().criterionSampleResults()) {
                Map<RowKey, MutableTally> rows = tallies.get(result.criterionId());
                if (rows == null || result.reason().isPresent()) {
                    continue;
                }
                for (PostconditionResult check : result.postconditionResults()) {
                    knownChecks.get(result.criterionId())
                            .add(new CheckIdentity(check.description(), check.required(),
                                    check.judge().map(JudgeFinding::judge).orElse(null)));
                    MutableTally tally = rows.computeIfAbsent(
                            new RowKey(trial.inputIndex(), check.description()),
                            key -> new MutableTally(!check.required()));
                    if (check instanceof PostconditionResult.Checked checked && checked.evidence() != null) {
                        tally.observe(checked.evidence(), checked.passed());
                    } else if (trial.input() instanceof org.mavai.punit.api.ServiceContract.AssessmentEntry
                            && check instanceof PostconditionResult.Judged) {
                        tally.observe(new PostconditionResult.Evidence("judge", null, null, null), false);
                    }
                    switch (check.status()) {
                        case PASSED -> tally.passed++;
                        case FAILED -> tally.failed++;
                        case SKIPPED -> tally.skipped++;
                        case UNDECIDED -> {
                            if (check.judge().orElseThrow().kind() == JudgeFinding.Kind.CANNOT_JUDGE) {
                                tally.cannotJudge++;
                            } else {
                                tally.undelivered++;
                            }
                        }
                    }
                }
            }
        }
        // Second pass: skipped trials — the chain never ran (transform
        // failure, or an apply-level failure that skipped every
        // criterion), so every known check of the criterion that applies
        // to the trial's input was applicable but unjudged. A judged
        // check whose rubric source excludes the input never applied.
        Map<String, Criterion<?>> byId = new LinkedHashMap<>();
        for (Criterion<?> criterion : criteria) {
            byId.put(criterion.id(), criterion);
        }
        for (Trial<?, ?> trial : summary.trials()) {
            skippedCriterionIds(trial.outcome(), tallies.keySet()).forEach(criterionId -> {
                Map<RowKey, MutableTally> rows = tallies.get(criterionId);
                Set<String> asked = JudgeActivity.judgesFor(byId.get(criterionId), trial).stream()
                        .map(Judge::name)
                        .collect(Collectors.toSet());
                for (CheckIdentity check : knownChecks.get(criterionId)) {
                    if (check.judge() != null && !asked.contains(check.judge())) {
                        continue;
                    }
                    rows.computeIfAbsent(
                            new RowKey(trial.inputIndex(), check.description()),
                            key -> new MutableTally(!check.required())).skipped++;
                }
            });
        }
        List<CriterionStandings> standings = new ArrayList<>();
        for (Criterion<?> criterion : criteria) {
            List<Row> rows = new ArrayList<>();
            tallies.get(criterion.id()).forEach((key, tally) -> rows.add(new Row(
                    key.inputIndex(), key.check(), tally.optional,
                    tally.passed, tally.failed, tally.skipped,
                    tally.cannotJudge, tally.undelivered, tally.evidence())));
            rows.sort(Comparator
                    .comparingInt(Row::inputIndex)
                    .thenComparing(Row::check));
            standings.add(new CriterionStandings(
                    criterion.id(),
                    criterion.optionalSlack().map(slack -> slack.display()),
                    rows));
        }
        return new PostconditionStandings(standings);
    }

    private static Set<String> skippedCriterionIds(
            ServiceContractOutcome<?, ?> outcome, Set<String> allCriterionIds) {
        if (outcome.criterionSampleResults().isEmpty()) {
            // No per-criterion detail at all — an apply-level failure
            // (or a synthesised defect outcome): every criterion's
            // checks were applicable and unjudged.
            return allCriterionIds;
        }
        Set<String> skipped = new LinkedHashSet<>();
        for (CriterionSampleResult result : outcome.criterionSampleResults()) {
            if (result.reason().isPresent()) {
                skipped.add(result.criterionId());
            }
        }
        return skipped;
    }

    private record RowKey(int inputIndex, String check) {}

    /** A check of a criterion; {@code judge} names its judge, null for a check that is not judged. */
    private record CheckIdentity(String description, boolean required, String judge) {}

    private static final class MutableTally {
        final boolean optional;
        int passed;
        int failed;
        int skipped;
        int cannotJudge;
        int undelivered;

        private record Example(String excerpt, boolean held) {}
        private PostconditionResult.Evidence metadata;
        private final Map<Example, Integer> examples = new LinkedHashMap<>();
        private int elided;

        void observe(PostconditionResult.Evidence evidence, boolean held) {
            metadata = evidence;
            if (evidence.observed() == null) return;
            Example sample = new Example(evidence.observed(), held);
            if (!examples.containsKey(sample) && examples.size() == 4) {
                Example displaced = held ? null : examples.keySet().stream()
                        .filter(Example::held).reduce((first, last) -> last).orElse(null);
                if (displaced == null) {
                    elided++;
                    return;
                }
                elided += examples.remove(displaced);
            }
            examples.merge(sample, 1, Integer::sum);
        }

        Evidence evidence() {
            if (metadata == null) return null;
            List<Observed> values = examples.entrySet().stream()
                    .map(entry -> new Observed(entry.getKey().excerpt(), entry.getValue(), entry.getKey().held()))
                    .sorted(Comparator.comparing(Observed::held)).toList();
            return new Evidence(metadata.form(), metadata.path(), metadata.expected(), values, elided);
        }

        MutableTally(boolean optional) {
            this.optional = optional;
        }
    }
}
