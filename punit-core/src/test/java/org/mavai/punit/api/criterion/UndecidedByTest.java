package org.mavai.punit.api.criterion;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.PostconditionResult;
import org.mavai.punit.api.judge.JudgeFinding;

@DisplayName("The judge that left a criterion's result undecided")
class UndecidedByTest {

    private static PostconditionResult judged(String judge, JudgeFinding.Kind kind) {
        return new PostconditionResult.Judged("judged by " + judge, true,
                new JudgeFinding(judge, kind),
                kind == JudgeFinding.Kind.PASSED
                        ? Optional.empty()
                        : Optional.of(((Outcome.Fail<?>) Outcome.fail("x", "no decision")).failure()));
    }

    @Test
    @DisplayName("is the first check that reached no decision")
    void firstUndecidedCheck() {
        CriterionSampleResult result = CriterionSampleResult.undecided("c", List.of(
                PostconditionResult.passed("plain"),
                judged("a", JudgeFinding.Kind.PASSED),
                judged("b", JudgeFinding.Kind.UNDELIVERED),
                judged("c", JudgeFinding.Kind.CANNOT_JUDGE)));

        assertThat(result.undecidedBy()).map(JudgeFinding::judge).contains("b");
    }

    @Test
    @DisplayName("is absent from a result that is not undecided")
    void notUndecided() {
        assertThat(CriterionSampleResult.pass("c",
                List.of(judged("a", JudgeFinding.Kind.PASSED))).undecidedBy()).isEmpty();
    }
}
