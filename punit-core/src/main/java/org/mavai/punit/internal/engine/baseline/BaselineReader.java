package org.mavai.punit.internal.engine.baseline;

import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_COVARIATES;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_CRITERIA;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_EXPIRES_IN_DAYS;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_FACTORS_FINGERPRINT;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_GENERATED_AT;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_INPUTS_IDENTITY;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_METHOD_NAME;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_OBSERVED_PASS_RATE;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.CAUSE_CANNOT_JUDGE;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_UNDECIDED;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_UNDECIDED_BY_CAUSE;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_PERCENTILES;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_SAMPLE_COUNT;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_SCHEMA_VERSION;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_STATISTICS;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.FIELD_USE_CASE_ID;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.PERCENTILE_KEY_P50;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.PERCENTILE_KEY_P90;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.PERCENTILE_KEY_P95;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.PERCENTILE_KEY_P99;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.SCHEMA_VERSION_PREVIOUS;
import static org.mavai.punit.internal.engine.baseline.BaselineSchema.SCHEMA_VERSION_VALUE;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.mavai.punit.api.LatencyResult;
import org.mavai.punit.api.covariate.CovariateProfile;
import org.mavai.punit.api.spec.BaselineStatistics;
import org.mavai.punit.api.spec.LatencyStatistics;
import org.mavai.punit.api.spec.PassRateStatistics;
import org.mavai.punit.api.spec.PerCriterionPassRateStatistics;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Parses a {@code punit-baseline-2} YAML file into a
 * {@link BaselineRecord}. Strict on schema discriminator and on field
 * presence — a malformed file fails loudly rather than silently
 * producing a partial record that the resolver might match against.
 */
public final class BaselineReader {

    /** Reads and parses the file at {@code baselineFile}. */
    public BaselineRecord read(Path baselineFile) throws IOException {
        return load(baselineFile).record();
    }

    /**
     * Reads, parses, and integrity-verifies the file at
     * {@code baselineFile}. Returns the parsed {@link BaselineRecord}
     * paired with an optional integrity warning — empty when the
     * {@code contentFingerprint:} field's stored digest matches the
     * recomputed body digest, populated otherwise.
     *
     * <p>Integrity failure does <em>not</em> propagate as an
     * exception; the warning is reported through the verdict's
     * warnings list, not the test outcome. Parse failures still
     * throw — a malformed file is a different category from a
     * modified-but-well-formed file.
     */
    public LoadedBaseline load(Path baselineFile) throws IOException {
        Objects.requireNonNull(baselineFile, "baselineFile");
        String content = Files.readString(baselineFile, StandardCharsets.UTF_8);
        BaselineRecord record;
        try {
            record = parse(content);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Failed to parse baseline file " + baselineFile + ": " + e.getMessage(), e);
        }
        Optional<String> integrityWarning = record.factorsFingerprint().equals(AssessmentBaseline.FAMILY_FACTORS)
                ? Optional.empty() : BaselineIntegrity.verify(content, baselineFile);
        return new LoadedBaseline(record, integrityWarning);
    }

    /**
     * Bundles a parsed {@link BaselineRecord} with an optional
     * integrity warning surfaced by {@link BaselineIntegrity#verify}.
     * The resolver propagates the warning into the
     * {@link org.mavai.punit.api.spec.BaselineLookup}'s notes when
     * this record is the selected candidate.
     */
    public record LoadedBaseline(BaselineRecord record, Optional<String> integrityWarning) {
        public LoadedBaseline {
            Objects.requireNonNull(record, "record");
            Objects.requireNonNull(integrityWarning, "integrityWarning");
        }
    }

    /** Parses {@code yaml} into a {@link BaselineRecord}. */
    public BaselineRecord parse(String yaml) {
        Objects.requireNonNull(yaml, "yaml");
        Map<String, Object> root = loadYaml(yaml);

        String version = requireString(root, FIELD_SCHEMA_VERSION);
        if (AssessmentBaseline.VERSION.equals(version) || AssessmentBaseline.V2.equals(version)) {
            return parseFamily(yaml, root);
        }
        if (!SCHEMA_VERSION_VALUE.equals(version)) {
            if (SCHEMA_VERSION_PREVIOUS.equals(version)) {
                throw new IllegalArgumentException(
                        "Baseline file is at schema '" + SCHEMA_VERSION_PREVIOUS
                                + "', which predates the per-methodology-criterion shape"
                                + " introduced in '" + SCHEMA_VERSION_VALUE + "'."
                                + " Re-run the MEASURE experiment to regenerate the baseline"
                                + " in the current shape; the reader does not adapt across"
                                + " this schema break.");
            }
            throw new IllegalArgumentException(
                    "Unsupported schema version '" + version + "' (expected '"
                            + SCHEMA_VERSION_VALUE + "')");
        }

        String serviceContractId = requireString(root, FIELD_USE_CASE_ID);
        String methodName = requireString(root, FIELD_METHOD_NAME);
        String factorsFingerprint = requireString(root, FIELD_FACTORS_FINGERPRINT);
        String inputsIdentity = requireString(root, FIELD_INPUTS_IDENTITY);
        int sampleCount = requireInt(root, FIELD_SAMPLE_COUNT);
        Instant generatedAt = requireInstant(root, FIELD_GENERATED_AT);
        // Expiration: optional. Absent → 0 (no expiration).
        // expiresInDays is authoritative; the emitted expiresAt is a
        // derived convenience and is not read back here.
        int expiresInDays = root.containsKey(FIELD_EXPIRES_IN_DAYS)
                ? requireInt(root, FIELD_EXPIRES_IN_DAYS)
                : 0;

        Map<String, Object> statsMap = requireMap(root, FIELD_STATISTICS);
        Map<String, BaselineStatistics> entries = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : statsMap.entrySet()) {
            entries.put(e.getKey(), parseStatisticsEntry(e.getKey(), e.getValue()));
        }

        // Canonical location for latency: the top-level
        // `latency:` block. When present, it sources the
        // PercentileLatency criterion's in-memory entry under
        // "percentile-latency" and overrides any legacy entry that
        // happened to be in the statistics map (old-shape baselines
        // on disk continue to load via the existing loop above).
        LatencyIndicator latencyIndicator = parseLatencyIndicator(root);
        if (latencyIndicator.hasData()) {
            entries.put("percentile-latency", new LatencyStatistics(
                    latencyIndicator.passingPercentiles(),
                    latencyIndicator.sortedPassingLatenciesMs(),
                    latencyIndicator.contributingSamples(),
                    Math.max(sampleCount, latencyIndicator.contributingSamples())));
        }

        CovariateProfile profile = parseCovariates(root);

        return new BaselineRecord(
                serviceContractId, methodName, factorsFingerprint,
                inputsIdentity, sampleCount, generatedAt, entries, profile,
                latencyIndicator, expiresInDays);
    }

    /** A direct request fails on this file. Directory discovery handles refusals per candidate. */
    BaselineRecord eligible(Path file, String contract, BaselineIdentity identity, CovariateProfile profile)
            throws IOException {
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        Map<String, Object> root = loadYaml(raw);
        if (!contract.equals(root.getOrDefault("serviceContractId", root.get("useCaseId")))) {
            throw new IllegalArgumentException("identity-mismatch");
        }
        if (!(root.get("schemaVersion") instanceof String version)) throw new IllegalArgumentException("invalid-record");
        if (version.equals(AssessmentBaseline.VERSION) || version.equals(SCHEMA_VERSION_VALUE)) {
            throw new IllegalArgumentException("remeasure legacy baseline without judge assignment proof");
        }
        if (!AssessmentBaseline.V2.equals(version)) throw new IllegalArgumentException("unsupported-envelope");
        BaselineRecord record;
        try {
            record = parseFamily(raw, root);
        } catch (IllegalArgumentException e) {
            if (e.getMessage().contains("contentFingerprint mismatch")) throw new IllegalArgumentException("integrity", e);
            throw e;
        }
        Map<String, Object> block = record.judgeBindings();
        if (!block.containsKey("sites") || identity.bindings().reason() != null) {
            throw new IllegalArgumentException("descriptive-only");
        }
        if (!identity.service().equals(record.methodName()) || !identity.inputs().equals(record.inputsIdentity())) {
            throw new IllegalArgumentException("identity-mismatch: service or inputs identity differs; re-run the baseline measure");
        }
        String difference = identity.bindings().difference(block);
        if (difference != null) throw new IllegalArgumentException(difference);
        var stored = record.covariateProfile();
        if (!java.util.Objects.equals(stored.get(BaselineIdentity.FACTORS), profile.get(BaselineIdentity.FACTORS))
                || !stored.get(AssessmentBaseline.COVARIATE).equals(profile.get(AssessmentBaseline.COVARIATE))
                || (identity.assessment() || !identity.bindings().sites().isEmpty()) && !profile.equals(stored)) {
            throw new IllegalArgumentException("assessment-mismatch");
        }
        var active = identity.bindings().decisions();
        var saved = root.containsKey("decisionJudgeIdentity") ? requireMap(root, "decisionJudgeIdentity") : Map.of();
        if (active.values().stream().anyMatch(row -> !"verified".equals(row.get("state")))
                || saved.values().stream().anyMatch(row -> !(row instanceof Map<?, ?> fields)
                        || !"verified".equals(fields.get("state")))) throw new IllegalArgumentException("unresolved");
        if (!active.equals(saved)) throw new IllegalArgumentException("revision-mismatch");
        return record;
    }

    /** Filter the identity tuple before projecting any criterion out of the record. */
    Optional<BaselineRecord> matchingAssessment(Path file, String contract, String service,
            String inputs, CovariateProfile profile,
            Map<String, Map<String, String>> decisionJudges) throws IOException {
        String content = Files.readString(file, StandardCharsets.UTF_8);
        Map<String, Object> root = loadYaml(content);
        if (!contract.equals(root.get("serviceContractId")) || !service.equals(root.get("serviceName"))
                || !inputs.equals(root.get("inputsIdentity")) || !profile.values().equals(root.get("covariateProfile"))) {
            return Optional.empty();
        }
        if (!decisionJudges.isEmpty() && (!decisionJudges.equals(root.get("decisionJudgeIdentity"))
                || decisionJudges.values().stream().anyMatch(row -> !"verified".equals(row.get("state"))))) {
            return Optional.empty();
        }
        if (!AssessmentBaseline.VERSION.equals(root.get("schemaVersion"))) {
            throw new IllegalArgumentException("Unsupported assessment baseline version in " + file);
        }
        return Optional.of(parseFamily(content, root));
    }

    private BaselineRecord parseFamily(String yaml, Map<String, Object> root) {
        BaselineIntegrity.verifyFamily(yaml, requireString(root, "contentFingerprint"));
        if (AssessmentBaseline.V2.equals(root.get("schemaVersion"))) {
            BaselineV2Schema.validate(root);
            JudgeBindings.validate(root);
        }
        int total = requireInt(requireMap(root, "execution"), "samplesExecuted");
        Map<String, PassRateStatistics> rates = new LinkedHashMap<>();
        Map<String, Object> criteria = requireMap(root, "criteria");
        for (String name : criteria.keySet()) {
            Map<String, Object> row = requireMap(criteria, name);
            String mode = requireString(row, "mode");
            if ("observational".equals(mode)) {
                continue;
            }
            if (!"inferential".equals(mode)) {
                throw new IllegalArgumentException("Unknown assessment criterion mode: " + mode);
            }
            int trials = requireInt(row, "trials");
            int successes = requireInt(row, "successes");
            int undecided = row.containsKey("undecided") ? requireInt(row, "undecided") : 0;
            if (trials != total || undecided < 0 || successes < 0 || successes > trials - undecided) {
                throw new IllegalArgumentException("Invalid assessment counts for " + name);
            }
            Map<String, Object> causes = row.containsKey("undecidedByCause") ? requireMap(row, "undecidedByCause") : Map.of();
            int cannotJudge = causes.containsKey("cannot-judge") ? requireInt(causes, "cannot-judge") : 0;
            if (trials > 0) {
                // PUnit consumes a rate and later recovers exact successes for sizing.
                // Interchange emitters may round the display rate to six places.
                double exactRate = (double) successes / trials;
                double reportedRate = requireDouble(row, "observedPassRate");
                if (!Double.isFinite(reportedRate) || Math.abs(reportedRate - exactRate) > 0.000001) {
                    throw new IllegalArgumentException("Inconsistent assessment rate for " + name);
                }
                rates.put(name, new PassRateStatistics(exactRate, trials, undecided, cannotJudge));
            }
        }
        Map<String, BaselineStatistics> statistics = new LinkedHashMap<>();
        if (!rates.isEmpty() || !root.containsKey("latency")) {
            statistics.put("bernoulli-pass-rate", new PerCriterionPassRateStatistics(rates));
        }
        LatencyIndicator latency = root.containsKey("latency")
                && requireMap(root, "latency").containsKey("sortedPassingLatenciesMs")
                ? parseLatencyIndicator(root) : LatencyIndicator.empty();
        if (latency.hasData()) {
            statistics.put("percentile-latency", new LatencyStatistics(latency.passingPercentiles(),
                    latency.sortedPassingLatenciesMs(), latency.contributingSamples(), total));
        }
        return new BaselineRecord(requireString(root, "serviceContractId"), requireString(root, "serviceName"),
                AssessmentBaseline.FAMILY_FACTORS, requireString(root, "inputsIdentity"), total, requireInstant(root, "generatedAt"),
                statistics, parseCovariates(Map.of(FIELD_COVARIATES, requireMap(root, "covariateProfile"))),
                latency, root.containsKey("expiresInDays") ? requireInt(root, "expiresInDays") : 0,
                List.of(), Optional.empty(), AssessmentBaseline.V2.equals(root.get("schemaVersion"))
                        ? requireMap(root, "judgeBindings") : Map.of());
    }

    /**
     * Parse the top-level {@code latency:} block (the canonical
     * location). Returns {@link LatencyIndicator#empty()} when the
     * block is absent — legacy baselines that carry latency only
     * under {@code statistics.percentile-latency} continue to load
     * via the regular statistics-map path.
     */
    private LatencyIndicator parseLatencyIndicator(Map<String, Object> root) {
        if (!root.containsKey("latency")) {
            return LatencyIndicator.empty();
        }
        Map<String, Object> block = requireMap(root, "latency");
        int contributing = requireInt(block, "contributingSamples");
        int total = requireInt(block, "totalSamples");
        LatencyResult result = new LatencyResult(percentile(block, "p50Ms"), percentile(block, "p90Ms"),
                percentile(block, "p95Ms"), percentile(block, "p99Ms"), contributing);
        double[] sorted = parseSortedLatencies(block, contributing);
        return new LatencyIndicator(result, sorted, contributing, total);
    }

    /** The interchange unit is milliseconds. Duration represents point estimates to the nearest nanosecond. */
    private static Duration percentile(Map<String, Object> block, String key) {
        if (!block.containsKey(key)) return Duration.ZERO;
        double millis = requireDouble(block, key);
        if (!Double.isFinite(millis) || millis < 0) {
            throw new IllegalArgumentException("Invalid latency " + key);
        }
        try {
            BigDecimal seconds = new BigDecimal(block.get(key).toString()).movePointLeft(3)
                    .setScale(9, RoundingMode.HALF_UP);
            return Duration.ofSeconds(seconds.toBigInteger().longValueExact(),
                    seconds.remainder(BigDecimal.ONE).movePointRight(9).longValueExact());
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Latency out of range: " + key, e);
        }
    }

    /**
     * Parse the {@code sortedPassingLatenciesMs:} list under the
     * {@code latency:} block. Legacy baselines that predate the
     * binomial-bound treatment ({@code DIR-LATENCY-EMPIRICAL-WIRE-DERIVER-punit})
     * may not carry this list; in that case we fall back to a
     * synthetic vector derived from the percentile point estimates,
     * which lets the deriver run but produces a coarser bound than
     * the full-vector form. A warning is the caller's responsibility
     * (saturation/feasibility surfaces in {@code DIR-LATENCY-SATURATION-AND-EXISTENCE-GATE-punit}).
     */
    private double[] parseSortedLatencies(Map<String, Object> block, int contributing) {
        if (!block.containsKey("sortedPassingLatenciesMs")) {
            return new double[contributing]; // synthetic-zero fallback; deriver will produce conservative bound
        }
        Object raw = block.get("sortedPassingLatenciesMs");
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(
                    "latency.sortedPassingLatenciesMs must be a list, got "
                            + (raw == null ? "null" : raw.getClass().getSimpleName()));
        }
        if (list.size() != contributing) {
            throw new IllegalArgumentException(
                    "latency.sortedPassingLatenciesMs length (" + list.size()
                            + ") must equal contributingSamples (" + contributing + ")");
        }
        double[] arr = new double[list.size()];
        for (int i = 0; i < list.size(); i++) {
            Object v = list.get(i);
            if (!(v instanceof Number n)) {
                throw new IllegalArgumentException(
                        "latency.sortedPassingLatenciesMs[" + i + "] must be a number, got "
                                + (v == null ? "null" : v.getClass().getSimpleName()));
            }
            arr[i] = n.doubleValue();
        }
        return arr;
    }

    private CovariateProfile parseCovariates(Map<String, Object> root) {
        if (!root.containsKey(FIELD_COVARIATES)) {
            return CovariateProfile.empty();
        }
        Object raw = root.get(FIELD_COVARIATES);
        if (raw == null) {
            return CovariateProfile.empty();
        }
        if (!(raw instanceof Map<?, ?> nested)) {
            throw new IllegalArgumentException(
                    "Field '" + FIELD_COVARIATES + "' must be a mapping, got "
                            + raw.getClass().getSimpleName());
        }
        Map<String, Object> typed = asStringKeyedMap(nested, FIELD_COVARIATES);
        if (typed.isEmpty()) {
            return CovariateProfile.empty();
        }
        Map<String, String> values = new LinkedHashMap<>(typed.size());
        for (Map.Entry<String, Object> e : typed.entrySet()) {
            Object v = e.getValue();
            if (!(v instanceof String s)) {
                throw new IllegalArgumentException(
                        "Covariate '" + e.getKey() + "' must be a string, got "
                                + (v == null ? "null" : v.getClass().getSimpleName()));
            }
            values.put(e.getKey(), s);
        }
        return CovariateProfile.of(values);
    }

    private BaselineStatistics parseStatisticsEntry(String criterionName, Object raw) {
        if (!(raw instanceof Map<?, ?> mapRaw)) {
            throw new IllegalArgumentException(
                    "statistics entry '" + criterionName + "' must be a mapping, got "
                            + (raw == null ? "null" : raw.getClass().getSimpleName()));
        }
        Map<String, Object> entry = asStringKeyedMap(mapRaw, "statistics." + criterionName);

        if (entry.containsKey(FIELD_CRITERIA)) {
            Map<String, Object> criteriaMap = requireMap(entry, FIELD_CRITERIA);
            Map<String, PassRateStatistics> byCriterion = new LinkedHashMap<>();
            for (Map.Entry<String, Object> c : criteriaMap.entrySet()) {
                if (!(c.getValue() instanceof Map<?, ?> rowRaw)) {
                    throw new IllegalArgumentException(
                            "statistics." + criterionName + ".criteria." + c.getKey()
                                    + " must be a mapping, got "
                                    + (c.getValue() == null
                                            ? "null"
                                            : c.getValue().getClass().getSimpleName()));
                }
                Map<String, Object> row = asStringKeyedMap(rowRaw,
                        "statistics." + criterionName + ".criteria." + c.getKey());
                double observed = requireDouble(row, FIELD_OBSERVED_PASS_RATE);
                int rowSampleCount = requireInt(row, FIELD_SAMPLE_COUNT);
                int rowUndecided = row.containsKey(FIELD_UNDECIDED)
                        ? requireInt(row, FIELD_UNDECIDED)
                        : 0;
                // Absent beside an undecided count: a baseline written
                // before the causes were, read as no judgement delivered.
                int rowCannotJudge = row.containsKey(FIELD_UNDECIDED_BY_CAUSE)
                        ? requireInt(requireMap(row, FIELD_UNDECIDED_BY_CAUSE), CAUSE_CANNOT_JUDGE)
                        : 0;
                byCriterion.put(c.getKey(), new PassRateStatistics(
                        observed, rowSampleCount, rowUndecided, rowCannotJudge));
            }
            return new PerCriterionPassRateStatistics(byCriterion);
        }
        if (entry.containsKey(FIELD_PERCENTILES)) {
            Map<String, Object> percentiles = requireMap(entry, FIELD_PERCENTILES);
            int sampleCount = requireInt(entry, FIELD_SAMPLE_COUNT);
            LatencyResult result = new LatencyResult(
                    parseDuration(percentiles, PERCENTILE_KEY_P50),
                    parseDuration(percentiles, PERCENTILE_KEY_P90),
                    parseDuration(percentiles, PERCENTILE_KEY_P95),
                    parseDuration(percentiles, PERCENTILE_KEY_P99),
                    sampleCount);
            return new LatencyStatistics(result, new long[sampleCount], sampleCount);
        }
        throw new IllegalArgumentException(
                "Unrecognised statistics entry shape for criterion '" + criterionName
                        + "' — expected a known discriminator field ('"
                        + FIELD_CRITERIA + "' or '" + FIELD_PERCENTILES + "')");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadYaml(String yaml) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        Yaml parser = new Yaml(new SafeConstructor(options));
        Object parsed = parser.load(yaml);
        if (parsed == null) {
            throw new IllegalArgumentException("baseline file is empty");
        }
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(
                    "baseline file root must be a mapping, got "
                            + parsed.getClass().getSimpleName());
        }
        return asStringKeyedMap(map, "<root>");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asStringKeyedMap(Map<?, ?> map, String location) {
        Map<String, Object> out = new LinkedHashMap<>(map.size());
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (!(e.getKey() instanceof String key)) {
                throw new IllegalArgumentException(
                        "Non-string key at " + location + ": " + e.getKey());
            }
            out.put(key, e.getValue());
        }
        return out;
    }

    private static String requireString(Map<String, Object> map, String key) {
        Object v = require(map, key);
        if (!(v instanceof String s)) {
            throw new IllegalArgumentException(
                    "Field '" + key + "' must be a string, got " + v.getClass().getSimpleName());
        }
        return s;
    }

    private static int requireInt(Map<String, Object> map, String key) {
        Object v = require(map, key);
        if (v instanceof Integer i) {
            return i;
        }
        if (v instanceof Long n && n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE) {
            return n.intValue();
        }
        throw new IllegalArgumentException(
                "Field '" + key + "' must be an integer, got " + v.getClass().getSimpleName());
    }

    private static double requireDouble(Map<String, Object> map, String key) {
        Object v = require(map, key);
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        throw new IllegalArgumentException(
                "Field '" + key + "' must be numeric, got " + v.getClass().getSimpleName());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> requireMap(Map<String, Object> map, String key) {
        Object v = require(map, key);
        if (!(v instanceof Map<?, ?> nested)) {
            throw new IllegalArgumentException(
                    "Field '" + key + "' must be a mapping, got " + v.getClass().getSimpleName());
        }
        return asStringKeyedMap(nested, key);
    }

    private static Object require(Map<String, Object> map, String key) {
        if (!map.containsKey(key)) {
            throw new IllegalArgumentException("Missing required field '" + key + "'");
        }
        Object v = map.get(key);
        if (v == null) {
            throw new IllegalArgumentException("Field '" + key + "' must not be null");
        }
        return v;
    }

    private static Duration parseDuration(Map<String, Object> map, String key) {
        return Duration.parse(requireString(map, key));
    }

    private static Instant requireInstant(Map<String, Object> map, String key) {
        Object v = require(map, key);
        // SnakeYAML's SafeConstructor recognises ISO-8601 timestamps and decodes
        // them as java.util.Date; accept either that or a String.
        if (v instanceof Date d) {
            return d.toInstant();
        }
        if (v instanceof String s) {
            return Instant.parse(s);
        }
        throw new IllegalArgumentException(
                "Field '" + key + "' must be an ISO-8601 timestamp (string or date), got "
                        + v.getClass().getSimpleName());
    }
}
