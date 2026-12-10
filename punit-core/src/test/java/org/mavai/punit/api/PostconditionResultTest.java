package org.mavai.punit.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.PostconditionResult.Status;
import org.mavai.punit.api.judge.JudgeFinding;

@DisplayName("PostconditionResult")
class PostconditionResultTest {

    private static JudgeFinding finding(JudgeFinding.Kind kind) {
        return new JudgeFinding("judge", kind);
    }

    @Test
    @DisplayName("a check that is not judged passes or fails by its outcome")
    void plainStatus() {
        assertThat(PostconditionResult.passed("p").status()).isEqualTo(Status.PASSED);
        assertThat(PostconditionResult.failed("p", "no").status()).isEqualTo(Status.FAILED);
        assertThat(PostconditionResult.passed("p").judge()).isEmpty();
    }

    @Test
    @DisplayName("a judged check's status follows its finding")
    void judgedStatus() {
        Outcome<?> no = Outcome.fail("p", "reason");
        assertThat(PostconditionResult.judged("p", Outcome.ok(), true,
                finding(JudgeFinding.Kind.PASSED)).status()).isEqualTo(Status.PASSED);
        assertThat(PostconditionResult.judged("p", no, true,
                finding(JudgeFinding.Kind.FAILED)).status()).isEqualTo(Status.FAILED);
        assertThat(PostconditionResult.judged("p", no, true,
                finding(JudgeFinding.Kind.CANNOT_JUDGE)).status()).isEqualTo(Status.UNDECIDED);
        assertThat(PostconditionResult.judged("p", no, true,
                finding(JudgeFinding.Kind.UNDELIVERED)).status()).isEqualTo(Status.UNDECIDED);
        assertThat(PostconditionResult.judged("p", no, true,
                finding(JudgeFinding.Kind.SKIPPED)).status()).isEqualTo(Status.SKIPPED);
    }

    @Test
    @DisplayName("an undecided or skipped check has neither passed nor failed")
    void undecidedIsNeither() {
        PostconditionResult undecided = PostconditionResult.judged("p",
                Outcome.fail("p", "cannot judge"), true, finding(JudgeFinding.Kind.CANNOT_JUDGE));
        assertThat(undecided.passed()).isFalse();
        assertThat(undecided.failed()).isFalse();
        assertThat(undecided.undecided()).isTrue();
        assertThat(undecided.failureReason()).contains("cannot judge");
    }

    @Test
    @DisplayName("an outcome that contradicts the finding is refused")
    void contradictionRefused() {
        assertThatIllegalArgumentException().isThrownBy(() -> PostconditionResult.judged(
                "p", Outcome.ok(), true, finding(JudgeFinding.Kind.FAILED)));
        assertThatIllegalArgumentException().isThrownBy(() -> PostconditionResult.judged(
                "p", Outcome.ok(), true, finding(JudgeFinding.Kind.SKIPPED)));
        assertThatIllegalArgumentException().isThrownBy(() -> PostconditionResult.judged(
                "p", Outcome.fail("p", "no"), true, finding(JudgeFinding.Kind.PASSED)));
    }
}
