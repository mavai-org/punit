package org.mavai.punit.api.judge.capture;

import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.mavai.outcome.Outcome;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.ServiceContractOutcome;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criterion;
import org.mavai.punit.api.criterion.TrialContext;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.judge.JudgementEvidence.*;
import org.mavai.punit.api.spec.DeliveryCause;

/** A worker-local ledger, discarded after this single service invocation. */
public final class EvidenceTrial {
    private static final ThreadLocal<EvidenceTrial> CURRENT = new ThreadLocal<>();

    private record Key(String criterion, int index) {}

    private final EvidenceRun run;
    private final Map<Key, Check> checks = new LinkedHashMap<>();

    private EvidenceTrial(EvidenceRun run, UUID id, int configuration, int index,
                          int inputIndex, ServiceContract<?, ?, ?> contract, Object input,
                          UnaryOperator<String> criterionId) {
        this.run = run;
        for (var criterion : contract.effectiveCriteria()) {
            for (var declared : sites(criterion, contract, input)) {
                var key = new Key(criterion.id(), declared.index());
                var site = new Site(id, configuration, index, inputIndex, criterionId.apply(criterion.id()),
                        contract.baselineSlot(declared.index()), declared.judge().name(),
                        declared.judge().fingerprint(), declared.optional());
                checks.put(key, new Check(site));
            }
        }
    }

    // A file contract flattens per-input declarations onto shared logical slots.
    // Select the applicable declaration, or keep one unambiguous skipped site.
    private List<Criterion.JudgeSite> sites(Criterion<?> criterion, ServiceContract<?, ?, ?> contract,
                                            Object input) {
        var declared = criterion.judgeSites(null);
        if (declared.isEmpty() && !criterion.judges().isEmpty()) run.fail(Status.INCOMPLETE_COVERAGE);
        var slots = new HashSet<Integer>();
        if (declared.stream().allMatch(s -> slots.add(contract.baselineSlot(s.index())))) return declared;

        var selected = new LinkedHashMap<Integer, Criterion.JudgeSite>();
        for (var active : criterion.judgeSites(TrialContext.of(contract, input, () -> ""))) {
            int slot = contract.baselineSlot(active.index());
            if (selected.put(slot, active) != null) run.fail(Status.INCOMPLETE_COVERAGE);
        }
        var activeSlots = java.util.Set.copyOf(selected.keySet());
        for (var candidate : declared) {
            int slot = contract.baselineSlot(candidate.index());
            if (activeSlots.contains(slot)) continue;
            var previous = selected.putIfAbsent(slot, candidate);
            if (previous != null && (!previous.judge().name().equals(candidate.judge().name())
                    || !previous.judge().fingerprint().equals(candidate.judge().fingerprint())
                    || previous.optional() != candidate.optional())) {
                run.fail(Status.INCOMPLETE_COVERAGE);
            }
        }
        return List.copyOf(selected.values());
    }

    static <F, I, O> ServiceContractOutcome<I, O> apply(EvidenceRun run, UUID id, int configuration,
            int index, int inputIndex, ServiceContract<F, I, O> contract, I input, TokenTracker tracker,
            UnaryOperator<String> criterionId) {
        EvidenceTrial trial;
        try {
            trial = new EvidenceTrial(run, id, configuration, index, inputIndex, contract, input, criterionId);
        } catch (Exception | AssertionError failure) {
            run.fail(Status.INCOMPLETE_COVERAGE);
            return contract.apply(input, tracker);
        }
        run.expectSites(trial.checks.size());
        EvidenceTrial previous = CURRENT.get();
        CURRENT.set(trial);
        State remainder = State.STOPPED;
        try {
            var outcome = contract.apply(input, tracker);
            remainder = outcome.result().isOk() ? State.NO_VALUE : State.SERVICE_UNAVAILABLE;
            return outcome;
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
            for (Check check : trial.checks.values()) {
                if (!check.done) {
                    if (Thread.currentThread().isInterrupted()) check.end(State.CANCELLED);
                    else check.end(check.requested ? State.DEFECT : remainder);
                }
            }
        }
    }

    /** An independent run invoked by a judge must not inherit the outer trial. */
    static <T> T outsideTrial(Supplier<T> action) {
        EvidenceTrial previous = CURRENT.get();
        if (previous == null) return action.get();
        CURRENT.remove();
        try {
            return action.get();
        } finally {
            CURRENT.set(previous);
        }
    }

    /** Match against the declared slot rather than a mutable order of completed checks. */
    public static Check check(String criterion, int index, Judge judge, boolean applicable) {
        EvidenceTrial trial = CURRENT.get();
        if (trial == null || !trial.run.active()) return null;
        Check check = trial.checks.get(new Key(criterion, index));
        if (check == null && !applicable) return null;
        try {
            if (check != null && !check.done && !check.requested
                    && check.site.judge().equals(judge.name())
                    && check.site.fingerprint().equals(judge.fingerprint())) {
                return check;
            }
        } catch (Exception | AssertionError ignored) {
            // Identity cannot be established. Keep the execution path independent.
        }
        trial.run.fail(Status.INCOMPLETE_COVERAGE);
        return null;
    }

    public final class Check {
        private final Site site;
        private boolean requested;
        private boolean done;

        private Check(Site site) {
            this.site = site;
        }

        public void requested(JudgeRequest request) {
            requested = true;
            emit(State.REQUESTED, 0, null, null, request, null);
        }

        public void end(State state) {
            done = true;
            emit(state, 0, null, null, null, null);
        }

        public void answered(JudgeAnswer answer) {
            done = true;
            int attempts = answer.attempts();
            var choice = answer.choice().orElse(null);
            switch (answer.judgement()) {
                case Outcome.Fail<Judgement> failure -> {
                    var id = failure.failure().id();
                    DeliveryCause cause = DeliveryCause.NAMESPACE.equals(id.namespace())
                            ? DeliveryCause.ofToken(id.name()).orElse(null) : null;
                    emit(State.UNDELIVERED, attempts, cause, choice, null, null);
                }
                case Outcome.Ok<Judgement> ok -> {
                    switch (ok.value()) {
                        case Judgement.Pass pass ->
                                emit(State.PASSED, attempts, null, choice, null, pass.explanation().orElse(null));
                        case Judgement.Fail fail ->
                                emit(State.FAILED, attempts, null, choice, null, fail.explanation());
                        case Judgement.CannotJudge cannot ->
                                emit(State.CANNOT_JUDGE, attempts, null, choice, null, cannot.explanation());
                    }
                }
            }
        }

        private void emit(State state, int attempts, DeliveryCause cause, Judgement.Choice choice,
                          JudgeRequest request, String reasoning) {
            if (!run.active()) return;
            Policy policy = run.policy;
            int limit = policy.maxCodePoints();
            try {
                run.emit(new Event(site, state, attempts, cause, choice,
                        policy.input().project(request == null ? null : request.input(), limit),
                        policy.response().project(request == null ? null : request.response(), limit),
                        policy.rubric().project(request == null ? null : request.rubric().orElse(null), limit),
                        policy.reasoning().project(reasoning, limit)));
            } catch (Exception | AssertionError failed) {
                run.fail(Status.PROJECTION_FAILED);
            }
        }
    }
}
