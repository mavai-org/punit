package org.mavai.punit.api.judge.capture;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.ServiceContractOutcome;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.judge.JudgementEvidence.*;
import org.mavai.punit.api.spec.EngineResult;
import org.mavai.punit.api.spec.Experiment;
import org.mavai.punit.api.spec.SampleObserver;
import org.mavai.punit.api.spec.Spec;
import org.mavai.punit.api.spec.TerminationReason;

/** The registration is consumed by one engine dispatch. Workers receive it via the observer. */
public final class EvidenceRun {
    private static final ThreadLocal<EvidenceRun> NEXT = new ThreadLocal<>();

    private final UUID id = UUID.randomUUID();
    final Policy policy;
    private final Sink sink;
    private final ArrayBlockingQueue<Delivery> queue;
    private final long timeoutMillis;
    private final AtomicReference<Status> status = new AtomicReference<>(Status.NOT_STARTED);
    private final AtomicInteger highWater = new AtomicInteger();
    private final AtomicLong started = new AtomicLong();
    private final AtomicLong requests = new AtomicLong();
    private final AtomicLong terminals = new AtomicLong();
    private int configurations;
    private long planned;
    private Stop stop = Stop.COMPLETED;
    private volatile Summary summary;
    private Thread worker;

    public EvidenceRun(Policy policy, Sink sink, int capacity, Duration timeout) {
        this.policy = Objects.requireNonNull(policy);
        this.sink = Objects.requireNonNull(sink);
        queue = new ArrayBlockingQueue<>(capacity);
        timeoutMillis = timeout.toMillis();
        if (timeoutMillis < 1) throw new IllegalArgumentException("timeout must be at least one millisecond");
    }

    public <T> T capture(Supplier<T> execution) {
        if (!status.compareAndSet(Status.NOT_STARTED, Status.RUNNING)) {
            throw new IllegalStateException("Judgement evidence is single-use");
        }
        EvidenceRun previous = NEXT.get();
        NEXT.set(this);
        try {
            return execution.get();
        } finally {
            if (previous == null) NEXT.remove();
            else NEXT.set(previous);
            fail(Status.NO_RUN);
            queue.clear();
        }
    }

    public Result result() {
        return new Result(status.get(), summary, highWater.get());
    }

    public static EngineResult execute(Spec spec, Function<EvidenceRun, EngineResult> drive) {
        return EvidenceTrial.outsideTrial(() -> dispatch(spec, drive));
    }

    private static EngineResult dispatch(Spec spec, Function<EvidenceRun, EngineResult> drive) {
        EvidenceRun capture = NEXT.get();
        if (capture == null) return drive.apply(null);
        NEXT.remove();
        if (spec instanceof Experiment experiment && experiment.kind() == Experiment.Kind.OPTIMIZE) {
            capture.fail(Status.UNSUPPORTED_MODE);
            return drive.apply(null);
        }
        Mode mode = spec instanceof Experiment experiment ? Mode.valueOf(experiment.kind().name()) : Mode.TEST;
        capture.start(mode);
        try {
            return drive.apply(capture);
        } catch (RuntimeException | Error failure) {
            if (capture.stop != Stop.JUDGE_DEFECT) capture.stop = Stop.ABORTED;
            throw failure;
        } finally {
            capture.finish();
        }
    }

    public void refused(int samples) {
        configurations++;
        planned += samples;
        stop = Stop.CONFIGURATION_REFUSED;
    }

    public void ended(TerminationReason reason) {
        if (reason == TerminationReason.JUDGE_DEFECT) stop = Stop.JUDGE_DEFECT;
        else if (reason != TerminationReason.COMPLETED) stop = Stop.EARLY_STOP;
    }

    public <O> SampleObserver<O> observe(SampleObserver<O> downstream, int samples, int inputs, int cycleStart,
                                         UnaryOperator<String> criterionId) {
        int configuration = configurations++;
        planned += samples;
        return new SampleObserver<>() {
            private final AtomicInteger dispatched = new AtomicInteger();
            private final AtomicInteger returned = new AtomicInteger();

            @Override
            public <F, I> ServiceContractOutcome<I, O> apply(int index, ServiceContract<F, I, O> contract,
                                                              I input, TokenTracker tracker) {
                dispatched.incrementAndGet();
                started.incrementAndGet();
                if (!active()) return contract.apply(input, tracker);
                int inputIndex = (cycleStart + index) % inputs;
                return EvidenceTrial.apply(EvidenceRun.this, id, configuration, index,
                        inputIndex, contract, input, tracker, criterionId);
            }

            private void checkDispatch() {
                // Older custom executors may bypass the indexed apply hook.
                if (returned.incrementAndGet() > dispatched.get()) fail(Status.INCOMPLETE_COVERAGE);
            }

            @Override
            public void onSample(int index, ServiceContractOutcome<?, O> outcome, Duration elapsed) {
                checkDispatch();
                downstream.onSample(index, outcome, elapsed);
            }

            @Override
            public void onDefect(int index, Throwable throwable, Duration elapsed) {
                checkDispatch();
                downstream.onDefect(index, throwable, elapsed);
            }
        };
    }

    boolean active() {
        return status.get() == Status.RUNNING;
    }

    void fail(Status failure) {
        if (status.compareAndSet(Status.RUNNING, failure)) {
            queue.clear();
            if (worker != null && worker != Thread.currentThread()) worker.interrupt();
        }
    }

    void emit(Event event) {
        if (event.state() == State.REQUESTED) requests.incrementAndGet();
        else terminals.incrementAndGet();
        offer(() -> sink.onEvent(event));
    }

    @FunctionalInterface
    private interface Delivery {
        void send() throws Exception;
    }

    private void start(Mode mode) {
        Header header = new Header(id, mode);
        worker = Thread.ofVirtual().inheritInheritableThreadLocals(false).name("punit-judgement-evidence").start(() -> {
            try {
                sink.onStart(header);
                while (active()) {
                    Delivery item = queue.take();
                    if (active()) item.send();
                }
            } catch (Throwable failure) {
                // Callback failures are never judge failures. Do not retain exception text.
                fail(Status.SINK_FAILED);
            }
        });
    }

    private void offer(Delivery delivery) {
        if (!active()) return;
        try {
            // A cancelled worker may still report its last site without waiting.
            if (!queue.offer(delivery) && !queue.offer(delivery, timeoutMillis, TimeUnit.MILLISECONDS)) {
                fail(Status.TIMED_OUT);
            } else {
                highWater.accumulateAndGet(Math.max(1, queue.size()), Math::max);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            fail(Status.INTERRUPTED);
        }
    }

    private void finish() {
        summary = new Summary(id, stop, configurations, planned, started.get(), requests.get(), terminals.get());
        if (!active()) return;
        offer(() -> {
            sink.onEnd(summary);
            status.compareAndSet(Status.RUNNING, Status.COMPLETE);
        });
        try {
            worker.join(timeoutMillis);
            fail(Status.TIMED_OUT);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            fail(Status.INTERRUPTED);
        }
    }
}
