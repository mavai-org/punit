package org.mavai.punit.api.criterion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Postcondition;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;

@DisplayName("A contract's methods for judged and input-aware criteria")
class JudgedContractMethodsTest {

    private record Question(String text, String referenceAnswer) {}

    private static class TextContract implements ServiceContract<Object, String, String> {
        @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
            return Outcome.ok("answer");
        }
    }

    private static class QuestionContract implements ServiceContract<Object, Question, String> {
        @Override public Outcome<String> invoke(Question input, TokenTracker tracker) {
            return Outcome.ok("answer");
        }
    }

    private static class QuestionContractWithJudgedInput extends QuestionContract {
        @Override public String judgedInput(Question input) {
            return input.text();
        }
    }

    @Test
    @DisplayName("a text input reads to a judge as it is")
    void textInput() {
        assertThat(new TextContract().judgedInput("Can children take aspirin?"))
                .isEqualTo("Can children take aspirin?");
    }

    @Test
    @DisplayName("a typed input is refused until the contract says what the service was sent")
    void typedInputNeedsAnOverride() {
        Question question = new Question("Can children take aspirin?", "Not under 16.");

        assertThatIllegalStateException()
                .isThrownBy(() -> new QuestionContract().judgedInput(question))
                .withMessageContaining("this contract's input is a Question")
                .withMessageContaining("Override judgedInput(input)");
        assertThat(new QuestionContractWithJudgedInput().judgedInput(question))
                .isEqualTo("Can children take aspirin?");
    }

    @Test
    @DisplayName("rubric draws a rubric from the typed input, and none where the function gives null")
    void rubricFromTheInput() {
        RubricSource source = new QuestionContract().rubric(Question::referenceAnswer);

        assertThat(source.rubricFor(new Question("Can children take aspirin?", "Not under 16.")))
                .contains("Not under 16.");
        assertThat(source.rubricFor(new Question("What is paracetamol?", null))).isEmpty();
    }

    @Test
    @DisplayName("perInput checks a value against the typed input")
    void perInputCheck() {
        InputCheck<String> mentionsTheQuestion = new QuestionContract()
                .perInput((question, response) -> response.contains(question.referenceAnswer()));
        Question question = new Question("Can children take aspirin?", "16");

        assertThat(mentionsTheQuestion.holds(question, "Not under 16.")).isTrue();
        assertThat(mentionsTheQuestion.holds(question, "Yes.")).isFalse();
    }

    @Test
    @DisplayName("a check made by one contract is refused in a trial under another")
    void anotherContractsCheckIsRefused() {
        QuestionContract maker = new QuestionContract();
        InputCheck<String> check = maker.perInput(
                (question, response) -> response.contains(question.referenceAnswer()));
        RubricSource rubric = maker.rubric(Question::referenceAnswer);
        TextContract other = new TextContract();
        TrialContext foreign = TrialContext.of(other, "a text input", () -> "a text input");

        assertThatIllegalStateException()
                .isThrownBy(() -> foreign.input("mentions", check.contract()))
                .withMessageContaining(QuestionContract.class.getName())
                .withMessageContaining(TextContract.class.getName());
        assertThatIllegalStateException()
                .isThrownBy(() -> foreign.input("judged", rubric.contract()));

        Question question = new Question("Can children take aspirin?", "16");
        TrialContext own = TrialContext.of(maker, question, question::text);
        assertThat(own.input("mentions", check.contract())).isSameAs(question);
    }

    @Test
    @DisplayName("a check refused in a trial is not folded into a failed sample")
    void refusalIsNotAFailedSample() {
        InputCheck<String> check = new QuestionContract().perInput((question, response) -> true);
        var aware = new Postcondition.InputAware<>("mentions", check, true);
        TrialContext foreign = TrialContext.of(new TextContract(), "text", () -> "text");

        assertThatIllegalStateException()
                .isThrownBy(() -> TrialChecks.check(aware, foreign, "Not under 16."));
    }
}
