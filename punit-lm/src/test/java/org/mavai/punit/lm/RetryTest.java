package org.mavai.punit.lm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("A declared retry policy")
class RetryTest {

    @Test
    @DisplayName("makes at least one request and never waits a negative time")
    void invariants() {
        assertThat(new LanguageModelParameters.Retry(1, 0).spelled())
                .isEqualTo("attempts=1;delay-ms=0");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new LanguageModelParameters.Retry(0, 0));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new LanguageModelParameters.Retry(2, -1));
    }
}
