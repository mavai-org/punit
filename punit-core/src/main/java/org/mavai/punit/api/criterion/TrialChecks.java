package org.mavai.punit.api.criterion;

import java.util.Optional;

import org.mavai.outcome.Failure;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Postcondition;
import org.mavai.punit.api.PostconditionResult;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeFinding;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.judge.JudgementEvidence.State;
import org.mavai.punit.api.judge.capture.EvidenceTrial;

/**
 * Evaluates the checks that need the trial: input-aware checks and
 * judged checks. The declarations ({@link Postcondition.InputAware},
 * {@link Postcondition.Judged}) are the authors' values; running them
 * against a trial is the criterion's business, and stays in this
 * package with the criteria that do it.
 */
final class TrialChecks {

    private TrialChecks() {
    }

    /** Checks the value against the trial's input. */
    static <T> Optional<PostconditionResult> check(
            Postcondition.InputAware<T> aware, TrialContext trial, T value) {
        String description = aware.description();
        boolean required = aware.required();
        InputCheck<T> check = aware.check();
        // Outside the try: a check refused for this trial is a defect of
        // the criteria, not a failed sample.
        Object input = trial.input(description, check.contract());
        if (!check.appliesTo(input)) {
            return Optional.empty();
        }
        Outcome<?> outcome;
        try {
            InputCheck.Observation observation = check.observe(input, value);
            outcome = observation.outcome();
            if (observation.evidence() != null) {
                return Optional.of(new PostconditionResult.Checked(description, outcome, required, observation.evidence()));
            }
        } catch (RuntimeException e) {
            String reason = e.getMessage() != null
                    ? e.getMessage()
                    : e.getClass().getSimpleName();
            return Optional.of(PostconditionResult.failed(description, reason, required));
        }
        return Optional.of(switch (outcome) {
            case Outcome.Ok<?> ignored -> PostconditionResult.passed(description, required);
            case Outcome.Fail<?> fail -> check.statesReason()
                    ? PostconditionResult.failed(description, fail, required)
                    : PostconditionResult.failed(description,
                            "postcondition '" + description + "' returned false for value: "
                                    + value,
                            required);
        });
    }

    /**
     * Whether a judged check applies to the trial: always, unless it
     * has a rubric source that yields no rubric for the input.
     */
    static boolean appliesTo(Postcondition.Judged<?> judged, TrialContext trial) {
        return judged.rubric()
                .map(source -> source.appliesTo(
                        trial.input(judged.description(), source.contract())))
                .orElse(true);
    }

    /**
     * Asks the judge about one value.
     *
     * @throws JudgeDefectException when the judge throws or returns
     *     nothing
     */
    static <T> PostconditionResult ask(Postcondition.Judged<T> judged, TrialContext trial, T value,
                                       EvidenceTrial.Check evidence) {
        String description = judged.description();
        boolean required = judged.required();
        Judge judge = judged.judge();
        String judgedText = judged.response().apply(value);
        if (judgedText == null) {
            if (evidence != null) evidence.end(State.MISSING_RESPONSE);
            // The part of the response this check judges is absent:
            // the check fails, and the judge is not asked.
            return PostconditionResult.failed(description,
                    "the part of the response to judge is absent", required);
        }
        JudgeRequest request = JudgeRequest.of(trial.judgedInput(description), judgedText);
        Optional<RubricSource> rubric = judged.rubric();
        if (rubric.isPresent()) {
            Optional<String> text = rubric.get().rubricFor(
                    trial.input(description, rubric.get().contract()));
            if (text.isPresent()) {
                request = request.withRubric(text.get());
            }
        }
        // A tracker per request: the judge's tokens are its own, kept
        // apart from the service's.
        TokenTracker tracker = TokenTracker.create();
        if (evidence != null) evidence.requested(request);
        JudgeAnswer answered;
        try {
            answered = judge.judge(request, tracker);
        } catch (JudgeDefectException stated) {
            throw stated;
        } catch (Exception e) {
            // JVM languages such as Kotlin can let checked exceptions escape Judge.judge.
            throw new JudgeDefectException(judge.name(), "threw while judging: " + e, e);
        }
        if (answered == null) {
            throw new JudgeDefectException(judge.name(), "returned no answer", null);
        }
        if (evidence != null) evidence.answered(answered);
        JudgeFinding.Ending ending = switch (answered.judgement()) {
            case Outcome.Fail<Judgement> undelivered ->
                    new JudgeFinding.Ending.Undelivered(undelivered.failure());
            case Outcome.Ok<Judgement> ok -> switch (ok.value()) {
                case Judgement.Pass pass -> new JudgeFinding.Ending.Passed();
                case Judgement.Fail fail ->
                        new JudgeFinding.Ending.Failed(explanation(description, fail.explanation()));
                case Judgement.CannotJudge cannot -> new JudgeFinding.Ending.CannotJudge(
                        explanation(description, cannot.explanation()));
            };
        };
        return new PostconditionResult.Judged(description, required,
                new JudgeFinding(judge.name(), ending, answered.attempts(),
                        answered.status().orElse(JudgeFinding.NO_STATUS), tracker.totalTokens(),
                        answered.choice().orElse(null),
                        answered.usage().orElse(null)));
    }

    /** The result of a judged check for a trial in which the judge was not asked. */
    static PostconditionResult skipped(Postcondition.Judged<?> judged) {
        return new PostconditionResult.Judged(judged.description(), judged.required(),
                JudgeFinding.skipped(judged.judge().name()));
    }

    /** A judge's explanation as the failure it carries, named by the check. */
    private static Failure explanation(String description, String explanation) {
        return ((Outcome.Fail<?>) Outcome.fail(description, explanation)).failure();
    }
}
