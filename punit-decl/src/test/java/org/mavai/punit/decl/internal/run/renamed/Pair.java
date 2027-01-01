package org.mavai.punit.decl.internal.run.renamed;

import org.mavai.punit.runtime.PUnit;

/** Resolve the renamed judge fixture from this package under the same contract name. */
public final class Pair {
    private Pair() {}

    public static PUnit.Declared run() {
        return PUnit.declared("judged-pair");
    }
}
