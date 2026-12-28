package org.mavai.punit.lm.mockserver.museum.repeat;

import org.mavai.punit.runtime.PUnit;

/** Resolves the second copy of each oracle contract id from this package. */
public final class RepeatedDeclarations {
    private RepeatedDeclarations() {}

    public static PUnit.Declared declared(String name) {
        return PUnit.declared(name);
    }
}
