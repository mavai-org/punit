package org.mavai.punit.internal.engine;

import java.util.Objects;

import org.mavai.punit.api.judge.JudgeDefectException;
import org.mavai.punit.api.spec.StoppedRun;

/**
 * Carries a test run that a judge's defect stopped, from the engine to
 * the runtime that records it, with the defect as its cause. The runtime
 * writes the run's record and rethrows {@link #defect()}; nothing is
 * written back into the spec.
 */
public final class StoppedRunException extends RuntimeException {

    private final transient StoppedRun run;

    StoppedRunException(StoppedRun run, JudgeDefectException defect) {
        super(defect.getMessage(), Objects.requireNonNull(defect, "defect"));
        this.run = Objects.requireNonNull(run, "run");
    }

    /** The run as it stood when it stopped. */
    public StoppedRun run() {
        return run;
    }

    /** The defect that stopped the run. */
    public JudgeDefectException defect() {
        return (JudgeDefectException) getCause();
    }
}
