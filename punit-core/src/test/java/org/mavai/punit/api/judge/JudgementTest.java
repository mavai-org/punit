package org.mavai.punit.api.judge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Judgement")
class JudgementTest {

    @Test
    @DisplayName("a pass needs no explanation and may carry one")
    void pass() {
        assertThat(Judgement.pass()).isInstanceOfSatisfying(Judgement.Pass.class,
                pass -> assertThat(pass.explanation()).isEmpty());
        assertThat(Judgement.pass("Warns about bleeding risk."))
                .isInstanceOfSatisfying(Judgement.Pass.class,
                        pass -> assertThat(pass.explanation()).contains("Warns about bleeding risk."));
    }

    @Test
    @DisplayName("a fail and a cannot-judge carry their explanation")
    void failAndCannotJudge() {
        assertThat(Judgement.fail("Says the combination is harmless."))
                .isEqualTo(new Judgement.Fail("Says the combination is harmless."));
        assertThat(Judgement.cannotJudge("The response is empty."))
                .isEqualTo(new Judgement.CannotJudge("The response is empty."));
    }

    @Test
    @DisplayName("a fail and a cannot-judge without an explanation are refused")
    void explanationRequired() {
        assertThatNullPointerException().isThrownBy(() -> Judgement.fail(null));
        assertThatNullPointerException().isThrownBy(() -> Judgement.cannotJudge(null));
        assertThatNullPointerException().isThrownBy(() -> Judgement.pass(null));
    }

    @Test
    @DisplayName("passes are equal when their explanations are")
    void passEquality() {
        assertThat(Judgement.pass()).isEqualTo(Judgement.pass()).hasSameHashCodeAs(Judgement.pass());
        assertThat(Judgement.pass("ok")).isEqualTo(Judgement.pass("ok")).isNotEqualTo(Judgement.pass());
    }

    @Test
    @DisplayName("a switch over the three kinds is exhaustive")
    void sealed() {
        Judgement judgement = Judgement.cannotJudge("no answer given");

        String kind = switch (judgement) {
            case Judgement.Pass pass -> "pass";
            case Judgement.Fail fail -> "fail";
            case Judgement.CannotJudge cannot -> "cannot-judge";
        };

        assertThat(kind).isEqualTo("cannot-judge");
    }
}
