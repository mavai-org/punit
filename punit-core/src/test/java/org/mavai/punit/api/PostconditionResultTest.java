package org.mavai.punit.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mavai.outcome.Failure;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.PostconditionResult.Status;
import org.mavai.punit.api.judge.JudgeFinding;
import org.mavai.punit.api.judge.JudgeFinding.Ending;

@DisplayName("PostconditionResult")
class PostconditionResultTest {

    private static final Failure REASON = ((Outcome.Fail<?>) Outcome.fail("p", "reason")).failure();

    private static PostconditionResult.Judged judged(Ending ending) {
        return new PostconditionResult.Judged("p", true, new JudgeFinding("judge", ending));
    }

    @Test
    @DisplayName("a check that is not judged passes or fails by its outcome")
    void plainStatus() {
        assertThat(PostconditionResult.passed("p").status()).isEqualTo(Status.PASSED);
        assertThat(PostconditionResult.failed("p", "no").status()).isEqualTo(Status.FAILED);
        assertThat(PostconditionResult.failed("p", "no").failureReason()).contains("no");
        assertThat(PostconditionResult.passed("p").judge()).isEmpty();
    }

    @Test
    @DisplayName("a judged check's status follows its finding's ending")
    void judgedStatus() {
        assertThat(judged(new Ending.Passed()).status()).isEqualTo(Status.PASSED);
        assertThat(judged(new Ending.Failed(REASON)).status()).isEqualTo(Status.FAILED);
        assertThat(judged(new Ending.CannotJudge(REASON)).status()).isEqualTo(Status.UNDECIDED);
        assertThat(judged(new Ending.Undelivered(REASON)).status()).isEqualTo(Status.UNDECIDED);
        assertThat(judged(new Ending.Skipped()).status()).isEqualTo(Status.SKIPPED);
    }

    @Test
    @DisplayName("a finding's kind follows its ending")
    void kindFollowsEnding() {
        assertThat(new JudgeFinding("j", new Ending.Failed(REASON)).kind())
                .isEqualTo(JudgeFinding.Kind.FAILED);
        assertThat(JudgeFinding.skipped("j").kind()).isEqualTo(JudgeFinding.Kind.SKIPPED);
        assertThat(JudgeFinding.skipped("j").attempts()).isZero();
    }

    @Test
    @DisplayName("an undecided or skipped check has neither passed nor failed, and states no failure")
    void undecidedIsNeither() {
        PostconditionResult.Judged undecided = judged(new Ending.CannotJudge(REASON));
        assertThat(undecided.passed()).isFalse();
        assertThat(undecided.failed()).isFalse();
        assertThat(undecided.undecided()).isTrue();
        assertThat(undecided.failure()).isEmpty();
        assertThat(undecided.reason()).contains(REASON);

        PostconditionResult.Judged skipped = judged(new Ending.Skipped());
        assertThat(skipped.failed()).isFalse();
        assertThat(skipped.failureReason()).isEmpty();
        assertThat(skipped.reason()).isEmpty();
    }

    @Test
    @DisplayName("a judge's fail states the judge's explanation as its failure")
    void judgedFailure() {
        assertThat(judged(new Ending.Failed(REASON)).failureReason()).contains("reason");
    }

    @Test
    @DisplayName("an ending that needs a reason cannot be made without one")
    void explainedEndingsCarryTheirReason() {
        assertThatNullPointerException().isThrownBy(() -> new Ending.Failed(null));
        assertThatNullPointerException().isThrownBy(() -> new Ending.CannotJudge(null));
        assertThatNullPointerException().isThrownBy(() -> new Ending.Undelivered(null));
    }
}
