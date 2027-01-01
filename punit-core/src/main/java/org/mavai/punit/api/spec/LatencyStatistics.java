package org.mavai.punit.api.spec;

import java.util.Arrays;
import java.util.Objects;

import org.mavai.punit.api.LatencyResult;

/**
 * Latency baseline, read by empirical variants of
 * {@code PercentileLatency}.
 *
 * <p>Carries the full sorted vector of passing-sample latencies in
 * milliseconds — the successful latencies {@code latency/precedence}
 * ranks (Statistical Companion §12.4.2) — and the size of the baseline
 * run they came from, against which a test's planned size is judged
 * ({@code TEST_LARGER_THAN_BASELINE}, §5.7.1) and from which the
 * baseline's passing rate follows. The percentile point estimates remain
 * for reporting.
 *
 * @param percentiles       the baseline's observed p50 / p90 / p95 / p99 — point estimates
 * @param preciseSortedLatenciesMs sorted (ascending) passing-sample latencies in milliseconds;
 *                          length matches {@code sampleCount}
 * @param sampleCount       the number of successful latencies {@code n_b}
 * @param runSamples        the baseline run's sample size {@code N_b}, at least
 *                          {@code sampleCount}
 */
public record LatencyStatistics(
        LatencyResult percentiles,
        double[] preciseSortedLatenciesMs,
        @Override int sampleCount,
        int runSamples) implements BaselineStatistics {

    /**
     * A baseline whose run size is not recorded apart from its successful
     * latencies: every sample of the run is taken to have succeeded.
     */
    public LatencyStatistics(LatencyResult percentiles, long[] sortedLatenciesMs, int sampleCount) {
        this(percentiles, sortedLatenciesMs, sampleCount, sampleCount);
    }

    /** Whole-millisecond constructor retained for existing callers. */
    public LatencyStatistics(LatencyResult percentiles, long[] millis, int samples, int total) {
        this(percentiles, Arrays.stream(millis).asDoubleStream().toArray(), samples, total);
    }

    public LatencyStatistics {
        if (runSamples < sampleCount) {
            throw new IllegalArgumentException(
                    "runSamples (" + runSamples + ") must be at least sampleCount ("
                            + sampleCount + ")");
        }
        Objects.requireNonNull(percentiles, "percentiles");
        Objects.requireNonNull(preciseSortedLatenciesMs, "preciseSortedLatenciesMs");
        if (sampleCount < 0) {
            throw new IllegalArgumentException(
                    "sampleCount must be non-negative, got " + sampleCount);
        }
        if (preciseSortedLatenciesMs.length != sampleCount) {
            throw new IllegalArgumentException(
                    "preciseSortedLatenciesMs length (" + preciseSortedLatenciesMs.length
                            + ") must equal sampleCount (" + sampleCount + ")");
        }
        // Defensive copy + validate sorted ascending.
        preciseSortedLatenciesMs = preciseSortedLatenciesMs.clone();
        for (int i = 0; i < preciseSortedLatenciesMs.length; i++) {
            if (!Double.isFinite(preciseSortedLatenciesMs[i]) || preciseSortedLatenciesMs[i] < 0) {
                throw new IllegalArgumentException("Latency must be finite and non-negative");
            }
            if (i > 0 && preciseSortedLatenciesMs[i] < preciseSortedLatenciesMs[i - 1]) {
                throw new IllegalArgumentException(
                        "preciseSortedLatenciesMs must be sorted ascending");
            }
        }
    }

    /** Convenience: construct from raw (unsorted) latencies. */
    public static LatencyStatistics of(
            LatencyResult percentiles, long[] latenciesMs, int sampleCount) {
        long[] sorted = latenciesMs.clone();
        Arrays.sort(sorted);
        return new LatencyStatistics(percentiles, sorted, sampleCount);
    }

    /**
     * Test convenience: fabricate a sorted vector consistent with the
     * supplied percentile point estimates. Each rank-bucket is filled
     * with the next-higher percentile's value so that
     * {@code nearestRankPercentile(sorted, p)} reproduces the supplied
     * {@code Q(p)}. Production code goes through {@link #of(LatencyResult, long[], int)};
     * this entry point is for unit tests that previously constructed
     * {@code new LatencyStatistics(percentiles, n)} without raw data.
     */
    public static LatencyStatistics fromPercentiles(
            LatencyResult percentiles, int sampleCount) {
        double[] sorted = new double[sampleCount];
        double p50 = milliseconds(percentiles.p50());
        double p90 = milliseconds(percentiles.p90());
        double p95 = milliseconds(percentiles.p95());
        double p99 = milliseconds(percentiles.p99());
        int r50 = Math.max(1, (int) Math.ceil(0.50 * sampleCount));
        int r90 = Math.max(r50, (int) Math.ceil(0.90 * sampleCount));
        int r95 = Math.max(r90, (int) Math.ceil(0.95 * sampleCount));
        int r99 = Math.max(r95, (int) Math.ceil(0.99 * sampleCount));
        for (int i = 0; i < sampleCount; i++) {
            int rank = i + 1;
            double v;
            if (rank <= r50) v = p50;
            else if (rank <= r90) v = p90;
            else if (rank <= r95) v = p95;
            else if (rank <= r99) v = p99;
            else v = p99;
            sorted[i] = v;
        }
        // Force monotonic ascending: any percentile may legitimately
        // be equal to a lower one (degenerate distributions), but
        // never below it. The constructor's strict-ascending check
        // is satisfied because we built bucket-wise.
        return new LatencyStatistics(percentiles, sorted, sampleCount, sampleCount);
    }

    static double milliseconds(java.time.Duration duration) {
        return duration.getSeconds() * 1000.0 + duration.getNano() / 1_000_000.0;
    }

    /**
     * The baseline run's passing rate — the fraction of its samples that
     * passed every functional criterion — from which a test's expected
     * number of successful latencies is planned (§12.5.3).
     */
    public double passingRate() {
        return runSamples == 0 ? 0.0 : (double) sampleCount / runSamples;
    }

    /**
     * Original whole-millisecond view. Use {@link #preciseSortedLatenciesMs()} for family measurements.
     * @throws ArithmeticException if a sample cannot be represented as whole milliseconds
     */
    public long[] sortedLatenciesMs() {
        return Arrays.stream(preciseSortedLatenciesMs).mapToLong(value -> {
            if (value != Math.rint(value) || value >= 0x1p63) {
                throw new ArithmeticException("Use preciseSortedLatenciesMs() for fractional or large latency");
            }
            return (long) value;
        }).toArray();
    }

    boolean hasFractionalSamples() {
        return Arrays.stream(preciseSortedLatenciesMs).anyMatch(value -> value != Math.rint(value));
    }

    @Override
    public double[] preciseSortedLatenciesMs() {
        return preciseSortedLatenciesMs.clone();
    }
}
