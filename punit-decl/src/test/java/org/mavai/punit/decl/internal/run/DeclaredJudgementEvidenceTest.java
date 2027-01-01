package org.mavai.punit.decl.internal.run;

import static java.util.stream.Collectors.groupingBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mavai.punit.api.judge.JudgementEvidence;
import org.mavai.punit.api.judge.JudgementEvidence.Disclosure;
import org.mavai.punit.api.judge.JudgementEvidence.Event;
import org.mavai.punit.api.judge.JudgementEvidence.Header;
import org.mavai.punit.api.judge.JudgementEvidence.Mode;
import org.mavai.punit.api.judge.JudgementEvidence.Policy;
import org.mavai.punit.api.judge.JudgementEvidence.Projection;
import org.mavai.punit.api.judge.JudgementEvidence.Site;
import org.mavai.punit.api.judge.JudgementEvidence.State;
import org.mavai.punit.runtime.PUnit;
import org.opentest4j.AssertionFailedError;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class DeclaredJudgementEvidenceTest {

    private static final class Events implements JudgementEvidence.Sink {
        final List<Header> headers = new ArrayList<>();
        final List<Event> events = new ArrayList<>();

        @Override public void onStart(Header header) { headers.add(header); }
        @Override public void onEvent(Event event) { events.add(event); }
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void equalInputsAndRepeatedJudgeAreDistinguishedInEveryMode(Mode mode, @TempDir Path directory)
            throws IOException {
        Path services = directory.resolve("services.yaml");
        Files.writeString(services, """
                format: mavai-services/1
                services:
                  echo-service:
                    type: echo-model
                    configuration: {prefix: "echo:"}
                    explorations:
                      - {prefix: "repeat:"}
                  mentions-aspirin:
                    type: scripted-judge
                    configuration: {pass-when: aspirin}
                """);
        var sink = new Events();
        var capture = new JudgementEvidence(Policy.metadataOnly(), sink);
        int samples = mode == Mode.TEST ? 30 : 4;
        int configurations = mode == Mode.EXPLORE ? 2 : 1;
        String property = mode == Mode.EXPLORE ? "punit.explorations.outputDir" : "punit.baseline.dir";
        String previous = System.setProperty(property, directory.resolve("output").toString());
        try {
            var contract = PUnit.declared("judgement-evidence").services(services);
            capture.run(() -> {
                switch (mode) {
                    case TEST -> contract.samples(samples).disableEarlyTermination().assertPasses();
                    case MEASURE -> contract.samples(samples).measure();
                    case EXPLORE -> contract.samplesPerConfig(samples).explore();
                }
            });
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }

        assertThat(capture.result().complete()).as("%s", capture.result()).isTrue();
        var summary = capture.result().summary();
        assertThat(sink.headers).containsExactly(new Header(summary.runId(), mode));
        assertThat(summary.configurations()).isEqualTo(configurations);
        assertThat(summary.startedTrials()).isEqualTo(configurations * samples);
        assertThat(summary.requests()).isEqualTo(2L * configurations * samples);
        assertThat(summary.terminalSites()).isEqualTo(summary.requests());
        String fingerprint = Integer.toHexString(Map.of("pass-when", "aspirin").hashCode());
        var bySite = sink.events.stream().collect(groupingBy(Event::site));
        assertThat(bySite).hasSize(configurations * samples * 2);
        for (int point = 0; point < configurations; point++) {
            for (int trial = 0; trial < samples; trial++) {
                for (int slot = 0; slot < 2; slot++) {
                    var site = new Site(summary.runId(), point, trial, trial % 2, "on-topic", slot,
                            "mentions-aspirin", fingerprint, false);
                    assertThat(bySite.get(site)).as("%s", site)
                            .extracting(Event::state).containsExactly(State.REQUESTED, State.PASSED);
                }
            }
        }
        assertThat(sink.events).allSatisfy(event -> {
            assertThat(event.input().text()).isNull();
            assertThat(event.response().text()).isNull();
        });
    }

    @Test
    void requestCarriesOnlyTheProjectedResponseAndNoJudgeCallForAnAbsentPath() {
        var events = new ArrayList<Event>();
        var policy = new Policy(Projection.omit(), Projection.include(), Projection.omit(), Projection.omit(), 100);
        var capture = new JudgementEvidence(policy, events::add);
        capture.run(() -> PUnit.declared("judged-path-selection").samples(30)
                .disableEarlyTermination().assertPasses());
        assertThat(capture.result().complete()).isTrue();
        assertThat(events).filteredOn(e -> e.state() == State.REQUESTED).hasSize(30).allSatisfy(event -> {
            assertThat(event.site().slot()).isEqualTo(1);
            assertThat(event.input().disclosure()).isEqualTo(Disclosure.WITHHELD);
            assertThat(event.response().text()).isEqualTo("approved");
        });
        assertThat(events).filteredOn(e -> e.state() == State.MISSING_RESPONSE).hasSize(30)
                .allSatisfy(event -> {
                    assertThat(event.site().slot()).isEqualTo(2);
                    assertThat(event.site().optional()).isTrue();
                });
    }

    @Test
    void failedAssertionStillDeliversEveryReturnedExplanationAndSelectedRubric() {
        var events = new ArrayList<Event>();
        var policy = new Policy(Projection.omit(), Projection.omit(), Projection.include(), Projection.include(), 100);
        var capture = new JudgementEvidence(policy, events::add);
        assertThatThrownBy(() -> capture.run(() -> PUnit.declared("judged-rubric-per-input-fails")
                .samples(30).disableEarlyTermination().assertPasses())).isInstanceOf(AssertionFailedError.class);
        assertThat(capture.result().complete()).isTrue();
        assertThat(events).filteredOn(e -> e.state() == State.REQUESTED).hasSize(30)
                .allSatisfy(event -> assertThat(event.rubric().text()).isEqualTo("Not under 16."));
        assertThat(events).filteredOn(e -> e.state() == State.FAILED).hasSize(30)
                .allSatisfy(event -> assertThat(event.reasoning().text()).contains("Not under 16."));
    }

    @Test
    void perOccurrenceRubricsShareOneLogicalSlotWithoutExtraTerminalEvents() {
        var events = new ArrayList<Event>();
        var policy = new Policy(Projection.omit(), Projection.omit(), Projection.include(), Projection.omit(), 100);
        var capture = new JudgementEvidence(policy, events::add);
        capture.run(() -> PUnit.declared("judgement-evidence-by-input").samples(30)
                .disableEarlyTermination().assertPasses());

        assertThat(capture.result().complete()).isTrue();
        var bySite = events.stream().collect(groupingBy(Event::site));
        assertThat(bySite).hasSize(30);
        bySite.forEach((site, calls) -> {
            assertThat(site.slot()).isEqualTo(1);
            assertThat(calls).extracting(Event::state).containsExactly(State.REQUESTED, State.PASSED);
            assertThat(calls.getFirst().rubric().text())
                    .isEqualTo(site.inputIndex() == 0 ? "aspirin" : "safe");
        });
    }
}
