package org.mavai.punit.internal.engine.baseline;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.criterion.Criterion;
import org.mavai.punit.api.criterion.CriterionPosture;
import org.mavai.punit.api.spec.Configuration;
import org.mavai.punit.api.spec.TypedSpec;
import org.mavai.punit.api.spec.PassRateStatistics;
import org.mavai.punit.api.spec.PerCriterionPassRateStatistics;
import org.mavai.punit.api.spec.SampleSummary;
import org.mavai.punit.internal.engine.emit.EmittedKeys;
import org.mavai.punit.internal.engine.emit.FailureDistributions;
import org.mavai.punit.internal.engine.emit.JudgeEvidenceBlocks;
import org.mavai.punit.internal.engine.emit.LatencySection;
import org.mavai.punit.internal.engine.emit.StandingsBlocks;
import org.mavai.punit.internal.util.HashUtils;
import org.mavai.punit.statistics.BinomialProportionEstimator;
import org.mavai.punit.statistics.StatisticalDefaults;

/** Writes the family interchange representation of an input-bound measurement. */
public final class AssessmentBaseline {
    public static final String COVARIATE = "mavai:assessment/1";
    /** Canonical records use the service name, inputs and complete covariates in place of PUnit's factor hash. */
    public static final String FAMILY_FACTORS = "family";
    static final String VERSION = "mavai-baseline-1";

    static final String V2 = "mavai-baseline-2";

    private AssessmentBaseline() { }

    static String filename(BaselineRecord record) {
        // A readable prefix aids browsing. The full tuple determines the name,
        // including when sanitisation makes two distinct identifiers look alike.
        StringBuilder tuple = new StringBuilder();
        append(tuple, record.serviceContractId());
        append(tuple, record.methodName());
        append(tuple, record.inputsIdentity());
        new java.util.TreeMap<>(record.covariateProfile().values()).forEach((name, value) -> {
            append(tuple, name);
            append(tuple, value);
        });
        if (!record.judgeBindings().isEmpty()) append(tuple, json(record.judgeBindings()));
        return segment(record.serviceContractId()) + "." + segment(record.methodName())
                + "-" + HashUtils.sha256(tuple.toString()) + ".yaml";
    }

    private static String segment(String name) {
        String clean = name.replaceAll("[^A-Za-z0-9_-]", "-");
        return clean.substring(0, Math.min(clean.length(), 64));
    }

    private static void append(StringBuilder tuple, String value) {
        tuple.append(value.length()).append(':').append(value);
    }

    public static String encode(BaselineRecord record, Configuration<?, ?, ?> configuration,
            SampleSummary<?> summary, List<? extends Criterion<?>> criteria) {
        return encode(record, configuration, summary, criteria, java.util.Optional.empty());
    }

    public static String encode(BaselineRecord record, Configuration<?, ?, ?> configuration,
            SampleSummary<?> summary, List<? extends Criterion<?>> criteria,
            java.util.Optional<ServiceContract.AssessmentCorpus> corpus) {
        return encode(record, configuration, summary, criteria, corpus, null);
    }

    public static String encode(BaselineRecord record, Configuration<?, ?, ?> configuration,
            SampleSummary<?> summary, List<? extends Criterion<?>> criteria,
            java.util.Optional<ServiceContract.AssessmentCorpus> corpus, TypedSpec.MeasurementIdentity identity) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", identity == null ? VERSION : V2);
        root.put("serviceContractId", record.serviceContractId());
        root.put("serviceName", identity == null ? record.methodName() : identity.service());
        if (identity != null) {
            root.put("judgeBindings", identity.judgeBindings());
            if (!identity.decisions().isEmpty()) {
                root.put("decisionJudgeIdentity", identity.decisions());
            }
            if (corpus.isEmpty()) {
                root.put("factorRecord", Map.of("methodName", record.methodName(),
                        "factorsFingerprint", record.factorsFingerprint()));
            }
        }
        root.put("generatedAt", record.generatedAt().toString());
        root.put("confidenceLevel", StatisticalDefaults.DEFAULT_CONFIDENCE);
        root.put("inputsIdentity", record.inputsIdentity());
        root.put("covariateProfile", record.covariateProfile().values());
        root.put("execution", Map.of("samplesPlanned", configuration.samples(),
                "samplesExecuted", summary.total(), "terminationReason", summary.terminationReason().name()));
        corpus.filter(value -> !value.decisionJudges().isEmpty()).ifPresent(value -> {
            if (identity == null) root.put("decisionJudgeIdentity", value.decisionJudges());
            if (!value.decisionFactors().isEmpty()) root.put("factorRecord", value.decisionFactors());
        });
        root.put("criteria", criterionRows(record, summary, criteria));
        List<Map<String, Object>> inputs = new ArrayList<>();
        for (int index = 0; index < configuration.inputs().size(); index++) {
            Object input = configuration.inputs().get(index);
            if (input instanceof ServiceContract.AssessmentEntry entry) {
                inputs.add(Map.of("inputIndex", index, "inputExcerpt", entry.inputExcerpt()));
            }
        }
        if (!inputs.isEmpty()) {
            root.put("inputs", inputs);
        }
        Map<String, Object> cost = new LinkedHashMap<>();
        JudgeEvidenceBlocks.addTokenRows(cost, summary, criteria);
        if (!cost.isEmpty()) {
            cost.put("totalTokens", summary.tokensConsumed());
            cost.put("totalTimeMs", summary.elapsed().toMillis());
            root.put("cost", cost);
        }
        LatencySection.blockFor(summary).ifPresent(block -> root.put("latency", block));
        if (record.expiresInDays() > 0) {
            root.put("expiresInDays", record.expiresInDays());
            root.put("expiresAt", record.generatedAt().plus(java.time.Duration.ofDays(record.expiresInDays())).toString());
        }
        if (identity != null) {
            // Flow values keep the family parser's JSON scalars and preserve opaque strings.
            StringBuilder body = new StringBuilder();
            root.forEach((key, value) -> body.append(key).append(": ").append(json(value)).append('\n'));
            return body + "contentFingerprint: " + json("sha256:" + HashUtils.sha256(body.toString())) + "\n";
        }
        String body = BaselineWriter.yaml().dump(root);
        return body + "contentFingerprint: sha256:" + HashUtils.sha256(body) + "\n";
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    static String json(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid family baseline field", e);
        }
    }

    private static Map<String, Object> criterionRows(BaselineRecord record, SampleSummary<?> summary,
            List<? extends Criterion<?>> criteria) {
        var rates = (PerCriterionPassRateStatistics) record.statisticsByCriterionName().get("bernoulli-pass-rate");
        var standings = record.postconditionStandings().map(StandingsBlocks::byCriterion).orElse(Map.of());
        Map<String, Object> rows = new LinkedHashMap<>();
        var evidence = JudgeEvidenceBlocks.byCriterion(summary, criteria);
        for (var criterion : criteria) {
            String id = criterion.id();
            var rate = rates.byCriterion().get(id);
            if (rate == null) {
                continue;
            }
            Map<String, Object> row = criterionRow(rate, criterion.posture().kind());
            if (evidence.containsKey(id)) {
                row.put("judgeEvidence", evidence.get(id));
            }
            String key = EmittedKeys.bound(id);
            if (standings.containsKey(key)) {
                row.put("standings", standings.get(key));
            }
            var failures = FailureDistributions.fromBoundTrials(summary.trials(), id);
            if (!failures.isEmpty()) {
                row.put("failureDistribution", failures);
            }
            record.normativeJudgements().stream().filter(j -> j.criterionId().equals(id))
                    .findFirst().ifPresent(j -> row.put("normativeJudgement", Map.of(
                            "state", j.judgement().state().name().toLowerCase(Locale.ROOT),
                            "stipulatedThreshold", j.judgement().stipulatedThreshold(),
                            "confidence", j.judgement().confidence())));
            rows.put(key, row);
        }
        return rows;
    }

    private static Map<String, Object> criterionRow(PassRateStatistics rate, CriterionPosture.Kind posture) {
        Map<String, Object> row = new LinkedHashMap<>();
        int trials = rate.sampleCount();
        int successes = (int) Math.round(rate.observedPassRate() * trials);
        row.put("trials", trials);
        row.put("successes", successes);
        boolean inferential = posture == CriterionPosture.Kind.STATISTICAL_CONTRACTUAL
                || posture == CriterionPosture.Kind.STATISTICAL_EMPIRICAL;
        row.put("mode", inferential ? "inferential" : "observational");
        if (inferential) {
            row.put("procedure", posture == CriterionPosture.Kind.STATISTICAL_EMPIRICAL ? "REGRESSION" : "COMPLIANCE");
            row.put("observedPassRate", rate.observedPassRate());
            row.put("wilsonLowerBound", new BinomialProportionEstimator().lowerBound(
                    successes, trials, StatisticalDefaults.DEFAULT_CONFIDENCE));
        }
        if (rate.undecided() > 0) {
            row.put("undecided", rate.undecided());
            row.put("undecidedByCause", Map.of("cannot-judge", rate.cannotJudge(),
                    "judge-undelivered", rate.judgeUndelivered()));
        }
        return row;
    }
}
