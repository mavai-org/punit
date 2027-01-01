package org.mavai.punit.decl.spi;

import java.util.Optional;
import org.mavai.punit.api.judge.Judge;

/**
 * A configured service that is a judge: what a contract's
 * {@code judge:} form may name. A service type whose services judge
 * returns one from {@link ServiceType#configure}; a {@code judge:}
 * value naming any other configured service is naming a service under
 * test, and is refused.
 *
 * <p>A judge has two roles. Named by a {@code judge:} form it is an
 * instrument, reached through {@link #instrument()}. Named as a
 * contract's {@code service:} it is the service under test, invoked
 * like any other through {@link ConfiguredService#invoke}.
 */
public interface ConfiguredJudge extends ConfiguredService {

    /** The judge as an instrument, under the service's declared name. */
    Judge instrument();

    /** Descriptive settings recorded for a decision judge, outside baseline matching. */
    default java.util.Map<String, String> decisionFactors() {
        return java.util.Map.of();
    }

    /** Whether this judge can also take an ordinary text state as a decision service. */
    default boolean acceptsTextState() {
        return false;
    }

    /**
     * A remark on the declaration that refuses nothing and is worth
     * the author's attention: a legal judge that is most likely a
     * slip. Empty when there is nothing to say.
     */
    default Optional<String> declarationWarning() {
        return Optional.empty();
    }
}
