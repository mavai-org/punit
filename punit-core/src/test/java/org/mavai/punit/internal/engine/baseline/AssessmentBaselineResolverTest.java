package org.mavai.punit.internal.engine.baseline;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.punit.api.covariate.CovariateProfile;
import org.mavai.punit.api.spec.PassRateStatistics;

import static org.junit.jupiter.api.Assertions.*;

class AssessmentBaselineResolverTest {
    private static final String CONTRACT = "retrieved-passages";
    private static final String INPUTS = "241dbab0984408cfa5ea05afcb772f38039585930b9348932bf60fa1df61e18e";
    private static final String DIGEST = "3c2507f8ec7348147d3340a726a7e79e949ca713921a8f8d2b6b620b3b0042df";
    private static final CovariateProfile EXPECTED = CovariateProfile.of(Map.of(AssessmentBaseline.COVARIATE, DIGEST));
    @TempDir Path dir;

    @Test
    void onlyTheSameAssessmentServiceInputsAndProfileResolve() throws Exception {
        String producers = System.getenv("PUNIT_ASSESSMENT_BASELINE");
        if (producers == null) {
            verify(dir, null);
        } else {
            for (String path : producers.split(java.io.File.pathSeparator)) {
                verify(Files.createTempDirectory(dir, "reader-"), Path.of(path));
            }
        }
    }

    @Test
    void decisionJudgeMustHaveTheSameVerifiedBindingOnBothSides() throws Exception {
        String fixture;
        try (var stream = getClass().getResourceAsStream("/baselines/assessment-retrieval.yaml")) {
            fixture = new String(java.util.Objects.requireNonNull(stream).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
        }
        String prefix = fixture.substring(0, fixture.indexOf("contentFingerprint:"))
                .replace("covariateProfile:\n", "covariateProfile:\n  judge:checker: aabbccddeeff\n");
        var profile = CovariateProfile.of(Map.of(AssessmentBaseline.COVARIATE, DIGEST, "judge:checker", "aabbccddeeff"));
        var binding = Map.of("checker", Map.of("state", "verified", "deployment", "local", "revision", "v1"));
        var corpus = new org.mavai.punit.api.ServiceContract.AssessmentCorpus("catalogue", INPUTS, binding, java.util.Map.of());
        var resolver = new BaselineResolver(dir).forAssessment(corpus);
        for (String stored : List.of("", "state: unresolved", "state: verified, deployment: local, revision: v2",
                "state: verified, deployment: local, revision: v1")) {
            String body = prefix + (stored.isEmpty() ? "" : "decisionJudgeIdentity: {checker: {" + stored + "}}\n");
            Files.writeString(dir.resolve("record.yaml"), body + "contentFingerprint: sha256:"
                    + org.mavai.punit.internal.util.HashUtils.sha256(body) + "\n");
            var match = resolver.resolveInputsIdentity(CONTRACT, "local", profile, List.of());
            assertEquals(stored.endsWith("revision: v1"), match.isPresent(), stored);
        }
    }

    private static void verify(Path dir, Path producer) throws Exception {
        Path baseline = Files.createDirectory(dir.resolve("foreign")).resolve("record.yaml");
        if (producer == null) {
            try (var stream = AssessmentBaselineResolverTest.class.getResourceAsStream("/baselines/assessment-retrieval.yaml")) {
                Files.copy(java.util.Objects.requireNonNull(stream), baseline);
            }
        } else {
            Files.copy(producer, baseline);
        }
        var resolver = new BaselineResolver(dir, "catalogue", INPUTS);
        var found = resolver.lookup(CONTRACT, "local", "bernoulli-pass-rate", PassRateStatistics.class, EXPECTED, List.of());
        assertEquals(0.5, found.selected().orElseThrow().observedPassRate());
        assertEquals(2, found.selected().orElseThrow().sampleCount());
        assertEquals(dir.relativize(baseline).toString(), found.sourceFile().orElseThrow());
        assertTrue(resolver.resolveInputsIdentity(CONTRACT, "local",
                CovariateProfile.of(Map.of(AssessmentBaseline.COVARIATE, "changed")), List.of()).isEmpty());
        assertTrue(resolver.resolveInputsIdentity(CONTRACT, "local",
                CovariateProfile.of(Map.of(AssessmentBaseline.COVARIATE, DIGEST, "model", "other")), List.of()).isEmpty());
        assertTrue(new BaselineResolver(dir, "different", INPUTS)
                .resolveInputsIdentity(CONTRACT, "local", EXPECTED, List.of()).isEmpty());
        assertTrue(new BaselineResolver(dir, "catalogue", "different")
                .resolveInputsIdentity(CONTRACT, "local", EXPECTED, List.of()).isEmpty());
        assertTrue(resolver.resolveInputsIdentity("different", "local", EXPECTED, List.of()).isEmpty());
        Files.writeString(baseline, "# changed\n" + Files.readString(baseline));
        assertThrows(IllegalArgumentException.class, () -> resolver.resolveInputsIdentity(CONTRACT, "local", EXPECTED, List.of()));
    }
}
