package org.mavai.punit.api;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import org.mavai.outcome.Outcome;
import org.mavai.punit.api.criterion.InputCheck;
import org.mavai.punit.api.criterion.RubricSource;
import org.mavai.punit.api.criterion.ValueMatcher;
import org.mavai.punit.api.judge.Judge;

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

    // ── Authoring entry point ───────────────────────────────────────

    /**
     * Declare a postcondition. The check function evaluates one
     * aspect of the value and returns an {@link Outcome.Ok} if the
     * aspect holds or an {@link Outcome.Fail} carrying the specific
     * reason if it does not. The framework collects every
     * postcondition's result per sample; whether a failure becomes
     * an assertion failure is decided later by the test, not here.
     */
    static <T> Leaf<T> ensure(String description, PostconditionCheck<T> check) {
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

        /**
         * Evaluate the check against the value. A {@link RuntimeException}
         * from the check is folded into a failed result carrying the
         * exception's message.
         */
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
     * <p>A criterion evaluates it through {@link #match(Object, Object)},
     * with the expected value of the trial.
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

    }

    /**
     * A deterministic check that sees the trial's input as well as the
     * value under check. Its criterion evaluates it with the input of
     * the trial.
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

    }

    /**
     * A check put to a {@link Judge}. Its criterion asks the judge for
     * each trial, and does not ask at all for a trial that has already
     * failed the criterion.
     *
     * <p>A judged check with a rubric source applies only to the inputs
     * the source yields a rubric for.
     */
    final class Judged<T> implements Postcondition<T> {

        private final Judge judge;
        private final Function<T, String> response;
        private final Optional<RubricSource> rubric;
        private final boolean required;

        private final String label;

        public Judged<T> named(String name) {
            return new Judged<>(judge, response, rubric, required, Objects.requireNonNull(name));
        }

        private Judged(Judge judge, Function<T, String> response,
                Optional<RubricSource> rubric, boolean required) {
            this(judge, response, rubric, required, "judged by " + judge.name());
        }

        private Judged(Judge judge, Function<T, String> response,
                Optional<RubricSource> rubric, boolean required, String label) {
            this.label = label;
            this.judge = Objects.requireNonNull(judge, "judge");
            this.response = Objects.requireNonNull(response, "response");
            this.rubric = Objects.requireNonNull(rubric, "rubric");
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
            return new Judged<>(judge, response, Optional.empty(), true);
        }

        /**
         * A judged check whose rubric comes from the input. The judge is
         * asked only for the inputs that have one.
         */
        public static <T> Judged<T> by(Judge judge, Function<T, String> response,
                RubricSource rubric) {
            return new Judged<>(judge, response,
                    Optional.of(Objects.requireNonNull(rubric, "rubric")), true);
        }

        /**
         * A judged check with every part stated, as the criterion
         * builders make it.
         *
         * @param rubric where the rubric comes from; empty when the
         *     judge takes none
         * @param required whether the check is required
         */
        public static <T> Judged<T> of(Judge judge, Function<T, String> response,
                Optional<RubricSource> rubric, boolean required) {
            return new Judged<>(judge, response, rubric, required);
        }

        /** The judge this check is put to. */
        public Judge judge() {
            return judge;
        }

        /** The part of the value under check the judge is sent, as text. */
        public Function<T, String> response() {
            return response;
        }

        /** Where the judge's rubric comes from; empty when it takes none. */
        public Optional<RubricSource> rubric() {
            return rubric;
        }

        @Override
        public String description() {
            return label;
        }

        @Override
        public boolean required() {
            return required;
        }
    }
}
