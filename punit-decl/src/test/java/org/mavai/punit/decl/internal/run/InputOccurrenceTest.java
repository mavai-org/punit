package org.mavai.punit.decl.internal.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.punit.api.spec.PerCriterionPassRateStatistics;
import org.mavai.punit.internal.engine.baseline.BaselineReader;
import org.mavai.punit.runtime.PUnit;

class InputOccurrenceTest {
    @Test
    void equalCachedBooleansBindIndependently(@TempDir Path baselines) throws Exception {
        String previous = System.setProperty("punit.baseline.dir", baselines.toString());
        try {
            PUnit.declared("duplicate-bound-booleans").samples(2).measure();
        } finally {
            if (previous == null) System.clearProperty("punit.baseline.dir");
            else System.setProperty("punit.baseline.dir", previous);
        }
        try (var files = Files.walk(baselines)) {
            Path file = files.filter(Files::isRegularFile).findFirst().orElseThrow();
            var record = new BaselineReader().parse(Files.readString(file));
            var stats = (PerCriterionPassRateStatistics) record.statisticsByCriterionName()
                    .get("bernoulli-pass-rate");
            assertThat(stats.byCriterion().get("labelled").observedPassRate()).isEqualTo(0.5);
        }
    }
}
