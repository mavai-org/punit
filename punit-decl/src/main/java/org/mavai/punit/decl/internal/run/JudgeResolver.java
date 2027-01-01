package org.mavai.punit.decl.internal.run;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.mavai.punit.api.ServiceContract.AssessmentCorpus;
import org.mavai.punit.decl.internal.model.ContractDeclaration;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.spi.ConfiguredJudge;
import org.mavai.punit.decl.spi.ConfiguredService;

/**
 * Resolves the judges a contract names with {@code judge:} against the
 * services file, and remembers which ones the contract uses.
 */
final class JudgeResolver {

    private final ServicesResolver services;
    private final Map<String, ConfiguredJudge> used = new LinkedHashMap<>();

    JudgeResolver(ServicesResolver services) {
        this.services = services;
    }

    void includeQualification(org.mavai.punit.decl.internal.model.ContractDeclaration declaration) {
        if (declaration.inputs().stream().anyMatch(input ->
                input.value() instanceof org.mavai.punit.decl.spi.JudgedExchange)
                && services.lookup(declaration.service()) instanceof ConfiguredJudge judge
                && !judge.instrument().decisionIdentity().isEmpty()) {
            used.put(declaration.service(), judge);
        }
    }

    Map<String, Map<String, String>> decisionBindings() {
        Map<String, Map<String, String>> bindings = new LinkedHashMap<>();
        used.forEach((name, judge) -> {
            var identity = judge.instrument().decisionIdentity();
            if (!identity.isEmpty()) {
                bindings.put(name, identity);
            }
        });
        return bindings;
    }

    Optional<AssessmentCorpus> assessmentCorpus(ContractDeclaration declaration) {
        var bindings = decisionBindings();
        if (!declaration.hasBoundOperands() && bindings.isEmpty()) return Optional.empty();
        Map<String, String> factors = new LinkedHashMap<>();
        used.forEach((name, judge) -> judge.decisionFactors().forEach((key, value) ->
                factors.put("judge:" + name + ":" + key, value)));
        return Optional.of(new AssessmentCorpus(declaration.service(), AssessmentIdentity.corpus(declaration),
                bindings, factors));
    }

    /** A resolver for a contract loaded with no services file: every judge is undeclared. */
    static JudgeResolver withoutServices() {
        return new JudgeResolver(null);
    }

    /**
     * The judge a {@code judge:} value names.
     *
     * @throws ContractConfigurationException when no service of that
     *     name is declared, or the service is not a judge
     */
    ConfiguredJudge judge(String name) {
        ConfiguredJudge known = used.get(name);
        if (known != null) {
            return known;
        }
        if (services == null || !services.isDefined(name)) {
            throw new ContractConfigurationException(
                    "`judge: " + name + "` names no service — declare '" + name
                            + "' in mavai-services.yaml as a judge");
        }
        ConfiguredService service = services.lookup(name);
        if (!(service instanceof ConfiguredJudge judge)) {
            throw new ContractConfigurationException(
                    "`judge: " + name + "` names a service of type '" + services.typeOf(name)
                            + "', which is not a judge");
        }
        used.put(name, judge);
        return judge;
    }

    /** The judges the contract uses, by name, in the order first named. */
    Map<String, ConfiguredJudge> used() {
        return Collections.unmodifiableMap(used);
    }

    /**
     * One identity entry per judge used: {@code judge:<name>} with the
     * judge's fingerprint. A baseline made with one judge then never
     * matches a test that used another.
     */
    Map<String, String> covariates() {
        Map<String, String> covariates = new LinkedHashMap<>();
        used.forEach((name, judge) ->
                covariates.put("judge:" + name, judge.instrument().fingerprint()));
        return covariates;
    }
}
