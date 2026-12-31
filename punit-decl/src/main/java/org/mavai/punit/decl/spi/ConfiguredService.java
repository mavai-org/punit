package org.mavai.punit.decl.spi;

import java.util.Map;
import org.mavai.outcome.Outcome;

/**
 * A service definition resolved to a runnable configuration: the
 * per-sample invocation plus the resolved configuration's provenance
 * projection. One invocation, one request — the family's
 * sampling-independence rule binds implementations: no caching, no
 * request sophistication, and no retry but the one a service's own
 * configuration declares, which is then part of what the service is.
 */
public interface ConfiguredService {

    /**
     * Invokes the service once. An anticipated bad response travels
     * back as the response (or an {@link Outcome} failure) for the
     * criteria to judge; only genuine defects throw.
     */
    Outcome<String> invoke(Object input);

    /** Subscribe this configured run to model delivery observations before sampling. */
    default void observeExchanges(java.util.function.Consumer<org.mavai.punit.api.spec.ModelExchange> exchanges) {
        throw new UnsupportedOperationException("this service does not expose model exchanges");
    }

    /** Effective sample pacing of this resolved configuration. */
    default org.mavai.punit.api.Pacing pacing() {
        return org.mavai.punit.api.Pacing.unlimited();
    }

    /** The resolved configuration as covariate values for baseline provenance. */
    default Map<String, String> configurationCovariates() {
        return Map.of();
    }

    /**
     * Invokes the service once, reporting any known per-invocation
     * token cost to the sink before returning — the seam punit's cost
     * accounting listens on. The default ignores the sink: most
     * services have no token notion, and the plain {@link #invoke}
     * stays their whole obligation. A token-aware service (the
     * language-model type) overrides this and reports its exchange's
     * total.
     */
    default Outcome<String> invoke(Object input, java.util.function.LongConsumer tokenSink) {
        return invoke(input);
    }

    /**
     * Admits one declared input before any sample runs: the load-time
     * gate for inputs this configured service cannot carry (punit-lm's
     * media capability gate is the first implementation — an undeclared
     * capability is never sent silently). An inadmissible input throws
     * (an {@link IllegalStateException} subtype), so the refusal never
     * costs a sample. The default admits everything.
     */
    default void admit(Object input) {}
}
