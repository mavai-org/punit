package org.mavai.punit.api.criterion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mavai.punit.api.criterion.Criteria.meeting;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Contract;
import org.mavai.punit.api.Postcondition;
import org.mavai.punit.api.PostconditionResult;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.ServiceContractOutcome;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeFinding;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.judge.RubricUse;

@DisplayName("A criterion with a judged check")
class JudgedCriterionTest {

    private static final String QUESTION = "Can children take aspirin?";

    /** A judge that answers from a function and remembers what it was asked. */
    private static final class ScriptedJudge implements Judge {
        private final String name;
        private final Function<JudgeRequest, Outcome<Judgement>> script;
        private final RubricUse rubricUse;
        private final List<JudgeRequest> asked = new ArrayList<>();

        ScriptedJudge(String name, Function<JudgeRequest, Outcome<Judgement>> script) {
            this(name, script, RubricUse.UNSTATED);
        }

        ScriptedJudge(String name, Function<JudgeRequest, Outcome<Judgement>> script,
                RubricUse rubricUse) {
            this.name = name;
            this.script = script;
            this.rubricUse = rubricUse;
        }

        static ScriptedJudge answering(Judgement judgement) {
            return new ScriptedJudge("safe-advice", request -> Outcome.ok(judgement));
        }

        @Override public String name() {
            return name;
        }

        @Override public String fingerprint() {
            return "scripted";
        }

        @Override public RubricUse rubricUse() {
            return rubricUse;
        }

        @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
            asked.add(request);
            return JudgeAnswer.of(script.apply(request));
        }
    }

    private static final Contract<Object, String> CONTRACT =
            (input, tracker) -> Outcome.ok(String.valueOf(input));

    private static TrialContext trial(Object input) {
        return TrialContext.of(CONTRACT, input, () -> String.valueOf(input));
    }

    private static CriterionSampleResult evaluate(Decl<String> decl, String response) {
        return decl.toRuntime("safe").evaluate(response, Optional.empty(), trial(QUESTION));
    }

    private static JudgeFinding.Kind kindOf(CriterionSampleResult result, int index) {
        return result.postconditionResults().get(index).judge().orElseThrow().kind();
    }

    @Nested
    @DisplayName("the judge's answer decides the trial")
    class Answers {

        @Test
        @DisplayName("a pass passes the trial")
        void pass() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.pass());

            CriterionSampleResult result =
                    evaluate(meeting().<String>passRate(0.9).judgedBy(judge), "Not under 16.");

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.PASS);
            assertThat(kindOf(result, 0)).isEqualTo(JudgeFinding.Kind.PASSED);
            assertThat(judge.asked).containsExactly(JudgeRequest.of(QUESTION, "Not under 16."));
        }

        @Test
        @DisplayName("a fail fails the trial, with the judge's explanation as the reason")
        void fail() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.fail("Omits Reye's syndrome."));

            CriterionSampleResult result =
                    evaluate(meeting().<String>passRate(0.9).judgedBy(judge), "Yes.");

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.FAIL);
            PostconditionResult judged = result.postconditionResults().get(0);
            assertThat(judged.failed()).isTrue();
            assertThat(judged.description()).isEqualTo("judged by safe-advice");
            assertThat(judged.failureReason()).contains("Omits Reye's syndrome.");
        }

        @Test
        @DisplayName("a cannot-judge leaves the trial undecided: neither passed nor failed")
        void cannotJudge() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.cannotJudge("The response is empty."));

            CriterionSampleResult result =
                    evaluate(meeting().<String>passRate(0.9).judgedBy(judge), " ");

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.UNDECIDED);
            PostconditionResult judged = result.postconditionResults().get(0);
            assertThat(judged.passed()).isFalse();
            assertThat(judged.failed()).isFalse();
            assertThat(judged.undecided()).isTrue();
            assertThat(kindOf(result, 0)).isEqualTo(JudgeFinding.Kind.CANNOT_JUDGE);
        }

        @Test
        @DisplayName("a judge that delivers nothing leaves the trial undecided")
        void undelivered() {
            ScriptedJudge judge = new ScriptedJudge("safe-advice",
                    request -> Outcome.fail("rate-limited", "HTTP 429"));

            CriterionSampleResult result =
                    evaluate(meeting().<String>passRate(0.9).judgedBy(judge), "Not under 16.");

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.UNDECIDED);
            assertThat(kindOf(result, 0)).isEqualTo(JudgeFinding.Kind.UNDELIVERED);
            PostconditionResult check = result.postconditionResults().get(0);
            assertThat(check.failureName()).as("an undelivered judgement is no failure").isEmpty();
            assertThat(((PostconditionResult.Judged) check).reason())
                    .map(failure -> failure.id().name()).contains("rate-limited");
        }

        @Test
        @DisplayName("a judge that throws is a defect, not a judgement")
        void defect() {
            ScriptedJudge judge = new ScriptedJudge("safe-advice", request -> {
                throw new IllegalStateException("no schema");
            });

            assertThatExceptionOfType(JudgeDefectException.class)
                    .isThrownBy(() -> evaluate(
                            meeting().<String>passRate(0.9).judgedBy(judge), "Not under 16."))
                    .withMessageContaining("Judge 'safe-advice' threw while judging")
                    .satisfies(e -> assertThat(e.judge()).isEqualTo("safe-advice"));
        }
    }

    @Nested
    @DisplayName("checks run in the order declared")
    class Order {

        @Test
        @DisplayName("a judge is not asked once an earlier required check has failed")
        void skippedAfterFailure() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.pass());

            CriterionSampleResult result = evaluate(
                    meeting().<String>passRate(0.9)
                            .where("not blank", response -> !response.isBlank())
                            .judgedBy(judge),
                    " ");

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.FAIL);
            assertThat(judge.asked).isEmpty();
            PostconditionResult judged = result.postconditionResults().get(1);
            assertThat(judged.skipped()).isTrue();
            assertThat(judged.failed()).isFalse();
            assertThat(judged.passed()).isFalse();
        }

        @Test
        @DisplayName("a judge declared first is asked on every trial")
        void judgeFirstIsAlwaysAsked() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.pass());

            CriterionSampleResult result = evaluate(
                    meeting().<String>passRate(0.9)
                            .judgedBy(judge)
                            .where("not blank", response -> !response.isBlank()),
                    " ");

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.FAIL);
            assertThat(judge.asked).hasSize(1);
        }

        @Test
        @DisplayName("an undecided judge does not stop evaluation: a later failure fails the trial")
        void undecidedThenFailure() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.cannotJudge("Too short."));

            CriterionSampleResult result = evaluate(
                    meeting().<String>passRate(0.9)
                            .judgedBy(judge)
                            .where("mentions 16", response -> response.contains("16")),
                    "No.");

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.FAIL);
            assertThat(result.postconditionResults()).hasSize(2);
        }

        @Test
        @DisplayName("order never changes a trial's result")
        void orderNeverChangesTheResult() {
            List<Judgement> answers = List.of(
                    Judgement.pass(), Judgement.fail("unsafe"), Judgement.cannotJudge("unclear"));
            for (Judgement answer : answers) {
                for (String response : List.of("Not under 16.", "No.")) {
                    CriterionSampleResult judgeLast = evaluate(
                            meeting().<String>passRate(0.9)
                                    .where("mentions 16", r -> r.contains("16"))
                                    .judgedBy(ScriptedJudge.answering(answer)),
                            response);
                    CriterionSampleResult judgeFirst = evaluate(
                            meeting().<String>passRate(0.9)
                                    .judgedBy(ScriptedJudge.answering(answer))
                                    .where("mentions 16", r -> r.contains("16")),
                            response);

                    assertThat(judgeFirst.outcome())
                            .as("answer %s, response %s", answer, response)
                            .isEqualTo(judgeLast.outcome());
                }
            }
        }
    }

    @Nested
    @DisplayName("optional judged checks")
    class OptionalChecks {

        @Test
        @DisplayName("a judge's fail on an optional check is absorbed by the slack")
        void failWithinSlack() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.fail("Uses jargon."));

            CriterionSampleResult result = evaluate(
                    meeting().<String>passRate(0.9)
                            .where("not blank", response -> !response.isBlank())
                            .judgedBy(judge).optional()
                            .optionalSlack(1),
                    "Not under 16.");

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.PASS);
            assertThat(result.postconditionResults().get(1).required()).isFalse();
        }

        @Test
        @DisplayName("an undecided optional judge leaves the trial undecided")
        void undecidedOptional() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.cannotJudge("unclear"));

            CriterionSampleResult result = evaluate(
                    meeting().<String>passRate(0.9).judgedBy(judge).optional().optionalSlack(1),
                    "Not under 16.");

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.UNDECIDED);
        }

        @Test
        @DisplayName("a judge is not asked once the optional failures exceed the slack")
        void skippedAfterSlackIsSpent() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.pass());

            CriterionSampleResult result = evaluate(
                    meeting().<String>passRate(0.9)
                            .where("mentions 16", response -> response.contains("16")).optional()
                            .judgedBy(judge),
                    "No.");

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.FAIL);
            assertThat(judge.asked).isEmpty();
        }
    }

    @Nested
    @DisplayName("rubrics")
    class Rubrics {

        private final RubricSource reference = RubricSource.forInputs(
                input -> QUESTION.equals(input) ? "Not under 16." : null);

        @Test
        @DisplayName("the judge receives the rubric of the trial's input")
        void rubricReachesTheJudge() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.pass());

            evaluate(meeting().<String>passRate(0.9).judgedBy(judge, reference), "Not under 16.");

            assertThat(judge.asked).containsExactly(
                    JudgeRequest.of(QUESTION, "Not under 16.").withRubric("Not under 16."));
        }

        @Test
        @DisplayName("a judge is not asked for an input that has no rubric, and nothing is recorded for it")
        void noRubricNoQuestion() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.fail("never asked"));
            Decl<String> decl = meeting().<String>passRate(0.9)
                    .where("not blank", response -> !response.isBlank())
                    .judgedBy(judge, reference);

            CriterionSampleResult result = decl.toRuntime("correct")
                    .evaluate("A painkiller.", Optional.empty(), trial("What is paracetamol?"));

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.PASS);
            assertThat(result.postconditionResults()).hasSize(1);
            assertThat(judge.asked).isEmpty();
        }

        @Test
        @DisplayName("a judge that requires a rubric is refused without one")
        void requiredRubricMissing() {
            ScriptedJudge equivalent = new ScriptedJudge("equivalent",
                    request -> Outcome.ok(Judgement.pass()), RubricUse.REQUIRED);

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> meeting().<String>passRate(0.9).judgedBy(equivalent))
                    .withMessageContaining("Judge 'equivalent' compares the response with a rubric")
                    .withMessageContaining("Use judgedBy(judge, rubric(...))");
        }

        @Test
        @DisplayName("a judge that reads no rubric is refused with one")
        void rubricNotRead() {
            ScriptedJudge refused = new ScriptedJudge("refused",
                    request -> Outcome.ok(Judgement.pass()), RubricUse.NONE);

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> meeting().<String>passRate(0.9).judgedBy(refused, reference))
                    .withMessageContaining("Judge 'refused' reads no rubric");
        }
    }

    @Nested
    @DisplayName("what the judge is sent")
    class JudgedText {

        private record Reply(String advice, List<String> sources) {}

        @Test
        @DisplayName("a chosen part of a typed value")
        void chosenPart() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.pass());
            Decl<Reply> decl = meeting().<Reply>passRate(0.9).judgedBy(judge, Reply::advice);

            decl.toRuntime("safe").evaluate(
                    new Reply("Not under 16.", List.of("NHS")), Optional.empty(), trial(QUESTION));

            assertThat(judge.asked).containsExactly(JudgeRequest.of(QUESTION, "Not under 16."));
        }

        @Test
        @DisplayName("a typed value with no chosen part is refused, naming the method to use")
        void typedValueNeedsAPart() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.pass());
            Decl<Reply> decl = meeting().<Reply>passRate(0.9).judgedBy(judge);

            assertThatIllegalStateException()
                    .isThrownBy(() -> decl.toRuntime("safe").evaluate(
                            new Reply("Not under 16.", List.of()), Optional.empty(), trial(QUESTION)))
                    .withMessageContaining("this criterion's value is a Reply")
                    .withMessageContaining("Use judgedBy(judge, value -> text)");
        }

        @Test
        @DisplayName("the value a transform derives")
        void afterATransform() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.fail("unsafe"));
            Decl<String> decl = meeting().<String>passRate(0.9)
                    .transforming(response -> Outcome.ok(new Reply(response.strip(), List.of())))
                    .judgedBy(judge, Reply::advice);

            CriterionSampleResult result = decl.toRuntime("safe")
                    .evaluate("  Yes.  ", Optional.empty(), trial(QUESTION));

            assertThat(result.outcome()).isEqualTo(CriterionSampleOutcome.FAIL);
            assertThat(judge.asked).containsExactly(JudgeRequest.of(QUESTION, "Yes."));
            assertThat(decl.toRuntime("safe").judges()).containsExactly(judge);
        }

        @Test
        @DisplayName("a judged check evaluated without a trial's input is refused")
        void noTrialInput() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.pass());
            Criterion<String> criterion =
                    meeting().<String>passRate(0.9).judgedBy(judge).toRuntime("safe");

            assertThatIllegalStateException()
                    .isThrownBy(() -> criterion.evaluate("Not under 16."))
                    .withMessageContaining("needs the trial's input");
        }
    }

    @Nested
    @DisplayName("through a contract")
    class ThroughAContract {

        private record Question(String text, String reference, String product) {}

        private final ScriptedJudge safeAdvice = ScriptedJudge.answering(Judgement.pass());
        private final ScriptedJudge equivalent = new ScriptedJudge("equivalent",
                request -> Outcome.ok(Judgement.cannotJudge("unclear")), RubricUse.REQUIRED);

        private final class AdviceContract implements ServiceContract<Object, Question, String> {
            @Override public Outcome<String> invoke(Question input, TokenTracker tracker) {
                return Outcome.ok("Aspirin: not under 16.");
            }

            @Override public String judgedInput(Question input) {
                return input.text();
            }

            @Override public Criteria<String> criteria() {
                return Criteria.of(
                        meeting().<String>passRate(0.9).name("safe")
                                .where("names the product",
                                        perInput((question, response) ->
                                                response.toLowerCase().contains(question.product())))
                                .judgedBy(safeAdvice),
                        meeting().<String>passRate(0.9).name("correct")
                                .judgedBy(equivalent, rubric(Question::reference)));
            }
        }

        @Test
        @DisplayName("the contract supplies the input, its reading and its rubric")
        void contractSuppliesTheInput() {
            Question question = new Question(QUESTION, "Not under 16.", "aspirin");

            ServiceContractOutcome<Question, String> outcome =
                    new AdviceContract().apply(question, TokenTracker.create());

            assertThat(outcome.criterionSampleResults())
                    .extracting(CriterionSampleResult::criterionId, CriterionSampleResult::outcome)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("safe", CriterionSampleOutcome.PASS),
                            org.assertj.core.groups.Tuple.tuple("correct", CriterionSampleOutcome.UNDECIDED));
            assertThat(safeAdvice.asked)
                    .containsExactly(JudgeRequest.of(QUESTION, "Aspirin: not under 16."));
            assertThat(equivalent.asked).containsExactly(
                    JudgeRequest.of(QUESTION, "Aspirin: not under 16.").withRubric("Not under 16."));
        }

        @Test
        @DisplayName("an input-aware check fails the trial when it does not hold for the input")
        void inputAwareCheckFails() {
            Question question = new Question("Can I take ibuprofen?", null, "ibuprofen");

            ServiceContractOutcome<Question, String> outcome =
                    new AdviceContract().apply(question, TokenTracker.create());

            assertThat(outcome.criterionSampleResults().get(0).outcome())
                    .isEqualTo(CriterionSampleOutcome.FAIL);
            assertThat(safeAdvice.asked).isEmpty();
            assertThat(equivalent.asked).isEmpty();
        }
    }

    @Nested
    @DisplayName("a declaration lists every check it declares")
    class Inspection {

        @Test
        @DisplayName("plain, input-aware and judged checks, in declaration order")
        void criterionDeclListsEveryKind() {
            ScriptedJudge judge = ScriptedJudge.answering(Judgement.pass());
            CriterionDecl<String> decl = meeting().<String>passRate(0.9)
                    .where("non-empty", r -> !r.isEmpty())
                    .where("echoes", InputCheck.<String>forInputs((input, r) -> r.contains(
                            String.valueOf(input))))
                    .judgedBy(judge);

            assertThat(decl.postconditions())
                    .extracting(p -> p.getClass().getSimpleName())
                    .containsExactly("Leaf", "InputAware", "Judged");
            assertThat(((Postcondition.Judged<String>) decl.postconditions().get(2)).judge())
                    .isSameAs(judge);
        }

        @Test
        @DisplayName("the same after a transform")
        void transformingDeclListsEveryKind() {
            TransformingDecl<String, String> decl = meeting().<String>passRate(0.9)
                    .transforming(r -> Outcome.ok(r.trim()))
                    .where("non-empty", r -> !r.isEmpty())
                    .where("echoes", InputCheck.<String>forInputs((input, r) -> r.contains(
                            String.valueOf(input))))
                    .judgedBy(ScriptedJudge.answering(Judgement.pass()));

            assertThat(decl.postconditions())
                    .extracting(p -> p.getClass().getSimpleName())
                    .containsExactly("Leaf", "InputAware", "Judged");
        }
    }
}
