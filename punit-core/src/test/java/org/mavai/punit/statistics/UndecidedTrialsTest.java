package org.mavai.punit.statistics;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("UndecidedTrials")
class UndecidedTrialsTest {

    @Test
    @DisplayName("two decisions that agree give their verdict; two that differ give INCONCLUSIVE")
    void bothWays() {
        for (RuleVerdict v : RuleVerdict.values()) {
            assertThat(UndecidedTrials.bothWays(v, v)).isEqualTo(v);
        }
        assertThat(UndecidedTrials.bothWays(RuleVerdict.FAIL, RuleVerdict.PASS))
                .isEqualTo(RuleVerdict.INCONCLUSIVE);
    }

    @Test
    @DisplayName("zero failures passes with none failed, fails with one, and has no verdict with no trials")
    void zeroFailures() {
        assertThat(UndecidedTrials.zeroFailures(0, 10)).isEqualTo(RuleVerdict.PASS);
        assertThat(UndecidedTrials.zeroFailures(1, 10)).isEqualTo(RuleVerdict.FAIL);
        assertThat(UndecidedTrials.zeroFailures(0, 0)).isEqualTo(RuleVerdict.INCONCLUSIVE);
    }

    @Test
    @DisplayName("a baseline's successes count its undecided trials as passes only when asked")
    void baselineSuccesses() {
        assertThat(UndecidedTrials.baselineSuccesses(0.9, 100, 4, false)).isEqualTo(90);
        assertThat(UndecidedTrials.baselineSuccesses(0.9, 100, 4, true)).isEqualTo(94);
        assertThat(UndecidedTrials.baselineSuccesses(0.333, 3, 0, false)).isEqualTo(1);
    }
}
