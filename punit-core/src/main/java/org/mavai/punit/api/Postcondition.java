package org.mavai.punit.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import org.mavai.outcome.Outcome;
import org.mavai.punit.api.criterion.InputCheck;
import org.mavai.punit.api.criterion.RubricSource;
import org.mavai.punit.api.criterion.ValueMatcher;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeFinding;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;

/**
 * A named predicate over a single sample's produced value. A
 * postcondition decides pass or fail for one observable property;
 * it performs no transformation and carries no statistical
 * configuration. The {@link Criterion}-level transform (when
 * present) does any pre-postcondition shaping; the postcondition's
 * job is strictly the predicate.
 *
 * <h2>Authoring</h2>
 *
 * <p>The {@code ensure} factory is a nod to Eiffel's
 * design-by-contract vocabulary, not a strict replication of it. Each
 * call declares one postcondition that delivers an unopinionated
 * evaluation of an aspect of the value under test. The check
 * function returns {@link Outcome.Ok} when the aspect holds, or
 * {@link Outcome.Fail} carrying the specific reason — what was
 * observed, which element tripped the check, the diagnostic detail a
 * downstream report or optimize-feedback histogram needs.
 *
 * <p>The verdict is not formed at the postcondition site. Each
 * {@code ensure} produces a {@link PostconditionResult}; the
 * framework collects all of them per sample, and the opinion (pass /
 * fail) is taken later when the test or experiment asks for it. A
 * postcondition's {@code Outcome.Fail} only manifests as a
 * JUnit-style assertion failure when the test's
 * {@code assertPasses()} (or equivalent) is invoked.
 *
 * <pre>{@code
 * import static org.mavai.punit.api.Postcondition.ensure;
 *
 * ensure("Response has actions", t -> t.actions().isEmpty()
 *         ? Outcome.fail("empty", "actions list was empty")
 *         : Outcome.ok())
 *
 * ensure("All actions known", t -> {
 *     var unknown = unknownActions(t);
 *     return unknown.isEmpty()
 *             ? Outcome.ok()
 *             : Outcome.fail("unknown-action", "found: " + unknown);
 * })
 * }</pre>
 *
 * <h2>Transforming the value before the predicate</h2>
 *
 * <p>To inspect a derived view of the produced value (parsed JSON,
 * normalised text, an extracted sub-record), declare a transforming
 * criterion via {@code decl.transforming(transform)} on the value-form
 * authoring surface — see
 * {@link org.mavai.punit.api.criterion.CriterionDecl#transforming(
 * java.util.function.Function)}. The transform is owned by the
 * criterion; the postcondition's job remains strictly that of a
 * predicate over whatever value reaches it.
 *
 * @param <T> the type the postcondition evaluates
 */
// mavai-ref: JVI-K90P6S1 — do not remove (resolves in mavai-orchestrator)
public sealed interface Postcondition<T> permits Postcondition.Leaf, Postcondition.Matching,
        Postcondition.InputAware, Postcondition.Judged {

    /** Human-readable description; non-blank. */
    String description();

    /**
     * Whether this postcondition is non-negotiable (the default). An
     * optional check's failure counts against its criterion's
     * optional-slack budget instead of failing the trial outright —
     * partial credit is a double opt-in: an optional mark weakens
     * nothing until the criterion also declares a budget.
     */
    boolean required();

    /**
     * Evaluate this postcondition and return one summary result.
     *
     * <p>This signature is well-defined for the {@link Leaf} variant,
     * whose predicate sees the produced value alone. The {@link Matching}
     * variant requires both an expected and an actual value, and so
     * throws on this method — callers in the engine pattern-match on
     * the variant and route to {@link Matching#match(Object, Object)}
     * directly.
     */
    PostconditionResult evaluate(T value);

    /**
     * Evaluate this postcondition and return every contributing
     * result. For a {@link Leaf} this is a singleton list. For a
     * {@link Matching} this is undefined without an expected value
     * — see {@link #evaluate(Object)}.
     */
    List<PostconditionResult> evaluateAll(T value);

    /** This postcondition as an optional check of its criterion. */
    Postcondition<T> asOptional();

    // ── Authoring entry point ───────────────────────────────────────

    /**
     * Declare a postcondition. The check function evaluates one
     * aspect of the value and returns an {@link Outcome.Ok} if the
     * aspect holds or an {@link Outcome.Fail} carrying the specific
     * reason if it does not. The framework collects every
     * postcondition's result per sample; whether a failure becomes
     * an assertion failure is decided later by the test, not here.
     */
    static <T> Postcondition<T> ensure(String description, PostconditionCheck<T> check) {
        return new Leaf<>(description, check);
    }

    // ── Variant ─────────────────────────────────────────────────────

    /** A direct postcondition: one description, one check. */
    record Leaf<T>(String description, PostconditionCheck<T> check, boolean required)
            implements Postcondition<T> {

        public Leaf {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(check, "check");
            if (description.isBlank()) {
                throw new IllegalArgumentException("description must not be blank");
            }
        }

        /** A required leaf — the default. */
        public Leaf(String description, PostconditionCheck<T> check) {
            this(description, check, true);
        }

        @Override
        public PostconditionResult evaluate(T value) {
            Outcome<Void> result;
            try {
                result = check.check(value);
            } catch (RuntimeException e) {
                String reason = e.getMessage() != null
                        ? e.getMessage()
                        : e.getClass().getSimpleName();
                return PostconditionResult.failed(description, reason, required);
            }
            return switch (result) {
                case Outcome.Ok<?> ignored -> PostconditionResult.passed(description, required);
                case Outcome.Fail<?> f -> PostconditionResult.failed(description, f, required);
            };
        }

        @Override
        public Leaf<T> asOptional() {
            return new Leaf<>(description, check, false);
        }

        @Override
        public List<PostconditionResult> evaluateAll(T value) {
            return List.of(evaluate(value));
        }
    }

    /**
     * A reference-matching postcondition: one description and a
     * {@link ValueMatcher} that judges an actual value against an
     * expected value of the same type. Produced by
     * {@link org.mavai.punit.api.criterion.CriterionDecl#matchedBy(
     * java.util.function.Supplier)} and
     * {@link org.mavai.punit.api.criterion.CriterionDecl#matchedByEquality()}
     * on the criterion builder; the expected value is sourced at
     * sample time from the input's {@link Expected#expected()}.
     *
     * <p>This variant cannot be evaluated through the value-only
     * {@link #evaluate(Object)} method on the sealed interface — the
     * engine pattern-matches on the variant and calls
     * {@link #match(Object, Object)} directly. The interface-method
     * implementation throws to surface engine-side misuse.
     */
    record Matching<T>(String description, ValueMatcher<T> matcher, boolean required)
            implements Postcondition<T> {

        public Matching {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(matcher, "matcher");
            if (description.isBlank()) {
                throw new IllegalArgumentException("description must not be blank");
            }
        }

        /** A required matching postcondition — the default. */
        public Matching(String description, ValueMatcher<T> matcher) {
            this(description, matcher, true);
        }

        /**
         * Apply the matcher to the {@code (expected, actual)} pair and
         * fold the resulting {@link Outcome} into a
         * {@link PostconditionResult} carrying this postcondition's
         * description.
         *
         * <p>A {@link RuntimeException} thrown from the matcher is a
         * defect under the framework's {@code Outcome}-vs-exception
         * convention and is folded into a failed
         * {@link PostconditionResult} carrying the exception's message
         * as the reason — same treatment as {@link Leaf}.
         */
        public PostconditionResult match(T expected, T actual) {
            Outcome<Void> result;
            try {
                result = matcher.match(expected, actual);
            } catch (RuntimeException e) {
                String reason = e.getMessage() != null
                        ? e.getMessage()
                        : e.getClass().getSimpleName();
                return PostconditionResult.failed(description, reason, required);
            }
            return switch (result) {
                case Outcome.Ok<?> ignored -> PostconditionResult.passed(description, required);
                case Outcome.Fail<?> f -> PostconditionResult.failed(description, f, required);
            };
        }

        @Override
        public PostconditionResult evaluate(T value) {
            throw new IllegalStateException(
                    "Matching postcondition '" + description
                            + "' requires an expected value; the engine must "
                            + "pattern-match on the Postcondition variant and "
                            + "route Matching through Matching.match(expected, actual). "
                            + "Reaching Postcondition.evaluate(value) on a Matching "
                            + "variant indicates an engine-side defect.");
        }

        @Override
        public Matching<T> asOptional() {
            return new Matching<>(description, matcher, false);
        }

        @Override
        public List<PostconditionResult> evaluateAll(T value) {
            return List.of(evaluate(value));
        }
    }

    /**
     * A deterministic check that sees the trial's input as well as the
     * value under check. The engine routes it through
     * {@link #check(Object, Object)} with the input of the trial.
     *
     * @param description human-readable description of the check
     * @param check the check over an input and a value
     * @param required whether the check is required
     */
    record InputAware<T>(String description, InputCheck<T> check, boolean required)
            implements Postcondition<T> {

        public InputAware {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(check, "check");
            if (description.isBlank()) {
                throw new IllegalArgumentException("description must not be blank");
            }
        }

        /** Checks the value against the trial's input. */
        public PostconditionResult check(Object input, T value) {
            Outcome<?> outcome;
            try {
                outcome = check.check(input, value);
            } catch (RuntimeException e) {
                String reason = e.getMessage() != null
                        ? e.getMessage()
                        : e.getClass().getSimpleName();
                return PostconditionResult.failed(description, reason, required);
            }
            return switch (outcome) {
                case Outcome.Ok<?> ignored -> PostconditionResult.passed(description, required);
                case Outcome.Fail<?> fail -> check.statesReason()
                        ? PostconditionResult.failed(description, fail, required)
                        : PostconditionResult.failed(description,
                                "postcondition '" + description + "' returned false for value: "
                                        + value,
                                required);
            };
        }

        @Override
        public PostconditionResult evaluate(T value) {
            throw new IllegalStateException(
                    "The check '" + description + "' needs the trial's input. Evaluate the "
                            + "criterion through its contract, which supplies the input.");
        }

        @Override
        public List<PostconditionResult> evaluateAll(T value) {
            return List.of(evaluate(value));
        }

        @Override
        public InputAware<T> asOptional() {
            return new InputAware<>(description, check, false);
        }
    }

    /**
     * A check put to a {@link Judge}. The engine asks the judge through
     * {@link #ask(TrialContext, Object)}, and does not ask at all for a
     * trial that has already failed its criterion.
     *
     * <p>A judged check with a rubric source applies only to the inputs
     * the source yields a rubric for.
     */
    final class Judged<T> implements Postcondition<T> {

        private final Judge judge;
        private final Function<T, String> response;
        private final RubricSource rubric;   // null: the judge takes no rubric
        private final boolean required;

        private Judged(Judge judge, Function<T, String> response, RubricSource rubric,
                boolean required) {
            this.judge = Objects.requireNonNull(judge, "judge");
            this.response = Objects.requireNonNull(response, "response");
            this.rubric = rubric;
            this.required = required;
        }

        /**
         * A judged check with no rubric.
         *
         * @param judge the judge to ask
         * @param response the part of the value under check the judge
         *     is sent, as text
         */
        public static <T> Judged<T> by(Judge judge, Function<T, String> response) {
            return new Judged<>(judge, response, null, true);
        }

        /**
         * A judged check whose rubric comes from the input. The judge is
         * asked only for the inputs that have one.
         */
        public static <T> Judged<T> by(Judge judge, Function<T, String> response,
                RubricSource rubric) {
            Objects.requireNonNull(rubric, "rubric");
            return new Judged<>(judge, response, rubric, true);
        }

        /** The judge this check is put to. */
        public Judge judge() {
            return judge;
        }

        /** Whether this check gives its judge a rubric. */
        public boolean hasRubric() {
            return rubric != null;
        }

        @Override
        public String description() {
            return "judged by " + judge.name();
        }

        @Override
        public boolean required() {
            return required;
        }

        /**
         * Whether this check applies to the trial: always, unless it
         * has a rubric source that yields no rubric for the input.
         */
        public boolean appliesTo(TrialContext trial) {
            return rubric == null || rubric.appliesTo(trial.input(description()));
        }

        /**
         * Asks the judge about one value.
         *
         * @throws JudgeDefectException when the judge throws or returns
         *     nothing
         */
        public PostconditionResult ask(TrialContext trial, T value) {
            String description = description();
            String judgedText = response.apply(value);
            if (judgedText == null) {
                // The part of the response this check judges is absent:
                // the check fails, and the judge is not asked.
                return PostconditionResult.failed(description,
                        "the part of the response to judge is absent", required);
            }
            JudgeRequest request = JudgeRequest.of(trial.judgedInput(description), judgedText);
            if (rubric != null) {
                Optional<String> text = rubric.rubricFor(trial.input(description));
                if (text.isPresent()) {
                    request = request.withRubric(text.get());
                }
            }
            JudgeAnswer answered;
            try {
                answered = judge.judge(request, trial.trackerFor(judge));
            } catch (JudgeDefectException stated) {
                throw stated;
            } catch (RuntimeException e) {
                throw new JudgeDefectException(judge.name(), "threw while judging: " + e, e);
            }
            if (answered == null) {
                throw new JudgeDefectException(judge.name(), "returned no answer", null);
            }
            return switch (answered.judgement()) {
                case Outcome.Fail<Judgement> undelivered -> PostconditionResult.judged(
                        description, undelivered, required,
                        finding(JudgeFinding.Kind.UNDELIVERED, answered));
                case Outcome.Ok<Judgement> ok -> switch (ok.value()) {
                    case Judgement.Pass pass -> PostconditionResult.judged(
                            description, Outcome.ok(), required,
                            finding(JudgeFinding.Kind.PASSED, answered));
                    case Judgement.Fail fail -> PostconditionResult.judged(
                            description, Outcome.fail(description, fail.explanation()), required,
                            finding(JudgeFinding.Kind.FAILED, answered));
                    case Judgement.CannotJudge cannot -> PostconditionResult.judged(
                            description, Outcome.fail(description, cannot.explanation()), required,
                            finding(JudgeFinding.Kind.CANNOT_JUDGE, answered));
                };
            };
        }

        private JudgeFinding finding(JudgeFinding.Kind kind, JudgeAnswer answered) {
            return new JudgeFinding(judge.name(), kind, answered.attempts(),
                    answered.status().orElse(JudgeFinding.NO_STATUS));
        }

        /** The result for a trial in which the judge was not asked. */
        public PostconditionResult skipped() {
            String description = description();
            return PostconditionResult.judged(
                    description,
                    Outcome.fail(description, "not asked: the trial had already failed"),
                    required,
                    new JudgeFinding(judge.name(), JudgeFinding.Kind.SKIPPED));
        }

        @Override
        public PostconditionResult evaluate(T value) {
            throw new IllegalStateException(
                    "The check '" + description() + "' needs the trial's input. Evaluate "
                            + "the criterion through its contract, which supplies the input.");
        }

        @Override
        public List<PostconditionResult> evaluateAll(T value) {
            return List.of(evaluate(value));
        }

        @Override
        public Judged<T> asOptional() {
            return new Judged<>(judge, response, rubric, false);
        }
    }
}
