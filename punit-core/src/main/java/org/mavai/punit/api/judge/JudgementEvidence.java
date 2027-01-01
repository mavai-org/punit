package org.mavai.punit.api.judge;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.judge.capture.EvidenceRun;

/**
 * Optional, single-use capture of one synchronous TEST, MEASURE or EXPLORE execution.
 * Use {@link #run} or {@link #get} around the ordinary runner invocation, including
 * declared contracts. Without this registration no evidence is exported. Check
 * {@link #result()} in a finally block when the run can stop with a judge defect.
 * The sink owns persistence, access control, retention and deletion.
 */
public final class JudgementEvidence {
    private final EvidenceRun run;

    /** Buffer up to 256 callbacks and allow five seconds per blocked enqueue or drain. */
    public JudgementEvidence(Policy policy, Sink sink) {
        this(policy, sink, 256, Duration.ofSeconds(5));
    }

    /** A bounded queue and finite wait protect the run from an unresponsive consumer. */
    public JudgementEvidence(Policy policy, Sink sink, int capacity, Duration timeout) {
        run = new EvidenceRun(policy, sink, capacity, timeout);
    }

    /** Execute one runner call on this thread. A failed export does not replace its outcome. */
    public void run(Runnable execution) {
        get(() -> {
            execution.run();
            return null;
        });
    }

    /** As {@link #run}, returning the original result. */
    public <T> T get(Supplier<T> execution) {
        return run.capture(execution);
    }

    /** Status independent of the verdict, including delivery or finalisation failure. */
    public Result result() {
        return run.result();
    }

    /** Called serially on a dedicated thread. Return from onEnd only after finalisation. */
    @FunctionalInterface
    public interface Sink {
        default void onStart(Header header) throws Exception {}
        void onEvent(Event event) throws Exception;
        default void onEnd(Summary summary) throws Exception {}
    }

    public enum Mode { TEST, MEASURE, EXPLORE }

    public record Header(UUID runId, Mode mode) {}

    /** All positions are zero-based. An input index may recur on a later trial. */
    public record Site(UUID runId, int configuration, int trial, int inputIndex,
                       String criterion, int slot, String judge, String fingerprint,
                       boolean optional) {}

    /** REQUESTED precedes one terminal event. Skipped sites have only a terminal event. */
    public enum State {
        REQUESTED, PASSED, FAILED, CANNOT_JUDGE, UNDELIVERED, DEFECT,
        INAPPLICABLE, SHORT_CIRCUITED, MISSING_RESPONSE, SERVICE_UNAVAILABLE,
        NO_VALUE, STOPPED, CANCELLED
    }

    /**
     * A missing projected response fails the check without calling the judge.
     * Cause and choice are nullable when inapplicable. Attempts describe the
     * logical request as reported in its answer, not individual retry events.
     */
    public record Event(Site site, State state, int attempts, DeliveryCause cause,
                        Judgement.Choice choice, Field input, Field response, Field rubric,
                        Field reasoning) {}

    public enum Disclosure { ABSENT, WITHHELD, REDACTED, INCLUDED }

    /** Text is null for absent or withheld fields. Truncation follows redaction. */
    public record Field(Disclosure disclosure, String text, boolean truncated) {}

    /** A per-field transformation. Redactors must be thread-safe and nonblocking. */
    public static final class Projection {
        private final Disclosure disclosure;
        private final UnaryOperator<String> transform;

        private Projection(Disclosure disclosure, UnaryOperator<String> transform) {
            this.disclosure = disclosure;
            this.transform = transform;
        }

        public static Projection omit() {
            return new Projection(Disclosure.WITHHELD, null);
        }

        public static Projection include() {
            return new Projection(Disclosure.INCLUDED, UnaryOperator.identity());
        }

        public static Projection redact(UnaryOperator<String> redactor) {
            return new Projection(Disclosure.REDACTED, Objects.requireNonNull(redactor));
        }

        /** Project before queueing. Limits are measured in Unicode code points. */
        public Field project(String raw, int limit) {
            if (raw == null) return new Field(Disclosure.ABSENT, null, false);
            if (transform == null) return new Field(disclosure, null, false);
            String text = Objects.requireNonNull(transform.apply(raw));
            if (text.codePointCount(0, text.length()) <= limit) return new Field(disclosure, text, false);
            return new Field(disclosure, text.substring(0, text.offsetByCodePoints(0, limit)), true);
        }
    }

    /** Permit each field independently. The response is the actual projection sent to the judge. */
    public record Policy(Projection input, Projection response, Projection rubric,
                         Projection reasoning, int maxCodePoints) {
        public Policy {
            Objects.requireNonNull(input);
            Objects.requireNonNull(response);
            Objects.requireNonNull(rubric);
            Objects.requireNonNull(reasoning);
            if (maxCodePoints < 1) throw new IllegalArgumentException("maxCodePoints must be positive");
        }

        public static Policy metadataOnly() {
            Projection omit = Projection.omit();
            return new Policy(omit, omit, omit, omit, 4096);
        }
    }

    public enum Stop { COMPLETED, EARLY_STOP, CONFIGURATION_REFUSED, JUDGE_DEFECT, ABORTED }

    /** Planned counts cover configurations reached before termination. */
    public record Summary(UUID runId, Stop stop, int configurations, long plannedTrials,
                          long startedTrials, long requests, long terminalSites) {
        public long unstartedTrials() {
            return plannedTrials - startedTrials;
        }
    }

    public enum Status {
        NOT_STARTED, RUNNING, COMPLETE, NO_RUN, UNSUPPORTED_MODE, INCOMPLETE_COVERAGE,
        PROJECTION_FAILED, SINK_FAILED, TIMED_OUT, INTERRUPTED
    }

    /** Only COMPLETE certifies successful finalisation. Summary is absent before a run. */
    public record Result(Status status, Summary summary, int queueHighWaterMark) {
        public boolean complete() {
            return status == Status.COMPLETE;
        }
    }
}
