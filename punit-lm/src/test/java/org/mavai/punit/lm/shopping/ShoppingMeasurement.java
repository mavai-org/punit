package org.mavai.punit.lm.shopping;

import java.nio.file.Path;
import org.mavai.punit.runtime.PUnit;

/** Invokes the normal declarative measure entry point against the supplied local services. */
public final class ShoppingMeasurement {
    private ShoppingMeasurement() {}
    public static void main(String[] args) throws java.io.IOException {
        if (args[0].equals("lookup")) {
            for (String filename : java.util.Arrays.copyOfRange(args, 1, args.length)) {
                checkLookup(Path.of(filename));
            }
            return;
        }
        if (args[0].equals("explore")) {
            System.setProperty("punit.explorations.outputDir", args[2]);
            org.mavai.punit.lm.shopping.development.Development.explore(Path.of(args[1]));
            return;
        }
        int samples = args.length == 3 ? Integer.parseInt(args[2]) : 6;
        System.setProperty("punit.baseline.dir", args[1]);
        var exchanges = new java.util.ArrayList<org.mavai.punit.api.spec.ModelExchange>();
        var observed = PUnit.declared("shopping-intent").services(Path.of(args[0]))
                .samples(samples).measureSamples(exchanges::add);
        if (exchanges.size() != observed.total()) throw new IllegalStateException("incomplete exchange observations");
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var rows = mapper.createArrayNode();
        for (var trial : observed.trials()) {
            var exchange = exchanges.get(rows.size());
            var row = rows.addObject();
            row.put("inputIndex", trial.inputIndex());
            row.put("elapsedMs", trial.duration().toMillis());
            row.put("attempts", exchange.attempts());
            row.set("usage", mapper.valueToTree(exchange.usage()));
            row.putNull("costMicrousd");
            var outcome = row.putObject("outcome");
            var value = trial.outcome().result();
            if (value instanceof org.mavai.outcome.Outcome.Fail<?> failure) {
                outcome.put("passed", false);
                outcome.put("status", "delivery-failed");
                outcome.put("cause", failure.failure().id().name());
            } else {
                var criterion = trial.outcome().criterionSampleResults().stream()
                        .filter(c -> c.criterionId().equals("routes-correctly")).findFirst().orElseThrow();
                outcome.put("passed", criterion.outcome() == org.mavai.punit.api.criterion.CriterionSampleOutcome.PASS);
                outcome.put("status", mapper.readTree((String) value.getOrThrow())
                        .required("answers").required("intent").required("status").textValue());
            }
        }
        mapper.writeValue(Path.of(args[1], "trials.json").toFile(), rows);
    }

    private static void checkLookup(Path path) throws java.io.IOException {
        var stored = new org.mavai.punit.internal.engine.baseline.BaselineReader().read(path);
        var resolver = new org.mavai.punit.internal.engine.baseline.BaselineResolver(
                path.getParent(), stored.methodName(), stored.inputsIdentity());
        for (boolean sameRevision : new boolean[] {true, false}) {
            var values = new java.util.HashMap<>(stored.covariateProfile().values());
            if (!sameRevision) {
                values.put("model", values.get("model").endsWith("v1") ? "mock/shopping-v2" : "mock/shopping-v1");
            }
            var selected = resolver.resolve(stored.serviceContractId(), stored.factorsFingerprint(),
                    "bernoulli-pass-rate", org.mavai.punit.api.spec.BaselineStatistics.class,
                    org.mavai.punit.api.covariate.CovariateProfile.of(values), java.util.List.of());
            if (selected.isPresent() != sameRevision) throw new AssertionError("baseline lookup: " + path);
        }
    }
}
