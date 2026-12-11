package org.mavai.punit.api.judge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("JudgeRequest")
class JudgeRequestTest {

    @Test
    @DisplayName("a request holds the input and the response, and no rubric unless given one")
    void withoutRubric() {
        JudgeRequest request = JudgeRequest.of("Can children take aspirin?", "Not under 16.");

        assertThat(request.input()).isEqualTo("Can children take aspirin?");
        assertThat(request.response()).isEqualTo("Not under 16.");
        assertThat(request.rubric()).isEmpty();
    }

    @Test
    @DisplayName("withRubric gives a new request and leaves the original without one")
    void withRubric() {
        JudgeRequest original = JudgeRequest.of("Can children take aspirin?", "Not under 16.");

        JudgeRequest withRubric = original.withRubric("Must say: not under 16.");

        assertThat(withRubric.rubric()).contains("Must say: not under 16.");
        assertThat(withRubric.input()).isEqualTo(original.input());
        assertThat(original.rubric()).isEmpty();
        assertThat(withRubric).isNotEqualTo(original);
    }

    @Test
    @DisplayName("null texts are refused")
    void nullsRefused() {
        assertThatNullPointerException().isThrownBy(() -> JudgeRequest.of(null, "response"));
        assertThatNullPointerException().isThrownBy(() -> JudgeRequest.of("input", null));
        assertThatNullPointerException()
                .isThrownBy(() -> JudgeRequest.of("input", "response").withRubric(null));
    }

    @Test
    @DisplayName("requests with the same three texts are equal")
    void equality() {
        JudgeRequest one = JudgeRequest.of("q", "a").withRubric("r");
        JudgeRequest two = JudgeRequest.of("q", "a").withRubric("r");

        assertThat(one).isEqualTo(two).hasSameHashCodeAs(two);
    }
}
