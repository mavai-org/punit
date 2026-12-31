package org.mavai.punit.lm.shopping.development;

import java.nio.file.Path;
import org.mavai.punit.runtime.PUnit;

/** Select a configuration on the independent nine-request development corpus. */
public final class Development {
    private Development() {}
    public static void explore(Path services) {
        PUnit.declared("shopping-intent").services(services).samplesPerConfig(9).explore();
    }
}
