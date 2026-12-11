package org.mavai.punit.api.criterion;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mavai.outcome.Failure;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.PostconditionResult;
import org.mavai.punit.api.judge.JudgeFinding;

@DisplayName("The judge that left a criterion's result undecided")
class UndecidedByTest {

    private static final Failure NO_DECISION =
            ((Outcome.Fail<?>) Outcome.fail("x", "no decision")).failure();

    private static PostconditionResult judged(String judge, JudgeFinding.Ending ending) {
        return new PostconditionResult.Judged("judged by " + judge, true,
                new JudgeFinding(judge, ending));
    }

    @Test
    @DisplayName("is the first check that reached no decision")
    void firstUndecidedCheck() {
        CriterionSampleResult result = CriterionSampleResult.undecided("c", List.of(
                PostconditionResult.passed("plain"),
                judged("a", new JudgeFinding.Ending.Passed()),
                judged("b", new JudgeFinding.Ending.Undelivered(NO_DECISION)),
                judged("c", new JudgeFinding.Ending.CannotJudge(NO_DECISION))));

        assertThat(result.undecidedBy()).map(JudgeFinding::judge).contains("b");
    }

    @Test
    @DisplayName("is absent from a result that is not undecided")
    void notUndecided() {
        assertThat(CriterionSampleResult.pass("c",
                List.of(judged("a", new JudgeFinding.Ending.Passed()))).undecidedBy()).isEmpty();
    }
}
