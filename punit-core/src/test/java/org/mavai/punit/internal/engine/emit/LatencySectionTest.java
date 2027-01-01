package org.mavai.punit.internal.engine.emit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Contract;
import org.mavai.punit.api.LatencyResult;
import org.mavai.punit.api.ServiceContractOutcome;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.spec.SampleSummary;
import org.mavai.punit.api.spec.TerminationReason;
import org.mavai.punit.api.spec.Trial;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the {@code latency:} block builder.
 *
 * <p>Three cases:
 * <ul>
 *   <li>Zero passing samples → empty Optional (no block to emit).</li>
 *   <li>Some passing samples → block carries the indicator triple
 *       ({@code basis} / {@code contributingSamples} / {@code totalSamples})
 *       plus the four percentiles in milliseconds.</li>
 *   <li>All samples passing → contributingSamples == totalSamples.</li>
 * </ul>
 */
@DisplayName("LatencySection — block shape, indicator triple, zero-passing edge case")
class LatencySectionTest {

    @Test
    void nativeAndImportedPercentilesUseTheSamePrecisionAsTheirSamples() {
        Duration quarter = Duration.ofNanos(250_000);
        var points = new LatencyResult(quarter, quarter, quarter, quarter, 100);
        Contract<String, String> echo = new Contract<>() {
            @Override public Outcome<String> invoke(String input, TokenTracker tracker) { return Outcome.ok(input); }
            @Override public Criteria<String> criteria() { return Criteria.meeting().<String>zeroFailures(); }
        };
        var outcome = new ServiceContractOutcome<>(Outcome.ok("ok"), echo, java.util.List.of(), 0L, quarter);
        var trial = new Trial<>("ok", outcome, quarter);
        var summary = new SampleSummary<String>(java.util.Collections.nCopies(100, outcome), quarter.multipliedBy(100),
                100, 0, 0L, 0, points, TerminationReason.COMPLETED, java.util.Collections.nCopies(100, trial),
                Map.of(), points, java.util.List.of());
        var nativeBlock = LatencySection.blockFor(summary).orElseThrow();
        double[] samples = new double[100];
        java.util.Arrays.fill(samples, 0.25);
        var imported = LatencySection.blockFor(points, samples, 100, 100).orElseThrow();
        for (String key : java.util.List.of("p50Ms", "p90Ms", "p95Ms", "p99Ms")) {
            assertThat(nativeBlock).containsEntry(key, 0L);
            assertThat(imported).containsEntry(key, 0.25);
        }
        assertThat(nativeBlock.get("sortedPassingLatenciesMs")).isEqualTo(java.util.Collections.nCopies(100, 0L));
        assertThat(imported.get("sortedPassingLatenciesMs")).isEqualTo(java.util.Collections.nCopies(100, 0.25));
    }

    @Test
    @DisplayName("Returns empty Optional when no samples passed")
    void emptyWhenNoPassingSamples() {
        assertThat(LatencySection.blockFor(LatencyResult.empty(), 0, 20)).isEmpty();
    }

    @Test
    @DisplayName("With ≥ 100 passing samples, the block carries all four percentiles")
    void blockShapeAtFullThresholds() {
        LatencyResult passing = new LatencyResult(
                Duration.ofMillis(42),
                Duration.ofMillis(78),
                Duration.ofMillis(95),
                Duration.ofMillis(150),
                100);

        Optional<Map<String, Object>> block = LatencySection.blockFor(passing, 100, 110);
        assertThat(block).isPresent();
        Map<String, Object> map = block.get();
        assertThat(map).containsExactly(
                Map.entry("basis", "passing-samples"),
                Map.entry("contributingSamples", 100),
                Map.entry("totalSamples", 110),
                Map.entry("p50Ms", 42L),
                Map.entry("p90Ms", 78L),
                Map.entry("p95Ms", 95L),
                Map.entry("p99Ms", 150L));
    }

    @Test
    @DisplayName("minimum-sample rule: 18 passing → only p50 / p90 keys emitted")
    void omitsPercentilesBelowThreshold() {
        LatencyResult passing = new LatencyResult(
                Duration.ofMillis(42),
                Duration.ofMillis(78),
                Duration.ofMillis(95),
                Duration.ofMillis(150),
                18);

        Map<String, Object> block = LatencySection.blockFor(passing, 18, 20).orElseThrow();
        // p50 needs ≥ 5, p90 needs ≥ 10 — both met at 18.
        assertThat(block).containsKeys("p50Ms", "p90Ms");
        // p95 needs ≥ 20, p99 needs ≥ 100 — both unmet at 18.
        assertThat(block).doesNotContainKeys("p95Ms", "p99Ms");
    }

    @Test
    @DisplayName("minimum-sample rule: 4 passing → no percentile keys at all")
    void omitsMedianBelowNonDegeneracyMinimum() {
        LatencyResult passing = new LatencyResult(
                Duration.ofMillis(42),
                Duration.ofMillis(78),
                Duration.ofMillis(95),
                Duration.ofMillis(150),
                4);

        Map<String, Object> block = LatencySection.blockFor(passing, 4, 10).orElseThrow();
        // The indicator triple is still present — the block itself emits.
        assertThat(block).containsEntry("contributingSamples", 4);
        // p50 needs ≥ 5: below the non-degeneracy minimum nothing is emitted.
        assertThat(block).doesNotContainKeys("p50Ms", "p90Ms", "p95Ms", "p99Ms");
    }

    @Test
    @DisplayName("contributingSamples == totalSamples when every sample passed (above all thresholds)")
    void allSamplesPassing() {
        LatencyResult passing = new LatencyResult(
                Duration.ofMillis(10),
                Duration.ofMillis(20),
                Duration.ofMillis(25),
                Duration.ofMillis(30),
                100);

        Map<String, Object> block = LatencySection.blockFor(passing, 100, 100).orElseThrow();
        assertThat(block).containsEntry("contributingSamples", 100);
        assertThat(block).containsEntry("totalSamples", 100);
        // All four percentiles emit at n=100.
        assertThat(block).containsKeys("p50Ms", "p90Ms", "p95Ms", "p99Ms");
    }

    @Test
    @DisplayName("isPercentileEmittable encodes the thresholds (5 / 10 / 20 / 100)")
    void thresholdRule() {
        assertThat(LatencySection.isPercentileEmittable("p50", 4)).isFalse();
        assertThat(LatencySection.isPercentileEmittable("p50", 5)).isTrue();
        assertThat(LatencySection.isPercentileEmittable("p90", 9)).isFalse();
        assertThat(LatencySection.isPercentileEmittable("p90", 10)).isTrue();
        assertThat(LatencySection.isPercentileEmittable("p95", 19)).isFalse();
        assertThat(LatencySection.isPercentileEmittable("p95", 20)).isTrue();
        assertThat(LatencySection.isPercentileEmittable("p99", 99)).isFalse();
        assertThat(LatencySection.isPercentileEmittable("p99", 100)).isTrue();
    }
}
