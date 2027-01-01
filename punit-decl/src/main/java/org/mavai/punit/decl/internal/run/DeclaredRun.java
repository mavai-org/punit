package org.mavai.punit.decl.internal.run;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.NoFactors;
import org.mavai.punit.api.PercentileKey;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TestIntent;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.covariate.Covariate;
import org.mavai.punit.api.covariate.CovariateCategory;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.criterion.LatencyCriterion;
import org.mavai.punit.api.spec.FactorsStepper;
import org.mavai.punit.api.spec.Scorer;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.internal.model.ContractDeclaration;
import org.mavai.punit.decl.internal.model.DeclaredIntent;
import org.mavai.punit.decl.internal.model.OptimizationDeclaration;
import org.mavai.punit.decl.spi.ConfiguredService;
import org.mavai.punit.decl.spi.ServiceType;
import org.mavai.punit.decl.spi.StepperProvider;
import org.mavai.punit.runtime.PUnit.Declared;
import org.mavai.punit.runtime.PUnit;

/**
 * One declarative run: resolves the contract by its declared name,
 * compiles it onto punit's existing machinery, and drives the engine
 * through the same {@code PUnit.testing(...)} path a builder author
 * uses — a front-end, never a second engine.
 */
public final class DeclaredRun implements Declared {

    private final Class<?> caller;
    private final String methodName;
    private final String explicitName;

    private Integer samples;
    private Integer samplesPerConfig;
    private Integer samplesPerIteration;
    private boolean fullTest;

    @Override
    public Declared disableEarlyTermination() {
        fullTest = true;
        return this;
    }
    private Class<?> bindingsClass;
    private java.nio.file.Path servicesFile;
    private Double power;
    private Double tolerateBare;
    private final Map<String, Double> tolerateNamed = new LinkedHashMap<>();

    public DeclaredRun(Class<?> caller, String methodName, String explicitName) {
        this.caller = caller;
        this.methodName = methodName;
        this.explicitName = explicitName;
    }

    @Override
    public Declared samples(int samples) {
        this.samples = samples;
        return this;
    }

    @Override
    public Declared bindings(Class<?> bindingsClass) {
        this.bindingsClass = bindingsClass;
        return this;
    }

    @Override
    public Declared samplesPerConfig(int samplesPerConfig) {
        this.samplesPerConfig = samplesPerConfig;
        return this;
    }

    @Override
    public Declared samplesPerIteration(int samplesPerIteration) {
        this.samplesPerIteration = samplesPerIteration;
        return this;
    }

    @Override
    public Declared services(java.nio.file.Path servicesFile) {
        this.servicesFile = servicesFile;
        return this;
    }

    @Override
    public Declared atPower(double power) {
        this.power = power;
        return this;
    }

    @Override
    public Declared tolerating(double rate) {
        this.tolerateBare = rate;
        return this;
    }

    @Override
    public Declared tolerating(String criterion, double rate) {
        this.tolerateNamed.put(criterion, rate);
        return this;
    }

    @Override
    public void assertPasses() {
        test().assertPasses();
    }

    @Override
    public void assertContract() {
        test().assertContract();
    }

    @Override
    public void assertLatency() {
        test().assertLatency();
    }

    /**
     * The declared contract compiled onto a test builder, ready for the
     * asserting terminal the author chose.
     */
    private PUnit.TestBuilder<NoFactors, Object, String> test() {
        Instantiated instantiated = instantiate(true);
        Sizing.Sized sized = Sizing.resolve(instantiated.declaration(), samples);
        runPlan(instantiated.declaration(), sized);
        var builder = PUnit.testing(instantiated.sampling(sized.samples()))
                .intent(instantiated.declaration().intent() == DeclaredIntent.SMOKE
                        ? TestIntent.SMOKE
                        : TestIntent.VERIFICATION);
        return fullTest ? builder.disableEarlyTermination() : builder;
    }

    @Override
    public void measure() {
        measureSamples(null);
    }

    @Override
    public org.mavai.punit.api.spec.SampleSummary<?> measureSamples(
            java.util.function.Consumer<org.mavai.punit.api.spec.ModelExchange> exchanges) {
        Instantiated instantiated = instantiate(false, exchanges);
        Sizing.Sized sized = measureBudget(instantiated.declaration());
        runPlan(instantiated.declaration(), sized);
        return PUnit.measuring(instantiated.sampling(sized.samples())).runSamples();
    }

    @Override
    public void assertMeets() {
        Instantiated instantiated = instantiate(false);
        Sizing.Sized sized = measureBudget(instantiated.declaration());
        runPlan(instantiated.declaration(), sized);
        PUnit.measuring(instantiated.sampling(sized.samples())).assertMeets();
    }

    @Override
    public void explore() {
        ContractLocator.Located located = ContractLocator.locate(caller, methodName, explicitName);
        ContractDeclaration declaration = located.declaration();
        if (declaration.latency() != null && !declaration.latency().empirical().isEmpty()) {
            throw new ContractConfigurationException(
                    "the empirical `latency:` shape arrives with a later phase of the "
                            + "declarative surface — declare explicit ceilings meanwhile");
        }
        if (samples != null) {
            throw new ContractConfigurationException(
                    ".samples(N) sizes a test or measure run — an exploration is sized per "
                            + "configuration: use .samplesPerConfig(N) (default 5)");
        }
        if (power != null || tolerateBare != null || !tolerateNamed.isEmpty()) {
            throw new ContractConfigurationException(
                    "tolerate/power overrides target the test posture — an explore run is "
                            + "descriptive and consults no claims");
        }
        BindingsRegistry registry = BindingsRegistry.of(resolveBindingsClass());
        ServicesResolver services = ServicesResolver.resolve(
                caller, servicesFile, registry, ServicesResolver.Posture.EXPLORE);
        services.requireExchangesFit(declaration.service(), declaration.inputs());
        if (!services.isDefined(declaration.service())) {
            if (registry.hasBinding(declaration.service())) {
                throw new ContractConfigurationException(
                        "service '" + declaration.service() + "' resolves to a bare code "
                                + "binding, which carries no configuration grid — explore "
                                + "needs a mavai-services.yaml definition (a configurable "
                                + "@BindingFactory type with a configuration: block)");
            }
            throw new ContractConfigurationException(
                    "service '" + declaration.service() + "' has no mavai-services.yaml "
                            + "definition to explore (registered types: "
                            + services.registeredTypeNames() + ")");
        }
        Map<String, String> covariateFeed = registry.covariateFeed(declaration.service());
        StockViews views = new StockViews(declaration, registry);
        JudgeResolver judges = new JudgeResolver(services);
        judges.includeQualification(declaration);
        CriteriaCompiler compiler = new CriteriaCompiler(
                declaration, views, Map.of(), null, registry, judges);
        Criteria<String> criteria = compiler.compile();
        Map<String, String> identityFeed = withJudges(covariateFeed, judges);

        List<Map<String, Object>> grid = services.explorationGrid(declaration.service());
        int perConfig = exploreBudget(declaration);
        List<Object> inputs = InputOccurrence.samples(declaration);

        Sampling<Map<String, Object>, Object, String> sampling =
                Sampling.<Map<String, Object>, Object, String>builder()
                        .serviceContractFactory(configuration -> exploreContract(
                                declaration, criteria,
                                services, identityFeed, judges, configuration, inputs, true))
                        .inputs(AssessmentIdentity.supplier(declaration, inputs))
                        .samples(perConfig)
                        .build();

        System.out.println("[PUNIT] run plan: contract '" + declaration.contract() + "', "
                + grid.size() + " configurations x " + perConfig + " samples — explore");

        // The grid is the services file's own `configuration:` followed
        // by each `explorations:` delta merged over it, so its first
        // point is the authored base — a fact only this side holds, and
        // one no consumer can recover from a balanced sweep.
        PUnit.exploring(sampling).grid(grid).baseConfiguration(grid.get(0)).run();
    }

    @Override
    public void optimize() {
        optimize(null);
    }

    @Override
    public void optimize(String id) {
        ContractLocator.Located located = ContractLocator.locate(caller, methodName, explicitName);
        ContractDeclaration declaration = located.declaration();
        if (samples != null) {
            throw new ContractConfigurationException(
                    ".samples(N) sizes a test or measure run — an optimization is sized per "
                            + "iteration: use .samplesPerIteration(N) (default 5)");
        }
        if (power != null || tolerateBare != null || !tolerateNamed.isEmpty()) {
            throw new ContractConfigurationException(
                    "tolerate/power overrides target the test posture — an optimize run is "
                            + "descriptive and consults no claims");
        }
        BindingsRegistry registry = BindingsRegistry.of(resolveBindingsClass());
        ServicesResolver services = ServicesResolver.resolve(
                caller, servicesFile, registry, ServicesResolver.Posture.STRICT);
        services.requireExchangesFit(declaration.service(), declaration.inputs());
        if (!services.isDefined(declaration.service())) {
            throw new ContractConfigurationException(
                    "service '" + declaration.service() + "' has no mavai-services.yaml "
                            + "definition — an optimize run consumes the definition's "
                            + "`optimizations:` entries");
        }
        List<OptimizationDeclaration> entries =
                services.optimizations(declaration.service());
        if (entries.isEmpty()) {
            throw new ContractConfigurationException(
                    "service '" + declaration.service() + "' declares no `optimizations:` "
                            + "entries — add one to its mavai-services.yaml definition");
        }
        OptimizationDeclaration entry;
        if (id == null) {
            if (entries.size() > 1) {
                throw new ContractConfigurationException(
                        "service '" + declaration.service() + "' declares "
                                + entries.size() + " optimizations — name one: "
                                + entries.stream()
                                        .map(OptimizationDeclaration::id)
                                        .reduce((a, b) -> a + ", " + b).orElse(""));
            }
            entry = entries.get(0);
        } else {
            entry = entries.stream().filter(e -> e.id().equals(id)).findFirst()
                    .orElseThrow(() -> new ContractConfigurationException(
                            "no optimization '" + id + "' on service '" + declaration.service()
                                    + "' — declared: " + entries.stream()
                                            .map(OptimizationDeclaration::id)
                                            .reduce((a, b) -> a + ", " + b).orElse("none")));
        }

        FactorsStepper<Map<String, Object>> typedStepper =
                resolveStepper(entry, registry);
        Scorer scorer = registry.resolveScorer(entry.scorer());

        Map<String, String> covariateFeed = registry.covariateFeed(declaration.service());
        StockViews views = new StockViews(declaration, registry);
        JudgeResolver judges = new JudgeResolver(services);
        judges.includeQualification(declaration);
        CriteriaCompiler compiler = new CriteriaCompiler(
                declaration, views, Map.of(), null, registry, judges);
        Criteria<String> criteria = compiler.compile();
        Map<String, String> identityFeed = withJudges(covariateFeed, judges);

        Map<String, Object> initial = new LinkedHashMap<>(
                services.baselineConfiguration(declaration.service()));
        initial.putAll(entry.initial());
        // Validate iteration 0's configuration at load.
        services.configurePoint(declaration.service(), initial);

        int perIteration = optimizeBudget(declaration);
        List<Object> inputs = InputOccurrence.samples(declaration);
        Sampling<Map<String, Object>, Object, String> sampling =
                Sampling.<Map<String, Object>, Object, String>builder()
                        .serviceContractFactory(configuration -> exploreContract(
                                declaration, criteria,
                                services, identityFeed, judges, configuration, inputs, false))
                        .inputs(AssessmentIdentity.supplier(declaration, inputs))
                        .samples(perIteration)
                        .build();

        System.out.println("[PUNIT] run plan: contract '" + declaration.contract()
                + "', optimization '" + entry.id() + "', up to " + entry.maxIterations()
                + " iterations x " + perIteration + " samples — optimize");

        var builder = PUnit.optimizing(sampling)
                .initialFactors(initial)
                .stepper(typedStepper)
                .maxIterations(entry.maxIterations())
                .experimentId(entry.id());
        builder = entry.objective()
                        == OptimizationDeclaration.Objective.MINIMIZE
                ? builder.minimize(scorer)
                : builder.maximize(scorer);
        builder = entry.noImprovementWindow() != null
                ? builder.noImprovementWindow(entry.noImprovementWindow())
                : builder.disableEarlyTermination();
        builder.run();
    }

    /**
     * Resolves an entry's {@code stepper:} name against the two stepper
     * populations: built-ins via the {@link org.mavai.punit.decl.spi.StepperProvider}
     * ServiceLoader seam, user factories from the bindings class. A
     * built-in validates its own {@code stepper-config:}; a user
     * factory's parameter list is the schema. Built-in names are
     * unshadowable, mirroring the service-type registry.
     */
    private FactorsStepper<Map<String, Object>> resolveStepper(
            OptimizationDeclaration entry,
            BindingsRegistry registry) {
        Map<String, StepperProvider> builtIns =
                new LinkedHashMap<>();
        for (StepperProvider provider
                : ServiceLoader.load(
                        StepperProvider.class,
                        StepperProvider.class.getClassLoader())) {
            builtIns.put(provider.name(), provider);
        }
        for (String name : builtIns.keySet()) {
            if (registry.hasStepper(name)) {
                throw new ContractConfigurationException(
                        "@Stepper(\"" + name + "\") in "
                                + registry.bindingsClass().getSimpleName()
                                + " shadows the built-in stepper of that name — built-in "
                                + "stepper names cannot be re-registered");
            }
        }
        StepperProvider builtIn = builtIns.get(entry.stepper());
        if (builtIn != null) {
            return builtIn.create(entry.stepperConfig());
        }
        java.lang.reflect.Method stepperFactory =
                registry.stepperFactory(entry.stepper(), builtIns.keySet());
        Object[] stepperArguments = ConfigBinding.bind(
                "optimization '" + entry.id() + "'", entry.stepper(), stepperFactory,
                entry.stepperConfig());
        Object stepper = registry.invoke(stepperFactory, stepperArguments);
        if (!(stepper instanceof FactorsStepper)) {
            throw new ContractConfigurationException(
                    "@Stepper(\"" + entry.stepper() + "\") must return an "
                            + "org.mavai.punit.api.spec.FactorsStepper, got "
                            + (stepper == null ? "null" : stepper.getClass().getSimpleName()));
        }
        @SuppressWarnings("unchecked")
        FactorsStepper<Map<String, Object>> typed =
                (FactorsStepper<Map<String, Object>>) stepper;
        return typed;
    }

    /** Optimize is sized per iteration: property, builder, then the default 5. */
    private int optimizeBudget(ContractDeclaration declaration) {
        String property = "punit.samplesPerIteration." + declaration.contract();
        String propertyValue = System.getProperty(property);
        if (propertyValue != null) {
            return Integer.parseInt(propertyValue.trim());
        }
        if (samplesPerIteration != null) {
            if (samplesPerIteration < 1) {
                throw new ContractConfigurationException(
                        ".samplesPerIteration(" + samplesPerIteration + ") must be positive");
            }
            return samplesPerIteration;
        }
        return 5;
    }

    /** The covariate feed with one identity entry per judge the contract uses. */
    private static Map<String, String> withJudges(
            Map<String, String> covariateFeed, JudgeResolver judges) {
        if (judges.used().isEmpty()) {
            return covariateFeed;
        }
        Map<String, String> merged = new LinkedHashMap<>(covariateFeed);
        mergeJudges(merged, judges);
        return merged;
    }

    private static int logicalSlot(ContractDeclaration declaration, int index) {
        // CriteriaCompiler flattens sparse expectations across all occurrences.
        if (declaration.criteria().size() != 1) return index;
        int global = declaration.criteria().getFirst().forms().size();
        if (index < global) return index;
        int offset = index - global;
        for (var input : declaration.inputs()) {
            if (offset < input.expected().size()) return global + offset;
            offset -= input.expected().size();
        }
        return index;
    }

    private static void mergeJudges(Map<String, String> values, JudgeResolver judges) {
        judges.covariates().forEach((key, value) -> {
            String previous = values.putIfAbsent(key, value);
            if (previous != null && !previous.equals(value)) {
                throw new ContractConfigurationException("Conflicting fingerprint for " + key);
            }
        });
    }

    private ServiceContract<Map<String, Object>, Object, String> exploreContract(
            ContractDeclaration declaration,
            Criteria<String> criteria,
            ServicesResolver services,
            Map<String, String> covariateFeed,
            JudgeResolver judges,
            Map<String, Object> configuration,
            List<Object> inputs,
            boolean lenient) {
        var decisionBindings = judges.decisionBindings();
        final ConfiguredService point;
        if (lenient) {
            ServiceType.ExplorePoint explorePoint =
                    services.explorePoint(declaration.service(), configuration);
            if (explorePoint.note() != null) {
                System.out.println("[PUNIT] note: service '" + declaration.service() + "': "
                        + explorePoint.note());
            }
            point = explorePoint.service();
        } else {
            point = services.configurePoint(declaration.service(), configuration);
        }
        inputs.forEach(input -> point.admit(InputOccurrence.serviceValue(input)));
        Map<String, String> covariates =
                new LinkedHashMap<>(point.configurationCovariates());
        if (declaration.hasBoundOperands() && decisionBindings.isEmpty() && !"decision-model".equals(covariates.get("serviceType"))) {
            covariates.remove("serviceType");
        }
        covariates.putAll(covariateFeed);
        AssessmentIdentity.add(declaration, covariates);
        return new ServiceContract<>() {
            @Override
            public org.mavai.punit.api.Pacing pacing() {
                return point == null ? org.mavai.punit.api.Pacing.unlimited() : point.pacing();
            }
            @Override
            public Criteria<String> criteria() {
                return criteria;
            }

            @Override
            public String judgedInput(Object input) {
                return JudgedText.of(InputOccurrence.serviceValue(input));
            }

            @Override
            public Outcome<String> invoke(Object input, TokenTracker tracker) {
                return point.invoke(InputOccurrence.serviceValue(input), tracker::recordTokens);
            }

            @Override
            public String baselineService() { return declaration.service(); }

            @Override
            public int baselineSlot(int index) {
                return logicalSlot(declaration, index);
            }

            @Override
            public java.util.Optional<AssessmentCorpus> assessmentCorpus() {
                return judges.assessmentCorpus(declaration);
            }

            @Override
            public String id() {
                return declaration.contract();
            }

            @Override
            public List<Covariate> covariates() {
                return covariates.keySet().stream()
                        .map(key -> Covariate.custom(key,
                                CovariateCategory.CONFIGURATION))
                        .toList();
            }

            @Override
            public Map<String, java.util.function.Supplier<String>> customCovariateResolvers() {
                Map<String, java.util.function.Supplier<String>> resolvers =
                        new LinkedHashMap<>();
                covariates.forEach((key, value) -> resolvers.put(key, () -> value));
                return resolvers;
            }
        };
    }

    /** Explore is sized per configuration: property, builder, then the descriptive default 5. */
    private int exploreBudget(ContractDeclaration declaration) {
        String property = "punit.samplesPerConfig." + declaration.contract();
        String propertyValue = System.getProperty(property);
        if (propertyValue != null) {
            return Integer.parseInt(propertyValue.trim());
        }
        if (samplesPerConfig != null) {
            if (samplesPerConfig < 1) {
                throw new ContractConfigurationException(
                        ".samplesPerConfig(" + samplesPerConfig + ") must be positive");
            }
            return samplesPerConfig;
        }
        return 5;
    }

    /**
     * A measurement's budget is always typed: property, then the
     * builder's {@code samples(N)} — never a default.
     */
    private Sizing.Sized measureBudget(ContractDeclaration declaration) {
        if (power != null || tolerateBare != null || !tolerateNamed.isEmpty()) {
            throw new ContractConfigurationException(
                    "tolerate/power overrides target the test posture — a measure run records "
                            + "every criterion and consults no claims");
        }
        String property = "punit.samples." + declaration.contract();
        String propertyValue = System.getProperty(property);
        if (propertyValue != null) {
            return new Sizing.Sized(Integer.parseInt(propertyValue.trim()), "set via -D" + property);
        }
        if (samples != null) {
            return new Sizing.Sized(samples, "set via .samples(" + samples + ")");
        }
        throw new ContractConfigurationException(
                "a measurement's budget is an experimental-design decision — type it with "
                        + ".samples(N) or -D" + property + "=N (1,000 is baseline-grade; a "
                        + "smaller deliberate budget is legitimate — an empirical bar derived "
                        + "from a smaller baseline widens honestly)");
    }

    private void runPlan(ContractDeclaration declaration, Sizing.Sized sized) {
        System.out.println("[PUNIT] run plan: contract '" + declaration.contract() + "', "
                + sized.samples() + " samples — " + sized.provenance());
    }

    private record Instantiated(
            ContractDeclaration declaration,
            ServiceContract<NoFactors, Object, String> contract,
            List<Object> inputs) {

        Sampling<NoFactors, Object, String> sampling(int samples) {
            return Sampling.<NoFactors, Object, String>builder()
                    .serviceContractFactory(factors -> contract)
                    .inputs(AssessmentIdentity.supplier(declaration, inputs))
                    .samples(samples)
                    .build();
        }
    }

    private Instantiated instantiate(boolean testPosture) {
        return instantiate(testPosture, null);
    }

    private Instantiated instantiate(boolean testPosture,
            java.util.function.Consumer<org.mavai.punit.api.spec.ModelExchange> exchanges) {
        ContractLocator.Located located = ContractLocator.locate(caller, methodName, explicitName);
        ContractDeclaration declaration = located.declaration();
        if (declaration.latency() != null && !declaration.latency().empirical().isEmpty()) {
            throw new ContractConfigurationException(
                    "the empirical `latency:` shape arrives with a later phase of the "
                            + "declarative surface — declare explicit ceilings meanwhile");
        }
        RiskClaims claims = testPosture
                ? RiskClaims.resolve(declaration, samples, power, tolerateBare, tolerateNamed)
                : RiskClaims.none();
        BindingsRegistry registry = BindingsRegistry.of(resolveBindingsClass());
        ServicesResolver services = ServicesResolver.resolve(
                caller, servicesFile, registry, ServicesResolver.Posture.STRICT);
        services.requireExchangesFit(declaration.service(), declaration.inputs());
        final ConfiguredService defined =
                services.lookup(declaration.service());
        if (exchanges != null) {
            if (defined == null) throw new ContractConfigurationException("model capture requires a declared service");
            defined.observeExchanges(exchanges);
        }
        final BindingsRegistry.Invoker invoker;
        Map<String, String> configurationCovariates;
        if (defined != null) {
            // A definition wins service: resolution over a same-named binding.
            invoker = defined::invoke;
            configurationCovariates = defined.configurationCovariates();
        } else if (registry.hasBinding(declaration.service())) {
            invoker = registry.resolveBinding(declaration.service());
            configurationCovariates = Map.of();
        } else {
            // Neither population resolves the name — the binding
            // registry's refusal names the known bindings; extend it
            // with the definition population.
            try {
                registry.resolveBinding(declaration.service());
                throw new IllegalStateException("unreachable");
            } catch (ContractConfigurationException refusal) {
                throw new ContractConfigurationException(refusal.getMessage()
                        + "; no mavai-services.yaml definition names it either "
                        + "(registered types: " + services.registeredTypeNames() + ")");
            }
        }
        Map<String, String> covariateFeed = registry.covariateFeed(declaration.service());
        for (String key : covariateFeed.keySet()) {
            if (configurationCovariates.containsKey(key)) {
                throw new ContractConfigurationException(
                        "covariate '" + key + "' arrives from both the resolved configuration "
                                + "and the @Covariates feed for service '" + declaration.service()
                                + "' — one identity, two feeds, no overlapping keys");
            }
        }
        Map<String, String> covariates = new LinkedHashMap<>(configurationCovariates);
        StockViews views = new StockViews(declaration, registry);
        JudgeResolver judges = new JudgeResolver(services);
        judges.includeQualification(declaration);
        CriteriaCompiler compiler = new CriteriaCompiler(
                declaration, views, claims.tolerateByCriterion(), claims.power(),
                registry, judges);
        Criteria<String> criteria = compiler.compile();
        var decisionBindings = judges.decisionBindings();
        if (declaration.hasBoundOperands() && decisionBindings.isEmpty() && !"decision-model".equals(covariates.get("serviceType"))) {
            covariates.remove("serviceType");
        }
        if (testPosture && declaration.criteria().stream().anyMatch(c -> c.empirical())
                && decisionBindings.values().stream().anyMatch(identity -> !"verified".equals(identity.get("state")))) {
            throw new ContractConfigurationException("Empirical assessment requires a verified decision judge revision before dispatch");
        }
        covariates.putAll(covariateFeed);
        // Each judge the contract uses is part of the run's identity.
        mergeJudges(covariates, judges);
        AssessmentIdentity.add(declaration, covariates);
        ServiceContract<NoFactors, Object, String> contract = new ServiceContract<>() {
            @Override
            public org.mavai.punit.api.Pacing pacing() {
                return defined == null ? org.mavai.punit.api.Pacing.unlimited() : defined.pacing();
            }
            @Override
            public Criteria<String> criteria() {
                return criteria;
            }

            @Override
            public String judgedInput(Object input) {
                return JudgedText.of(InputOccurrence.serviceValue(input));
            }

            @Override
            public Outcome<String> invoke(Object input, TokenTracker tracker) {
                // A configured service keeps its token channel — the
                // cost accounting listens through the sink; a bare code
                // binding has no token notion.
                if (defined != null) {
                    return defined.invoke(InputOccurrence.serviceValue(input), tracker::recordTokens);
                }
                return invoker.invoke(InputOccurrence.serviceValue(input));
            }

            @Override
            public String baselineService() { return declaration.service(); }

            @Override
            public int baselineSlot(int index) {
                return logicalSlot(declaration, index);
            }

            @Override
            public java.util.Optional<AssessmentCorpus> assessmentCorpus() {
                return judges.assessmentCorpus(declaration);
            }

            @Override
            public String id() {
                return declaration.contract();
            }

            @Override
            public List<Covariate> covariates() {
                return covariates.keySet().stream()
                        .map(key -> Covariate.custom(key,
                                CovariateCategory.CONFIGURATION))
                        .toList();
            }

            @Override
            public Map<String, java.util.function.Supplier<String>> customCovariateResolvers() {
                Map<String, java.util.function.Supplier<String>> resolvers =
                        new LinkedHashMap<>();
                covariates.forEach((key, value) -> resolvers.put(key, () -> value));
                return resolvers;
            }

            @Override
            public LatencyCriterion latency() {
                if (declaration.latency() == null || declaration.latency().ceilings().isEmpty()) {
                    return ServiceContract.super.latency();
                }
                LatencyCriterion criterion = null;
                for (var ceiling : declaration.latency().ceilings()) {
                    PercentileKey key =
                            PercentileKey.valueOf(
                                    ceiling.percentile().toUpperCase(Locale.ROOT));
                    java.time.Duration bound = java.time.Duration.ofMillis(ceiling.millis());
                    criterion = criterion == null
                            ? Criteria.meeting().atMost(key, bound)
                            : criterion.atMost(key, bound);
                }
                return criterion;
            }
        };

        List<Object> inputs = InputOccurrence.samples(declaration);
        if (defined != null) {
            inputs.forEach(input -> defined.admit(InputOccurrence.serviceValue(input)));
        }
        return new Instantiated(declaration, contract, inputs);
    }

    private Class<?> resolveBindingsClass() {
        if (bindingsClass != null) {
            return bindingsClass;
        }
        String conventional = caller.getPackageName() + ".MavaiBindings";
        try {
            return Class.forName(conventional, false, caller.getClassLoader());
        } catch (ClassNotFoundException absent) {
            // The conventional name is a convention, not a requirement: a
            // contract whose service lives entirely in the services file
            // needs no bindings class at all. Anything that actually
            // needs a code registration — a binding, a @Check, a
            // registered transform — refuses downstream naming the
            // registration it misses.
            return ContractChecker.NoBindings.class;
        }
    }
}
