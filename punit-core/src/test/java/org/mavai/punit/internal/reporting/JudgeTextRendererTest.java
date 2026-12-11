package org.mavai.punit.internal.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.spec.JudgeActivity;

@DisplayName("Judge activity text renderer")
class JudgeTextRendererTest {

    @Test
    @DisplayName("a judge is disclosed with its fingerprint and its five counts")
    void fingerprintAndCounts() {
        JudgeActivity judge = new JudgeActivity("safe-advice", "9c1e4a70b2d5",
                198, 0, 0, 0, 2, Map.of(), List.of(), 0, List.of(), 0, false, 0, 0);

        assertThat(JudgeTextRenderer.render("safe", List.of(judge))).containsExactly(
                "criterion 'safe' · judge 'safe-advice' (fingerprint 9c1e4a70b2d5): "
                        + "198 passed, 0 failed, 0 cannot-judge, 0 undelivered, 2 skipped");
    }

    @Test
    @DisplayName("the tokens a judge reported are stated with its counts")
    void tokens() {
        JudgeActivity judge = new JudgeActivity("safe-advice", "9c1e4a70b2d5",
                200, 0, 0, 0, 0, Map.of(), List.of(), 0, List.of(), 0, false, 0, 24_000);

        assertThat(JudgeTextRenderer.render("safe", List.of(judge))).containsExactly(
                "criterion 'safe' · judge 'safe-advice' (fingerprint 9c1e4a70b2d5): "
                        + "200 passed, 0 failed, 0 cannot-judge, 0 undelivered, 0 skipped, "
                        + "24,000 tokens");
    }

    @Test
    @DisplayName("undelivered judgements and failed trials are stated, with the counts elided")
    void whatCallsForInvestigation() {
        JudgeActivity judge = new JudgeActivity("safe-advice", "9c1e4a70b2d5",
                190, 4, 1, 5, 0,
                Map.of(DeliveryCause.UNUSABLE_RESPONSE, 1, DeliveryCause.SERVER_ERROR, 4),
                List.of(new JudgeActivity.Error(88, "HTTP 503")), 4,
                List.of(new JudgeActivity.FailedTrial(41, 0, "No warning is given.")), 3, false, 0, 0);

        assertThat(JudgeTextRenderer.render("safe", List.of(judge))).containsExactly(
                "criterion 'safe' · judge 'safe-advice' (fingerprint 9c1e4a70b2d5): "
                        + "190 passed, 4 failed, 1 cannot-judge, 5 undelivered, 0 skipped",
                "  undelivered by cause: server-error 4, unusable-response 1",
                "  trial 88, no judgement: HTTP 503",
                "  and 4 more without a judgement",
                "  trial 41 (input 0), the judge reported a failure: No warning is given.",
                "  and 3 more the judge reported as failures");
    }

    @Test
    @DisplayName("a criterion that names no judge renders nothing")
    void noJudgeRendersNothing() {
        assertThat(JudgeTextRenderer.render("safe", List.of())).isEmpty();
    }
}
