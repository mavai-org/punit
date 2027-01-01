package org.mavai.punit.api.spec;

import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;

import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.criterion.Criterion;
import org.mavai.punit.api.covariate.CovariateProfile;

/**
 * Engine-facing strategy contract carrying the typed methods the
 * engine programs against. Authors do not implement this interface;
 * it is reached only via {@link Spec#dispatch(Spec.Dispatcher)} and
 * exists so the engine can stay fully type-safe while the public
 * spec types ({@link ProbabilisticTest} et al.) carry no
 * type parameters.
 *
 * <p>Each public spec class holds an internal instance of this
 * interface and exposes it to the engine through the dispatch
 * pattern, capturing {@code <FT, IT, OT>} from a wildcard reference
 * into a generic method invocation.
 *
 * @param <FT> the factor record type
 * @param <IT> the per-sample input type
 * @param <OT> the per-sample outcome value type
 */
public interface TypedSpec<FT, IT, OT> {

    /** Identity fixed at dispatch, shared with the subsequent measurement writer. */
    record MeasurementIdentity(String contractId, String service, String inputs, CovariateProfile profile,
            Optional<ServiceContract.AssessmentCorpus> corpus,
            List<? extends Criterion<?>> criteria,
            Map<String, Object> judgeBindings, Map<String, Map<String, String>> decisions) { }

    interface Measurement {
        void capture(MeasurementIdentity identity);
        MeasurementIdentity identity();
    }

    /** Whether a bound run consults the saved assessment to plan its sample size. */
    default boolean sizesFromAssessment() { return true; }

    Iterator<Configuration<FT, IT, OT>> configurations();

    /** Preserve the input supplier’s identity, including custom canonical encodings. */
    default String inputsIdentity(Configuration<FT, IT, OT> config) {
        return org.mavai.punit.api.InputSupplier.from(config::inputs).identity();
    }

    Function<FT, ServiceContract<FT, IT, OT>> serviceContractFactory();

    void consume(Configuration<FT, IT, OT> config, SampleSummary<OT> summary);

    /**
     * Engine-driven termination of the run. The {@code provider}
     * supplies baseline statistics for empirical criteria; specs that
     * make no empirical claims (every {@link Experiment} kind) ignore
     * the parameter.
     */
    EngineResult conclude(BaselineProvider provider);

    /** Convenience shortcut for tests and other callers without a real provider. */
    default EngineResult conclude() {
        return conclude(BaselineProvider.EMPTY);
    }

    default Optional<Duration> timeBudget() { return Optional.empty(); }
    default OptionalLong tokenBudget() { return OptionalLong.empty(); }
    default long tokenCharge() { return 0L; }
    default BudgetExhaustionPolicy budgetPolicy() { return BudgetExhaustionPolicy.FAIL; }
    default ExceptionPolicy exceptionPolicy() { return ExceptionPolicy.ABORT_TEST; }
    default int maxExampleFailures() { return 10; }

    /**
     * Engine-facing context for statistical early termination of the
     * sample loop. Specs that publish a context here cause the engine
     * to short-circuit when the threshold is unreachable
     * (failure-inevitable) or mathematically guaranteed.
     *
     * <p>Default: {@link Optional#empty()} — every planned sample
     * runs. Measure / explore / optimize specs leave this default
     * unchanged; only {@link ProbabilisticTest} with a contractual
     * pass-rate criterion overrides it.
     */
    default Optional<EarlyTerminationContext> earlyTermination() {
        return Optional.empty();
    }

    /**
     * The result of a configuration refused before any sample runs
     * (Statistical Companion §5.7.1), or empty when the configuration is
     * valid. The engine asks once, after sizing and before sampling; a
     * refused test runs no sample and still yields a result, so its
     * refusal is recorded like any verdict.
     *
     * @param provider       baseline statistics for empirical criteria
     * @param plannedSamples the sample size the configuration will run
     */
    default Optional<EngineResult> refusal(BaselineProvider provider, int plannedSamples) {
        return Optional.empty();
    }

    /**
     * The run as it stood when a judge's defect ended the sampling, asked
     * once before the defect surfaces. Only a test records one; by
     * default a stopped run records nothing.
     *
     * @param soFar the samples the run had completed
     * @param stop the defect, the judge and the sample it stopped on
     */
    default Optional<StoppedRun> stoppedRun(SampleSummary<OT> soFar, JudgeStop stop) {
        return Optional.empty();
    }
}
