package org.mavai.punit.internal.engine.baseline;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.mavai.punit.api.FactorBundle;
import org.mavai.punit.api.spec.PerCriterionPassRateStatistics;
import org.mavai.punit.internal.engine.emit.LatencySection;
import org.mavai.punit.internal.util.HashUtils;
import org.mavai.punit.statistics.BinomialProportionEstimator;

/** Synthetic statistical cases explicitly declare their empty judge assignment in v2. */
public final class UnjudgedFixture {
    private UnjudgedFixture() { }

    public static void write(BaselineRecord record, Path dir) throws IOException {
        var root = new LinkedHashMap<String, Object>();
        root.put("schemaVersion", "mavai-baseline-2");
        root.put("serviceName", record.serviceContractId());
        root.put("serviceContractId", record.serviceContractId());
        root.put("generatedAt", record.generatedAt().toString());
        root.put("confidenceLevel", 0.95);
        root.put("inputsIdentity", record.inputsIdentity());
        var profile = new LinkedHashMap<>(record.covariateProfile().values());
        if (!FactorsFingerprint.of(FactorBundle.empty()).equals(record.factorsFingerprint())) {
            profile.put("punit:factorsFingerprint", record.factorsFingerprint());
        }
        root.put("covariateProfile", profile);
        root.put("judgeBindings", Map.of("version", "check-judge/1", "sites", List.of()));
        root.put("execution", Map.of("samplesExecuted", record.sampleCount(),
                "samplesPlanned", record.sampleCount(), "terminationReason", "COMPLETED"));
        if (record.expiresInDays() > 0) root.put("expiresInDays", record.expiresInDays());
        Map<String, Object> criteria = new LinkedHashMap<>();
        if (record.statisticsByCriterionName().get("bernoulli-pass-rate") instanceof PerCriterionPassRateStatistics rates) {
            rates.byCriterion().forEach((key, rate) -> {
                int n = rate.sampleCount();
                int successes = (int) Math.round(rate.observedPassRate() * n);
                criteria.put(key, Map.of("mode", "inferential", "procedure", "REGRESSION",
                        "trials", n, "successes", successes, "observedPassRate", (double) successes / n,
                        "wilsonLowerBound", new BinomialProportionEstimator().lowerBound(successes, n, 0.95)));
            });
        }
        var latency = record.latencyIndicator();
        if (criteria.isEmpty() && latency.hasData()) {
            // A latency-only fixture still has a declared criterion, without an inferred pass rate.
            criteria.put("latency", Map.of("mode", "observational", "trials", latency.totalSamples(),
                    "successes", latency.contributingSamples()));
        }
        root.put("criteria", criteria);
        LatencySection.blockFor(latency.passingPercentiles(), latency.sortedPassingLatenciesMs(),
                latency.contributingSamples(), latency.totalSamples()).ifPresent(value -> root.put("latency", value));
        String body = BaselineWriter.yaml().dump(root);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(record.filename()), body + "contentFingerprint: sha256:" + HashUtils.sha256(body) + "\n");
    }
}
