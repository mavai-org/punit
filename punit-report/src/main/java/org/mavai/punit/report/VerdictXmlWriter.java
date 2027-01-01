package org.mavai.punit.report;

import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.spec.FailureCount;
import org.mavai.punit.api.spec.FailureExemplar;
import org.mavai.punit.api.spec.JudgeActivity;
import org.mavai.punit.api.spec.PostconditionStandings;
import org.mavai.punit.statistics.DecisionRule;
import org.mavai.punit.statistics.Methodology;
import org.mavai.punit.verdict.CriterionRow;
import org.mavai.punit.verdict.ExpirationStatus;
import org.mavai.punit.verdict.LatencyEvaluation;
import org.mavai.punit.verdict.PerCriterionStructure;
import org.mavai.punit.verdict.ProbabilisticTestVerdict;
import org.mavai.punit.verdict.ProbabilisticTestVerdict.*;
import org.mavai.punit.verdict.TerminationReason;

/**
 * Serialises a {@link ProbabilisticTestVerdict} to the verdict XML
 * interchange format.
 *
 * <p>The output conforms to the {@code http://mavai.org/verdict/1.0}
 * namespace and the bundled family schema (1.15 for choice evidence, otherwise 1.12) in this
 * module: every record states the methodology whose decision rules
 * produced it, the versioned rule on every criterion row and latency
 * evaluation, each dimension's verdict and whether it was enforced or
 * advisory, the test verdict over the enforced dimensions only, and —
 * for a configuration refused before any sample ran — the configuration
 * errors in place of a verdict value (Statistical Companion 1.7.1). A
 * normative criterion decided under SMOKE intent names
 * {@code compliance/smoke-exact-binomial} (or, for an explicit latency
 * requirement, {@code latency/smoke-compliance-exact-binomial}), whose
 * {@code required-pass} is the largest failing count plus one. A
 * zero-failures criterion is observational (§1.4.5): its row states
 * {@code mode="observational"} and its counts alone, and a test whose
 * criteria are all observational has no {@code <statistics>}; beside an
 * inferential criterion, {@code <statistics>} describes the first
 * inferential one.
 *
 * <p>A criterion with trials a judge left undecided states them apart
 * from its fails, states no observed rate, and names the cause when the
 * undecided trials decide it; such a criterion is not described by
 * {@code <statistics>}. Every judge a criterion names has a
 * {@code <judge>} child: its fingerprint, its counts, the judgements
 * that did not arrive by cause, the first failed requests and its
 * reasoning for the first trials it failed. A run stopped on a judge
 * that could not be used as configured is recorded with the termination
 * reason {@code JUDGE_DEFECT} and no verdict value. {@code <cost>}
 * carries one token row per judge that reported tokens, as one unsplit
 * number on an unnamed model; the service's own token row and a
 * budget's owner are not written.
 *
 * <p>PUnit-specific extensions not in the verdict-XML standard
 * (pacing, environment, expiration, correlation ID, JUnit pass
 * status) are not serialised. The verdict model in punit-core
 * remains unchanged — this class maps from the punit record to the
 * cross-project XML format.
 */
// mavai-ref: JVI-6506GYF — do not remove (resolves in mavai-orchestrator)
// mavai-ref: JVI-DQWKY4Z — do not remove (resolves in mavai-orchestrator)
public final class VerdictXmlWriter {

    /**
     * standard namespace.
     */
    static final String NAMESPACE = "http://mavai.org/verdict/1.0";
    static final String VERSION = "1.12";
    static final String DELIVERY_VERSION = "1.16";
    private final boolean includeServiceDelivery;

    /** Emits the versions supported by the released report reader. */
    public VerdictXmlWriter() {
        this(false);
    }

    // Exercise the candidate schema before the compatible renderer is distributed.
    VerdictXmlWriter(boolean includeServiceDelivery) {
        this.includeServiceDelivery = includeServiceDelivery;
    }

    private static final XMLOutputFactory OUTPUT_FACTORY = XMLOutputFactory.newFactory();

    /**
     * Resolves the generator string from the package manifest.
     * Falls back to {@code "punit"} if the version is unavailable.
     */
    private static String resolveGenerator() {
        String version = VerdictXmlWriter.class.getPackage().getImplementationVersion();
        return version != null ? "punit/" + version : "punit";
    }

    /**
     * Writes the verdict as XML to the given output stream.
     * The stream is not closed by this method.
     */
    public void write(ProbabilisticTestVerdict verdict, OutputStream out) throws XMLStreamException {
        XMLStreamWriter w = OUTPUT_FACTORY.createXMLStreamWriter(out, "UTF-8");
        try {
            w.writeStartDocument("UTF-8", "1.0");
            writeVerdictRecord(w, verdict);
            w.writeEndDocument();
            w.flush();
        } finally {
            w.close();
        }
    }

    private void writeVerdictRecord(XMLStreamWriter w, ProbabilisticTestVerdict v) throws XMLStreamException {
        w.writeStartElement("verdict-record");
        w.writeDefaultNamespace(NAMESPACE);
        boolean choiceEvidence = v.perCriterion().stream().flatMap(rows -> rows.criteria().stream())
                .flatMap(row -> row.judges().stream()).anyMatch(j -> !j.choiceChecks().isEmpty());
        boolean covered = v.perCriterion().map(this::hasDeliveryCoverage).orElse(false);
        w.writeAttribute("version", covered ? DELIVERY_VERSION : choiceEvidence ? "1.15" : VERSION);
        w.writeAttribute("methodology-version", Methodology.VERSION);
        w.writeAttribute("timestamp", v.timestamp().toString());
        w.writeAttribute("generator", resolveGenerator());
        if (v.correlationId() != null && !v.correlationId().isEmpty()) {
            w.writeAttribute("correlation-id", v.correlationId());
        }

        if (v.decision().refused()) {
            writeRefusedBody(w, v);
            w.writeEndElement();
            return;
        }
        if (v.stoppedOnJudgeDefect()) {
            writeStoppedBody(w, v);
            w.writeEndElement();
            return;
        }

        writeIdentity(w, v.identity());
        writeExecution(w, v.execution());
        v.functional().ifPresent(f -> writeFunctionalUnchecked(w, f));
        v.latency().ifPresent(l -> writeLatencyUnchecked(w, l));
        writeStatistics(w, v);
        writeCovariates(w, v.covariates());
        v.provenance().ifPresent(p -> writeProvenanceUnchecked(w, p));
        v.statistics().baseline().ifPresent(b -> writeBaselineUnchecked(w, b));
        writeTermination(w, v.termination());
        writeCost(w, v);
        writeWarnings(w, v.statistics());
        v.pacing().ifPresent(p -> writePacingUnchecked(w, p));
        writeEnvironment(w, v.environmentMetadata());
        writePostconditionFailures(w, v.postconditionFailures());
        writePerCriterion(w, v);
        writePostconditionStandings(w, v);
        writeVerdictElement(w, v);

        w.writeEndElement();
    }

    /**
     * A configuration refused before any sample ran: what was planned,
     * the termination reason {@code CONFIGURATION_REFUSED} and every
     * configuration error, in the fixed order, in place of a verdict
     * value — a refusal is not INCONCLUSIVE.
     */
    private void writeRefusedBody(XMLStreamWriter w, ProbabilisticTestVerdict v)
            throws XMLStreamException {
        writeIdentity(w, v.identity());
        writeExecution(w, v.execution());
        writeCovariates(w, v.covariates());
        v.provenance().ifPresent(p -> writeProvenanceUnchecked(w, p));
        writeTermination(w, v.termination());
        w.writeStartElement("verdict");
        w.writeAttribute("configuration-error", v.decision().configurationErrors().stream()
                .map(Enum::name)
                .collect(java.util.stream.Collectors.joining(" ")));
        if (v.verdictReason() != null && !v.verdictReason().isEmpty()) {
            w.writeAttribute("reason", v.verdictReason());
        }
        w.writeEndElement();
    }

    /**
     * A run stopped on a judge that could not be used as configured: the
     * execution so far, the termination naming the judge and what
     * refused it, each criterion's counts with what its judges did, and
     * no verdict value — the stop is a fault in the test's own
     * machinery, never INCONCLUSIVE and never a failure of the service.
     */
    private void writeStoppedBody(XMLStreamWriter w, ProbabilisticTestVerdict v)
            throws XMLStreamException {
        writeIdentity(w, v.identity());
        writeExecution(w, v.execution());
        writeCovariates(w, v.covariates());
        v.provenance().ifPresent(p -> writeProvenanceUnchecked(w, p));
        writeTermination(w, v.termination());
        writePerCriterion(w, v);
        writePostconditionStandings(w, v);
        w.writeStartElement("verdict");
        w.writeAttribute("reason", v.verdictReason());
        w.writeEndElement();
    }

    /**
     * The postcondition standings (schema revision 1.3): one
     * {@code <criterion>} per criterion carrying standings — its
     * declared optional-slack budget verbatim where declared — and one
     * {@code <row>} per (input, check) with the passed/failed/skipped
     * tally and observed fraction. Descriptive by construction; check
     * identities are bounded per the schema's 256-character cap.
     */
    private void writePostconditionStandings(XMLStreamWriter w, ProbabilisticTestVerdict v)
            throws XMLStreamException {
        if (v.postconditionStandings().isEmpty()) {
            return;
        }
        PostconditionStandings standings =
                v.postconditionStandings().get();
        w.writeStartElement("postcondition-standings");
        for (var criterion : standings.criteria()) {
            if (criterion.rows().isEmpty()) {
                continue;
            }
            w.writeStartElement("criterion");
            w.writeAttribute("name", bounded(criterion.criterionId()));
            if (criterion.optionalSlack().isPresent()) {
                w.writeAttribute("optional-slack", criterion.optionalSlack().get());
            }
            for (var row : criterion.rows()) {
                w.writeStartElement("row");
                w.writeAttribute("input-index", Integer.toString(row.inputIndex()));
                w.writeAttribute("check", bounded(row.check()));
                w.writeAttribute("optional", Boolean.toString(row.optional()));
                w.writeAttribute("passed", Integer.toString(row.passed()));
                w.writeAttribute("failed", Integer.toString(row.failed()));
                w.writeAttribute("skipped", Integer.toString(row.skipped()));
                // On a judged check, the trials its judge left undecided,
                // by cause; absent means none.
                if (row.cannotJudge() > 0) {
                    w.writeAttribute("cannot-judge", Integer.toString(row.cannotJudge()));
                }
                if (row.undelivered() > 0) {
                    w.writeAttribute("judge-undelivered", Integer.toString(row.undelivered()));
                }
                w.writeAttribute("observed-fraction",
                        String.format(Locale.ROOT, "%.6f", row.observedFraction()));
                if (row.evidence() != null) {
                    var evidence = row.evidence();
                    w.writeAttribute("form", evidence.form());
                    w.writeAttribute("provenance", "criterion");
                    if (evidence.path() != null) w.writeAttribute("path", evidence.path());
                    if (evidence.expected() != null) w.writeAttribute("expected", evidence.expected());
                    if (evidence.elided() > 0) w.writeAttribute("elided", Integer.toString(evidence.elided()));
                    for (var value : evidence.observed()) {
                        w.writeEmptyElement("observed");
                        w.writeAttribute("excerpt", value.excerpt());
                        w.writeAttribute("count", Integer.toString(value.count()));
                        w.writeAttribute("held", Boolean.toString(value.held()));
                    }
                }
                w.writeEndElement();
            }
            w.writeEndElement();
        }
        w.writeEndElement();
    }

    private static String bounded(String identity) {
        return identity.length() <= 256 ? identity : identity.substring(0, 256);
    }

    private boolean hasDeliveryCoverage(PerCriterionStructure pc) {
        return includeServiceDelivery && pc.criteria().stream().anyMatch(row -> row.serviceDelivery().isPresent());
    }

    private void writePerCriterion(XMLStreamWriter w, ProbabilisticTestVerdict v)
            throws XMLStreamException {
        if (v.perCriterion().isEmpty()) {
            return;
        }
        PerCriterionStructure pc = v.perCriterion().get();
        boolean covered = hasDeliveryCoverage(pc);
        w.writeStartElement("per-criterion");
        for (CriterionRow row : pc.criteria()) {
            w.writeStartElement("criterion");
            w.writeAttribute("id", row.criterionId());
            w.writeAttribute("verdict", row.verdict().name());
            if (!row.inferential()) {
                // Inferential is the default when absent. An observational
                // row carries no rate, threshold, rule or required count.
                w.writeAttribute("mode", row.mode().label());
            }
            if (row.decidedByJudgeFailures()) {
                w.writeAttribute("cause", "decided-by-judge-failures");
            }
            w.writeAttribute("pass", Integer.toString(row.pass()));
            w.writeAttribute("fail", Integer.toString(row.fail()));
            if (row.undecided() > 0) {
                w.writeAttribute("undecided", Integer.toString(row.undecided()));
            }
            w.writeAttribute("inconclusive", Integer.toString(row.inconclusive()));
            w.writeAttribute("total", Integer.toString(row.total()));
            if (!Double.isNaN(row.observedRate())) {
                w.writeAttribute("observed-rate", formatDouble(row.observedRate()));
            }
            if (!Double.isNaN(row.threshold())) {
                w.writeAttribute("threshold", formatDouble(row.threshold()));
            }
            if (row.decisionRule().isPresent()) {
                DecisionRule rule = row.decisionRule().get();
                w.writeAttribute("decision-rule", rule.id());
                w.writeAttribute("decision-rule-version", Integer.toString(rule.version()));
            }
            if (row.requiredPass().isPresent()) {
                w.writeAttribute("required-pass", Integer.toString(row.requiredPass().getAsInt()));
            }
            for (JudgeActivity judge : row.judges()) {
                writeJudge(w, judge);
            }
            if (covered) {
                var delivery = row.serviceDelivery().orElseThrow(
                        () -> new IllegalArgumentException("Missing service coverage for " + row.criterionId()));
                w.writeStartElement("service-delivery");
                for (var entry : delivery.undeliveredByCause().entrySet()) {
                    w.writeEmptyElement("undelivered");
                    w.writeAttribute("cause", entry.getKey().token());
                    w.writeAttribute("count", entry.getValue().toString());
                }
                w.writeEndElement();
            }
            w.writeEndElement();
        }
        w.writeStartElement("composite");
        w.writeAttribute("value", pc.composite().name());
        w.writeAttribute("mode", pc.mode().label());
        w.writeEndElement();
        w.writeEndElement();
    }

    /**
     * What one judge did within a criterion. The errors and the failed
     * trials are written as the producer retained them — the engine caps
     * both lists — with the counts beyond the cap.
     */
    private void writeJudge(XMLStreamWriter w, JudgeActivity judge) throws XMLStreamException {
        w.writeStartElement("judge");
        w.writeAttribute("name", judge.judge());
        w.writeAttribute("fingerprint", judge.fingerprint());
        w.writeAttribute("passed", Integer.toString(judge.passed()));
        w.writeAttribute("failed", Integer.toString(judge.failed()));
        w.writeAttribute("cannot-judge", Integer.toString(judge.cannotJudge()));
        w.writeAttribute("undelivered", Integer.toString(judge.undelivered()));
        w.writeAttribute("skipped", Integer.toString(judge.skipped()));
        if (judge.retrying()) {
            w.writeAttribute("retries", Integer.toString(judge.retries()));
        }
        if (judge.errorsElided() > 0) {
            w.writeAttribute("errors-elided", Integer.toString(judge.errorsElided()));
        }
        if (judge.failedElided() > 0) {
            w.writeAttribute("failed-elided", Integer.toString(judge.failedElided()));
        }
        for (Map.Entry<DeliveryCause, Integer> cause : judge.undeliveredByCause().entrySet()) {
            w.writeStartElement("undelivered");
            w.writeAttribute("cause", cause.getKey().token());
            w.writeAttribute("count", Integer.toString(cause.getValue()));
            w.writeEndElement();
        }
        for (JudgeActivity.Error error : judge.errors()) {
            w.writeStartElement("error");
            w.writeAttribute("trial", Integer.toString(error.trial()));
            if (error.status().isPresent()) {
                w.writeAttribute("status", Integer.toString(error.status().getAsInt()));
            }
            w.writeAttribute("message", error.message());
            w.writeEndElement();
        }
        for (JudgeActivity.FailedTrial failed : judge.failedTrials()) {
            w.writeStartElement("failed-trial");
            w.writeAttribute("trial", Integer.toString(failed.trial()));
            w.writeAttribute("input-index", Integer.toString(failed.inputIndex()));
            w.writeStartElement("reasoning");
            w.writeCharacters(failed.reasoning());
            w.writeEndElement();
            w.writeEndElement();
        }
        for (var check : judge.choiceChecks()) {
            w.writeStartElement("choice-check");
            w.writeAttribute("check-index", Integer.toString(check.checkIndex()));
            w.writeAttribute("total", Integer.toString(check.total()));
            for (var count : check.counts().entrySet()) {
                w.writeEmptyElement("count");
                w.writeAttribute("cause", count.getKey());
                w.writeAttribute("trials", count.getValue().toString());
            }
            for (var example : check.examples()) {
                w.writeStartElement("example");
                w.writeAttribute("trial", Integer.toString(example.trial()));
                w.writeAttribute("input-index", Integer.toString(example.inputIndex()));
                if (example.label() == null) {
                    w.writeStartElement("undecided");
                    w.writeCharacters(example.cause());
                    w.writeEndElement();
                } else {
                    w.writeEmptyElement("selected");
                    w.writeAttribute("label", example.label());
                    w.writeAttribute("probability", example.probability().toPlainString());
                }
                w.writeEndElement();
            }
            w.writeEndElement();
        }
        w.writeEndElement();
    }

    private void writeIdentity(XMLStreamWriter w, TestIdentity id) throws XMLStreamException {
        w.writeStartElement("identity");
        // verdict-XML: use-case-id is required. Map from serviceContractId if present, else className.
        String serviceContractId = id.serviceContractId().orElse(id.className());
        w.writeAttribute("use-case-id", serviceContractId);
        w.writeAttribute("test-name", id.methodName());
        w.writeEndElement();
    }

    private void writeExecution(XMLStreamWriter w, ExecutionSummary exec) throws XMLStreamException {
        w.writeStartElement("execution");
        w.writeAttribute("planned-samples", Integer.toString(exec.plannedSamples()));
        w.writeAttribute("samples-executed", Integer.toString(exec.samplesExecuted()));
        w.writeAttribute("successes", Integer.toString(exec.successes()));
        w.writeAttribute("failures", Integer.toString(exec.failures()));
        w.writeAttribute("elapsed-ms", Long.toString(exec.elapsedMs()));
        w.writeAttribute("intent", exec.intent().name());
        w.writeAttribute("confidence", formatDouble(exec.resolvedConfidence()));
        if (exec.warmup() > 0) {
            w.writeAttribute("warmup", Integer.toString(exec.warmup()));
        }
        w.writeEndElement();
    }

    private void writeFunctional(XMLStreamWriter w, FunctionalDimension func) throws XMLStreamException {
        w.writeStartElement("functional");
        w.writeAttribute("successes", Integer.toString(func.successes()));
        w.writeAttribute("failures", Integer.toString(func.failures()));
        w.writeAttribute("pass-rate", formatRate(func.passRate()));
        w.writeEndElement();
    }

    private void writeLatency(XMLStreamWriter w, LatencyDimension lat) throws XMLStreamException {
        if (lat.skipped()) {
            return; // the verdict-XML standard omits latency when not applicable
        }
        w.writeStartElement("latency");
        w.writeAttribute("successful-samples", Integer.toString(lat.successfulSamples()));
        if (lat.verdict().isPresent()) {
            w.writeAttribute("verdict", lat.verdict().get().name());
            w.writeAttribute("mode", lat.mode().orElseThrow().label());
        }

        // Observed percentiles
        w.writeStartElement("observed");
        writePercentileObserved(w, "p50", lat.p50Ms());
        writePercentileObserved(w, "p90", lat.p90Ms());
        writePercentileObserved(w, "p95", lat.p95Ms());
        writePercentileObserved(w, "p99", lat.p99Ms());
        w.writeEndElement();

        if (!lat.evaluations().isEmpty()) {
            w.writeStartElement("evaluations");
            for (LatencyEvaluation e : lat.evaluations()) {
                writeEvaluation(w, e);
            }
            w.writeEndElement();
        }

        w.writeEndElement();
    }

    /**
     * One latency constraint, with its rule's outcome; whether that
     * outcome binds is the latency dimension's mode, never the
     * evaluation's. A saturated baseline-derived constraint carries no
     * threshold and no baseline rank: there is no threshold, and none is
     * manufactured.
     */
    private void writeEvaluation(XMLStreamWriter w, LatencyEvaluation e) throws XMLStreamException {
        w.writeStartElement("evaluation");
        w.writeAttribute("percentile", e.percentile());
        if (e.observedMs().isPresent()) {
            w.writeAttribute("observed-ms", Long.toString(e.observedMs().getAsLong()));
        }
        if (e.thresholdMs().isPresent()) {
            w.writeAttribute("threshold-ms", Long.toString(e.thresholdMs().getAsLong()));
        }
        w.writeAttribute("provenance", e.provenance().label());
        w.writeAttribute("status", e.status().name());
        if (e.baselineConfidence().isPresent()) {
            w.writeAttribute("baseline-confidence", formatDouble(e.baselineConfidence().getAsDouble()));
        }
        if (e.baselineRank().isPresent()) {
            w.writeAttribute("baseline-rank", Integer.toString(e.baselineRank().getAsInt()));
        }
        if (e.baselineN().isPresent()) {
            w.writeAttribute("baseline-n", Integer.toString(e.baselineN().getAsInt()));
        }
        w.writeAttribute("decision-rule", e.decisionRule().id());
        w.writeAttribute("decision-rule-version", Integer.toString(e.decisionRule().version()));
        if (e.withinThreshold().isPresent()) {
            w.writeAttribute("within-threshold", Integer.toString(e.withinThreshold().getAsInt()));
        }
        if (e.requiredWithin().isPresent()) {
            w.writeAttribute("required-within", Integer.toString(e.requiredWithin().getAsInt()));
        }
        w.writeEndElement();
    }

    private void writePercentileObserved(XMLStreamWriter w, String label, long valueMs) throws XMLStreamException {
        w.writeStartElement("percentile");
        w.writeAttribute("label", label);
        w.writeAttribute("value-ms", Long.toString(valueMs));
        w.writeEndElement();
    }

    private void writeStatistics(XMLStreamWriter w, ProbabilisticTestVerdict v) throws XMLStreamException {
        if (!v.hasInferentialCriterion() || describedRowHasUndecidedTrials(v)) {
            // <statistics> describes inferential criteria only, and never
            // one whose undecided trials leave no single count to describe.
            return;
        }
        StatisticalAnalysis stats = v.statistics();
        w.writeStartElement("statistics");
        w.writeAttribute("confidence-level", formatDouble(stats.confidenceLevel()));
        w.writeAttribute("standard-error", formatDouble(stats.standardError()));
        w.writeAttribute("wilson-lower", formatDouble(stats.wilsonLower()));
        w.writeAttribute("threshold", formatRate(v.execution().minPassRate()));
        String thresholdOrigin = v.provenance()
                .map(SpecProvenance::thresholdOriginName)
                .orElse("UNSPECIFIED");
        w.writeAttribute("threshold-origin", thresholdOrigin);
        stats.regression().ifPresent(r -> {
            r.sizeAtAssumedCommonRate().ifPresent(x ->
                    writeAttributeUnchecked(w, "size-at-assumed-common-rate", formatDouble(x)));
            if (r.designAlternativeRate().isPresent()) {
                writeAttributeUnchecked(w, "design-alternative-rate",
                        formatDouble(r.designAlternativeRate().getAsDouble()));
                r.designPower().ifPresent(x ->
                        writeAttributeUnchecked(w, "design-power", formatDouble(x)));
                r.resolvedTestPower().ifPresent(x ->
                        writeAttributeUnchecked(w, "resolved-test-power", formatDouble(x)));
            }
        });
        w.writeEndElement();
    }

    private static boolean describedRowHasUndecidedTrials(ProbabilisticTestVerdict v) {
        return v.perCriterion()
                .flatMap(PerCriterionStructure::firstInferential)
                .filter(row -> row.undecided() > 0)
                .isPresent();
    }

    private void writeBaseline(XMLStreamWriter w, BaselineSummary b) throws XMLStreamException {
        w.writeStartElement("baseline");
        w.writeAttribute("source-file", b.sourceFile());
        w.writeAttribute("generated-at", b.generatedAt().toString());
        w.writeAttribute("samples", Integer.toString(b.baselineSamples()));
        w.writeAttribute("baseline-rate", formatRate(b.baselineRate()));
        w.writeAttribute("derived-threshold", formatRate(b.derivedThreshold()));
        w.writeEndElement();
    }

    private void writeCovariates(XMLStreamWriter w, CovariateStatus cov) throws XMLStreamException {
        w.writeStartElement("covariates");
        w.writeAttribute("aligned", Boolean.toString(cov.aligned()));
        for (Misalignment m : cov.misalignments()) {
            w.writeStartElement("misalignment");
            w.writeAttribute("key", m.covariateKey());
            w.writeAttribute("baseline-value", m.baselineValue());
            w.writeAttribute("observed-value", m.testValue());
            w.writeEndElement();
        }
        w.writeEndElement();
    }

    private void writeCost(XMLStreamWriter w, ProbabilisticTestVerdict v) throws XMLStreamException {
        CostSummary cost = v.cost();
        ExecutionSummary exec = v.execution();
        w.writeStartElement("cost");
        w.writeAttribute("total-time-ms", Long.toString(exec.elapsedMs()));
        w.writeAttribute("total-tokens", Long.toString(cost.methodTokensConsumed()));
        long avgTimeMs = exec.samplesExecuted() > 0
                ? exec.elapsedMs() / exec.samplesExecuted() : 0;
        w.writeAttribute("avg-time-per-sample-ms", Long.toString(avgTimeMs));
        long avgTokens = exec.samplesExecuted() > 0
                ? cost.methodTokensConsumed() / exec.samplesExecuted() : 0;
        w.writeAttribute("avg-tokens-per-sample", Long.toString(avgTokens));
        var activities = v.perCriterion().stream().flatMap(pc -> pc.criteria().stream())
                .flatMap(row -> row.judges().stream());
        for (var row : org.mavai.punit.api.spec.JudgeTokenRows.from(activities)) {
            w.writeStartElement("tokens");
            for (var field : row.entrySet()) {
                w.writeAttribute(field.getKey(), field.getValue().toString());
            }
            w.writeEndElement();
        }
        w.writeEndElement();
    }

    private void writeProvenance(XMLStreamWriter w, SpecProvenance prov) throws XMLStreamException {
        w.writeStartElement("provenance");
        w.writeAttribute("origin", prov.thresholdOriginName());
        if (prov.contractRef() != null) {
            w.writeAttribute("contract-ref", prov.contractRef());
        }
        if (prov.specFilename() != null) {
            w.writeAttribute("spec-filename", prov.specFilename());
        }
        prov.expiration().ifPresent(e -> writeExpirationUnchecked(w, e));
        w.writeEndElement();
    }

    private void writeExpiration(XMLStreamWriter w, ExpirationInfo info) throws XMLStreamException {
        w.writeStartElement("expiration");
        w.writeAttribute("status", expirationStatusName(info.status()));
        info.expiresAt().ifPresent(t -> writeAttributeUnchecked(w, "expires-at", t.toString()));
        w.writeAttribute("requires-warning", Boolean.toString(info.status().requiresWarning()));
        w.writeEndElement();
    }

    private void writePacing(XMLStreamWriter w, PacingSummary p) throws XMLStreamException {
        w.writeStartElement("pacing");
        w.writeAttribute("max-rps", formatDouble(p.maxRequestsPerSecond()));
        w.writeAttribute("max-rpm", formatDouble(p.maxRequestsPerMinute()));
        w.writeAttribute("max-concurrent", Integer.toString(p.maxConcurrentRequests()));
        w.writeAttribute("effective-min-delay-ms", Long.toString(p.effectiveMinDelayMs()));
        w.writeAttribute("effective-concurrency", Integer.toString(p.effectiveConcurrency()));
        w.writeAttribute("effective-rps", formatDouble(p.effectiveRps()));
        w.writeEndElement();
    }

    private void writeEnvironment(XMLStreamWriter w, Map<String, String> metadata) throws XMLStreamException {
        if (metadata == null || metadata.isEmpty()) {
            return;
        }
        w.writeStartElement("environment");
        for (Map.Entry<String, String> entry : metadata.entrySet()) {
            w.writeStartElement("entry");
            w.writeAttribute("key", entry.getKey());
            w.writeAttribute("value", entry.getValue());
            w.writeEndElement();
        }
        w.writeEndElement();
    }

    /**
     * Emits {@code <postcondition-failures>} per the verdict-1.0 schema. Iteration
     * order of the map is preserved so clauses appear in the order the
     * contract declared them (the typed pipeline delivers a
     * {@link java.util.LinkedHashMap}). The writer emits whatever exemplars
     * the producer retained — the engine caps the list at three per clause.
     */
    private void writePostconditionFailures(XMLStreamWriter w, Map<String, FailureCount> byClause)
            throws XMLStreamException {
        if (byClause == null || byClause.isEmpty()) {
            return;
        }
        w.writeStartElement("postcondition-failures");
        for (Map.Entry<String, FailureCount> entry : byClause.entrySet()) {
            FailureCount bucket = entry.getValue();
            w.writeStartElement("clause");
            w.writeAttribute("description", entry.getKey());
            w.writeAttribute("count", Integer.toString(bucket.count()));
            for (FailureExemplar ex : bucket.exemplars()) {
                w.writeStartElement("exemplar");
                w.writeAttribute("input", ex.input());
                w.writeAttribute("reason", ex.reason());
                w.writeEndElement();
            }
            w.writeEndElement();
        }
        w.writeEndElement();
    }

    private void writeTermination(XMLStreamWriter w, Termination term) throws XMLStreamException {
        w.writeStartElement("termination");
        w.writeAttribute("reason", mapTerminationReason(term.reason()));
        term.details().ifPresent(d -> writeAttributeUnchecked(w, "detail", d));
        w.writeEndElement();
    }

    private void writeWarnings(XMLStreamWriter w, StatisticalAnalysis stats) throws XMLStreamException {
        if (stats.caveats().isEmpty()) {
            return;
        }
        w.writeStartElement("warnings");
        for (String caveat : stats.caveats()) {
            w.writeStartElement("warning");
            w.writeAttribute("code", "CAVEAT");
            w.writeCharacters(caveat);
            w.writeEndElement();
        }
        w.writeEndElement();
    }

    private void writeVerdictElement(XMLStreamWriter w, ProbabilisticTestVerdict v) throws XMLStreamException {
        w.writeStartElement("verdict");
        w.writeAttribute("value", v.punitVerdict().orElseThrow().name());
        if (v.verdictReason() != null && !v.verdictReason().isEmpty()) {
            w.writeAttribute("reason", v.verdictReason());
        }
        if (v.decision().decisionRule().isPresent()) {
            DecisionRule rule = v.decision().decisionRule().get();
            w.writeAttribute("decision-rule", rule.id());
            w.writeAttribute("decision-rule-version", Integer.toString(rule.version()));
        }
        w.writeEndElement();
    }

    /**
     * Maps punit's termination reasons to verdict XML standard reasons.
     */
    private static String mapTerminationReason(TerminationReason reason) {
        return switch (reason) {
            case COMPLETED, MAX_ITERATIONS, NO_IMPROVEMENT,
                 SCORE_THRESHOLD_REACHED -> "COMPLETED";
            case IMPOSSIBILITY -> "FAILURE_INEVITABLE";
            case SUCCESS_GUARANTEED -> "SUCCESS_GUARANTEED";
            case METHOD_TIME_BUDGET_EXHAUSTED, CLASS_TIME_BUDGET_EXHAUSTED,
                 SUITE_TIME_BUDGET_EXHAUSTED,
                 OPTIMIZATION_TIME_BUDGET_EXHAUSTED -> "TIME_BUDGET_EXHAUSTED";
            case METHOD_TOKEN_BUDGET_EXHAUSTED, CLASS_TOKEN_BUDGET_EXHAUSTED,
                 SUITE_TOKEN_BUDGET_EXHAUSTED,
                 OPTIMIZATION_TOKEN_BUDGET_EXHAUSTED -> "TOKEN_BUDGET_EXHAUSTED";
            case MUTATION_FAILURE, SCORING_FAILURE -> "COMPLETED";
            case CONFIGURATION_REFUSED -> "CONFIGURATION_REFUSED";
            case JUDGE_DEFECT -> "JUDGE_DEFECT";
        };
    }

    // ── Formatting ───────────────────────────────────────────────────────

    private static String formatDouble(double value) {
        if (value == (long) value) {
            return Long.toString((long) value);
        }
        return Double.toString(value);
    }

    private static String formatRate(double value) {
        return String.format("%.4f", value);
    }

    // ── Unchecked wrappers (XMLStreamException → RuntimeException) ───────

    private static void writeAttributeUnchecked(XMLStreamWriter w, String name, String value) {
        try {
            w.writeAttribute(name, value);
        } catch (XMLStreamException e) {
            throw new XmlWriteException("Failed to write attribute: " + name, e);
        }
    }

    private void writeFunctionalUnchecked(XMLStreamWriter w, FunctionalDimension f) {
        try {
            writeFunctional(w, f);
        } catch (XMLStreamException e) {
            throw new XmlWriteException("Failed to write functional dimension", e);
        }
    }

    private void writeLatencyUnchecked(XMLStreamWriter w, LatencyDimension l) {
        try {
            writeLatency(w, l);
        } catch (XMLStreamException e) {
            throw new XmlWriteException("Failed to write latency dimension", e);
        }
    }

    private void writeProvenanceUnchecked(XMLStreamWriter w, SpecProvenance p) {
        try {
            writeProvenance(w, p);
        } catch (XMLStreamException e) {
            throw new XmlWriteException("Failed to write provenance", e);
        }
    }

    private void writeBaselineUnchecked(XMLStreamWriter w, BaselineSummary b) {
        try {
            writeBaseline(w, b);
        } catch (XMLStreamException e) {
            throw new XmlWriteException("Failed to write baseline", e);
        }
    }

    private void writeExpirationUnchecked(XMLStreamWriter w, ExpirationInfo e) {
        try {
            writeExpiration(w, e);
        } catch (XMLStreamException ex) {
            throw new XmlWriteException("Failed to write expiration", ex);
        }
    }

    private void writePacingUnchecked(XMLStreamWriter w, PacingSummary p) {
        try {
            writePacing(w, p);
        } catch (XMLStreamException e) {
            throw new XmlWriteException("Failed to write pacing", e);
        }
    }

    // ── ExpirationStatus mapping ─────────────────────────────────────────

    private static String expirationStatusName(ExpirationStatus status) {
        return switch (status) {
            case ExpirationStatus.NoExpiration n -> "NO_EXPIRATION";
            case ExpirationStatus.Valid v -> "VALID";
            case ExpirationStatus.ExpiringSoon s -> "EXPIRING_SOON";
            case ExpirationStatus.ExpiringImminently i -> "EXPIRING_IMMINENTLY";
            case ExpirationStatus.Expired e -> "EXPIRED";
        };
    }
}
