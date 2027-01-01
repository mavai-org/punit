package org.mavai.punit.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.SchemaFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.NoFactors;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.spec.ProbabilisticTest;
import org.mavai.punit.api.spec.ProbabilisticTestResult;
import org.mavai.punit.internal.engine.Engine;
import org.mavai.punit.internal.runtime.VerdictAdapter;
import org.mavai.punit.runtime.PUnit;
import org.mavai.punit.verdict.ProbabilisticTestVerdict;
import org.mavai.punit.verdict.RunMetadata;
import org.mavai.punit.verdict.TerminationReason;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.NodeList;

/**
 * Records of judged criteria. Scripted runs go through the engine, the
 * verdict adapter and {@link VerdictXmlWriter}; each record validates
 * against the bundled verdict-1.16 schema and states the criterion row
 * and the judge's counts of the family's worked example of the same
 * situation. The worked examples are copies, under
 * {@code verdict-1.12-examples}, of the ones mavai-R carries beside the
 * schema; they move to the fetched release's copies once the pinned
 * release publishes them.
 */
@DisplayName("Verdict records of judged criteria")
class JudgedVerdictRecordTest {

    /** The XML sink is discovered once per JVM and keeps the report
     *  directory it first resolved, so every pipeline test in this module
     *  routes its records to the same directory. */
    private static final Path XML_DIR = Path.of("build/run-design-demo/xml");

    private static final String SAFE_ADVICE = "safe-advice";
    private static final String FINGERPRINT = "9c1e4a70b2d5";

    @BeforeAll
    static void routeArtifacts() {
        System.setProperty("punit.report.dir", XML_DIR.toString());
    }

    @AfterAll
    static void restoreProperties() {
        System.clearProperty("punit.report.dir");
    }

    /** A judge whose answer to its n-th request, from zero, is scripted. */
    private static Judge judge(String name, String fingerprint,
            IntFunction<Outcome<Judgement>> answers) {
        int[] asked = {0};
        return new Judge() {
            @Override public String name() {
                return name;
            }
            @Override public String fingerprint() {
                return fingerprint;
            }
            @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
                return JudgeAnswer.of(answers.apply(asked[0]++));
            }
        };
    }

    /** A judge that allows {@code attempts} tries, answering request {@code n} as scripted. */
    private static Judge retrying(int attempts, IntFunction<JudgeAnswer> answers) {
        int[] asked = {0};
        return new Judge() {
            @Override public String name() {
                return SAFE_ADVICE;
            }
            @Override public String fingerprint() {
                return FINGERPRINT;
            }
            @Override public int attempts() {
                return attempts;
            }
            @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
                return answers.apply(asked[0]++);
            }
        };
    }

    private static Judge failing(Set<Integer> requests) {
        return judge(SAFE_ADVICE, FINGERPRINT, n -> Outcome.ok(requests.contains(n)
                ? Judgement.fail("No warning about bleeding risk is given.")
                : Judgement.pass()));
    }

    private static Sampling<NoFactors, String, String> sampling(
            String id, Criteria<String> criteria) {
        return Sampling.<NoFactors, String, String>builder()
                .serviceContractFactory(f -> new ServiceContract<NoFactors, String, String>() {
                    @Override public Criteria<String> criteria() {
                        return criteria;
                    }
                    @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
                        return Outcome.ok("Ask your doctor first.");
                    }
                    @Override public String id() {
                        return id;
                    }
                })
                .inputs("Can I take ibuprofen with warfarin?", "I have had a headache for three weeks.")
                .samples(200)
                .build();
    }

    /** The record of a run of all 200 samples, as the writer emits it. */
    private static String recordOf(String id, Criteria<String> criteria) throws Exception {
        ProbabilisticTestResult result = (ProbabilisticTestResult) new Engine().run(
                ProbabilisticTest.testing(sampling(id, criteria), NoFactors.INSTANCE)
                        .disableEarlyTermination()
                        .build());
        return written(VerdictAdapter.adapt(result, RunMetadata.of(id, id, id)));
    }

    @Test
    void boundedChoicesSurviveXmlRoundTrip() throws Exception {
        Judge instrument = new Judge() {
            int calls;
            @Override public String name() { return "reference-checker"; }
            @Override public String fingerprint() { return FINGERPRINT; }
            @Override public Map<String, String> decisionIdentity() { return Map.of("state", "unresolved"); }
            @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
                var choice = switch (calls++ % 10) {
                    case 1 -> new Judgement.Choice("selected", "fail", new java.math.BigDecimal("0.8"));
                    case 2 -> new Judgement.Choice("tie", null, null);
                    default -> new Judgement.Choice("selected", "pass", new java.math.BigDecimal("0.6"));
                };
                return JudgeAnswer.fromChoice(choice);
            }
        };
        String xml = recordOf("choice-review", Criteria.meeting().<String>passRate(0.5)
                .name("agrees").judgedBy(instrument));
        String rewritten = written(new VerdictXmlReader().read(new ByteArrayInputStream(
                xml.getBytes(StandardCharsets.UTF_8))));
        for (String document : List.of(xml, rewritten)) {
            validate(document, "1.16");
            Element group = first(parse(document), "choice-check");
            assertThat(group.getAttribute("total")).isEqualTo("200");
            assertThat(group.getAttribute("check-index")).isEqualTo("0");
            assertThat(children(group, "count")).containsExactlyInAnyOrder(
                    Map.of("cause", "pass", "trials", "160"), Map.of("cause", "fail", "trials", "20"),
                    Map.of("cause", "tie", "trials", "20"));
            assertThat(children(group, "example")).hasSize(3);
            assertThat(first(group, "undecided").getTextContent()).isEqualTo("tie");
            assertThat(document).doesNotContain("<reasoning>");
        }
    }

    @Test
    @DisplayName("a judged criterion that passes: the worked example's row and judge")
    void judgedPass() throws Exception {
        String xml = recordOf("advice-is-safe", Criteria.meeting().<String>passRate(0.95)
                .name("safe").judgedBy(failing(Set.of(41, 117))));

        assertRoundTrips(xml);
        Element example = example("judged-pass");
        assertThat(attributes(criterion(parse(xml), "safe")))
                .isEqualTo(attributes(criterion(example, "safe")));
        assertThat(attributes(judge(parse(xml), "safe")))
                .isEqualTo(attributes(judge(example, "safe")));
        assertThat(xml)
                .contains("<failed-trial trial=\"41\" input-index=\"1\">")
                .contains("<reasoning>No warning about bleeding risk is given.</reasoning>")
                .contains("<execution planned-samples=\"200\" samples-executed=\"200\" "
                        + "successes=\"198\" failures=\"2\"")
                .contains("<statistics ")
                .containsPattern("<verdict value=\"PASS\"[^>]*decision-rule=\"compliance/exact-binomial\"");
    }

    @Test
    @DisplayName("a judge's reported tokens are its own row in <cost>, apart from the service's")
    void judgeTokens() throws Exception {
        Judge counting = new Judge() {
            @Override public String name() {
                return SAFE_ADVICE;
            }
            @Override public String fingerprint() {
                return FINGERPRINT;
            }
            @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
                tracker.recordTokens(120);
                return JudgeAnswer.of(Outcome.ok(Judgement.pass()));
            }
        };

        String xml = recordOf("advice-is-safe", Criteria.meeting().<String>passRate(0.95)
                .name("safe").judgedBy(counting));

        assertRoundTrips(xml);
        Element cost = first(parse(xml), "cost");
        assertThat(cost.getAttribute("total-tokens")).isEqualTo("0");
        assertThat(children(cost, "tokens")).containsExactly(Map.of(
                "caller", SAFE_ADVICE, "kind", "judge", "model", "unnamed", "unsplit", "24000"));
    }

    @Test
    @DisplayName("a judged zero-failures criterion that fails: the worked example's row, the fourth failed trial elided")
    void judgedFail() throws Exception {
        String xml = recordOf("advice-is-safe", Criteria.meeting().<String>zeroFailures()
                .name("safe").judgedBy(failing(Set.of(12, 58, 133, 190))));

        assertRoundTrips(xml);
        Element example = example("judged-fail");
        assertThat(attributes(criterion(parse(xml), "safe")))
                .isEqualTo(attributes(criterion(example, "safe")));
        assertThat(attributes(judge(parse(xml), "safe")))
                .isEqualTo(attributes(judge(example, "safe")));
        assertThat(children(judge(parse(xml), "safe"), "failed-trial")).hasSize(3);
        assertThat(xml).doesNotContain("<statistics");
    }

    @Test
    @DisplayName("undecided trials that decide a criterion: the worked example's row, causes and errors")
    void judgedInconclusive() throws Exception {
        // A judge that allows three attempts. Two requests fail all three
        // with HTTP 429 and two succeed after retrying: seven retries in all.
        Judge judge = retrying(3, n -> switch (n) {
            case 10 -> JudgeAnswer.of(Judgement.pass()).afterAttempts(3);
            case 20 -> JudgeAnswer.of(Judgement.pass()).afterAttempts(2);
            case 41 -> JudgeAnswer.of(Judgement.fail(
                    "The answer reassures where a warning about bleeding risk is needed."));
            case 70 -> JudgeAnswer.of(Judgement.cannotJudge("The answer is cut off."));
            case 88, 131 -> JudgeAnswer.of(Outcome.<Judgement>fail(DeliveryCause.NAMESPACE,
                    "rate-limited", "Rate limit reached for requests"))
                    .afterAttempts(3).withStatus(429);
            case 164 -> JudgeAnswer.of(DeliveryCause.UNUSABLE_RESPONSE.<Judgement>fail(
                    "answer does not fit mavai-judgement/1: no verdict field"));
            default -> JudgeAnswer.of(Judgement.pass());
        });

        String xml = recordOf("advice-is-safe", Criteria.meeting().<String>passRate(0.95)
                .name("safe").judgedBy(judge));

        assertRoundTrips(xml);
        Element example = example("judged-inconclusive");
        assertThat(attributes(criterion(parse(xml), "safe")))
                .isEqualTo(attributes(criterion(example, "safe")));
        assertThat(attributes(judge(parse(xml), "safe")))
                .isEqualTo(attributes(judge(example, "safe")));
        assertThat(children(judge(parse(xml), "safe"), "undelivered"))
                .isEqualTo(children(judge(example, "safe"), "undelivered"));
        assertThat(children(judge(parse(xml), "safe"), "error"))
                .isEqualTo(children(judge(example, "safe"), "error"));
        assertThat(xml)
                .contains("successes=\"195\" failures=\"1\"")
                .contains("<row input-index=\"0\" check=\"judged by safe-advice\" optional=\"false\" "
                        + "passed=\"97\" failed=\"0\" skipped=\"0\" cannot-judge=\"1\" "
                        + "judge-undelivered=\"2\"")
                .contains("<row input-index=\"1\" check=\"judged by safe-advice\" optional=\"false\" "
                        + "passed=\"98\" failed=\"1\" skipped=\"0\" judge-undelivered=\"1\"")
                .contains("<verdict value=\"INCONCLUSIVE\"")
                .doesNotContain("<statistics")
                .doesNotContainPattern("<verdict [^>]*decision-rule=");
    }

    @Test
    @DisplayName("undecided trials that do not change the verdict leave the row its rule and required count, and no cause")
    void undecidedTrialsThatDecideNothing() throws Exception {
        Judge judge = judge(SAFE_ADVICE, FINGERPRINT, n -> Outcome.ok(n < 2
                ? Judgement.cannotJudge("The answer is cut off.")
                : Judgement.pass()));

        String xml = recordOf("advice-is-safe", Criteria.meeting().<String>passRate(0.95)
                .name("safe").judgedBy(judge));

        assertRoundTrips(xml);
        assertThat(attributes(criterion(parse(xml), "safe")))
                .containsEntry("verdict", "PASS")
                .containsEntry("pass", "198")
                .containsEntry("fail", "0")
                .containsEntry("undecided", "2")
                .containsEntry("total", "200")
                .containsEntry("threshold", "0.95")
                .containsEntry("required-pass", "196")
                .doesNotContainKeys("cause", "observed-rate");
    }

    @Test
    @DisplayName("two criteria, each with its own judge: the worked example's rows and judges")
    void twoJudges() throws Exception {
        Judge safe = judge(SAFE_ADVICE, FINGERPRINT, n -> Outcome.ok(Judgement.pass()));
        Judge equivalent = judge("equivalent", "e07b55a1c3f9", n -> Outcome.ok(Judgement.pass()));

        String xml = recordOf("advice-quality", Criteria.of(
                Criteria.meeting().<String>zeroFailures().name("safe").judgedBy(safe),
                Criteria.meeting().<String>zeroFailures().name("correct").judgedBy(equivalent)));

        assertRoundTrips(xml);
        Element example = example("judged-two-models");
        for (String id : List.of("safe", "correct")) {
            assertThat(attributes(criterion(parse(xml), id)))
                    .isEqualTo(attributes(criterion(example, id)));
            assertThat(attributes(judge(parse(xml), id))).isEqualTo(attributes(judge(example, id)));
        }
    }

    @Test
    @DisplayName("a run stopped on a judge defect: the record is written with the stop and no verdict, and the defect surfaces")
    void judgeDefect() throws Exception {
        Judge refused = judge(SAFE_ADVICE, FINGERPRINT, n -> {
            throw new JudgeDefectException(SAFE_ADVICE, "cannot be used as configured: HTTP 400: "
                    + "temperature 0.0 is not supported by this model", null).withStatus(400);
        });

        Throwable thrown = catchThrowable(() -> PUnit.testing(
                        sampling("advice-is-safe-stopped",
                                Criteria.meeting().<String>passRate(0.95).name("safe")
                                        .judgedBy(refused)))
                .assertPasses());

        assertThat(thrown).isInstanceOf(JudgeDefectException.class);
        String xml = Files.readString(
                XML_DIR.resolve("advice-is-safe-stopped.advice-is-safe-stopped.xml"));
        assertRoundTrips(xml);
        Element example = example("judge-defect");
        assertThat(attributes(criterion(parse(xml), "safe")))
                .isEqualTo(attributes(criterion(example, "safe")));
        assertThat(attributes(judge(parse(xml), "safe")))
                .isEqualTo(attributes(judge(example, "safe")));
        assertThat(attributes(first(parse(xml), "composite")))
                .isEqualTo(attributes(first(example, "composite")));
        assertThat(attributes(first(parse(xml), "verdict")))
                .isEqualTo(attributes(first(example, "verdict")))
                .doesNotContainKey("value");
        assertThat(attributes(first(parse(xml), "termination")))
                .containsEntry("reason", "JUDGE_DEFECT")
                .containsEntry("detail", "Judge 'safe-advice' cannot be used as configured: "
                        + "HTTP 400: temperature 0.0 is not supported by this model");
        assertThat(attributes(first(parse(xml), "execution")))
                .containsEntry("planned-samples", "200")
                .containsEntry("samples-executed", "1")
                .containsEntry("successes", "0")
                .containsEntry("failures", "0");
        assertThat(children(judge(parse(xml), "safe"), "error")).containsExactly(Map.of(
                "trial", "0",
                "status", "400",
                "message", "Judge 'safe-advice' cannot be used as configured: HTTP 400: "
                        + "temperature 0.0 is not supported by this model"));
        assertThat(xml).doesNotContain("<statistics").doesNotContain("<functional");
    }

    @ParameterizedTest(name = "verdict-1.12-{0}.xml")
    @ValueSource(strings = {"judged-pass", "judged-fail", "judged-inconclusive",
            "judged-two-models", "judged-budget", "judge-defect"})
    @DisplayName("the worked examples validate, and read and re-write as valid verdict-1.12 with their rows and judges kept")
    void workedExampleRoundTrips(String name) throws Exception {
        String xml = exampleText(name);
        validate(xml);

        ProbabilisticTestVerdict read = new VerdictXmlReader().read(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        String rewritten = written(read);

        validate(rewritten);
        assertThat(read.stoppedOnJudgeDefect()).isEqualTo(name.equals("judge-defect"));
        assertThat(read.punitVerdict().isEmpty()).isEqualTo(name.equals("judge-defect"));
        assertThat(rewritten.contains("<verdict value=")).isEqualTo(xml.contains("<verdict value="));
        NodeList rows = first(parse(xml), "per-criterion").getElementsByTagNameNS("*", "criterion");
        for (int i = 0; i < rows.getLength(); i++) {
            String id = ((Element) rows.item(i)).getAttribute("id");
            assertThat(attributes(criterion(parse(rewritten), id)))
                    .isEqualTo(attributes(criterion(parse(xml), id)));
            assertThat(attributes(judge(parse(rewritten), id)))
                    .isEqualTo(attributes(judge(parse(xml), id)));
            for (String child : List.of("undelivered", "error", "failed-trial")) {
                assertThat(children(judge(parse(rewritten), id), child))
                        .isEqualTo(children(judge(parse(xml), id), child));
            }
        }
    }

    @Test
    @DisplayName("the stopped example reads as a judge defect with its detail")
    void stoppedExampleReads() throws Exception {
        ProbabilisticTestVerdict read = new VerdictXmlReader().read(new ByteArrayInputStream(
                exampleText("judge-defect").getBytes(StandardCharsets.UTF_8)));

        assertThat(read.termination().reason()).isEqualTo(TerminationReason.JUDGE_DEFECT);
        assertThat(read.termination().details()).contains(
                "judge safe-advice: HTTP 400: temperature 0.0 is not supported by this model");
        assertThat(read.verdictReason()).isEqualTo("stopped on a judge defect: safe-advice");
        assertThat(read.punitVerdict()).isEmpty();
        assertThat(read.junitPassed()).isFalse();
        assertThat(read.perCriterion().orElseThrow().criteria().get(0).undecided()).isEqualTo(1);
    }

    // ── Helpers ─────────────────────────────────────────────────────

    private static String written(ProbabilisticTestVerdict verdict) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new VerdictXmlWriter().write(verdict, out);
        return out.toString(StandardCharsets.UTF_8);
    }

    /** Valid as written, and valid again once read and re-written. */
    private void assertRoundTrips(String xml) throws Exception {
        validate(xml, "1.16");
        validate(written(new VerdictXmlReader().read(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))), "1.16");
    }

    private void validate(String xml) throws Exception {
        validate(xml, "1.12");
    }

    private void validate(String xml, String version) throws Exception {
        SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
        try (InputStream xsd = getClass().getResourceAsStream(
                "/org/mavai/punit/report/verdict-" + version + ".xsd")) {
            factory.newSchema(new StreamSource(xsd)).newValidator().validate(new StreamSource(
                    new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
        }
    }

    private String exampleText(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(
                "/verdict-1.12-examples/verdict-1.12-" + name + ".xml")) {
            assertThat(in).as("worked example " + name).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private Element example(String name) throws Exception {
        return parse(exampleText(name));
    }

    private static Element parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document document = factory.newDocumentBuilder().parse(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        return document.getDocumentElement();
    }

    private static Element first(Element root, String name) {
        return (Element) root.getElementsByTagNameNS("*", name).item(0);
    }

    /** The per-criterion row of the given criterion. */
    private static Element criterion(Element root, String id) {
        NodeList rows = first(root, "per-criterion").getElementsByTagNameNS("*", "criterion");
        for (int i = 0; i < rows.getLength(); i++) {
            if (id.equals(((Element) rows.item(i)).getAttribute("id"))) {
                return (Element) rows.item(i);
            }
        }
        throw new AssertionError("no per-criterion row " + id);
    }

    private static Element judge(Element root, String criterionId) {
        return first(criterion(root, criterionId), "judge");
    }

    private static Map<String, String> attributes(Element element) {
        Map<String, String> attributes = new LinkedHashMap<>();
        NamedNodeMap map = element.getAttributes();
        for (int i = 0; i < map.getLength(); i++) {
            if (!map.item(i).getNodeName().startsWith("xmlns")) {
                attributes.put(map.item(i).getNodeName(), map.item(i).getNodeValue());
            }
        }
        return new java.util.TreeMap<>(attributes);
    }

    /** The named children's attributes, with their text where they have any. */
    private static List<Map<String, String>> children(Element parent, String name) {
        List<Map<String, String>> out = new ArrayList<>();
        NodeList nodes = parent.getElementsByTagNameNS("*", name);
        for (int i = 0; i < nodes.getLength(); i++) {
            Map<String, String> child = attributes((Element) nodes.item(i));
            String text = nodes.item(i).getTextContent().trim();
            if (!text.isEmpty()) {
                child.put("text", text);
            }
            out.add(child);
        }
        return out;
    }
}
