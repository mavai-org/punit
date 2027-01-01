package org.mavai.punit.decl.internal.run.changed;

import org.mavai.punit.runtime.PUnit;

public final class ChangedAssessment {
    private ChangedAssessment() {}

    public static PUnit.Declared swappedJudges() {
        return PUnit.declared("judged-pair");
    }

    public static PUnit.Declared run() {
        return PUnit.declared("empirical-assessment");
    }
}
