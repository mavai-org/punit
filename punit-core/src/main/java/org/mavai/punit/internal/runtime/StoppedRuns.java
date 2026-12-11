package org.mavai.punit.internal.runtime;

import java.util.ServiceLoader;
import java.util.function.Supplier;

import org.mavai.punit.internal.engine.StoppedRunException;
import org.mavai.punit.internal.reporting.VerdictSinkBus;
import org.mavai.punit.verdict.RunMetadata;
import org.mavai.punit.verdict.VerdictSink;

/**
 * Records a run that a judge's defect stopped. The run's verdict record
 * is written as it stood, with the reason it stopped and no verdict,
 * before the defect surfaces to the caller.
 */
public final class StoppedRuns {

    private StoppedRuns() {
    }

    /**
     * Runs {@code run}; if a judge's defect stops it, dispatches the
     * stopped run's verdict record and throws the defect.
     *
     * @param run the run to drive
     * @param fallbackServiceContractId the identity the record carries
     *        when no annotated test method is on the stack
     * @return what {@code run} returned
     */
    public static <T> T recorded(Supplier<T> run, String fallbackServiceContractId) {
        try {
            return run.get();
        } catch (StoppedRunException stopped) {
            ServiceLoader.load(VerdictSink.class)
                    .findFirst()
                    .ifPresent(sink -> VerdictSinkBus.installDefaultSink(() -> sink));
            RunMetadata meta = TestIdentityResolver.resolve()
                    .orElseGet(() -> RunMetadata.of(fallbackServiceContractId,
                            fallbackServiceContractId, fallbackServiceContractId));
            VerdictSinkBus.dispatch(VerdictAdapter.adaptStopped(stopped.run(), meta));
            throw stopped.defect();
        }
    }
}
