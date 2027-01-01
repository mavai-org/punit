package org.mavai.punit.api.spec;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Exhausted service deliveries for one criterion, counted once at final trial
 * accounting. An empty map means that coverage was available and none failed.
 * A single service failure can affect several criteria. Do not sum across rows.
 *
 * @param undeliveredByCause positive counts by final service cause
 */
public record ServiceDelivery(Map<DeliveryCause, Integer> undeliveredByCause) {
    public ServiceDelivery {
        var copy = new EnumMap<DeliveryCause, Integer>(DeliveryCause.class);
        copy.putAll(undeliveredByCause);
        if (copy.values().stream().anyMatch(n -> n == null || n <= 0)) {
            throw new IllegalArgumentException("Service delivery counts must be positive");
        }
        undeliveredByCause = Collections.unmodifiableMap(copy);
    }

    /** Number of affected trials for this criterion. */
    public long total() {
        return undeliveredByCause.values().stream().mapToLong(Integer::longValue).sum();
    }
}
