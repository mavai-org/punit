package org.mavai.punit.api.criterion;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.mavai.punit.api.Postcondition;
import org.mavai.punit.api.PostconditionResult;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgementEvidence.State;
import org.mavai.punit.api.judge.capture.EvidenceTrial;

/**
 * A criterion whose postconditions evaluate directly against the
 * contract's output. No transform — the per-sample outcome is
 * {@link CriterionSampleOutcome#PASS PASS} or
 * {@link CriterionSampleOutcome#FAIL FAIL}; with no transform there
 * is no transform-failure reason, so every FAIL here is a condition
 * failure carrying postcondition results.
 *
 * <p>Package-private; constructed when a {@link CriterionDecl} is
 * lowered to its runtime criterion. Authors do not reference this
 * type directly.
 */
// mavai-ref: JVI-2GV36P= — do not remove (resolves in mavai-orchestrator)
final class DirectCriterion<O> implements Criterion<O> {

    private final String id;
    private final List<Postcondition<O>> postconditions;
    private final CriterionPosture posture;
    private final Optional<OptionalSlack> optionalSlack;

    DirectCriterion(String id, List<Postcondition<O>> postconditions) {
        this(id, postconditions, Optional.empty(), CriterionPosture.implicit());
    }

    DirectCriterion(String id, List<Postcondition<O>> postconditions,
            Optional<OptionalSlack> optionalSlack) {
        this(id, postconditions, optionalSlack, CriterionPosture.implicit());
    }

    DirectCriterion(String id, List<Postcondition<O>> postconditions,
            Optional<OptionalSlack> optionalSlack, CriterionPosture posture) {
        this.id = Objects.requireNonNull(id, "id");
        this.postconditions = List.copyOf(
                Objects.requireNonNull(postconditions, "postconditions"));
        this.optionalSlack = Objects.requireNonNull(optionalSlack, "optionalSlack");
        this.posture = Objects.requireNonNull(posture, "posture");
    }

    DirectCriterion<O> withPosture(CriterionPosture replacement) {
        return new DirectCriterion<>(id, postconditions, optionalSlack, replacement);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public CriterionPosture posture() {
        return posture;
    }

    @Override
    public Optional<OptionalSlack> optionalSlack() {
        return optionalSlack;
    }

    @Override
    public CriterionSampleResult evaluate(O value) {
        return evaluateChain(id, postconditions, value, Optional.empty(), optionalSlack);
    }

    @Override
    public CriterionSampleResult evaluate(O value, Optional<O> expected) {
        return evaluateChain(id, postconditions, value, expected, optionalSlack);
    }

    @Override
    public CriterionSampleResult evaluate(O value, Optional<O> expected, TrialContext trial) {
        return evaluateChain(id, postconditions, value, expected, optionalSlack, trial);
    }

    @Override
    public List<JudgeSite> judgeSites(TrialContext trial) {
        return DirectCriterion.sitesOf(postconditions, trial);
    }

    @Override
    public List<Judge> judges() {
        return judgesOf(postconditions);
    }

    @Override
    public List<Judge> judgesFor(TrialContext trial) {
        return judgesOf(postconditions, trial);
    }

    static <T> List<JudgeSite> sitesOf(List<Postcondition<T>> chain, TrialContext trial) {
        List<JudgeSite> sites = new ArrayList<>();
        for (int i = 0; i < chain.size(); i++) {
            if (chain.get(i) instanceof Postcondition.Judged<T> check
                    && (trial == null || TrialChecks.appliesTo(check, trial))) {
                sites.add(new JudgeSite(i, check.judge(), !check.required()));
            }
        }
        return List.copyOf(sites);
    }

    static <T> List<Judge> judgesOf(List<Postcondition<T>> chain, TrialContext trial) {
        List<Judge> judges = new ArrayList<>();
        for (Postcondition<T> p : chain) {
            if (p instanceof Postcondition.Judged<T> judged && TrialChecks.appliesTo(judged, trial)) {
                judges.add(judged.judge());
            }
        }
        return List.copyOf(judges);
    }

    static <T> List<Judge> judgesOf(List<Postcondition<T>> chain) {
        List<Judge> judges = new ArrayList<>();
        for (Postcondition<T> p : chain) {
            if (p instanceof Postcondition.Judged<T> judged) {
                judges.add(judged.judge());
            }
        }
        return List.copyOf(judges);
    }

    @Override
    public boolean requiresExpected() {
        for (Postcondition<O> p : postconditions) {
            if (p instanceof Postcondition.Matching<O>) {
                return true;
            }
        }
        return false;
    }

    /**
     * Evaluate a postcondition chain over a value. Used by both
     * {@link DirectCriterion} and {@link TransformingCriterion} once
     * the transform has produced a derived value.
     *
     * <p>The walk does not short-circuit on first failure: every
     * postcondition is evaluated and its result preserved on the
     * record, so a downstream consumer can see the full diagnostic
     * picture for the sample.
     *
     * <p>{@link Postcondition.Matching} variants in the chain route
     * through {@link Postcondition.Matching#match(Object, Object)}
     * with the supplied expected value. A matching postcondition
     * without an expected value (caller passed {@link Optional#empty()})
     * is an engine-side defect and surfaces as an
     * {@link IllegalStateException}.
     */
    static <T> CriterionSampleResult evaluateChain(
            String id, List<Postcondition<T>> chain, T value, Optional<T> expected) {
        return evaluateChain(id, chain, value, expected, Optional.empty());
    }

    /**
     * As above, with the criterion's optional-check failure budget.
     * The trial's acceptance predicate (partial credit, a double
     * opt-in): every required check must pass, and failed optional
     * checks must stay within the resolved budget — absent budget,
     * zero, so an optional mark alone weakens nothing. Recorded
     * per-check outcomes stay true regardless: the standings see
     * reality, not the softened verdict.
     */
    static <T> CriterionSampleResult evaluateChain(
            String id, List<Postcondition<T>> chain, T value, Optional<T> expected,
            Optional<OptionalSlack> optionalSlack) {
        return evaluateChain(id, chain, value, expected, optionalSlack, TrialContext.none());
    }

    /**
     * Evaluates a chain for one trial. Every check is evaluated, in the
     * order declared, with one exception: a judge is not asked once the
     * trial has definitely failed the criterion. The trial fails when a
     * required check failed or the optional failures exceed the slack;
     * otherwise it is undecided when a judge that was asked reached no
     * decision; otherwise it passes.
     */
    static <T> CriterionSampleResult evaluateChain(
            String id, List<Postcondition<T>> chain, T value, Optional<T> expected,
            Optional<OptionalSlack> optionalSlack, TrialContext trial) {
        long declared = chain.stream().filter(p -> !p.required()).count();
        // The largest slack this trial could still be granted: a
        // percentage's budget grows with the optional checks that apply.
        int largestBudget = optionalSlack.map(slack -> slack.resolve((int) declared)).orElse(0);
        List<PostconditionResult> results = new ArrayList<>();
        Standing standing = new Standing();
        for (int index = 0; index < chain.size(); index++) {
            Postcondition<T> p = chain.get(index);
            boolean definitelyFailed = standing.failed(largestBudget);
            Optional<PostconditionResult> result =
                    evaluateOne(id, p, value, expected, trial, definitelyFailed, index);
            if (result.isPresent()) {
                PostconditionResult r = result.get();
                if (r instanceof PostconditionResult.Judged judged) {
                    r = new PostconditionResult.Judged(judged.description(), judged.required(),
                            judged.finding(), index);
                }
                results.add(r);
                standing.add(r);
            }
        }
        int budget = optionalSlack.map(slack -> slack.resolve(standing.optionalApplicable))
                .orElse(0);
        if (standing.failed(budget)) {
            return CriterionSampleResult.fail(id, results);
        }
        return standing.undecided
                ? CriterionSampleResult.undecided(id, results)
                : CriterionSampleResult.pass(id, results);
    }

    /**
     * Evaluates one check for a trial; empty for a judged check that
     * does not apply to the trial's input.
     */
    private static <T> Optional<PostconditionResult> evaluateOne(
            String id, Postcondition<T> p, T value, Optional<T> expected, TrialContext trial,
            boolean definitelyFailed, int index) {
        return switch (p) {
            case Postcondition.Leaf<T> leaf -> Optional.of(leaf.evaluate(value));
            case Postcondition.Matching<T> m -> Optional.of(m.match(
                    expected.orElseThrow(() -> new CriterionDefectException(
                            "criterion '" + id + "' has matching postcondition '"
                                    + m.description() + "' but no expected value was "
                                    + "supplied; the sampling-construction guard "
                                    + "should have caught this — the sampling's input "
                                    + "type must implement org.mavai.punit.api.Expected.")),
                    value));
            case Postcondition.InputAware<T> aware ->
                    TrialChecks.check(aware, trial, value);
            case Postcondition.Judged<T> judged -> {
                boolean applicable = TrialChecks.appliesTo(judged, trial);
                var evidence = EvidenceTrial.check(id, index, judged.judge(), applicable);
                if (!applicable) {
                    if (evidence != null) evidence.end(State.INAPPLICABLE);
                    yield Optional.empty();
                }
                if (definitelyFailed) {
                    if (evidence != null) evidence.end(State.SHORT_CIRCUITED);
                    yield Optional.of(TrialChecks.skipped(judged));
                }
                try {
                    yield Optional.of(TrialChecks.ask(judged, trial, value, evidence));
                } catch (JudgeDefectException defect) {
                    throw defect.inCriterion(id);
                }
            }
        };
    }

    /** A trial's standing so far, over the checks evaluated. */
    private static final class Standing {

        private boolean requiredFailed;
        private boolean undecided;
        private int optionalApplicable;
        private int optionalFailed;

        void add(PostconditionResult r) {
            switch (r.status()) {
                case SKIPPED -> {
                    return;
                }
                case UNDECIDED -> undecided = true;
                case PASSED, FAILED -> {
                }
            }
            if (r.required()) {
                requiredFailed |= r.failed();
            } else {
                optionalApplicable++;
                if (r.failed()) {
                    optionalFailed++;
                }
            }
        }

        boolean failed(int budget) {
            return requiredFailed || optionalFailed > budget;
        }
    }
}
