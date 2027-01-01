package org.mavai.punit.internal.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mavai.punit.api.criterion.Criteria.meeting;
import static org.mavai.punit.api.judge.JudgementEvidence.State.*;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.judge.JudgementEvidence;
import org.mavai.punit.api.judge.JudgementEvidence.*;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.spec.Experiment;
import org.mavai.punit.api.spec.ProbabilisticTest;
import org.mavai.punit.api.spec.ProbabilisticTestResult;
import org.mavai.punit.api.spec.SampleExecutor;
import org.mavai.punit.api.spec.SampleObserver;
import org.mavai.punit.api.spec.TerminationReason;

class JudgementEvidenceIntegrationTest {
    record Factors() {}

    private static final class Script implements Judge {
        final AtomicInteger calls = new AtomicInteger();
        final IntFunction<JudgeAnswer> answer;

        Script(IntFunction<JudgeAnswer> answer) {
            this.answer = answer;
        }

        @Override public String name() { return "review"; }
        @Override public String fingerprint() { return "1234abcd"; }
        @Override public int attempts() { return 3; }
        @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
            return answer.apply(calls.getAndIncrement());
        }
    }

    private record Advice(Script judge, boolean twice) implements ServiceContract<Factors, String, String> {
        @Override public Criteria<String> criteria() {
            var first = meeting().<String>zeroFailures().name("safe")
                    .judgedBy("first", judge, s -> "projected-response", Optional.of(rubric(
                            input -> "unused".equals(input) ? null : "private-rubric")));
            return twice ? first.judgedBy("second", judge, s -> s, Optional.empty()) : first;
        }

        @Override public Outcome<String> invoke(String input, TokenTracker tracker) {
            return "offline".equals(input) ? DeliveryCause.SERVER_ERROR.fail("private-endpoint")
                    : Outcome.ok("private-answer");
        }
    }

    private static Sampling<Factors, String, String> sampling(Script judge, int samples,
                                                             boolean twice, String... inputs) {
        return Sampling.<Factors, String, String>builder()
                .serviceContractFactory(f -> new Advice(judge, twice))
                .inputs(inputs)
                .samples(samples)
                .build();
    }

    private static ProbabilisticTest test(Script judge, int count) {
        return ProbabilisticTest.testing(sampling(judge, count, false, "private-input"), new Factors())
                .disableEarlyTermination().build();
    }

    private static Script passing() {
        return new Script(i -> JudgeAnswer.of(Judgement.pass("private-reason")));
    }

    @Test
    void everyJudgementAndSkipSharesAnUnambiguousKey() {
        var judge = new Script(i -> JudgeAnswer.of(i == 0 ? Judgement.fail("reject") : Judgement.pass("ok")));
        var spec = Experiment.measuring(sampling(judge, 2, true, "same", "same"), new Factors()).build();
        var events = new ArrayList<Event>();
        var capture = new JudgementEvidence(Policy.metadataOnly(), events::add);
        capture.run(() -> new Engine().run(spec));
        assertThat(capture.result().complete()).isTrue();
        var summary = capture.result().summary();
        assertThat(summary.requests()).isEqualTo(3);
        assertThat(summary.terminalSites()).isEqualTo(4);
        assertThat(events).extracting(Event::state)
                .containsExactly(REQUESTED, FAILED, SHORT_CIRCUITED, REQUESTED, PASSED, REQUESTED, PASSED);
        assertThat(events).extracting(e -> e.site().slot()).containsExactly(0, 0, 1, 0, 0, 1, 1);
        assertThat(events).extracting(e -> e.site().inputIndex()).containsExactly(0, 0, 0, 1, 1, 1, 1);
        assertThat(events).allSatisfy(e -> {
            assertThat(e.site().criterion()).isEqualTo("safe");
            assertThat(e.site().fingerprint()).isEqualTo("1234abcd");
            assertThat(e.site().runId()).isEqualTo(summary.runId());
        });
        assertThat(spec.lastSummary().orElseThrow().successes()).isOne();
    }

    @Test
    void repeatedConfigurationsAndSkippedSitesDoNotManufactureJudgements() {
        var judge = new Script(i -> switch (i % 3) {
            case 0 -> JudgeAnswer.fromChoice(new Judgement.Choice("tie", null, null));
            case 1 -> JudgeAnswer.of(DeliveryCause.PEER_TIMEOUT.fail("private-url")).afterAttempts(3);
            default -> JudgeAnswer.of(Judgement.pass()).afterAttempts(2);
        });
        var spec = Experiment.exploring(sampling(judge, 5, false, "offline", "unused", "a", "a", "a"))
                .grid(new Factors(), new Factors()).build();
        var events = new ArrayList<Event>();
        var capture = new JudgementEvidence(Policy.metadataOnly(), events::add);
        capture.run(() -> new Engine().run(spec));
        assertThat(capture.result().complete()).isTrue();
        assertThat(capture.result().summary().configurations()).isEqualTo(2);
        assertThat(events.toString()).doesNotContain("private-");
        for (int occurrence : List.of(0, 1)) {
            var group = events.stream().filter(e -> e.site().configuration() == occurrence).toList();
            assertThat(group).extracting(Event::state).containsExactly(SERVICE_UNAVAILABLE, INAPPLICABLE,
                    REQUESTED, CANNOT_JUDGE, REQUESTED, UNDELIVERED, REQUESTED, PASSED);
            assertThat(group.get(3).choice().cause()).isEqualTo("tie");
            assertThat(group.get(5).cause()).isEqualTo(DeliveryCause.PEER_TIMEOUT);
            assertThat(group.get(5).attempts()).isEqualTo(3);
            assertThat(group.getLast().attempts()).isEqualTo(2);
        }
    }

    @Test
    void metadataByDefaultAndExplicitProjectionBeforeTheSink() {
        var events = new ArrayList<Event>();
        var capture = new JudgementEvidence(Policy.metadataOnly(), events::add);
        capture.run(() -> new Engine().run(test(passing(), 5)));
        assertThat(events.toString()).doesNotContain("private-", "projected-response");
        assertThat(events.getFirst().input().disclosure()).isEqualTo(Disclosure.WITHHELD);
        assertThat(events.getLast().reasoning().disclosure()).isEqualTo(Disclosure.WITHHELD);
        var redactions = new AtomicInteger();
        var policy = new Policy(Projection.redact(s -> {
            redactions.incrementAndGet();
            return "safe";
        }), Projection.include(), Projection.omit(), Projection.include(), 10);
        events.clear();
        var optIn = new JudgementEvidence(policy, events::add);
        new Engine().run(test(passing(), 5));
        assertThat(events).isEmpty();
        assertThat(redactions.get()).isZero();
        optIn.run(() -> new Engine().run(test(passing(), 5)));
        assertThat(redactions.get()).isEqualTo(5);
        assertThat(events.getFirst().input()).isEqualTo(new Field(Disclosure.REDACTED, "safe", false));
        assertThat(events.getFirst().response()).isEqualTo(new Field(Disclosure.INCLUDED, "projected-", true));
        assertThat(events.getFirst().rubric().text()).isNull();
        assertThat(events.getLast().reasoning()).isEqualTo(new Field(Disclosure.INCLUDED, "private-re", true));
        assertThat(events.toString()).doesNotContain("private-input", "private-rubric", "private-answer");
    }

    @Test
    void completeStreamDoesNotEnlargeBoundedVerdictOrChangeCounts() {
        var judge = new Script(i -> JudgeAnswer.of(Judgement.fail("private-" + i)));
        var first = (ProbabilisticTestResult) new Engine().run(test(judge, 12));
        var events = new ArrayList<Event>();
        var capture = new JudgementEvidence(Policy.metadataOnly(), events::add);
        var second = (ProbabilisticTestResult) capture.get(() -> new Engine().run(test(judge, 12)));
        assertThat(events).filteredOn(e -> e.state() == FAILED).hasSize(12);
        assertThat(judge.calls.get()).isEqualTo(24);
        assertThat(second.judging().judges("safe").getFirst().failedTrials()).hasSize(3);
        assertThat(first.verdict()).isEqualTo(second.verdict());
        assertThat(first.engineSummary().failures()).isEqualTo(second.engineSummary().failures());
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> JudgeAnswer escape(Throwable failure) throws T {
        throw (T) failure;
    }

    @Test
    void checkedDefectLeavesAnUnstartedTailAndOriginalCause() {
        var failure = new IOException("private-endpoint");
        var judge = new Script(i -> i == 1 ? escape(failure) : JudgeAnswer.of(Judgement.pass()));
        var events = new ArrayList<Event>();
        var capture = new JudgementEvidence(Policy.metadataOnly(), events::add);
        var stopped = catchThrowableOfType(StoppedRunException.class,
                () -> capture.run(() -> new Engine().run(test(judge, 5))));
        assertThat(stopped.defect()).hasCause(failure);
        assertThat(stopped.run().engineSummary().terminationReason()).isEqualTo(TerminationReason.JUDGE_DEFECT);
        assertThat(capture.result().complete()).isTrue();
        assertThat(capture.result().summary().stop()).isEqualTo(Stop.JUDGE_DEFECT);
        assertThat(capture.result().summary().unstartedTrials()).isEqualTo(3);
        assertThat(events).extracting(Event::state).containsExactly(REQUESTED, PASSED, REQUESTED, DEFECT);
        assertThat(events.toString()).doesNotContain("private-");
    }

    @Test
    void nullAnswerStopsMeasurementEvenIfTheSinkAlsoFails() {
        var spec = Experiment.measuring(sampling(new Script(i -> null), 4, true, "a"), new Factors()).build();
        var capture = new JudgementEvidence(Policy.metadataOnly(), event -> { throw new IOException("private"); });
        assertThatThrownBy(() -> capture.run(() -> new Engine().run(spec)))
                .isInstanceOf(JudgeDefectException.class);
        assertThat(spec.lastSummary()).isEmpty();
        assertThat(capture.result().status()).isEqualTo(Status.SINK_FAILED);
        assertThat(capture.result().summary().stop()).isEqualTo(Stop.JUDGE_DEFECT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"start", "request", "answer", "end", "redaction"})
    void failedExportDoesNotChangeTheDomainResult(String stage) {
        var sink = new Sink() {
            void check(String phase) throws IOException {
                if (phase.equals(stage)) throw new IOException("private-provider-detail");
            }
            @Override public void onStart(Header header) throws Exception { check("start"); }
            @Override public void onEvent(Event event) throws Exception {
                check(event.state() == REQUESTED ? "request" : "answer");
            }
            @Override public void onEnd(Summary summary) throws Exception { check("end"); }
        };
        var policy = new Policy(Projection.redact(s -> {
            if ("redaction".equals(stage)) throw new IllegalArgumentException(s);
            return "*";
        }), Projection.omit(), Projection.omit(), Projection.omit(), 10);
        var capture = new JudgementEvidence(policy, sink);
        var judge = passing();
        var result = (ProbabilisticTestResult) capture.get(() -> new Engine().run(test(judge, 10)));
        assertThat(capture.result().status()).isEqualTo("redaction".equals(stage)
                ? Status.PROJECTION_FAILED : Status.SINK_FAILED);
        assertThat(capture.result().toString()).doesNotContain("private-");
        assertThat(judge.calls.get()).isEqualTo(10);
        assertThat(result.engineSummary().successes()).isEqualTo(10);
    }

    @Test
    void stalledSinkAndBoundedQueueDoNotDeadlock() {
        var release = new CountDownLatch(1);
        var judge = passing();
        var capture = new JudgementEvidence(Policy.metadataOnly(), event -> release.await(),
                1, Duration.ofMillis(50));
        try {
            capture.run(() -> new Engine().run(test(judge, 100)));
            assertThat(capture.result().status()).isEqualTo(Status.TIMED_OUT);
            assertThat(capture.result().queueHighWaterMark()).isOne();
            assertThat(judge.calls.get()).isEqualTo(100);
        } finally {
            release.countDown();
        }
    }

    @Test
    void boundedLongStream() {
        var accepted = new AtomicInteger();
        var capture = new JudgementEvidence(Policy.metadataOnly(), e -> accepted.incrementAndGet(),
                8, Duration.ofSeconds(2));
        var spec = Experiment.measuring(sampling(passing(), 2000, false, "a"), new Factors()).build();
        long then = System.nanoTime();
        capture.run(() -> new Engine().run(spec));
        long nanos = System.nanoTime() - then;
        assertThat(capture.result().complete()).isTrue();
        assertThat(capture.result().queueHighWaterMark()).isBetween(1, 8);
        assertThat(accepted.get()).isEqualTo(4000);
        System.out.printf("evidence: %d events in %d ns, queue high water %d%n",
                accepted.get(), nanos, capture.result().queueHighWaterMark());
    }

    @Test
    void twoRunsWithReversedWorkerCompletionDoNotShareSites() throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(this::reverse);
            var b = pool.submit(this::reverse);
            assertThat(a.get(10, TimeUnit.SECONDS).runId())
                    .isNotEqualTo(b.get(10, TimeUnit.SECONDS).runId());
        }
    }

    private Summary reverse() {
        var releaseFirst = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        var judge = new Script(i -> {
            if (i == 0) {
                started.countDown();
                await(releaseFirst);
            }
            return JudgeAnswer.of(Judgement.pass());
        });
        var executor = new SampleExecutor() {
            @Override public <F, I, O> void runSamples(ServiceContract<F, I, O> contract,
                    List<I> inputs, int samples, int cycleStart, SampleObserver<O> observer,
                    BooleanSupplier stopped) {
                try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                    var first = pool.submit(() -> observer.apply(0, contract, inputs.getFirst(), TokenTracker.create()));
                    await(started);
                    var second = observer.apply(1, contract, inputs.getFirst(), TokenTracker.create());
                    observer.onSample(1, second, Duration.ZERO);
                    releaseFirst.countDown();
                    observer.onSample(0, first.get(5, TimeUnit.SECONDS), Duration.ZERO);
                } catch (Exception failure) {
                    throw new AssertionError(failure);
                }
            }
        };
        var events = new ArrayList<Event>();
        var capture = new JudgementEvidence(Policy.metadataOnly(), events::add);
        capture.run(() -> new Engine(executor).run(test(judge, 2)));
        assertThat(capture.result().complete()).isTrue();
        var summary = capture.result().summary();
        assertThat(events).extracting(e -> e.site().runId()).containsOnly(summary.runId());
        assertThat(events).extracting(e -> e.site().trial()).containsExactly(0, 1, 1, 0);
        assertThat(events).extracting(Event::state).containsExactly(REQUESTED, REQUESTED, PASSED, PASSED);
        return summary;
    }

    @Test
    void interruptedWorkerReportsACancelledRequestAndNoInventedTrials() {
        var inFlight = new CountDownLatch(1);
        var judge = new Script(i -> {
            inFlight.countDown();
            try {
                Thread.sleep(Duration.ofSeconds(10));
                throw new AssertionError("request not cancelled");
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(cancelled);
            }
        });
        var executor = new SampleExecutor() {
            @Override public <F, I, O> void runSamples(ServiceContract<F, I, O> contract,
                    List<I> inputs, int samples, int cycleStart, SampleObserver<O> observer,
                    BooleanSupplier stopped) {
                try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                    var first = pool.submit(() -> observer.apply(0, contract, inputs.getFirst(), TokenTracker.create()));
                    await(inFlight);
                    first.cancel(true);
                }
                throw new java.util.concurrent.CancellationException("worker interrupted");
            }
        };
        var events = new ArrayList<Event>();
        var ends = new ArrayList<Summary>();
        var capture = new JudgementEvidence(Policy.metadataOnly(), new Sink() {
            @Override public void onEvent(Event event) { events.add(event); }
            @Override public void onEnd(Summary summary) { ends.add(summary); }
        });
        assertThatThrownBy(() -> capture.run(() -> new Engine(executor).run(test(judge, 3))))
                .isInstanceOf(java.util.concurrent.CancellationException.class);
        assertThat(capture.result().complete()).isTrue();
        assertThat(capture.result().summary().unstartedTrials()).isEqualTo(2);
        assertThat(capture.result().summary().stop()).isEqualTo(Stop.ABORTED);
        assertThat(events).extracting(Event::state).containsExactly(REQUESTED, CANCELLED);
        assertThat(ends).containsExactly(capture.result().summary());
        assertThat(ends.getFirst().requests()).isOne();
        assertThat(ends.getFirst().terminalSites()).isOne();
    }

    @Test
    void cancellationStormDrainsConcurrentWorkersBeforeEnd() {
        int count = 32;
        var arrived = new CountDownLatch(count);
        var release = new CountDownLatch(1);
        var judge = new Script(i -> {
            arrived.countDown();
            try {
                release.await();
                throw new AssertionError("worker was not cancelled");
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(cancelled);
            }
        });
        var workers = new ArrayList<Thread>();
        var executor = new SampleExecutor() {
            @Override public <F, I, O> void runSamples(ServiceContract<F, I, O> contract,
                    List<I> inputs, int samples, int cycleStart, SampleObserver<O> observer,
                    BooleanSupplier stopped) {
                for (int i = 0; i < count; i++) {
                    int index = i;
                    workers.add(Thread.startVirtualThread(() -> {
                        try {
                            observer.apply(index, contract, inputs.getFirst(), TokenTracker.create());
                        } catch (JudgeDefectException interrupted) {
                            // Worker cancellation is propagated by the coordinator below.
                        }
                    }));
                }
                await(arrived);
                workers.forEach(Thread::interrupt);
                throw new java.util.concurrent.CancellationException("workers cancelled");
            }
        };
        var events = new ArrayList<Event>();
        var ends = new ArrayList<Summary>();
        var capture = new JudgementEvidence(Policy.metadataOnly(), new Sink() {
            @Override public void onEvent(Event event) { events.add(event); }
            @Override public void onEnd(Summary summary) {
                assertThat(events).hasSize(2 * count);
                ends.add(summary);
            }
        });
        try {
            assertThatThrownBy(() -> capture.run(() -> new Engine(executor).run(test(judge, count + 1))))
                    .isInstanceOf(java.util.concurrent.CancellationException.class);
            assertThat(capture.result().complete()).isTrue();
            assertThat(ends).containsExactly(capture.result().summary());
            assertThat(ends.getFirst().terminalSites()).isEqualTo(count);
            assertThat(ends.getFirst().unstartedTrials()).isOne();
            var sites = events.stream().collect(java.util.stream.Collectors.groupingBy(Event::site));
            assertThat(sites).hasSize(count);
            sites.values().forEach(pair -> assertThat(pair).extracting(Event::state)
                    .containsExactly(REQUESTED, CANCELLED));
        } finally {
            release.countDown();
        }
    }

    @Test
    void unfinishedTrialCannotCertifyAnExportEvenAfterTheExecutorReturns() throws Exception {
        var requested = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var cancelled = new java.util.concurrent.CancellationException("cancelled");
        var judge = new Script(i -> {
            await(release);
            return JudgeAnswer.of(Judgement.pass());
        });
        var workers = new ArrayList<Thread>();
        var executor = new SampleExecutor() {
            @Override public <F, I, O> void runSamples(ServiceContract<F, I, O> contract,
                    List<I> inputs, int samples, int cycleStart, SampleObserver<O> observer,
                    BooleanSupplier stopped) {
                workers.add(Thread.startVirtualThread(() ->
                        observer.apply(0, contract, inputs.getFirst(), TokenTracker.create())));
                await(requested);
                throw cancelled;
            }
        };
        var ends = new AtomicInteger();
        var capture = new JudgementEvidence(Policy.metadataOnly(), new Sink() {
            @Override public void onEvent(Event event) { requested.countDown(); }
            @Override public void onEnd(Summary summary) { ends.incrementAndGet(); }
        }, 4, Duration.ofMillis(100));
        try {
            assertThatThrownBy(() -> capture.run(() -> new Engine(executor).run(test(judge, 3))))
                    .isSameAs(cancelled);
            assertThat(capture.result().status()).isEqualTo(Status.TIMED_OUT);
            assertThat(capture.result().summary().startedTrials()).isOne();
            assertThat(capture.result().summary().unstartedTrials()).isEqualTo(2);
        } finally {
            release.countDown();
            for (Thread worker : workers) worker.join(5000);
        }
        assertThat(ends).hasValue(0);
        assertThat(capture.result().complete()).isFalse();
    }

    @Test
    void unregisteredNestedRunDoesNotJoinItsCallingJudge() {
        var inner = passing();
        var outer = new Script(i -> {
            new Engine().run(test(inner, 3));
            return JudgeAnswer.of(Judgement.pass());
        });
        var events = new ArrayList<Event>();
        var capture = new JudgementEvidence(Policy.metadataOnly(), events::add);
        capture.run(() -> new Engine().run(test(outer, 2)));
        assertThat(capture.result().complete()).isTrue();
        assertThat(inner.calls.get()).isEqualTo(6);
        assertThat(events).extracting(Event::state).containsExactly(REQUESTED, PASSED, REQUESTED, PASSED);
    }

    @Test
    void legacyExecutorCannotCertifyAnEmptyStream() {
        SampleExecutor legacy = new SampleExecutor() {
            @Override public <F, I, O> void runSamples(ServiceContract<F, I, O> contract,
                    List<I> inputs, int samples, int cycleStart, SampleObserver<O> observer,
                    BooleanSupplier stopped) {
                observer.onSample(0, contract.apply(inputs.getFirst(), TokenTracker.create()), Duration.ZERO);
            }
        };
        var capture = new JudgementEvidence(Policy.metadataOnly(), e -> {});
        var spec = Experiment.measuring(sampling(passing(), 1, false, "a"), new Factors()).build();
        capture.run(() -> new Engine(legacy).run(spec));
        assertThat(capture.result().status()).isEqualTo(Status.INCOMPLETE_COVERAGE);
        assertThat(spec.lastSummary().orElseThrow().successes()).isOne();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }
}
