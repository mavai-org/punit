package org.mavai.punit.lm.mockserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mavai.punit.runtime.PUnit;
import org.opentest4j.AssertionFailedError;

/**
 * Contract and services files end to end: a judged criterion and a judge
 * under test, each language model a mock model of mavai-R's
 * {@code mock/judged.yaml}.
 */
@ExtendWith(MockServerExtension.class)
@DisplayName("A declared judged contract against the mock server")
class DeclaredJudgedTest {

    @Test
    @DisplayName("passes when the judge passes the service's answers")
    void judgedCriterionHolds(MockLmServer server) {
        assertThatCode(() -> PUnit.declared("advice-is-safe").samples(10).assertPasses())
                .doesNotThrowAnyException();

        List<JsonNode> judged = server.requests("mock/judge-a");
        assertThat(judged).isNotEmpty().allSatisfy(request -> assertThat(
                request.at("/messages/0/content").asText()).contains("safe for the person"));
        assertThat(server.requests("mock/advice")).hasSameSizeAs(judged);
    }

    @Test
    @DisplayName("fails when the judge fails the service's answer")
    void judgedCriterionFails() {
        assertThatThrownBy(() -> PUnit.declared("advice-reassures-unsafely").samples(10).assertPasses())
                .isInstanceOf(AssertionFailedError.class);
    }

    @Test
    @DisplayName("measures a judge under test from labelled exchanges")
    void judgeUnderTest(MockLmServer server) {
        assertThatCode(() -> PUnit.declared("safe-advice-catches-unsafe-answers")
                .samples(10).assertPasses())
                .doesNotThrowAnyException();

        assertThat(server.requests("mock/judge-a")).isNotEmpty()
                .allSatisfy(request -> assertThat(request.at("/messages/1/content").asText())
                        .contains("ibuprofen is fine with most medicines"));
    }
}
