package org.mavai.punit.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.SchemaFactory;

import org.junit.jupiter.api.Test;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.NoFactors;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.judge.JudgementEvidence;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.spec.ExceptionPolicy;
import org.mavai.punit.api.spec.ProbabilisticTest;
import org.mavai.punit.api.spec.ProbabilisticTestResult;
import org.mavai.punit.internal.engine.Engine;
import org.mavai.punit.internal.engine.StoppedRunException;
import org.mavai.punit.internal.runtime.VerdictAdapter;
import org.mavai.punit.verdict.ProbabilisticTestVerdict;
import org.mavai.punit.verdict.RunMetadata;

class ServiceDeliveryXmlTest {
    private static ProbabilisticTestVerdict run(boolean mixed) {
        return run(mixed, mixed, true, false);
    }

    private static ProbabilisticTestVerdict run(boolean mixed, boolean exhausted, boolean classified, boolean stop) {
        Judge judge = new Judge() {
            int calls;
            @Override public String name() { return "reference-checker"; }
            @Override public String fingerprint() { return "9c1e4a70b2d5"; }
            @Override public Map<String, String> decisionIdentity() { return Map.of("state", "unresolved"); }
            @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
                if (stop) throw new IllegalStateException("broken judge");
                if (calls++ == 0) {
                    return JudgeAnswer.of(DeliveryCause.RATE_LIMITED.fail("judge unavailable"));
                }
                return JudgeAnswer.fromChoice(new Judgement.Choice("selected", "pass", new BigDecimal("0.6")));
            }
        };
        var sampling = Sampling.<NoFactors, String, String>builder()
                .serviceContractFactory(f -> new ServiceContract<NoFactors, String, String>() {
                    int calls;
                    @Override public Criteria<String> criteria() {
                        var agrees = Criteria.meeting().<String>passRate(0.5).name("agrees").judgedBy(judge);
                        return mixed ? Criteria.of(agrees, Criteria.meeting().<String>zeroFailures()
                                .name("present").satisfies("present", Outcome::ok)) : agrees;
                    }
                    @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
                        if (!exhausted) return Outcome.ok(input);
                        int trial = calls++;
                        if (!classified && trial < 3) return Outcome.fail("ordinary", "delivery failed");
                        return switch (trial) {
                            case 0, 1 -> DeliveryCause.CLIENT_DEADLINE.fail("secret-service-address");
                            case 2 -> DeliveryCause.SERVER_ERROR.fail("secret-service-address");
                            case 3 -> throw new IllegalStateException("service defect");
                            default -> Outcome.ok(input);
                        };
                    }
                    @Override public String id() { return "delivery"; }
                }).inputs("answer").samples(60).onException(ExceptionPolicy.FAIL_SAMPLE).build();
        var metadata = RunMetadata.of("delivery", "coverage", "service");
        try {
            var result = (ProbabilisticTestResult) new Engine().run(ProbabilisticTest
                    .testing(sampling, NoFactors.INSTANCE).disableEarlyTermination().build());
            return VerdictAdapter.adapt(result, metadata);
        } catch (StoppedRunException stopped) {
            if (!stop) throw stopped;
            return VerdictAdapter.adaptStopped(stopped.run(), metadata);
        }
    }

    private static String write(ProbabilisticTestVerdict verdict, VerdictXmlWriter writer) throws Exception {
        var out = new ByteArrayOutputStream();
        writer.write(verdict, out);
        return out.toString(StandardCharsets.UTF_8);
    }

    private static ProbabilisticTestVerdict read(String xml) {
        return new VerdictXmlReader().read(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void serviceAndChoiceEvidenceRoundTripThroughTheProductionWriter() throws Exception {
        for (boolean mixed : List.of(true, false)) {
            var verdict = run(mixed);
            var expected = mixed ? Map.of(DeliveryCause.CLIENT_DEADLINE, 2, DeliveryCause.SERVER_ERROR, 1)
                    : Map.<DeliveryCause, Integer>of();
            var writer = new VerdictXmlWriter();
            String xml = write(verdict, writer);
            assertThat(xml).contains("version=\"1.16\"", "<choice-check", "rate-limited", "<service-delivery");
            var dir = Files.createDirectories(Path.of("build/service-delivery"));
            var file = Files.writeString(dir.resolve(mixed ? "mixed.xml" : "zero.xml"), xml);
            var schema = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI)
                    .newSchema(VerdictXmlWriter.class.getResource("verdict-1.16.xsd"));
            schema.newValidator().validate(new StreamSource(file.toFile()));
            var parsed = read(xml);
            var rows = parsed.perCriterion().orElseThrow().criteria();
            assertThat(rows).hasSize(mixed ? 2 : 1).allSatisfy(row -> {
                assertThat(row.serviceDelivery().orElseThrow().undeliveredByCause()).isEqualTo(expected);
                assertThat(row.fail()).isEqualTo(mixed ? 4 : 0);
                assertThat(row.total()).isEqualTo(60);
            });
            var judged = rows.stream().filter(r -> r.criterionId().equals("agrees")).findFirst().orElseThrow();
            assertThat(judged.judges().getFirst().undeliveredByCause()).isEqualTo(Map.of(DeliveryCause.RATE_LIMITED, 1));
            assertThat(write(parsed, writer)).isEqualTo(xml);
        }
    }

    @Test
    void captureAndSinkFailurePreserveServiceCountsAndVerdict() throws Exception {
        var control = run(true);
        var policy = JudgementEvidence.Policy.metadataOnly();
        var capture = new JudgementEvidence(policy, event -> {});
        var captured = capture.get(() -> run(true));
        assertThat(capture.result().complete()).isTrue();
        assertThat(capture.result().summary().requests()).isEqualTo(56);
        assertThat(capture.result().summary().terminalSites()).isEqualTo(60);

        var broken = new JudgementEvidence(policy, event -> { throw new IllegalStateException("sink"); });
        var recovered = broken.get(() -> run(true));
        assertThat(broken.result().status()).isEqualTo(JudgementEvidence.Status.SINK_FAILED);
        for (var actual : List.of(captured, recovered)) {
            assertThat(actual.decision()).isEqualTo(control.decision());
            assertThat(actual.perCriterion()).isEqualTo(control.perCriterion());
            var xml = write(actual, new VerdictXmlWriter());
            assertThat(read(xml).perCriterion()).isEqualTo(read(write(control, new VerdictXmlWriter())).perCriterion());
        }
    }

    @Test
    void historicalChoiceRecordKeepsItsVersionAndUnknownCoverage() throws Exception {
        try (var input = getClass().getResourceAsStream("/published-interchange/verdict-1.15-museum-choice.xml")) {
            var verdict = new VerdictXmlReader().read(input);
            assertThat(verdict.perCriterion().orElseThrow().criteria()).isNotEmpty()
                    .allSatisfy(row -> assertThat(row.serviceDelivery()).isEmpty());
            assertThat(write(verdict, new VerdictXmlWriter()))
                    .contains("version=\"1.15\"", "<choice-check").doesNotContain("service-delivery");
        }
    }

    @Test
    void classificationDoesNotChangeSingleOrMultipleCriterionScoring() {
        for (boolean multiple : List.of(false, true)) {
            var ordinary = run(multiple, true, false, false);
            var classified = run(multiple, true, true, false);
            var expected = ordinary.perCriterion().orElseThrow();
            var actual = classified.perCriterion().orElseThrow();
            assertThat(actual.composite()).isEqualTo(expected.composite());
            assertThat(classified.decision()).isEqualTo(ordinary.decision());
            for (int i = 0; i < expected.criteria().size(); i++) {
                var row = actual.criteria().get(i);
                var control = expected.criteria().get(i);
                assertThat(row.serviceDelivery().orElseThrow().total()).isEqualTo(3);
                assertThat(control.serviceDelivery().orElseThrow().total()).isZero();
                assertThat(row.withServiceDelivery(control.serviceDelivery())).isEqualTo(control);
            }
        }
    }

    @Test
    void stoppedRunOnlyCountsExhaustedServiceTrialsBeforeJudgeDefect() throws Exception {
        var stopped = run(true, true, true, true);
        String xml = write(stopped, new VerdictXmlWriter());
        var verdict = read(xml);
        assertThat(verdict.stoppedOnJudgeDefect()).isTrue();
        assertThat(verdict.perCriterion().orElseThrow().criteria()).hasSize(2).allSatisfy(row -> {
            assertThat(row.fail()).isEqualTo(4);
            assertThat(row.serviceDelivery().orElseThrow().total()).isEqualTo(3);
        });
    }

    @Test
    void rejectsInvalidCountsAndMissingCoverage() throws Exception {
        String xml = write(run(true), new VerdictXmlWriter());
        String item = "<undelivered cause=\"client-deadline\" count=\"2\"/>";
        assertThat(xml).contains(item);
        assertThatThrownBy(() -> read(xml.replace("version=\"1.16\"", "version=\"1.15\"")))
                .isInstanceOf(XmlReadException.class);
        for (String replacement : List.of(item + item, item.replace("client-deadline", "other"),
                item.replace("2", "-1"), item.replace("2", "0"), item.replace("2", "61"))) {
            assertThatThrownBy(() -> read(xml.replace(item, replacement))).isInstanceOf(XmlReadException.class);
        }
        assertThatThrownBy(() -> read(xml.replaceAll("<service-delivery>.*?</service-delivery>", "")))
                .isInstanceOf(XmlReadException.class);
    }
}
