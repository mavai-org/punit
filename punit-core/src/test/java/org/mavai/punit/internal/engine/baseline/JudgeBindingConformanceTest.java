package org.mavai.punit.internal.engine.baseline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.punit.api.FactorBundle;
import org.mavai.punit.api.PercentileKey;
import org.mavai.punit.api.TestIntent;
import org.mavai.punit.api.covariate.CovariateProfile;
import org.mavai.punit.api.spec.LatencyStatistics;
import org.mavai.punit.api.spec.PerCriterionPassRateStatistics;
import org.mavai.punit.api.spec.PercentileLatency;
import org.mavai.punit.api.spec.Verdict;
import org.mavai.punit.internal.util.HashUtils;
import org.yaml.snakeyaml.Yaml;

/** Replay the release's expected results through PUnit's real directory and explicit-file lookup. */
@SuppressWarnings("unchecked")
class JudgeBindingConformanceTest {
    @TempDir Path temp;

    private static String resource(String name) throws IOException {
        try (var in = JudgeBindingConformanceTest.class.getResourceAsStream("/interchange/judge-bindings/" + name)) {
            return new String(java.util.Objects.requireNonNull(in, name).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String source(String name) throws IOException {
        return resource(name.equals("choice") ? "museum-choice.yaml" : "records/" + name + ".yaml");
    }

    private static Map<String, Object> map(Map<String, Object> root, String field) {
        return (Map<String, Object>) root.get(field);
    }

    private static String signed(Map<String, Object> doc) {
        doc.remove("contentFingerprint");
        String body = BaselineWriter.yaml().dump(doc);
        return body + "contentFingerprint: sha256:" + HashUtils.sha256(body) + "\n";
    }

    private static String candidate(String name) throws IOException {
        String base = switch (name) {
            case "differentAssessment", "differentRevision", "unresolved", "operational" -> "choice";
            case "unknown", "unrelatedFuture" -> "file";
            case "largeSwap" -> "javaSwap";
            case "legacy" -> "empty";
            default -> "java";
        };
        Map<String, Object> doc = new Yaml().load(source(base));
        switch (name) {
            case "brokenHint", "unrelatedBroken" -> { return "not: ["; }
            case "nativeLegacy" -> { return "schemaVersion: punit-baseline-3\nuseCaseId: advice\n"; }
            case "legacy" -> {
                doc.put("schemaVersion", "mavai-baseline-1");
                doc.remove("judgeBindings");
            }
            case "unrelatedFuture", "unknown" -> {
                doc.put("schemaVersion", "future");
                if (name.equals("unrelatedFuture")) doc.put("serviceContractId", "elsewhere");
            }
            case "listVersion" -> doc.put("schemaVersion", List.of());
            case "mapVersion" -> doc.put("schemaVersion", Map.of());
            case "tampered" -> { return source("java").replace("2027-01-01", "2027-01-02"); }
            case "descriptive" -> doc.put("judgeBindings",
                    Map.of("version", "check-judge/1", "ineligibleReason", "heterogeneous-site"));
            case "differentAssessment" -> map(doc, "covariateProfile").put("mavai:assessment/1", "a".repeat(64));
            case "differentRevision" -> map(map(doc, "decisionJudgeIdentity"), "reference-checker")
                    .put("revision", "sha256:" + "b".repeat(64));
            case "unresolved" -> map(doc, "decisionJudgeIdentity")
                    .put("reference-checker", Map.of("state", "unresolved"));
            case "operational" -> doc.put("factorRecord", Map.of("judge:reference-checker:pacing-ms", "1"));
            case "largeSwap", "largeCompatible", "smallCompatible" -> {
                int count = name.equals("smallCompatible") ? 1 : 1000;
                map(doc, "execution").putAll(Map.of("samplesExecuted", count, "samplesPlanned", count));
                map(map(doc, "criteria"), "advice").putAll(Map.of("successes", count, "trials", count,
                        "wilsonLowerBound", count == 1 ? 0.2699 : 0.9962));
            }
            default -> { return source(name); }
        }
        return signed(doc);
    }

    private static BaselineIdentity identity(Map<String, Object> doc) {
        var sites = new ArrayList<JudgeBindings.Site>();
        var instruments = new LinkedHashMap<String, String>();
        for (var row : (List<Map<String, Object>>) map(doc, "judgeBindings").get("sites")) {
            var site = new JudgeBindings.Site((String) row.get("criterion"), (int) row.get("slot"),
                    (boolean) row.get("optional"), (String) row.get("judge"), (String) row.get("fingerprint"));
            sites.add(site);
            instruments.put("judge:" + site.judge(), site.fingerprint());
        }
        var bindings = new JudgeBindings(sites, null, instruments,
                (Map<String, Map<String, String>>) doc.getOrDefault("decisionJudgeIdentity", Map.of()));
        return new BaselineIdentity((String) doc.get("serviceName"), (String) doc.get("inputsIdentity"),
                bindings, CovariateProfile.of((Map<String, String>) doc.get("covariateProfile")), true);
    }

    @Test void bundledSchemaMatchesPinnedInterchangeRelease() throws IOException {
        try (var bundled = BaselineV2Schema.class.getResourceAsStream(BaselineV2Schema.RESOURCE);
                var released = getClass().getResourceAsStream("/interchange/" + BaselineV2Schema.RESOURCE)) {
            assertThat(bundled).isNotNull();
            assertThat(released).isNotNull();
            assertThat(bundled.readAllBytes()).isEqualTo(released.readAllBytes());
        }
    }

    @Test void signedInvalidMeasurementCannotContributeSamples() throws IOException {
        Map<String, Object> reference = new Yaml().load(source("java"));
        var current = identity(reference);
        Map<String, Object> invalid = new Yaml().load(candidate("largeCompatible"));
        invalid.put("confidenceLevel", 2.0);
        invalid.put("generatedAt", "2027-01-02T00:00:00Z");
        Path file = Files.writeString(temp.resolve("advice.invalid.yaml"), signed(invalid));

        for (Path target : List.of(file, temp)) {
            var result = new BaselineResolver(target).forRun(current).lookup("advice",
                    FactorsFingerprint.of(FactorBundle.empty()), "bernoulli-pass-rate",
                    PerCriterionPassRateStatistics.class, current.profile(), List.of());
            assertThat(result.selected()).as(target.toString()).isEmpty();
            assertThat(result.notes()).anyMatch(note -> note.contains("invalid-record"));
        }

        Files.writeString(temp.resolve("valid.yaml"), source("java"));
        var result = new BaselineResolver(temp).forRun(current).lookup("advice",
                FactorsFingerprint.of(FactorBundle.empty()), "bernoulli-pass-rate",
                PerCriterionPassRateStatistics.class, current.profile(), List.of());
        assertThat(result.sourceFile()).contains("valid.yaml");
        assertThat(result.selected().orElseThrow().byCriterion().get("advice").sampleCount()).isEqualTo(3);
    }

    @Test void schemaEnforcesBoundsAndNestedFieldsEvenWithValidIntegrity() throws IOException {
        Map<String, Object> doc = new Yaml().load(source("java"));
        for (double level : List.of(-0.1, 0.0, 1.0, 2.0)) {
            doc.put("confidenceLevel", level);
            assertThatThrownBy(() -> new BaselineReader().parse(signed(doc))).hasMessageContaining("invalid-record");
        }
        doc.put("confidenceLevel", 0.95);
        map(doc, "execution").put("samplesPlanned", -1);
        assertThatThrownBy(() -> new BaselineReader().parse(signed(doc))).hasMessageContaining("invalid-record");
        map(doc, "execution").put("samplesPlanned", 3);
        map(map(doc, "criteria"), "advice").put("wilsonLowerBound", 1.5);
        assertThatThrownBy(() -> new BaselineReader().parse(signed(doc))).hasMessageContaining("invalid-record");
    }

    private static byte[] rust(String name) throws IOException {
        try (var in = JudgeBindingConformanceTest.class.getResourceAsStream("/baselines/feotest/" + name)) {
            return java.util.Objects.requireNonNull(in, name).readAllBytes();
        }
    }

    @Test void rustMeasurementsSelectOnlyTheMatchingTenTrials() throws IOException {
        var files = List.of("reference.yaml", "swapped.yaml");
        for (String name : files) {
            Path file = Files.write(temp.resolve(name), rust(name));
            var record = new BaselineReader().read(file);
            assertThat(record.latencyIndicator().passingPercentiles().p50()).isEqualTo(Duration.ZERO);
            assertThat(record.latencyIndicator().contributingSamples()).isEqualTo(10);
        }
        for (String name : files) {
            var current = identity(new Yaml().load(Files.readString(temp.resolve(name))));
            for (Path target : List.of(temp, temp.resolve("reference.yaml"), temp.resolve("swapped.yaml"))) {
                var result = new BaselineResolver(target).forRun(current).lookup("judged-pair",
                        FactorsFingerprint.of(FactorBundle.empty()), "bernoulli-pass-rate",
                        PerCriterionPassRateStatistics.class, current.profile(), List.of());
                if (target.equals(temp) || target.equals(temp.resolve(name))) {
                    assertThat(result.sourceFile()).contains(name);
                    assertThat(result.selected().orElseThrow().byCriterion()).hasSize(2)
                            .allSatisfy((id, rate) -> assertThat(rate.sampleCount()).isEqualTo(10));
                } else {
                    assertThat(result.selected()).isEmpty();
                    assertThat(result.notes()).anyMatch(note -> note.contains("binding-mismatch"));
                }
            }
        }
    }

    @Test void fractionalPercentilesAndSamplesSurviveRead() throws IOException {
        Map<String, Object> doc = new Yaml().load(new String(rust("reference.yaml"), StandardCharsets.UTF_8));
        var latency = map(doc, "latency");
        latency.putAll(Map.of("p50Ms", 0.25, "p90Ms", 0.5, "p95Ms", 0.75, "p99Ms", 1.125,
                "sortedPassingLatenciesMs", List.of(0, 0.0, 0.25, 0.25, 0.25, 0.25, 0.25, 0.25, 0.5, 1.125)));
        var record = new BaselineReader().parse(signed(doc));
        var points = record.latencyIndicator().passingPercentiles();
        assertThat(points.p50()).isEqualTo(Duration.ofNanos(250_000));
        assertThat(points.p90()).isEqualTo(Duration.ofNanos(500_000));
        assertThat(points.p95()).isEqualTo(Duration.ofNanos(750_000));
        assertThat(points.p99()).isEqualTo(Duration.ofNanos(1_125_000));
        assertThat(record.latencyIndicator().sortedPassingLatenciesMs())
                .containsExactly(0, 0, 0.25, 0.25, 0.25, 0.25, 0.25, 0.25, 0.5, 1.125);
        var stats = (LatencyStatistics) record.statisticsByCriterionName().get("percentile-latency");
        assertThat(stats.preciseSortedLatenciesMs()).containsExactly(record.latencyIndicator().sortedPassingLatenciesMs());
        assertThat(LatencyStatistics.fromPercentiles(points, 100).preciseSortedLatenciesMs()[49]).isEqualTo(0.25);
        assertThatThrownBy(stats::sortedLatenciesMs).isInstanceOf(ArithmeticException.class);
    }

    @Test void integerPercentilesDoNotMaskFractionalSamples() throws IOException {
        Map<String, Object> doc = new Yaml().load(new String(rust("reference.yaml"), StandardCharsets.UTF_8));
        var latency = map(doc, "latency");
        latency.putAll(Map.of("p50Ms", 0, "p90Ms", 0,
                "sortedPassingLatenciesMs", List.of(0, 0, 0, 0, 0, 0, 0, 0, 0, 0.25)));
        var record = new BaselineReader().parse(signed(doc));
        assertThat(record.latencyIndicator().sortedPassingLatenciesMs()[9]).isEqualTo(0.25);
        latency.put("sortedPassingLatenciesMs", List.of(0, 0, 0, 0, 0, 0, 0, 0, 0.75, 0.25));
        assertThatThrownBy(() -> new BaselineReader().parse(signed(doc))).hasMessageContaining("ascending");
    }

    @Test void fractionalThresholdDecidesWithoutRounding() throws IOException {
        Map<String, Object> doc = new Yaml().load(candidate("largeCompatible"));
        doc.put("latency", Map.of("basis", "passing-samples", "contributingSamples", 1000, "totalSamples", 1000,
                "p50Ms", 0.25, "p90Ms", 0.25, "p95Ms", 0.25, "p99Ms", 0.25,
                "sortedPassingLatenciesMs", java.util.Collections.nCopies(1000, 0.25)));
        var active = identity(doc);
        Files.writeString(temp.resolve("advice.yaml"), signed(doc));
        var stats = new BaselineResolver(temp).forRun(active).lookup("advice",
                FactorsFingerprint.of(FactorBundle.empty()), "percentile-latency",
                LatencyStatistics.class, active.profile(), List.of()).selected().orElseThrow();
        var criterion = PercentileLatency.empirical(PercentileKey.P95);
        double[] test = new double[200];
        java.util.Arrays.fill(test, 0.25);
        var pass = criterion.decide(test, stats, TestIntent.VERIFICATION);
        assertThat(pass.verdict()).isEqualTo(Verdict.PASS);
        assertThat(pass.detail()).containsEntry("threshold.p95", 0.25)
                .containsEntry("threshold.p95.baselinePercentile", 0.25);
        java.util.Arrays.fill(test, 0.251);
        assertThat(criterion.decide(test, stats, TestIntent.VERIFICATION).verdict()).isEqualTo(Verdict.FAIL);
    }

    @Test void selectionMatrix() throws IOException {
        List<Map<String, Object>> cases = new Yaml().load(resource("selection.json"));
        assertThat(cases).hasSize(28);
        for (var example : cases) {
            var directory = Files.createTempDirectory(temp, "case");
            Map<String, Object> doc = new Yaml().load(source((String) example.get("current")));
            var contract = (String) doc.get("serviceContractId");
            var identity = identity(doc);
            var paths = new LinkedHashMap<String, Path>();
            for (String name : (List<String>) example.get("candidates")) {
                String prefix = name.equals(example.get("hint")) ? contract + "." : "";
                var file = directory.resolve(prefix + paths.size() + "-" + name + ".yaml");
                paths.put(name, Files.writeString(file, candidate(name)));
            }
            Path lookup = Boolean.TRUE.equals(example.get("explicit")) ? paths.firstEntry().getValue() : directory;
            var result = new BaselineResolver(lookup).forRun(identity).lookup(contract,
                    FactorsFingerprint.of(FactorBundle.empty()), "bernoulli-pass-rate",
                    PerCriterionPassRateStatistics.class, identity.profile(), List.of());
            if (example.containsKey("select")) {
                assertThat(result.sourceFile()).as(example.toString())
                        .contains(paths.get(example.get("select")).getFileName().toString());
                result.selected().orElseThrow().byCriterion().values().forEach(rate ->
                        assertThat(rate.sampleCount()).isEqualTo(example.get("expectedSamples")));
            } else {
                assertThat(result.selected()).as(example.toString()).isEmpty();
            }
            if (example.containsKey("errors")) {
                var errors = (List<String>) example.get("errors");
                assertThat(result.notes()).as(example.toString()).hasSize(errors.size());
                for (String error : errors) assertThat(result.notes()).anyMatch(note -> note.contains(error));
            }
        }
    }

    @Test void validHashCannotHideInconsistentAssignments() throws IOException {
        for (String name : List.of("java", "file", "repeat", "choice")) {
            Map<String, Object> doc = new Yaml().load(source(name));
            var sites = (List<Object>) map(doc, "judgeBindings").get("sites");
            sites.add(sites.getFirst());
            assertThatThrownBy(() -> new BaselineReader().parse(signed(doc))).hasMessageContaining("invalid-site");
            sites.removeLast();
            map(doc, "covariateProfile").put("judge:other", "unassigned");
            assertThatThrownBy(() -> new BaselineReader().parse(signed(doc))).hasMessageContaining("instrument-conflict");
        }
    }
}
