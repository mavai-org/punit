package org.mavai.punit.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mavai.outcome.Failure;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.PostconditionResult.Status;
import org.mavai.punit.api.judge.JudgeFinding;

@DisplayName("PostconditionResult")
class PostconditionResultTest {

    private static final Optional<Failure> REASON =
            Optional.of(((Outcome.Fail<?>) Outcome.fail("p", "reason")).failure());

    private static PostconditionResult judged(JudgeFinding.Kind kind, Optional<Failure> reason) {
        return new PostconditionResult.Judged("p", true, new JudgeFinding("judge", kind), reason);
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
    @DisplayName("a judged check's status follows its finding")
    void judgedStatus() {
        assertThat(judged(JudgeFinding.Kind.PASSED, Optional.empty()).status())
                .isEqualTo(Status.PASSED);
        assertThat(judged(JudgeFinding.Kind.FAILED, REASON).status()).isEqualTo(Status.FAILED);
        assertThat(judged(JudgeFinding.Kind.CANNOT_JUDGE, REASON).status())
                .isEqualTo(Status.UNDECIDED);
        assertThat(judged(JudgeFinding.Kind.UNDELIVERED, REASON).status())
                .isEqualTo(Status.UNDECIDED);
        assertThat(judged(JudgeFinding.Kind.SKIPPED, Optional.empty()).status())
                .isEqualTo(Status.SKIPPED);
    }

    @Test
    @DisplayName("an undecided or skipped check has neither passed nor failed, and states no failure")
    void undecidedIsNeither() {
        PostconditionResult undecided = judged(JudgeFinding.Kind.CANNOT_JUDGE, REASON);
        assertThat(undecided.passed()).isFalse();
        assertThat(undecided.failed()).isFalse();
        assertThat(undecided.undecided()).isTrue();
        assertThat(undecided.failure()).isEmpty();
        assertThat(((PostconditionResult.Judged) undecided).reason()).isEqualTo(REASON);

        PostconditionResult skipped = judged(JudgeFinding.Kind.SKIPPED, Optional.empty());
        assertThat(skipped.failed()).isFalse();
        assertThat(skipped.failureReason()).isEmpty();
    }

    @Test
    @DisplayName("a judge's fail states the judge's explanation as its failure")
    void judgedFailure() {
        assertThat(judged(JudgeFinding.Kind.FAILED, REASON).failureReason()).contains("reason");
    }

    @Test
    @DisplayName("a reason is required exactly where the finding calls for one")
    void reasonFollowsTheFinding() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> judged(JudgeFinding.Kind.FAILED, Optional.empty()));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> judged(JudgeFinding.Kind.UNDELIVERED, Optional.empty()));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> judged(JudgeFinding.Kind.PASSED, REASON));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> judged(JudgeFinding.Kind.SKIPPED, REASON));
    }
}
