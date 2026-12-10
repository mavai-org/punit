package org.mavai.punit.api.spec;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("DeliveryCause")
class DeliveryCauseTest {

    @Test
    @DisplayName("each token names its cause, and a token outside the vocabulary names none")
    void ofToken() {
        for (DeliveryCause cause : DeliveryCause.values()) {
            assertThat(DeliveryCause.ofToken(cause.token())).contains(cause);
        }
        assertThat(DeliveryCause.ofToken("timeout")).isEmpty();
    }
}
