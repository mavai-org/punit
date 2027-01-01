package org.mavai.punit.api.spec;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;

import org.mavai.outcome.Failure;
import org.mavai.punit.api.PostconditionResult;
import org.mavai.punit.api.criterion.Criterion;
import org.mavai.punit.api.criterion.CriterionSampleResult;
import org.mavai.punit.api.criterion.TrialContext;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeFinding;
import org.mavai.punit.api.judge.JudgeAnswer.Usage;

/**
 * What one judge did within one criterion over a run. The five counts
 * cover every trial one of the judge's checks applied to:
 * {@code passed + failed} are the trials it decided,
 * {@code cannotJudge + undelivered} those it left undecided, and
 * {@code skipped} those it was not asked about, so its pass fraction is
 * seen to be over the trials it was asked.
 *
 * <p>A failed judge request must be impossible to miss, and a failed
 * trial must be readable: the record states the undelivered judgements
 * by cause, the first requests that failed and the judge's reasoning for
 * the first trials it failed. Both lists are capped at {@link #CAP},
 * with the count beyond the cap stated.
 *
 * @param judge the judge's name
 * @param fingerprint the judge's fingerprint
 * @param passed trials on which it answered pass
 * @param failed trials on which it answered fail
 * @param cannotJudge trials on which it answered that it cannot judge
 * @param undelivered trials on which it delivered nothing usable
 * @param skipped trials on which it was not asked: the trial had
 *     already failed its criterion, or the service delivered nothing to
 *     judge
 * @param undeliveredByCause the undelivered count by delivery cause, for
 *     the failures that state one, in the order of the causes' tokens
 * @param errors the first requests that delivered nothing, in trial order
 * @param errorsElided how many more there were
 * @param failedTrials the first trials it failed, in trial order
 * @param failedElided how many more there were
 * @param retrying whether the judge retries a failed delivery
 * @param retries the attempts beyond the first that its requests took
 *     in all; always 0 for a judge that does not retry
 * @param tokens the tokens the judge reported across its judgements;
 *     0 for a judge that reports none
 */
public record JudgeActivity(
        String judge,
        String fingerprint,
        int passed,
        int failed,
        int cannotJudge,
        int undelivered,
        int skipped,
        Map<DeliveryCause, Integer> undeliveredByCause,
        List<Error> errors,
        int errorsElided,
        List<FailedTrial> failedTrials,
        int failedElided,
        boolean retrying,
        int retries,
        long tokens,
        List<ChoiceCheckEvidence> choiceChecks, Map<String, Usage> usageByModel) {

    /** Activity of a judge without choice evidence. */
    public JudgeActivity(String judge, String fingerprint, int passed, int failed, int cannotJudge,
            int undelivered, int skipped, Map<DeliveryCause, Integer> undeliveredByCause,
            List<Error> errors, int errorsElided, List<FailedTrial> failedTrials, int failedElided,
            boolean retrying, int retries, long tokens) {
        this(judge, fingerprint, passed, failed, cannotJudge, undelivered, skipped, undeliveredByCause,
                errors, errorsElided, failedTrials, failedElided, retrying, retries, tokens, List.of(), Map.of());
    }

    /** How many errors, and how many failed trials, a record states in full. */
    public static final int CAP = 3;

    /**
     * One judge request that delivered nothing usable.
     *
     * @param trial the trial's position in the run, from zero
     * @param message what went wrong
     */
    public record Error(int trial, String message, int httpStatus) {

        /** An error with no HTTP status: nothing was answered. */
        public Error(int trial, String message) {
            this(trial, message, JudgeFinding.NO_STATUS);
        }

        /** The HTTP status the judge's provider answered with, where there was one. */
        public OptionalInt status() {
            return httpStatus == JudgeFinding.NO_STATUS
                    ? OptionalInt.empty() : OptionalInt.of(httpStatus);
        }


        public Error {
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * One trial the judge failed. The observation is that the judge said
     * fail: the service failed, or the judge erred, and the reasoning
     * lets a reader see which.
     *
     * @param trial the trial's position in the run, from zero
     * @param inputIndex the position of the trial's input in the run's
     *     input list
     * @param reasoning the judge's explanation
     */
    public record FailedTrial(int trial, int inputIndex, String reasoning) {

        public FailedTrial {
            Objects.requireNonNull(reasoning, "reasoning");
        }
    }

    public JudgeActivity {
        Objects.requireNonNull(judge, "judge");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(undeliveredByCause, "undeliveredByCause");
        Map<DeliveryCause, Integer> byToken = byToken();
        byToken.putAll(undeliveredByCause);
        undeliveredByCause = Collections.unmodifiableMap(byToken);
        errors = List.copyOf(Objects.requireNonNull(errors, "errors"));
        choiceChecks = List.copyOf(choiceChecks);
        usageByModel = Map.copyOf(usageByModel);
        failedTrials = List.copyOf(Objects.requireNonNull(failedTrials, "failedTrials"));
    }

    /** An empty map of causes, in the order of their tokens. */
    private static Map<DeliveryCause, Integer> byToken() {
        return new TreeMap<>(Comparator.comparing(DeliveryCause::token));
    }

    /** Trials on which the judge was asked and reached no decision. */
    public int undecided() {
        return cannotJudge + undelivered;
    }

    /**
     * This activity with the request that stopped the run: one more
     * undelivered judgement, and its error.
     */
    JudgeActivity stoppedBy(JudgeStop stop) {
        boolean stated = errors.size() < CAP;
        List<Error> withStop = new ArrayList<>(errors);
        if (stated) {
            withStop.add(new Error(stop.trial(), stop.detail(), stop.httpStatus()));
        }
        return new JudgeActivity(judge, fingerprint, passed, failed, cannotJudge,
                undelivered + 1, skipped, undeliveredByCause, withStop,
                stated ? errorsElided : errorsElided + 1, failedTrials, failedElided,
                retrying, retries, tokens, choiceChecks, usageByModel);
    }

    /**
     * What each judge the criterion names did over the summary's trials,
     * in the order the criterion first names them.
     */
    public static List<JudgeActivity> of(Criterion<?> criterion, SampleSummary<?> summary) {
        Map<String, Tally> tallies = new LinkedHashMap<>();
        for (Judge judge : criterion.judges()) {
            tallies.computeIfAbsent(judge.name(),
                    name -> new Tally(judge));
        }
        if (tallies.isEmpty()) {
            return List.of();
        }
        int ordinal = 0;
        for (Trial<?, ?> trial : summary.trials()) {
            record(criterion, trial, ordinal++, tallies);
        }
        List<JudgeActivity> activity = new ArrayList<>(tallies.size());
        tallies.forEach((name, tally) -> activity.add(tally.toActivity(name)));
        return List.copyOf(activity);
    }

    /** The delivery cause a failed delivery states, where it states one. */
    private static Optional<DeliveryCause> deliveryCause(Failure failure) {
        return DeliveryCause.NAMESPACE.equals(failure.id().namespace())
                ? DeliveryCause.ofToken(failure.id().name())
                : Optional.empty();
    }

    /** The judges the criterion would ask about the trial's input. */
    static List<Judge> judgesFor(Criterion<?> criterion, Trial<?, ?> trial) {
        if (trial.outcome().contract() == null) {
            return criterion.judges();
        }
        return criterion.judgesFor(
                TrialContext.of(trial.outcome().contract(), trial.input(), () -> ""));
    }

    private static int slot(Trial<?, ?> trial, int index) {
        return trial.outcome().contract() instanceof org.mavai.punit.api.ServiceContract<?, ?, ?> service
                ? service.baselineSlot(index) : index;
    }

    private static void record(
            Criterion<?> criterion, Trial<?, ?> trial, int ordinal, Map<String, Tally> tallies) {
        List<CriterionSampleResult> results = trial.outcome().criterionSampleResults();
        CriterionSampleResult own = results.stream()
                .filter(result -> result.criterionId().equals(criterion.id()))
                .findFirst().orElse(null);
        if (results.isEmpty() || (own != null && own.reason().isPresent())) {
            // The criterion's checks never ran: the service delivered
            // nothing, or the value to check could not be derived. Only
            // the judges whose checks apply to the input were not asked.
            TrialContext input = trial.outcome().contract() == null ? null
                    : TrialContext.of(trial.outcome().contract(), trial.input(), () -> "");
            for (var site : criterion.judgeSites(input)) {
                Tally tally = tallies.get(site.judge().name());
                tally.skipped++;
                if (tally.choice) {
                    tally.check(slot(trial, site.index())).skip();
                }
            }
            return;
        }
        if (own == null) {
            return;
        }
        for (PostconditionResult result : own.postconditionResults()) {
            if (!(result instanceof PostconditionResult.Judged check)) {
                continue;
            }
            JudgeFinding finding = check.finding();
            Tally tally = tallies.get(finding.judge());
            if (tally == null) {
                continue;
            }
            if (tally.choice) {
                tally.check(slot(trial, check.checkIndex())).record(finding, ordinal + 1, trial.inputIndex());
            }
            tally.retries += finding.retries();
            tally.tokens += finding.tokens();
            if (finding.usage() != null) {
                tally.usage.merge(finding.usage().model(), finding.usage(), Usage::plus);
            }
            switch (finding.ending()) {
                case JudgeFinding.Ending.Passed ignored -> tally.passed++;
                case JudgeFinding.Ending.Failed failed -> {
                    tally.failed++;
                    if (!tally.choice) {
                        tally.failedTrials.add(new FailedTrial(ordinal, trial.inputIndex(), failed.reason().message()));
                    }
                }
                case JudgeFinding.Ending.CannotJudge ignored -> tally.cannotJudge++;
                case JudgeFinding.Ending.Undelivered undelivered -> {
                    tally.undelivered++;
                    tally.errors.add(new Error(ordinal, undelivered.reason().message(),
                            finding.httpStatus()));
                    deliveryCause(undelivered.reason())
                            .ifPresent(cause -> tally.byCause.merge(cause, 1, Integer::sum));
                }
                case JudgeFinding.Ending.Skipped ignored -> tally.skipped++;
            }
        }
    }

    private static final class Tally {
        final String fingerprint;
        final boolean retrying;
        int retries;
        long tokens;
        int passed;
        int failed;
        int cannotJudge;
        int undelivered;
        int skipped;
        final Map<DeliveryCause, Integer> byCause = byToken();
        final List<Error> errors = new ArrayList<>();
        final List<FailedTrial> failedTrials = new ArrayList<>();

        final boolean choice;
        final Map<String, Usage> usage = new TreeMap<>();
        final Map<Integer, ChoiceCheckEvidence.Builder> checks = new TreeMap<>();

        Tally(Judge judge) {
            this.fingerprint = judge.fingerprint();
            this.retrying = judge.attempts() > 1;
            this.choice = !judge.decisionIdentity().isEmpty();
        }

        ChoiceCheckEvidence.Builder check(int index) {
            return checks.computeIfAbsent(index, ChoiceCheckEvidence.Builder::new);
        }

        JudgeActivity toActivity(String judge) {
            return new JudgeActivity(judge, fingerprint, passed, failed, cannotJudge,
                    undelivered, skipped, byCause,
                    errors.subList(0, Math.min(CAP, errors.size())),
                    Math.max(0, errors.size() - CAP),
                    failedTrials.subList(0, Math.min(CAP, failedTrials.size())),
                    Math.max(0, failedTrials.size() - CAP),
                    retrying, retrying ? retries : 0, tokens, checks.values().stream()
                            .map(ChoiceCheckEvidence.Builder::build).toList(), usage);
        }
    }
}
