package org.mavai.punit.internal.engine.baseline;

import java.util.LinkedHashMap;
import java.util.List;

import org.mavai.punit.api.FactorBundle;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.covariate.CovariateProfile;
import org.mavai.punit.internal.engine.covariate.CovariateResolver;

/** Frozen before dispatch. A method/experiment ID is provenance, never a service name. */
public record BaselineIdentity(String service, String inputs, JudgeBindings bindings,
        CovariateProfile profile, boolean assessment) {
    static final String FACTORS = "punit:factorsFingerprint";

    public static BaselineIdentity of(ServiceContract<?, ?, ?> contract, List<?> inputs, String inputsIdentity) {
        var declarations = contract.covariates();
        var profile = declarations.isEmpty() ? CovariateProfile.empty()
                : CovariateResolver.defaults().resolve(declarations, contract.customCovariateResolvers());
        return of(contract, inputs, inputsIdentity, profile);
    }

    public static BaselineIdentity of(ServiceContract<?, ?, ?> contract, List<?> inputs,
            String inputsIdentity, CovariateProfile profile) {
        if (profile.get(FACTORS).isPresent()) throw new IllegalArgumentException("Reserved covariate " + FACTORS);
        var bindings = JudgeBindings.collect(contract, inputs);
        var corpus = contract.assessmentCorpus();
        return new BaselineIdentity(corpus.map(ServiceContract.AssessmentCorpus::service).orElse(contract.baselineService()),
                corpus.map(ServiceContract.AssessmentCorpus::inputsIdentity)
                        .orElse(inputsIdentity),
                bindings, bindings.reconcile(profile), corpus.isPresent());
    }

    public CovariateProfile profileFor(String fingerprint) {
        if (assessment || FactorsFingerprint.of(FactorBundle.empty()).equals(fingerprint)) return profile;
        var values = new LinkedHashMap<>(profile.values());
        values.put(FACTORS, fingerprint);
        return CovariateProfile.of(values);
    }
}
