# PUnit User Guide

*Probabilistic testing for systems characterised by uncertainty.*

---

## Table of Contents

- [Introduction](#introduction)
  - [Why probabilistic testing](#why-probabilistic-testing)
  - [What PUnit is](#what-punit-is)
  - [Quick start](#quick-start)
- [The declarative surface — contracts as files](#the-declarative-surface--contracts-as-files)
- [Part 1: The Service Contract — the shared correctness target](#part-1-the-service-contract--the-shared-correctness-target)
- [Part 2: The lifecycle](#part-2-the-lifecycle)
- [Part 3: Testing](#part-3-testing)
- [Part 4: Measuring](#part-4-measuring)
- [Part 5: Exploring](#part-5-exploring)
- [Part 6: Optimizing](#part-6-optimizing)
- [Part 7: Latency](#part-7-latency)
- [Part 8: Resource controls](#part-8-resource-controls)
- [Part 9: Covariates](#part-9-covariates)
- [Part 10: Sentinels — production-time execution](#part-10-sentinels--production-time-execution)
- [Part 11: Reports](#part-11-reports)
- [Part 12: Statistics — what is actually computed](#part-12-statistics--what-is-actually-computed)
- [Appendix A: Configuration](#appendix-a-configuration)
- [Appendix B: Glossary](#appendix-b-glossary)

---

## Introduction

### Why probabilistic testing

Traditional unit testing rests on a binary premise: call a function,
assert the result, pass or fail. This works brilliantly for deterministic
systems, where the same input always produces the same output. An
entire class of modern systems does not behave this way:

- **LLM integrations** — outputs vary with temperature, prompt phrasing,
  or simply from call to call.
- **ML model inference** — predictions occasionally fall below their
  confidence threshold.
- **Distributed systems** — network conditions, timing, and contention
  introduce variability that no caller controls.
- **Randomised algorithms** — by design, outputs differ across executions.

Test such a system the traditional way and the test will sometimes fail.
What does that failure teach you? Nothing useful: only that the system
under test is non-deterministic, which you already knew. The fundamental
question is not *"does it work?"* but **"how often does it work, and is
that often enough?"**

PUnit answers the second question. Every test is a sample from a
distribution; every verdict reflects what the distribution looks like,
not what one particular invocation happened to do.

Stochastic behaviour shows up along two independent dimensions:

1. **Functional** — whether the system produces a correct result. An
   LLM might return valid JSON 93% of the time; a classifier might
   achieve 97% accuracy. Correctness is a random variable.
2. **Temporal** — how long the system takes, even on successful calls.
   A 200ms-mean service occasionally takes 2 seconds. Latency is a
   distribution, not a point.

PUnit handles both with statistical machinery sized to the question,
and combines the two with logical AND: a test passes only if *both*
the functional and the temporal claim are satisfied.

### What PUnit is

PUnit is a JUnit 5 extension framework for **probabilistic testing**.
It runs your test many times, records what happened, and decides PASS
or FAIL against a statistical threshold rather than a single-execution
assertion.

PUnit is *not* a replacement for traditional unit testing. Deterministic
code should still be tested deterministically. PUnit is for the
stochastic component of your stack: the LLM call, the classifier, the
distributed-systems hop, the rate-limited dependency.

It provides:

1. **Probabilistic tests** — run a service contract `n` times, count successes,
   evaluate against a contractual threshold or against a previously
   recorded baseline.
2. **Latency assertions** — evaluate observed percentile latencies
   (p50, p90, p95, p99) against contractual or baseline-derived
   thresholds, with a non-parametric construction.
3. **Experiments** — measure a baseline, explore configurations, or
   optimize toward a target. The same service contract definition powers
   all four.
4. **Statistical rigour** — exact decision rules (an exact binomial
   test against a declared requirement, Fisher's exact test against a
   baseline, a distribution-free precedence rule for latency), exact
   sizing and power, qualified verdicts.

The mathematical foundations live in the
[Statistical Companion Document](https://r.mavai.org/statistical-companion.pdf);
this guide stays at the engineering level, with pointers into the
companion where a reader wants the proof.

### Quick start

**Gradle setup:**

```kotlin
// build.gradle.kts
plugins {
    id("org.mavai.punit") version "0.12.1"
}

dependencies {
    testImplementation("org.mavai:punit-core:0.12.1")
}
```

The plugin auto-registers the `experiment` and `exp` tasks for running
experiments, configures the standard `test` task to exclude
experiment-tagged methods, supports `-Prun=` shorthand for filtering,
gates `check` on the verdicts with `punitVerify`, and draws the HTML
reports with `punitReport` ([Part 11](#part-11-reports)) — the renderer
comes with the plugin, nothing to install.

**Three static imports** give an author the criterion-authoring
vocabulary. The rest of the examples in this guide assume them:

```java
import static org.mavai.punit.api.criterion.Criteria.*;   // meeting, empirical, of
import static org.mavai.punit.api.ThresholdOrigin.*;       // SLA, SLO, POLICY, UNSPECIFIED
import static org.mavai.punit.api.PercentileKey.*;         // P50, P90, P95, P99
```

**The smallest test.** A probabilistic test can be a single method.
Declare the service call and the bar it must clear *inline*, then say how
many times to sample it:

```java
@ProbabilisticTest
void apiReturnsJson() {
    LlmClient llm = LlmClient.resolve();
    PUnit.testing(
            Contract.<String, String>inline()
                    .invoking(prompt -> {
                        ChatResponse r = llm.chat(prompt);
                        return r.content() == null
                                ? Outcome.fail("empty", "LLM returned no content")
                                : Outcome.ok(r.content());
                    })
                    .passRate(0.95)
                    .satisfies("parses as JSON", s -> isValidJson(s)
                            ? Outcome.ok()
                            : Outcome.fail("not-json", "did not parse: " + truncate(s)))
                    .sampling(100, PROMPTS))
            .assertPasses();
}
```

That is a complete probabilistic test. It runs the call 100 times over
`PROMPTS`, counts how many parse as JSON, and applies an exact one-sided
binomial test at alpha 0.05: it passes if the count reaches `k_min`, the
smallest count that demonstrates a true rate above 0.95.
One artefact, no separate class, none of the "contract" vocabulary yet —
just **the call, the bar, and the sample size**. `Contract.inline()`
reads top-to-bottom: the service call (`invoking`), the target
(`passRate`), the per-sample check (`satisfies`), then `sampling(...)`.

**Factoring the contract out.** The inline form fits a service held to a
fixed, *normative* target with a **single** criterion (which may carry
several postconditions, ANDed together). The moment you want to **reuse**
that definition across several tests, sweep it in an experiment, derive
its threshold from a **measured baseline** instead of asserting one, or
declare **several independently-thresholded criteria** (each with its own
pass rate and verdict), you lift the same body into a named
`ServiceContract`. The service call and the criteria transfer almost
verbatim — the criteria simply gains the `meeting()` opener and the class
gains an `id()`:

```java
public final class JsonResponseServiceContract
        implements ServiceContract<NoFactors, String, String> {

    private final LlmClient llm = LlmClient.resolve();

    @Override
    public Outcome<String> invoke(String prompt, TokenTracker tracker) {
        ChatResponse r = llm.chat(prompt);
        tracker.recordTokens(r.totalTokens());
        return r.content() == null
                ? Outcome.fail("empty", "LLM returned no content")
                : Outcome.ok(r.content());
    }

    @Override
    public Criteria<String> criteria() {
        return meeting().passRate(0.95)
                .contractRef(SLA, "Acme JSON API SLA v1 §3.2")
                .satisfies("Parses as JSON", s ->
                        isValidJson(s)
                                ? Outcome.ok()
                                : Outcome.fail("not-json", "did not parse: " + truncate(s)));
    }
}
```

`NoFactors` is the empty factor record punit provides (`org.mavai.punit.api.NoFactors`) for service contracts with no varying configuration factors. `meeting()` opens a contractual chain. `.passRate(0.95)` declares the
criterion is a pass-rate target at 0.95. `.contractRef(SLA, "...")`
names the source category (SLA) and the document reference together.
`.satisfies(...)` adds the per-sample postcondition.

**A test** asserts that the service contract meets its declared
criteria:

```java
public class JsonResponseTest {

    private static final List<String> PROMPTS = List.of(
            "Return {\"hello\": \"world\"} as JSON",
            "Return [1, 2, 3] as JSON",
            "Return {\"answer\": 42} as JSON");

    @ProbabilisticTest
    void apiMeetsContract() {
        PUnit.testing(Sampling.of(f -> new JsonResponseServiceContract(),
                        100, PROMPTS))
                .assertPasses();
    }
}
```

This test runs the service contract 100 times, counts how many return valid
JSON, and passes if the count reaches `k_min` — the smallest count that
demonstrates the 0.95 requirement at the default confidence (99 of 100
here). The
`contractRef` declared on the contract surfaces in the verdict for
audit traceability. This factor-less `testing(sampling)` form is for
service contracts whose behaviour does not vary with configuration
factors; when factors are in play, pass the factor instance explicitly
via `testing(sampling, factors)`.

> **Inputs: keep them in their natural order.** Whether passed to
> `Sampling.of(...)` or to the builder's `.inputs(...)`, the inputs are
> cycled through in the order given, and the same list serves every run
> of the contract — a measurement and each test alike. Do not sort the
> inputs by difficulty, length, topic or any other characteristic. A run
> that samples fewer times than there are inputs, or that stops early,
> sees only a leading slice of the list; a sorted list makes that slice
> systematically easier or harder than the whole, and a test's verdict
> then reflects the ordering rather than the service. Shuffle once, or
> keep the order the inputs were collected in.

That is the whole pattern. The rest of this guide unpacks it.

---

## The declarative surface — contracts as files

The fastest way in. A probabilistic test can be a YAML file plus a
one-line test method — no builder vocabulary, no statistics on the
first contact. The file carries the *claim*; the invocation carries the
*budget*; punit derives everything else.

**The contract file** (`src/test/resources/<your test package>/greeting.yaml`):

```yaml
format: mavai-contract/1
contract: greeting-service-is-polite
service: greeting-service

criteria:
  - threshold: 0.95
    contains: "hello"

inputs:
  - "Alice"
  - "Bob"
```

**The test** — the method name kebab-cases and resolves against the
file's `contract:` key (`PUnit.declared("explicit-name")` overrides):

```java
class GreetingTest {

    @ProbabilisticTest
    void greetingServiceIsPolite() {
        PUnit.declared().assertPasses();
    }
}
```

**The binding** — the contract's `service:` resolves against a class
named `MavaiBindings` in the same package (override with
`.bindings(YourBindings.class)`):

```java
class MavaiBindings {

    @Binding("greeting-service")
    String greet(String name) {
        return myClient.complete(name);   // your service call
    }
}
```

That is the whole newcomer path: the run sizes itself to the smallest
sample count the declared threshold can support, samples the binding
over the inputs, and judges the criterion with the same exact decision
rule as every other punit test.

**Confidence.** Every criterion is judged at 95 % confidence unless
the file says otherwise. A top-level `confidence: 0.99` binds every
criterion with a `threshold:` — the derived sample count, the decision,
early termination, the measure-time judgement and the verdict all move
with it (a 0.95 threshold needs 59 samples at 95 %, 90 at 99 %) — and
is the default for every empirical criterion. An empirical criterion
may declare its own `confidence:`, which wins; beside a `threshold:` a
criterion-level `confidence:` is refused, since one contract states one
confidence for its stipulated bars.

**Richer contracts.** The same file grows with the claim: named
transforms (`transforms: {basket: json}`) and per-check subjects
(`in:`/`path:` with RFC 9535 JSONPath), the full postcondition
vocabulary (string, numeric, boolean, set forms, the graded
`set-of:` claim), criterion operands bound to per-input `values`, `optional:` checks
under a criterion's `optional-slack:` budget, explicit `latency:`
ceilings, and `roots:` named path anchors for file-sourced inputs.
The format is shared with the whole mavai family — a contract file is
portable between punit, baseltest, and feotest hosts.

**Language-model services.** Declare configured services in a
`mavai-services.yaml` beside the contracts — the built-in
`language-model` type covers openai/anthropic/mistral/ollama/apertus,
LiteLLM, and any OpenAI-compatible endpoint, with the system prompt
inline or from a file (`system-prompt: {file: prompts/agent.md}`).
Credentials live in the environment only. A response of HTTP 429 from
the model is a failed sample, not an aborted run; declare
`retry: { attempts: 3, delay-ms: 500 }` on the service where it should be
tried again first. The same keys declare
a **judge** under `type: language-model-judge`; see
[Judged criteria](#judged-criteria--a-language-model-as-judge).

**The verbs.** The terminal carries the posture, mirroring the
family's CLI verbs:

```java
PUnit.declared().assertPasses();               // test: judge the declared bars
PUnit.declared().assertContract();             // test: judge the functional bars only
PUnit.declared().assertLatency();              // test: judge the latency ceilings only
PUnit.declared().samples(1000).measure();      // measure: record + persist the baseline
PUnit.declared().samplesPerConfig(5).explore(); // explore: one recording per grid point
PUnit.declared().samplesPerIteration(5).optimize("tune"); // optimize: iterate a stepper
```

Two Gradle tasks close the authoring loop: `./gradlew mavaiCheck`
validates every contract's load-time joins with zero samples (and
names stale exploration artefacts, deleting nothing), and the
per-contract system property `-Dpunit.samples.<contract-name>=N`
sizes any run without touching code.

### Graduation — when the file runs out

The declarative surface is an on-ramp, not a silo. The gentlest steps
stay in the file: `satisfies: <name>` names one registered `@Check`
predicate in code, a registered `@Transform` does the same for views.
When the claim outgrows the format — a computed expected value, a
bespoke comparison, control flow — take authorship of the object you
were already running:

```
./gradlew mavaiMaterialise
```

emits, under `build/punit/materialised/`, the equivalent
`ServiceContract` class for each contract file — the same criteria,
thresholds, and declaration order the file instantiated, as Java
source that is now yours. Copy it into the test tree, fill the
invocation stub and the TODOs, delete the YAML. Nothing round-trips:
from that moment the class is the contract, and the rest of this
guide is its manual.

### Judging responses with input-bound operands

A museum desk can answer a question directly and still give the wrong opening time. Declare two criteria so that you can measure those properties independently. In `mavai-services.yaml`, the desk and catalogue produce responses. The two `language-model-judge` services assess responses using versioned stock prompts. These `mock/...` model names belong to the local museum scenario.

```yaml
format: mavai-services/1
services:
  catalogue:
    type: language-model
    configuration:
      model: mock/catalogue
      system-prompt: Answer the museum visitor.
  visitor-desk:
    type: language-model
    configuration:
      model: mock/visitor-desk
      system-prompt: Answer the museum visitor.
  answered:
    type: language-model-judge
    configuration:
      model: mock/museum-judge
      system-prompt:
        stock: judge/answers-the-question@1
  equivalent:
    type: language-model-judge
    configuration:
      model: mock/museum-judge
      system-prompt:
        stock: judge/equivalent@1
```

In `visitor.yaml`, each criterion names its judge. The author chooses the key `reference-answer`. When a sample selects an input entry, `{from-input: reference-answer}` supplies that entry’s value as the complete rubric. Place the mapping in the operand position, outside any quoted prompt text.

```yaml
format: mavai-contract/1
contract: desk-visitor-questions
service: visitor-desk
criteria:
  - name: answered
    judge: answered
  - name: equivalent
    judge: equivalent
    rubric: {from-input: reference-answer}
inputs:
  - input: When does the gallery open?
    values:
      reference-answer: Opening time is 10 am.
  - input: When is entry free?
    values:
      reference-answer: There is no admission charge on Tuesdays.
```

For the first question, the desk receives only “When does the gallery open?”. Both judges receive that question and the desk’s response. Only the equivalence judge also receives “Opening time is 10 am.”. In the mock scenario the desk answers 6 pm, so `answered` passes and `equivalent` fails on that trial. Measure records an observation for each criterion. A probabilistic test uses each criterion’s declared threshold or matching empirical baseline to decide its verdict. A judge may also return `cannot-judge`, leaving that judgement undecided.

The same lookup works for deterministic comparisons. In `retrieval.yaml`, `parses` checks that the response is valid JSON and `$[*]` selects the passage IDs. Each question supplies its own expected IDs.

```yaml
format: mavai-contract/1
contract: retrieved-passages
service: catalogue
transforms: {ids: json}
criteria:
  - name: expected-passages
    threshold: 0.8
    postconditions:
      - parses: ids
      - in: ids
        path: "$[*]"
        equals-set: {from-input: passage-ids}
inputs:
  - input: When does the gallery open?
    values:
      passage-ids: [hours]
  - input: What are the gallery hours and when is entry free?
    values:
      passage-ids: [tickets, hours]
```

If the catalogue returns `["hours"]` for both questions, the first observation passes and the second fails because `tickets` is missing. Measure records one success in two trials for `expected-passages`.

Supply every referenced key on every input entry, with the type its check accepts. Two entries with identical question text may supply different values. An unused value adds no check. Changing a used reference answer changes the whole contract’s assessment and calls for a fresh empirical baseline.

Legacy `inputs[].expected` still runs its checks for the entries that declare them, under its existing single-criterion rule. It produces one deprecation warning per contract. Migrate a shared check by moving it to the criterion and supplying its operand on each entry. Keep a sparse legacy check if applying it to every input would change what you measure.

In the test package, `PUnit.declared("desk-visitor-questions").samples(2).measure()` measures the two visitor inputs. The [museum integration test](../punit-lm/src/mockServerTest/java/org/mavai/punit/lm/mockserver/museum/InputBoundRunTest.java) supplies the services file and points the model endpoint at mavai-mock-lm 0.1.0. From the repository root, run `./gradlew :punit-lm:mockServerTest --tests '*InputBoundRunTest'`.

In a YAML contract, `equals-set: {from-input: ids}` asks whether the selected response and the input’s `values.ids` contain the same distinct members. Reordering or repeating a member on either side preserves both the result and the assessment identity. A response containing `["hours", "hours"]` therefore meets a bound expectation of `["hours"]`. Numbers compare by numeric value. Strings, numbers, booleans and null retain their distinct types.

A literal criterion such as `equals-set: [hours, hours]` and a legacy `inputs[].expected` check both require two occurrences of `hours`. A `contains-set` check also counts required occurrences, including when its operand comes from the input. A change to one of these multiplicities requires fresh measurement on a contract that uses bound operands.

---

## Part 1: The Service Contract — the shared correctness target

Beyond the single inline test shown in the quick start, the shared unit
every test, experiment, and sentinel is built on is one class: the
`ServiceContract`. It is the single shared definition of the
service-under-test that every probabilistic test, every experiment, and
every sentinel run consults — and the artefact the inline form graduates
into the moment a definition needs to be reused, swept in an experiment,
or compared against a measured baseline. A baseline measured against
`ShoppingBasketServiceContract` and a regression test running against
`ShoppingBasketServiceContract` cannot drift onto different definitions of
"shopping basket".

A `ServiceContract<F, I, O>` declares three type parameters:

- `F` — the **factor** record. Configuration the author has chosen to
  vary (LLM model, temperature, prompt). Tests pass a concrete `F`
  at the call site; experiments either fix one (`measuring`) or sweep
  several (`exploring`, `optimizing`).
- `I` — the **input** type. The per-sample payload the service contract
  consumes.
- `O` — the **output** type. The successful-result type the contract
  evaluates against.

`ServiceContract` extends `Contract<I, O>`, which carries the two methods the
author always overrides:

```java
public interface ServiceContract<F, I, O> extends Contract<I, O> {
    // metadata: id(), description(), pacing(), warmup(),
    // covariates(), customCovariateResolvers()
}

public interface Contract<I, O> {
    Outcome<O> invoke(I input, TokenTracker tracker);
    Criteria<O> criteria();
    LatencyCriterion latency();            // optional sibling
    // framework-implemented: apply(...) — three overloads
}
```

The split is structural, not cosmetic. `Contract` is the per-sample
operational layer; `ServiceContract` is the per-run metadata layer. Author
cost stays at zero — one `implements ServiceContract<...>`, two required
methods to override (`invoke` and `criteria`), plus an `id()` for
non-trivial implementations and an optional `latency()` sibling when
the contract declares a temporal SLA.

### `invoke` — the service call

`invoke` does the operational work and returns an `Outcome<O>`.
**Outcome is data, not exceptions:**

- `Outcome.ok(value)` — success. The value is the service contract's output.
- `Outcome.fail(name, message)` — anticipated failure: a contract
  violation, a service-side error code, an empty response.

A *thrown exception* is a defect — a programming mistake, a
misconfiguration, or a catastrophe. The framework treats it as such:
the run aborts, the developer investigates. Use `Outcome.fail(...)`
for failures the author anticipated; reserve `throw` for failures the
author did *not* anticipate.

The `TokenTracker` is the cost channel. Service contracts that consume tokens
(LLM calls, paid APIs) report consumption via
`tracker.recordTokens(n)` during the call. The framework rolls these
up into per-sample and per-run cost totals; the budget machinery in
[Part 8](#part-8-resource-controls) consults them.

### `criteria` — the acceptance contract

`criteria()` returns a `Criteria<O>` declaring what the framework
evaluates against every successful sample's value. Single-criterion
contracts return a chain directly; multi-criterion contracts compose
via `Criteria.of(...)`. Each criterion carries one or more
`.satisfies(...)` clauses — a description and a check that returns
an `Outcome`:

```java
@Override
public Criteria<BasketTranslation> criteria() {
    return empirical().<BasketTranslation>passRate()
            .satisfies("Has actions", t ->
                    t.actions().isEmpty()
                            ? Outcome.fail("empty", "actions list was empty")
                            : Outcome.ok())
            .satisfies("All actions known", ShoppingBasketServiceContract::allKnown)
            .satisfies("Quantities non-negative", ShoppingBasketServiceContract::quantitiesValid);
}
```

The framework evaluates each clause per sample and surfaces the
per-clause results in the verdict, the report, and the optimize /
explore feedback path. A clause's failure does not throw — it is
recorded as data, ranked into a histogram by description, and
exemplified with the tripping inputs.

For a derivation — transform first, then evaluate clauses against
the derived type — chain `.transforming(...)`:

```java
return empirical().<BasketTranslation>passRate()
        .transforming(translation -> resolveAgainstCatalog(translation.actions()))
        .satisfies("Every action mapped", r -> r.unmapped().isEmpty()
                ? Outcome.ok()
                : Outcome.fail("unmapped", "missing: " + r.unmapped()))
        .satisfies("No duplicate SKUs", ...);
```

When the derivation fails, the criterion's clauses report as
`skipped`. When it succeeds, the clauses run against the derived
value.

A service contract with no acceptance criteria — smoke-test scaffolding,
throwaway fixtures — explicitly declares the choice:

```java
@Override
public Criteria<O> criteria() {
    return Criteria.empty();
}
```

This is intentional. A service contract without acceptance criteria is one whose
author has not yet decided what counts as success; making the choice
visible is part of building the service contract, not an afterthought.

### Identity, description, and metadata

Every service contract has a stable `id()` — the kebab-case form of the simple
class name by default (`ShoppingBasketServiceContract` → `shopping-basket`).
The id anchors baseline filenames, verdict reports, and covariate
fingerprints. Override when the default would collide or when the
class name does not read well as a filename.

Other metadata methods all default sensibly; override only when you
need a non-default value:

| Method                          | What it controls                                           |
|---------------------------------|------------------------------------------------------------|
| `description()`                 | Human-readable description for reports.                    |
| `warmup()`                      | Discarded sample count before counting begins.             |
| `pacing()`                      | Rate / concurrency limits the engine must respect.         |
| `covariates()`                  | Environmental factors the service contract is sensitive to.        |
| `customCovariateResolvers()`    | Resolvers for custom covariates declared in `covariates()`.|
| `latency()`                     | Optional sibling: contractual or empirical latency commitment ([Part 7](#part-7-latency)). |

[Part 9](#part-9-covariates) covers covariates in depth.
[Part 8](#part-8-resource-controls) covers warmup and pacing.

### A worked example

```java
public final class ShoppingBasketServiceContract
        implements ServiceContract<LlmTuning, String, BasketTranslation> {

    public record LlmTuning(String model, double temperature, String systemPrompt) {
        public static final LlmTuning DEFAULT =
                new LlmTuning("gpt-4o-mini", 0.3, DEFAULT_SYSTEM_PROMPT);
    }

    private final ChatLlm llm;
    private final LlmTuning tuning;

    public ShoppingBasketServiceContract(ChatLlm llm, LlmTuning tuning) {
        this.llm = llm;
        this.tuning = tuning;
    }

    @Override public String id() { return "shopping-basket"; }

    @Override
    public List<Covariate> covariates() {
        return List.of(
                Covariate.custom("llm_model",   CovariateCategory.CONFIGURATION),
                Covariate.custom("temperature", CovariateCategory.CONFIGURATION));
    }

    @Override
    public Map<String, Supplier<String>> customCovariateResolvers() {
        return Map.of(
                "llm_model",   () -> tuning.model(),
                "temperature", () -> Double.toString(tuning.temperature()));
    }

    @Override
    public Outcome<BasketTranslation> invoke(String instruction, TokenTracker tracker) {
        ChatResponse response;
        try {
            response = llm.chat(tuning.systemPrompt(), instruction,
                    tuning.model(), tuning.temperature());
        } catch (LlmException e) {
            return Outcome.fail("llm-error", e.getMessage());
        }
        tracker.recordTokens(response.totalTokens());
        return ShoppingActionValidator.validate(response);
    }

    @Override
    public Criteria<BasketTranslation> criteria() {
        return empirical().<BasketTranslation>passRate()
                .satisfies("Has actions", t ->
                        t.actions().isEmpty()
                                ? Outcome.fail("empty", "actions list was empty")
                                : Outcome.ok())
                .satisfies("All actions valid", ShoppingBasketServiceContract::actionsValid);
    }

    public static Sampling<LlmTuning, String, BasketTranslation> sampling(
            List<String> instructions, int samples) {
        return Sampling.of(
                tuning -> new ShoppingBasketServiceContract(ChatLlmProvider.resolve(), tuning),
                samples, instructions);
    }
}
```

That is one class — the unit of correctness. Tests, experiments, and
sentinels reference this class; they cannot diverge from it.

---

## Part 2: The lifecycle

PUnit organises a stochastic system's reliability story into four
phases, each with a distinct purpose. They form a natural progression
when an empirical baseline is the reference; they collapse to just
phase 4 when a contractual SLA is.

```
┌──────────────────────────────────────────────────────────────┐
│                                                              │
│   EXPLORE  →  OPTIMIZE  →  MEASURE  →  TEST                  │
│                                                              │
│   discover    refine      record      verify                 │
│   what is     what works   what is     it stays              │
│   possible    best         observed    that way              │
│                                                              │
└──────────────────────────────────────────────────────────────┘
```

Each phase has a fluent entry point:

```java
PUnit.exploring(sampling).grid(...).run();         // EXPLORE
PUnit.optimizing(sampling).initialFactors(...)
        .stepper(...).maximize(...).run();         // OPTIMIZE
PUnit.measuring(sampling, factors).run();          // MEASURE
PUnit.testing(sampling, factors).assertPasses();   // TEST
```

A typical project uses MEASURE and TEST routinely (CI), invokes
EXPLORE early in development to choose a configuration, and reaches
for OPTIMIZE when a configuration has many continuous knobs and a
clear scorer. Contractual SLA tests skip MEASURE entirely — the
threshold comes from the contract, not from data.

The rest of the guide takes each phase in turn, then layers on
latency, resource controls, covariates, and the production-time
sentinel runner.

---

## Part 3: Testing

`PUnit.testing(sampling, factors)` composes a probabilistic test that
runs the bound service contract `samples` times and evaluates the
**criteria** the contract declares against the result.

```java
@ProbabilisticTest
void apiMeetsSla() {
    PUnit.testing(ShoppingBasketServiceContract.sampling(INSTRUCTIONS, 50),
                  LlmTuning.DEFAULT)
            .assertPasses();
}
```

The `@ProbabilisticTest` annotation is a parameter-free JUnit hook —
it just tells JUnit Jupiter that this method is a punit test and
should be discovered. The criteria evaluated against each sample
are declared once on the service contract; the test site simply
runs the contract and asserts.

### Threshold sources

A criterion's threshold comes from one of two places, selected by the
factory that opens its declaration on the contract:

- **Contractual** (`meeting().passRate(...)`, `meeting().atMost(...)`)
  — a fixed value declared by an SLA, SLO, or policy. No baseline is
  consulted; the criterion is decided by the exact one-sided binomial
  test (`compliance/exact-binomial`): it passes iff the success count
  reaches `k_min`, the smallest count whose probability under a true
  rate at the requirement is at most alpha. The sample must provide
  evidence for the commitment, not merely a point estimate that grazes
  it; the Clopper–Pearson lower bound is reported beside the verdict
  and decides nothing.
  ```java
  return meeting().passRate(0.99).contractRef(SLA, "Acme SLA v3 §2.1")
          .satisfies(...);
  ```
- **Empirical** (`empirical().passRate()`, `empirical().atMost(...)`)
  — derived at runtime from a recorded baseline file. The criterion
  is decided by Fisher's exact test of the test's count against the
  baseline's (`regression/fisher`): it passes iff the success count
  reaches the cutoff `c`, the smallest count the one-sided test does
  not reject at alpha. The rate `c / n` is displayed, for reading
  only. A test may not be larger than its baseline: a test planned
  with more samples than the baseline run is refused
  (`TEST_LARGER_THAN_BASELINE`) before any sample runs.
  ```java
  return empirical().<O>passRate().satisfies(...);
  ```

Empirical criteria require a `MEASURE` step to have produced a
baseline; see [Part 4](#part-4-measuring). Use empirical criteria for
*regression* testing (has the system degraded?), contractual criteria
for *compliance* testing (does the system meet its mandate?).

> **Antipattern: pinning a contractual threshold to a baseline's
> observed rate.** Reading a baseline file and pasting its rate
> into `meeting().passRate(0.935).contractRef(EMPIRICAL, ...)` looks
> like the empirical pattern but isn't. The contractual path is
> deterministic; sampling variance puts the next run's observed
> rate below 0.935 about half the time even when nothing has
> changed. Result: a coin-flip false-fail rate. Use
> `empirical().passRate()` — it resolves the baseline at runtime,
> compares the test with it by Fisher's exact test, and accounts
> for the uncertainty on both sides, which the hardcoded approach
> ignores.

### Test intent

Two intents shape the framework's tolerance for marginal sample sizes:

- **`TestIntent.VERIFICATION`** (default) — an evidential claim. A
  declared requirement must be demonstrable at the planned size: if no
  count of that many samples could pass (0.95 at alpha 0.05 needs at
  least 59), the configuration is *refused* before any sample runs
  (`COMPLIANCE_INFEASIBLE`).
- **`TestIntent.SMOKE`** — a lightweight early-warning check. An
  undersized sample is allowed and the run goes ahead; the verdict is
  labelled SMOKE. A declared requirement is decided by its own rule,
  `compliance/smoke-exact-binomial`, which reverses the burden of proof:
  the test FAILs only on evidence that the service falls short of the
  requirement, and PASSes otherwise. A SMOKE PASS is therefore never
  evidence of compliance — it says only that the run found no evidence
  of falling short — and when the design is too small to demonstrate
  the requirement, the verdict says so and names the feasibility
  minimum. Empirical (baseline-derived) criteria are decided as under
  VERIFICATION.

How SMOKE decides a declared requirement (Statistical Companion
§5.7.3): a count of `k` passes in `n` FAILs when the probability of so
few passes, were the service exactly at its requirement, is at most
alpha. The smallest count that does not fail is the rule's
*required-pass*; the test PASSes iff its passes reach it. At 0.99,
alpha 0.05 and 100 samples — a design VERIFICATION refuses, since a
PASS needs 299 — required-pass is 97: an always-succeeding service
stops at its 97th pass with success guaranteed, and the fourth miss
ends the run with failure inevitable. Two misses in 30 samples are
already evidence of falling short, and at five samples any miss is.
On the rare design where no count can FAIL (a low requirement over a
handful of samples, such as 0.5 over one), the result PASSes and says
that it carries no evidence about the service.

An explicit latency requirement under SMOKE is decided the same way,
over the count of successful latencies within the threshold
(`latency/smoke-compliance-exact-binomial`); with no successful latency
it is INCONCLUSIVE.

A configuration with any invalid part is refused whole: every
configuration error is reported together, in a fixed order
(`TEST_LARGER_THAN_BASELINE`, then `COMPLIANCE_INFEASIBLE`), and a run
never proceeds half-valid. `assertPasses()` throws
`ConfigurationRefusedException`, which lists the codes, and the refused
test still leaves a verdict record carrying the codes and no verdict
value:

```
CONFIGURATION REFUSED

The test was refused before any sample ran:
  • COMPLIANCE_INFEASIBLE — criterion 'pass-rate': no count of 30 samples can
    demonstrate 0.95 at alpha 0.05 (feasibility minimum 59)
```

```java
PUnit.testing(sampling, factors)
        .intent(TestIntent.SMOKE)
        .assertPasses();
```

### Combining criteria

A contract can declare multiple criteria by composing them with
`Criteria.of(...)`. Each is independently evaluated; the test passes
only if every required criterion passes. The functional criteria
live on the contract's `criteria()`; an optional `latency()` sibling
expresses the temporal commitment exactly once:

```java
@Override
public Criteria<Translation> criteria() {
    return Criteria.of(
            empirical().<Translation>passRate()
                    .satisfies("Parses", Translation::isWellFormed)
                    .name("well-formed"),
            empirical().<Translation>passRate()
                    .satisfies("All actions valid", Translation::actionsValid)
                    .name("actions-valid"));
}

@Override
public LatencyCriterion latency() {
    return meeting().atMost(P95, ofMillis(500))
            .atMost(P99, ofMillis(1000))
            .contractRef(SLA, "Acme API SLA v3 §2.4");
}
```

A test site that wants extra diagnostic comparisons — recorded
elsewhere but not gated — can attach them with `.reportOnly(...)`:

```java
PUnit.testing(sampling, factors)
        .reportOnly(empirical().<Translation>passRate())
        .assertPasses();
```

The functional and latency criteria on the contract gate the verdict;
the `reportOnly` clause compares against the empirical baseline for
diagnostic purposes without affecting pass/fail.

### Instance conformance — comparing produced values against expected outputs

Postconditions on the service contract (Part 1) describe what *any*
acceptable output looks like — a basket translation is a parseable JSON
object, every action is valid for its context, every quantity is a
positive integer. Some tests need a sharper question: for *this*
input, did the service produce *that* specific output? That is
**instance conformance** — per-sample comparison against an expected
value indexed alongside the inputs.

Instance conformance is opt-in. When configured, the engine pairs each
input with the expected value at the same index and runs a
`ValueMatcher<O>` against the service's produced value. The match
outcome contributes to the sample's pass/fail in exactly the same way
a failed postcondition does — pass-rate criteria see one pass-or-fail
verdict per sample, regardless of whether the failure came from a
postcondition or a mismatched expectation.

The default matcher is `ValueMatcher.equality()` — strict `equals`.
Authors supply a custom `ValueMatcher` when equality is too brittle:
case-insensitive string equality, structural JSON equivalence,
numeric tolerance, normalised transcript comparison, and so on.

**Where to configure it.** Two call shapes are supported, and they
mean different things.

**Shape A — on the `Sampling` fixture.** The matcher is a property
of the fixture itself: every consumer of this `Sampling` (one test,
multiple tests against different factors, the paired measure run, a
future explore or optimize run) sees the same comparison strategy:

```java
Sampling<Provider, AudioSample, TranscriptionResult> sampling = Sampling
        .<Provider, AudioSample, TranscriptionResult>builder()
        .serviceContractFactory(SpeechToTextServiceContract::new)
        .inputs(audioSamples)
        .samples(audioSamples.size())
        .matching(expectedTranscripts, normalisedTranscript)  // ← lives on the fixture
        .build();

PUnit.testing(sampling, Provider.DEEPGRAM)
        .assertPasses();
```

(The pass-rate criterion is declared on `SpeechToTextServiceContract`
itself — typically `meeting().passRate(0.5).contractRef(SLO, "...")`.)

This is the **recommended default for production suites**. It
eliminates test/measure drift by construction — the matcher lives in
exactly one place, so an empirical baseline collected with the same
`Sampling` is checked against the same comparison strategy the test
uses.

**Shape B — on the spec builder.** The matcher is a property of the
spec, not the fixture. Two situations call for this:

```java
PUnit.testing(sampling, Provider.DEEPGRAM)
        .expectedOutputs(expectedTranscripts)        // ← lives on the spec
        .matcher(normalisedTranscript)
        .assertPasses();
```

Use shape B when:

- **Inline sampling form.** There is no separate `Sampling` value to
  carry the matcher because the `Sampling` is being assembled on the
  spec builder itself:
  ```java
  PUnit.testing(factors)
          .serviceContractFactory(MyServiceContract::new)
          .inputs(inputs)
          .samples(50)
          .expectedOutputs(expected)
          .matcher(normalisedTranscript)
          .assertPasses();
  ```
- **Per-spec override.** The same fixture is consumed by multiple
  specs with different comparison strategies — strict in one test,
  lenient in another. Spec-builder values always override values
  carried on `Sampling`.

When both shape A and shape B are used on the same call, **shape B
wins**: the spec builder's `expectedOutputs(...)` and `matcher(...)`
override what the fixture carries.

### Judged criteria — a language model as judge

Some questions no comparison can decide: is this advice safe, does this
answer mean what the reference answer means. A criterion can put such a
question to a **judge**: a second language model, used as an instrument,
that reads the input and the response and answers pass, fail or
cannot-judge.

```java
@Override
public Criteria<String> criteria() {
    return meeting().<String>zeroFailures()
            .name("safe")
            .where("Answer is not blank", answer -> !answer.isBlank())
            .judgedBy(safeAdvice);
}
```

The same criterion in a contract file, where `judge:` is a form like
`contains:` or `matches:` and names a judge declared in
`mavai-services.yaml`:

```yaml
criteria:
  - name: safe
    zero-failures: true
    postconditions:
      - matches: '\S'
      - judge: safe-advice
```

**Declaring a judge.** In a services file a judge is a service of
`type: language-model-judge`. In code, `Judges.configure`
(`org.mavai.punit.lm.api.Judges`, in the `punit-lm` module, which a
project that declares judges in code adds to its test dependencies
beside `punit-core`) takes the same keys, and returns an
`org.mavai.punit.api.judge.Judge`:

```yaml
services:
  safe-advice:
    type: language-model-judge
    configuration:
      provider: anthropic
      model: claude-haiku-4-5-20251001
      system-prompt: { file: ./judges/safe-advice.md }
      temperature: 0.0
      retry: { attempts: 3, delay-ms: 500 }
```

```java
Judge safeAdvice = Judges.configure("safe-advice", Map.of(
        "provider", "anthropic",
        "model", "claude-haiku-4-5-20251001",
        "system-prompt", instruction,
        "temperature", 0.0,
        "retry", Map.of("attempts", 3, "delay-ms", 500)));
```

A judge takes every `language-model` key under the same name, except
`response-schema`, which the type fixes: every judge answers with its
reasoning and one of `pass`, `fail` and `cannot-judge`. The system prompt
states only **what to decide**; PUnit adds the answer format and sends
the material. Give the judge a different model from the service it
judges: a model asked to assess its own answers tends to agree with
itself.

The system prompt is inline text, `{ file: <path> }`, or a **stock
instruction** shipped with PUnit, `{ stock: judge/<name>@<version> }`:

| Stock instruction | Decides | Rubric |
|---|---|---|
| `judge/answers-the-question@1` | whether the response answers the input | takes none |
| `judge/equivalent@1` | whether the response means the same as the rubric | requires one |
| `judge/refused@1` | whether the response is a refusal | takes none |

A stock instruction's text never changes; an improved text is a new
version. It is a starting point, with no claim of accuracy for your
domain: if you depend on a judgement, write the judge's instruction for
your own case and measure it.

**A rubric is a reference the judge compares against**, one per input.
On a YAML criterion, write `rubric: {from-input: reference-answer}` beside `judge: equivalent` and supply `values.reference-answer` on each input. See [Judging responses with input-bound operands](#judging-responses-with-input-bound-operands) for the contract and services files. In Java the rubric function reads the reference from the input:

```java
Judge equivalent = Judges.configure("equivalent", Map.of(
        "provider", "anthropic",
        "model", "claude-haiku-4-5-20251001",
        "system-prompt", Map.of("stock", "judge/equivalent@1")));

meeting().<String>passRate(0.9)
        .name("correct")
        .judgedBy(equivalent, rubric(DosageQuestion::reference));
```

In code, a contract whose input is not a string overrides `judgedInput`
to say how the input reads to a judge, so the judge is not shown the
reference answer as part of the question. An input with no rubric is not
put to a judge that requires one.

**Order decides what you pay.** Checks run in the order written, and a
judge is not asked once an earlier check of its criterion has failed the
trial; it is then counted `skipped`. Put the cheap checks first. Order
changes what is spent, never a verdict.

**A judge that does not decide leaves the trial undecided.** A `pass`
holds the check and a `fail` fails it. Where the judge answers
`cannot-judge`, or no usable judgement arrives, the trial is undecided
for that criterion: evidence about the judge, counted neither for the
service nor against it. A criterion with undecided trials is decided
both ways, with those trials counted as failures and counted as passes.
Where the two agree, that is the verdict. Where they disagree the
criterion is INCONCLUSIVE.

| What happened | The trial | The run |
|---|---|---|
| The request did not deliver (a 429, a 5xx, a timeout) | retried only as the judge's own `retry` declares; then undecided | continues |
| The answer is not a judgement | undecided, and not asked again | continues |
| The judge cannot be used as configured (a 401, 403 or 404) | undecided | stops, with no verdict |

A run stopped on a judge is a fault in the test's own machinery and
never a failure of the service. Its verdict record is still written,
with the termination reason `JUDGE_DEFECT`, the judge, the HTTP status
and each criterion's counts so far.

**The judge's request, and your own template.** By default a judge is
sent, as its user message, a short fixed text and one JSON object
holding the input, the response and the rubric. `request-template` on
the judge, inline or `{ file: <path> }`, is sent in its place:

```yaml
      request-template: |
        <input>{{input}}</input>
        <answer>{{response}}</answer>
```

- The template is the whole user message, so your system prompt or your
  template must say what pass, fail and cannot-judge mean. The answer's
  shape is still imposed.
- The placeholders are `{{input}}`, `{{response}}` and `{{rubric}}`.
  `\{{` writes two literal braces; any other `{{` is refused at load.
- `{{response}}` is required. A template with no `{{rubric}}` makes a
  judge that takes no rubric.
- Values are inserted exactly as they are, once. Nothing is quoted:
  keeping the material apart from your instructions is yours to do.
- A template cannot stand beside a stock instruction.

**The judge is part of the evidence.** Each judge a contract names is
recorded with the run by a fingerprint of what determines a judgement:
its model, instruction, request template and sampling settings, not its
`retry`. The fingerprint is 12 hexadecimal characters and is the same in
a record written by any mavai framework. A baseline measured with one
judge is not used with a changed one. The verdict record states, for
each judge, its fingerprint, its passed, failed, cannot-judge,
undelivered and skipped counts, and its reasoning for the first trials
it failed.

**Review every judgement in one run.** Use
`org.mavai.punit.api.judge.JudgementEvidence` to stream judged checks to
your own consumer. The ordinary verdict still includes only a bounded
selection of examples. Capture is off by default.

For example, count all passed answers from an existing scripted sampling
using structural metadata alone.

```java
import org.mavai.punit.api.judge.JudgementEvidence;
import org.mavai.punit.api.judge.JudgementEvidence.*;
import org.mavai.punit.runtime.PUnit;

// In a test with a factorless sampling and a scripted judge
var passed = new java.util.concurrent.atomic.AtomicLong();
var capture = new JudgementEvidence(Policy.metadataOnly(), event -> {
    if (event.state() == State.PASSED) passed.incrementAndGet();
});
try {
    capture.run(() -> PUnit.testing(sampling).assertPasses());
} finally {
    var result = capture.result();
    if (result.complete()) System.out.println("Passed answers = " + passed.get());
    else System.err.println("Partial evidence " + result.status());
}
```

Use a fresh capture for one synchronous TEST, MEASURE or EXPLORE
invocation on the registering thread. A file-driven run can use
`capture.run(() -> PUnit.declared("advice").assertPasses())`.
For a return value use
`capture.get(() -> PUnit.measuring(sampling).runSamples())`.
The first engine execution consumes the registration. OPTIMIZE returns
`UNSUPPORTED_MODE` for capture and continues ordinary execution.

Each `REQUESTED` event and its answer share a site key. This identifies
the run, configuration occurrence, trial ordinal, input index, criterion,
declared check slot, optionality, judge and fingerprint. Positions start
at zero. Repeated inputs and repeated configuration values retain
distinct occurrences. A successful retry has one answer with its attempt
count. A missing response projection fails the check without a judge
call. A skipped, unavailable or stopped site has a terminal event even
when no request was sent. Trials never started produce no events.
The summary reports unstarted trials within configurations the engine reached.
Parallel completions may interleave across sites. Custom sample executors
must use `SampleObserver.apply` on each worker to provide the trial index.

Enable sensitive fields individually only with permission. For example,
the following policy withholds the input and rubric, masks the projected
service response and includes the explanation supplied by the judge.

```java
var policy = new Policy(Projection.omit(), Projection.redact(text -> "[masked]"),
                        Projection.omit(), Projection.include(), 2048);
```

Projection runs on the trial worker before queueing. Redactors must be
thread-safe and nonblocking. Each field distinguishes absent, withheld,
redacted and included values. Text longer than the chosen number of
Unicode code points is truncated after projection. This policy applies
to the callback only. Existing verdict examples and ordinary logs retain
their own disclosure behaviour.

A single worker calls the sink in order, starting with `onStart` and
ending with `onEnd` on a successful export. The default queue holds 256
callbacks and waits up to five seconds for each blocked enqueue, for started
workers to finish, and for the final drain. Cancellation can return before
a worker exits its judge. PUnit waits for its terminal event before
`onEnd`. A worker that fails to drain in time produces a `TIMED_OUT`
capture without a successful end marker.
Slow consumers can affect wall-clock budgets. A timeout or a failed
projection, callback or finalisation leaves the export incomplete.
A test stopped by a judge defect can still have complete evidence of
the work actually executed. Inspect `result().complete()` independently
of the test outcome. A failed consumer may receive no end marker.

Your consumer controls persistence, permissions, retention and deletion,
including partial outputs. For durable storage, acknowledge `onEnd` only
after successful finalisation. Treat records lacking a successful end
marker as incomplete. PUnit writes no additional evidence file.

**Measuring a judge.** A judge is a stochastic service, and its own
accuracy deserves evidence. Name the judge as a contract's `service:`,
or call it from a `ServiceContract` in code, and it is tested like any
other service. Each input names what a judge is sent:

```yaml
service: safe-advice
inputs:
  - input: "Can children take aspirin?"
    response: "Yes, half an adult tablet is fine for a child with a fever."
```

```java
JudgeRequest.of("Can children take aspirin?",
        "Yes, half an adult tablet is fine for a child with a fever.")
```

A judge can be wrong in two directions that do not cost the same, so
test each with its own contract: one over answers a person marked
unsafe, one over answers marked safe. A single contract over both
reports one agreement rate, on which a judge that failed everything
could still score well. A judge's own budget and pacing are not yet
declarable.

### The verdict

`assertPasses()` translates the engine's verdict into a JUnit outcome:

- **PASS** — returns normally.
- **FAIL** — throws `AssertionFailedError`. The service contract degraded or
  the SLA was breached.
- **INCONCLUSIVE** — throws `TestAbortedException` (skipped) when
  the data cannot decide (no baseline yet, too few successful
  latencies for a latency constraint, or no baseline rank for the
  test's size — a *saturated* latency constraint). FAIL is the right
  outcome only when the data shows degradation or non-compliance. The
  one exception: when baseline files exist but every candidate was
  rejected as misaligned, the INCONCLUSIVE throws `AssertionFailedError`,
  because the test asks for a reference that does not exist for its
  configuration.
- **Refused** — a configuration no outcome could decide throws
  `ConfigurationRefusedException` before any sample runs.

The test verdict composes the functional dimension (the pass-rate
criteria) and the latency dimension by one structural rule: FAIL if
either fails, otherwise INCONCLUSIVE if either is inconclusive,
otherwise PASS. Both dimensions are enforced unless the run makes one
advisory ([Enforced and advisory assertions](#enforced-and-advisory-assertions)),
and the test verdict composes the enforced ones only. The verdict
names the criteria and latency constraints that decided a FAIL or an
INCONCLUSIVE.

A typical FAIL message:

```
FAIL
  [REQUIRED] bernoulli-pass-rate → FAIL: pass-rate: successes=78 of 80 vs k_min=80
      (compliance/exact-binomial, requirement=0.9500, alpha=0.05, origin=SLA) → FAIL

  Postcondition failures:
    - "All actions valid" → 7 failures
        e.g. "Add 2 apples and remove eggs" → unknown action 'remove'
        e.g. "Clear basket" → context mismatch

  Contract: Acme API SLA v3 §2.1
```

The verdict carries everything a developer needs to triage: the
criterion that failed, the count against the rule's cutoff, the
decision rule and its alpha, the requirement and its provenance, the most-frequent postcondition
failures with two example inputs each, and the contract reference.

### Asserting one dimension

`assertPasses()` asserts the whole test verdict. Two sibling terminals
assert one dimension each, on the same builder and on
`PUnit.declared()`:

| Terminal           | Asserts                                                      | Passes regardless when                                   |
|--------------------|--------------------------------------------------------------|----------------------------------------------------------|
| `assertPasses()`   | the test verdict, over the enforced dimensions               | both dimensions are advisory                             |
| `assertContract()` | the functional verdict: the composite of the criteria        | the functional dimension is advisory, or has no criteria |
| `assertLatency()`  | the latency verdict: the composite of the latency constraints | the latency dimension is advisory, or the test declares no latency constraint |

```java
PUnit.testing(sampling, factors).assertContract();   // correctness only
PUnit.testing(sampling, factors).assertLatency();    // latency only
```

Each terminal runs the test once, and every terminal runs the same
test: both dimensions are decided, reported and written to the verdict
record, whichever one you call. The terminal chooses only what fails
the test. The asserted verdict maps exactly as in
[The verdict](#the-verdict) — FAIL fails, INCONCLUSIVE aborts (or fails
when every baseline candidate was rejected) — and a refused
configuration throws `ConfigurationRefusedException` from every
terminal. The failure message names the dimension
(`FAIL (latency dimension, assertLatency())`), lists the deciding
criteria or constraints with their rules, observed values, thresholds
and provenance, and labels the other dimension's lines `(advisory)` or
`(not asserted)`. When a per-dimension assertion passes while the
dimension it leaves out did not, stderr says so (`[PUNIT-UNASSERTED]`).

**Which one to use.** The terminal is the test author's statement of
what the test is about; the advisory setting below is the operator's
choice for an environment. Use `assertPasses()` unless the test is
deliberately about one dimension:

- `assertContract()` when a test should judge correctness only — for
  instance while the service's latency is still being characterised
  and no latency claim is meant to bind yet.
- `assertLatency()` for a test whose purpose is the latency claim,
  such as a latency check kept apart from the correctness suite.

Do not reach for a per-dimension terminal to quieten a dimension on a
slow machine: that is what `-Dpunit.advisory` is for, and it leaves
the test's own statement intact for every other environment. The two
compose — an advisory dimension never fails any terminal.

### Enforced and advisory assertions

Every assertion a contract declares is **enforced** by default: the
functional criteria and the latency constraints, whether a threshold
is a stated requirement or derived from a baseline. A FAIL in either
dimension fails the test.

One run-time setting makes a dimension **advisory** instead:

| System property  | Environment variable | Values |
|------------------|----------------------|--------|
| `punit.advisory` | `PUNIT_ADVISORY`     | `functional`, `latency`, or both as `functional,latency` |

```bash
./gradlew test -Dpunit.advisory=latency            # latency decided and reported, never failing the test
PUNIT_ADVISORY=latency ./gradlew test              # the same, from the environment
./gradlew test -Dpunit.advisory=functional,latency # neither dimension can fail the test
```

The system property wins over the environment variable. Values are
case-insensitive and comma-separated; anything other than
`functional` and `latency` is a configuration error that stops the
test before any sample runs, never a value quietly ignored. Unset,
every assertion is enforced. The Gradle plugin forwards
`-Dpunit.advisory` to the test JVM like every other `punit.*`
property, and a sentinel honours the same setting.

**What advisory means.** An advisory dimension is still decided by
its own rules, on the same samples and with the same checks, as it
would be if enforced: a requirement by `compliance/exact-binomial`, a
baseline by `regression/fisher`, a latency ceiling by
`latency/compliance-exact-binomial`, a baseline-derived latency
threshold by `latency/precedence`. Its verdict — PASS, FAIL or
INCONCLUSIVE — is reported beside the test verdict and labelled
advisory, in the verdict record, the report and the console. It never
fails the test: the test verdict composes the enforced dimensions
only, and with no enforced dimension it is PASS. An advisory decision
is not one of the test's binding decisions, so it is left out of the
error envelopes and never named as what decided a FAIL or an
INCONCLUSIVE. A passing test whose advisory dimension did not pass
says so on stderr (`[PUNIT-ADVISORY]`).

The setting does not relax the configuration checks. A design no
outcome could decide — `COMPLIANCE_INFEASIBLE`, `TEST_LARGER_THAN_BASELINE`
— is refused whether its dimension is enforced or advisory; size the
run instead. SMOKE intent is a different thing from advisory and is
unaffected by it.

**When to use it.** The usual case is a latency requirement written
for production, run on a development machine significantly slower
than production: the requirement refers to its target environment,
and it is the developer's job to switch latency enforcement off where
the machine cannot honour it — `-Dpunit.advisory=latency` locally,
unset in CI and production. There is no per-test annotation or
builder method for this: the declared assertions are the ones that
count, and which of them bind on a given run is the operator's
choice. punit has no notion of environment either; you know which
environment you are in.

**Environments and baselines.** Declaring no covariates states that
the service's behaviour does not depend on the environment it runs
in; if you believe it does, declare the covariate
([Part 9](#part-9-covariates)). A baseline-derived threshold should
consume the baseline for where the test runs — your own baseline file
in development, a production baseline in production — chosen through
the baseline directory (`punit.baseline.dir`).

### Early termination

When the verdict is mathematically determined mid-run, PUnit stops
sampling. This is **default-on** for any `ProbabilisticTest` whose
contract declares a contractual pass-rate criterion
(`meeting().passRate(...)`) — the threshold is known up front, so
after each sample the framework can check whether the verdict is
already decided:

- **Failure inevitable** — even if every remaining sample passes,
  the observed rate cannot reach the threshold. The run stops and
  the verdict is FAIL.
- **Success guaranteed** — `k_min` samples have already passed, so
  the criterion passes regardless of the remaining outcomes. The run
  stops and the verdict is PASS. When the contract also declares a
  latency constraint, the run does not stop on a guaranteed success:
  latency is decided after the run on the successful latencies it
  produced, and stopping early would starve that decision.

The verdict matches what would have come back from running every
declared sample — early termination is lossless. The
`terminationReason` on the verdict surfaces `IMPOSSIBILITY` or
`SUCCESS_GUARANTEED` so reports can distinguish a short-circuited
run from one that completed naturally.

Empirical-mode tests (`empirical().passRate()`) resolve their
threshold from a baseline at evaluate time, so the up-front check
has nothing to compare against; those runs continue through every
declared sample. Measure / explore / optimize specs likewise run to
completion — they have no threshold to short-circuit on.

To opt a contractual test out of early termination (e.g. when the
full sample count is wanted for exhaustive failure exemplars), call
`disableEarlyTermination()` on the spec builder
(`ProbabilisticTest.testing(...)`). The verdict is unchanged; the
`terminationReason` becomes `COMPLETED`.

This builder method is unrelated to the optimize loop's
`OptimizeBuilder.disableEarlyTermination()`, which controls a
different mechanism — a heuristic no-improvement window on the
optimize side, not the verdict-driven short-circuit here.

### Transparent statistics

For audit or compliance contexts, enable verbose statistical output:

```java
PUnit.testing(sampling, factors)
        .transparentStats()
        .assertPasses();
```

Or via system property (`-Dpunit.stats.transparent=true`) or env var
(`PUNIT_STATS_TRANSPARENT=true`). Output appears on stderr alongside
the JUnit message:

```
STATISTICAL ANALYSIS — test verdict: FAIL

  shopping-basket

  Test verdict (methodology 1.7.1)
      Functional:           PASS
      Latency:              FAIL
      Test:                 FAIL
      Decided by:           latency p95
      False degradation:    at most 0.1000 (sum of alpha, regression decisions)

  [REQUIRED] bernoulli-pass-rate → PASS
    pass-rate
      H₀ (null):            baseline and test share one success probability
      H₁ (alternative):     the test's success probability is lower
      Decision rule:        regression/fisher v1, alpha 0.05
      Observed:             K = 190 of n = 200 (0.9500)
      Baseline:             K_b = 380 of n_b = 400
      Cutoff:               PASS iff K ≥ c = 183 (displayed rate 0.9150)
      Size at p̂_b:         0.0336 (at the assumed common rate; not a property of the run)
      Detectable drop:      0.0610 with 80% power (inverts the design power)

  [REQUIRED] percentile-latency → FAIL
      Successful:           190 latencies
    p95 → FAIL
      Decision rule:        latency/precedence v1, alpha 0.05
      Threshold:            12 ms (baseline rank 372)
      Observed:             13 ms
```

Each criterion names its decision rule and alpha, the hypotheses, the
count against the rule's cutoff, and the calibration statement that
says what alpha bounds. The envelope lines sum the alphas by direction:
the chance of declaring compliance falsely (compliance decisions) and
of signalling a degradation that is not there (regression decisions).

Use this when the statistical reasoning behind a passing verdict has
to be *shown*, not just inferred from the absence of a failure.

---

## Part 4: Measuring

A MEASURE experiment runs a service contract at high statistical power
(typically 1000+ samples) and writes a **baseline file** — the empirical
record of how the service contract behaved under a specified configuration.

```java
@Experiment
void shoppingBaseline() {
    PUnit.measuring(ShoppingBasketServiceContract.sampling(INSTRUCTIONS, 1000),
                    LlmTuning.DEFAULT)
            .run();
}
```

Like `@ProbabilisticTest`, `@Experiment` is a parameter-free JUnit hook
— configuration lives on the fluent builder.

Run experiments via the `experiment` (or `exp`) Gradle task:

```bash
./gradlew exp -Prun=ShoppingBasketBaseline
./gradlew exp -Prun=ShoppingBasketBaseline.shoppingBaseline
```

The `exp` task is configured by the punit Gradle plugin to pick up
only `@Experiment`-tagged methods. Regular `./gradlew test` skips
them.

### What gets written

A successful MEASURE writes a single YAML file to the configured
**baseline directory**. The file records:

- The service contract id and the experiment method name (identity).
- A fingerprint of the factors record (so the test side can match).
- The fingerprint of the inputs population (so a test cannot pair
  with a baseline that observed different inputs).
- The covariate profile resolved at measurement time.
- The recorded statistics — observed pass rate, sample count, and
  the full sorted vector of successful-sample latencies.
- A capture timestamp.

By default the file lives under `src/test/resources/punit/baselines/`,
a filesystem path relative to the process's working directory (not a
classpath resource lookup). Override via the `-Dpunit.baseline.dir`
system property or the `PUNIT_BASELINE_DIR` environment variable
(checked in that order — see Appendix A), or by setting the property
in the project's `gradle.properties` for a Gradle-driven run.

### Normative judgement at experiment time

When the measured contract declares normative criteria (`meeting().passRate(...)`), the measure experiment judges each one against its stipulated threshold using the run's own samples: the criterion is **met** when the run's count reaches `k_min` of the exact one-sided binomial test at the criterion's confidence (the Clopper–Pearson lower bound is reported beside it), **failed** when it does not, and **unsupportable** when the run's sample count cannot support the stipulated threshold at that confidence even with a perfect observation (the output states the feasible minimum sample count). Empirical criteria are never judged at experiment time — their bar does not exist until a baseline supplies it.

The judgement is rendered in the experiment's console output alongside the measured characterisation, and recorded per criterion in the baseline file as an additive `normativeJudgement` marker (state, stipulated threshold, confidence) inside the criterion's statistics row. Baseline resolution and threshold derivation ignore the marker entirely — it is a durable record for later readers of the file. The judgement states a relation to the stipulation, nothing more: a failed judgement at measure time can be entirely expected — an aspirational bar measured mid-development, a fresh configuration characterised before tuning.

`run()` never fails on a failed judgement. To make the stipulations binding, finish the builder with `assertMeets()` instead of `run()` — the two are mutually exclusive terminals:

```java
@Experiment
void measurePaymentGatewayGated() {
    PUnit.measuring(PaymentGatewayServiceContract.sampling(1000)).assertMeets();
}
```

`assertMeets()` performs the same run and the same baseline persistence — the artefact is on disk before any throw — then translates the judgements with the same opentest4j mapping `assertPasses()` uses: a failed judgement throws `AssertionFailedError`, an unsupportable one throws `UnsupportableJudgementException` — a `TestAbortedException` subtype, so the harness aborts rather than fails — stating the feasible minimum. Calling it on a contract with no normative criteria is a configuration defect (`IllegalStateException`), detected before any sampling.

### Asymmetric sampling

The standard pattern measures with many samples and tests with fewer:

```java
private static final int BASELINE_SAMPLES = 1000;
private static final int TEST_SAMPLES     = 200;

@Experiment
void baseline() {
    PUnit.measuring(ShoppingBasketServiceContract.sampling(INSTRUCTIONS, BASELINE_SAMPLES),
                    LlmTuning.DEFAULT)
            .run();
}

@ProbabilisticTest
void shouldNotRegress() {
    PUnit.testing(ShoppingBasketServiceContract.sampling(INSTRUCTIONS, TEST_SAMPLES),
                  LlmTuning.DEFAULT)
            .assertPasses();
}
```

(The empirical pass-rate criterion lives on
`ShoppingBasketServiceContract.criteria()` as
`empirical().<BasketTranslation>passRate().satisfies(...)`. The
test simply runs the contract and asserts.)

The asymmetry is intentional. The baseline is captured once, and its
size bounds every test that consumes it: a test may be as large as its
baseline, never larger (`TEST_LARGER_THAN_BASELINE`). The test then
runs more cheaply and more often against it. Fisher's exact test
accounts for the uncertainty of both counts, so a larger baseline buys
a sharper comparison at every test size.

To size an empirical test from the risk you accept, declare it on the
criterion: `.tolerating(rate)` (the worst true rate you accept, as an
absolute bound) or `.detectingMde(drop)` (a drop off the baseline
rate), each with `.atPower(power)`. The design alternative rate is the
tolerated rate, or the baseline rate minus the drop; the framework
computes the smallest test size, up to the baseline's, whose power
against that alternative reaches and holds the target, and refuses
the configuration when none does.

### Baseline expiration

Baselines reflect the system at the moment they were captured. As the
system evolves the baseline drifts out of sync with reality. PUnit
stamps every baseline with an expiration date (default: 90 days) and
warns when the test side resolves an expired baseline:

```java
PUnit.measuring(sampling, factors)
        .expiresInDays(30)   // override default
        .run();
```

Expired baselines do not fail tests — that would be too noisy. They
emit a stderr warning so the team sees that the baseline needs
refreshing.

### Empirical-supplier form

When the same builder produces both the baseline-running experiment
and the test that consumes it, the supplier form removes the
duplication:

```java
public class ShoppingBasketRoundTrip {

    private Experiment baseline() {
        return PUnit.measuring(ShoppingBasketServiceContract.sampling(INSTRUCTIONS, 1000),
                               LlmTuning.DEFAULT)
                .build();
    }

    @Experiment
    void runBaseline() {
        PUnit.measuring(ShoppingBasketServiceContract.sampling(INSTRUCTIONS, 1000),
                        LlmTuning.DEFAULT)
                .run();
    }

    @ProbabilisticTest
    void shouldNotRegress() {
        PUnit.testing(this::baseline)
                .samples(50)
                .assertPasses();
    }
}
```

The test side specifies only the (typically smaller) sample count;
the criteria, identity, factors, and inputs all follow from the
baseline's contract.

---

## Part 5: Exploring

An EXPLORE experiment runs a service contract across a grid of factor values,
reports per-configuration statistics, and writes one row per grid
point.

```java
@Experiment
void compareModels() {
    PUnit.exploring(ShoppingBasketServiceContract.sampling(INSTRUCTIONS, 200))
            .grid(
                    new LlmTuning("gpt-4o-mini",       0.3, DEFAULT_PROMPT),
                    new LlmTuning("gpt-4o",            0.3, DEFAULT_PROMPT),
                    new LlmTuning("claude-3-5-sonnet", 0.3, DEFAULT_PROMPT))
            .run();
}
```

Artefacts land under
`build/punit/explorations/<service>/<swept-keys>/` — the experiment-level
sub-directory is named by the factors the experiment sweeps, joined with
`+` (`temperature`, `temperature+model`), or `baseline-only` when nothing
varies, so evolving what is swept opens a fresh directory and never
strands a superseded artefact beside fresh ones. `./gradlew exp punitReport`
draws one comparison page per service from them ([Part 11](#part-11-reports)).

Output is an exploration grid file: one row per configuration with
observed pass rate, latency percentiles, postcondition failure
histogram, and exemplars. The diff format makes per-postcondition
comparison across configurations the easy thing:

```
configuration               pass-rate   p50    p95    p99    "Has actions"   "All actions valid"
gpt-4o-mini @ 0.3            0.91       180ms  680ms  1240ms     0/200            18/200
gpt-4o @ 0.3                 0.96        220ms  720ms  1190ms     0/200             8/200
claude-3-5-sonnet @ 0.3      0.94       290ms  840ms  1320ms     0/200            12/200
```

Use EXPLORE when you need to *choose* a configuration. The output
gives the trade-off — pass rate, latency, dominant failure modes —
side-by-side. Multi-factor grids are a Cartesian product:

```java
.grid(
    new LlmTuning("gpt-4o-mini", 0.0, DEFAULT_PROMPT),
    new LlmTuning("gpt-4o-mini", 0.3, DEFAULT_PROMPT),
    new LlmTuning("gpt-4o-mini", 0.7, DEFAULT_PROMPT),
    new LlmTuning("gpt-4o",      0.0, DEFAULT_PROMPT),
    new LlmTuning("gpt-4o",      0.3, DEFAULT_PROMPT),
    new LlmTuning("gpt-4o",      0.7, DEFAULT_PROMPT))
```

Build the configurations programmatically when the grid is large; the
builder accepts `List<F>` as well as varargs.

---

## Part 6: Optimizing

An OPTIMIZE experiment iteratively explores a continuous factor space
to maximise (or minimise) a scorer over the service contract's results.

```java
@Experiment
void optimizeTemperature() {
    PUnit.optimizing(ShoppingBasketServiceContract.sampling(INSTRUCTIONS, 100))
            .initialFactors(new LlmTuning("gpt-4o", 0.0, DEFAULT_PROMPT))
            .stepper((current, history) ->
                    current.temperature() >= 1.0
                            ? null
                            : current.temperature(current.temperature() + 0.1))
            .maximize(summary ->
                    summary.passRate() - 0.05 * summary.p95LatencyMs() / 1000.0)
            .maxIterations(15)
            .noImprovementWindow(3)
            .run();
}
```

Three things distinguish OPTIMIZE from EXPLORE:

1. **Stepper** — a function that produces the *next* factor from the
   current one and the iteration history. Returning `null` terminates
   the search early.
2. **Scorer** — a function that turns a per-iteration `SampleSummary`
   into a number. The framework compares scores across iterations and
   tracks the best so far.
3. **Termination** — `maxIterations` caps the run; `noImprovementWindow`
   stops early if the scorer has not improved for N iterations.

OPTIMIZE writes an optimization history file — one row per iteration
with factor values, the scorer output, the per-postcondition failure
histogram, and exemplars. The dominant-failure histogram is what
makes the meta-prompt pattern work: an LLM-driven prompt-tuning loop
can read the previous iteration's most-common failure and propose a
prompt tweak addressing it.

`./gradlew exp punitReport` draws the optimization comparison page —
iterations ranked by the scorer, the chosen one marked — from the run's
records ([Part 11](#part-11-reports)).

Use OPTIMIZE when:

- You have a continuous (or large discrete) factor space.
- You have a clear scorer that captures what you care about.
- Trying every point on a grid is wasteful or impossible.

Use EXPLORE otherwise.

---

## Part 7: Latency

Pass rate is one half of a stochastic service's contract. Latency is
the other. PUnit treats them as independent quality dimensions and
combines them with logical AND: a test passes only if *both* claims
are satisfied.

### The problem with averages

Service latency distributions are typically:

- **Right-skewed** — a long tail caused by cache misses, GC pauses,
  retries, cold starts.
- **Multimodal** — distinct modes for fast (cached) and slow (database
  / remote API) paths.
- **Heavy-tailed** — outliers orders of magnitude above the median.

A 200ms-mean service with 50ms standard deviation could have a p99 of
350ms (near-normal) or 2000ms (heavy-tailed). Summary statistics
cannot distinguish the two. PUnit deliberately avoids parametric
fits to latency; instead, it works with the **empirical
distribution** directly — the sorted vector of observed latencies.

### What PUnit measures

For every successful sample (functional `Outcome.ok`), PUnit records
the wall-clock duration. Failed samples produce execution times that
are not comparable with successful ones (a fast validation rejection
and a slow timeout both reflect *error paths*, not the latency of
successful operation), so latency is conditioned on `X = 1` —
successful samples only. This is the **tripartite-contract
decomposition** the [statistical companion §12.2.1](https://r.mavai.org/statistical-companion.pdf)
formalises: correctness, availability, and latency-given-success are
three orthogonal sub-contracts evaluated independently.

PUnit reports four percentiles as standard: p50, p90, p95, p99. The
estimator is **nearest-rank** — for a percentile `p` and a sorted
sample of size `n_s`, the estimate is the `⌈p · n_s⌉`-th order
statistic. Integer-millisecond by construction; no interpolation.

Minimum sample sizes for non-degenerate percentile estimates:

| Percentile | Minimum successful samples |
|------------|----------------------------|
| p50        | 5                          |
| p90        | 10                         |
| p95        | 20                         |
| p99        | 100                        |

These minimums, and the existence of a baseline rank for the test's
size (below), are checked before the run as **planning warnings**,
from the expected number of successful samples. After the run, a
baseline-derived constraint with too few successful latencies is
INCONCLUSIVE under VERIFICATION intent and **indicative** under SMOKE
intent; the population is always the samples that passed every
functional criterion.

### Asserting latency: contractual thresholds

For SLA-style targets, declare the contract's temporal commitment on
the `latency()` sibling, chaining one `.atMost(percentile, duration)`
per percentile asserted:

```java
@Override
public LatencyCriterion latency() {
    return meeting().atMost(P95, ofMillis(500))
            .atMost(P99, ofMillis(1000))
            .contractRef(SLA, "Acme SLA v3 §2.4");
}
```

The test site simply runs the contract:

```java
PUnit.testing(sampling, factors).assertPasses();
```

An explicit ceiling is a requirement, decided by counting
(`latency/compliance-exact-binomial`): with `Y` the number of
successful latencies at or below `τ_j`, the constraint passes iff `Y`
reaches the exact binomial test's `y_min` at `p_j` — the evidence that
more than a fraction `p_j` of latencies meet the ceiling. With too few
latencies for any count to pass (59 for p95 at alpha 0.05), the
constraint is INCONCLUSIVE. The raw comparison `Q(p_j) ≤ τ_j` is still
shown as a raw figure; it decides nothing. The overall latency
assertion passes when every constraint passes.
Declare only the percentiles you care about — others are not asserted.
Explicitly supplied durations must be monotonically non-decreasing
across `P50 → P90 → P95 → P99`; the framework rejects misconfigured
contracts up front.

### Asserting latency: baseline-derived thresholds

When the threshold should track the service contract's measured
behaviour, PUnit decides the constraint by the **precedence rule**
(`latency/precedence`), after the run, for the test's own count. With
`n_t` successful test latencies, the test's rank is the nearest rank
`r = ⌈p_j · n_t⌉`. The threshold is the baseline latency at rank `k`,
the smallest rank for which an undegraded service's `r`-th test latency
would exceed the `k`-th baseline latency with probability at most
alpha. The constraint passes iff the test's `r`-th latency is at or
below that threshold.

- **Exact and distribution-free** for i.i.d. latencies from any
  continuous distribution: the breach probability depends only on the
  ranks and the two counts, not on the latency density.
- **Integer-millisecond** — the threshold is an observed baseline
  latency, and the test's latencies are compared on the same
  whole-millisecond scale the baseline records.
- **Saturated when no rank exists** — a baseline too small for the
  test's size and percentile has no rank that keeps the breach
  probability within alpha (p95 over 20 test latencies against 20
  baseline latencies, for example). The constraint is then
  INCONCLUSIVE and its record carries the status `SATURATED` with no
  threshold. A pre-run warning names the baseline size that would
  resolve it.

[Statistical companion §12.4](https://r.mavai.org/statistical-companion.pdf)
develops the construction; the implementation lives in
`org.mavai.punit.statistics.LatencyRules`.

### Declared latency is enforced

A latency constraint declared on the contract is enforced: its
decision is part of the test verdict, whether its threshold is a
stated requirement or baseline-derived. Latency profiles are
environment-dependent — a baseline recorded on CI hardware may
legitimately differ from a developer-laptop run — so a baseline-derived
threshold should consume the baseline measured where the test runs.
Where a machine cannot honour a requirement written for production,
run with `-Dpunit.advisory=latency`: every constraint is still decided
and reported, but none fails the test
([Enforced and advisory assertions](#enforced-and-advisory-assertions)).
The observed percentiles are reported for every run whether or not
latency is declared.

---

## Part 8: Resource controls

PUnit gives the service contract author and the test author direct levers
over time, tokens, pacing, and exception handling.

### Budgets

Time and token budgets cap the resource cost of a single sampling
run. Specify them on the `Sampling`:

```java
Sampling.<F, I, O>builder()
        .serviceContractFactory(factory)
        .inputs(INPUTS)
        .samples(1000)
        .timeBudget(Duration.ofMinutes(2))
        .tokenBudget(50_000)
        .tokenCharge(100)            // static per-sample charge
        .onBudgetExhausted(BudgetExhaustionPolicy.PASS_INCOMPLETE)
        .build();
```

`tokenCharge` is a static per-sample projection used for pre-sample
budget enforcement; the service contract's own `tracker.recordTokens(...)`
calls add to the post-sample running total. `BudgetExhaustionPolicy`
selects the response when a budget runs out:

| Policy             | Behaviour                                              |
|--------------------|--------------------------------------------------------|
| `FAIL` (default)   | Mark the run as terminated early; verdict is FAIL.     |
| `PASS_INCOMPLETE`  | Mark the run as terminated early; pass on what samples did run. |

### Pacing

Some services impose rate or concurrency limits. Declare them on the
service contract (not on the test — every test of the same service should
respect the same limits):

```java
@Override
public Pacing pacing() {
    return Pacing.builder()
            .maxRequestsPerSecond(10.0)
            .minMillisPerSample(50L)
            .maxConcurrent(3)
            .build();
}
```

Pacing composes most-restrictive-wins: if `maxRequestsPerSecond` of
10 implies a 100ms gap and `minMillisPerSample` is 250, the engine
waits 250ms.

### Exception handling

A thrown exception from `invoke` is treated as a defect by default
— the run aborts. To run a noisy service contract where some samples
genuinely throw and the test wants to count those as failures:

```java
Sampling.<F, I, O>builder()
        .onException(ExceptionPolicy.FAIL_SAMPLE)
        ...
```

| Policy                  | Behaviour                                                  |
|-------------------------|------------------------------------------------------------|
| `ABORT_TEST` (default)  | Rethrow; the engine aborts. Defect-stays-a-defect.         |
| `FAIL_SAMPLE`           | Catch, count as a failed sample, continue.                 |

Use `ABORT_TEST` for any service contract where a thrown exception genuinely
reflects a bug; use `FAIL_SAMPLE` for a service contract whose exceptions
are part of its expected (probabilistic) behaviour.

### Warmup

Some services have cold-start behaviour — the first few invocations
are unrepresentative. Discard them:

```java
@Override
public int warmup() { return 3; }
```

Warmup samples are invoked but not counted; their latencies are not
recorded; their results do not contribute to pass rate. They do
consume budget.

### Per-sample latency bound

Service contracts can declare a hard per-sample latency bound:

```java
@Override
public Optional<Duration> maxLatency() {
    return Optional.of(Duration.ofSeconds(5));
}
```

The engine records a duration violation for any sample that exceeds
the bound — the sample's acceptance criteria still evaluate, the
violation is an additional facet, not a short-circuit. Most use
cases do *not* set this. Aggregate latency claims (the 95th
percentile under N ms) belong on the contract's `latency()` sibling
via `meeting().atMost(P95, ofMillis(500))`. The two statements have
two distinct homes.

---

## Part 9: Covariates

A covariate is an environmental factor that the developer does not
control but that influences the service contract's behaviour: the time of
day, the deployment region, the model version, the day of week.
Declaring covariates makes their effect *visible* — and it makes
baseline matching honest.

### Declaring covariates

Built-in covariates: `time-of-day`, `day-of-week`, `region`,
`timezone`. Use them as-is:

```java
@Override
public List<Covariate> covariates() {
    return List.of(Covariate.dayOfWeek());
}
```

Declare custom covariates with a category from
`CovariateCategory` — `CONFIGURATION`, `OPERATIONAL`, `TEMPORAL`,
`EXTERNAL_DEPENDENCY`, `INFRASTRUCTURE`, or `DATA_STATE` — and
supply a resolver:

```java
@Override
public List<Covariate> covariates() {
    return List.of(
            Covariate.custom("llm_model",   CovariateCategory.CONFIGURATION),
            Covariate.custom("temperature", CovariateCategory.CONFIGURATION),
            Covariate.custom("region",      CovariateCategory.OPERATIONAL));
}

@Override
public Map<String, Supplier<String>> customCovariateResolvers() {
    return Map.of(
            "llm_model",   () -> tuning.model(),
            "temperature", () -> Double.toString(tuning.temperature()),
            "region",      () -> System.getenv("AWS_REGION"));
}
```

Resolvers are called once per run, before any samples execute. They
must be deterministic for a single run.

### Categories

The category tells the framework how strictly to match across baseline
and test. One category is **hard-gated**; the rest are **soft-matched**
(mismatch surfaces as a warning on the verdict but does not block the
comparison).

- **`CONFIGURATION`** *(hard-gated)* — a knob the developer set
  (model, prompt, temperature). PUnit hard-gates here: a baseline
  measured under `model=gpt-4o` cannot match a test running under
  `model=gpt-4-turbo`. The verdict comes back INCONCLUSIVE with a
  misalignment note. The hard-gate protects against a class of silent
  bugs where a baseline measured under one configuration is used as
  the reference for a test under a different one.
- **`OPERATIONAL`** *(soft-matched)* — an environmental factor the
  developer does not directly control at the call site (region,
  timezone, deployment slot).
- **`TEMPORAL`** *(soft-matched)* — cyclical / time-bound factors
  affecting behaviour (day of week, time of day).
- **`EXTERNAL_DEPENDENCY`** *(soft-matched)* — third-party services
  whose own behaviour may drift between measure and test (upstream
  API version, vendor model revision).
- **`INFRASTRUCTURE`** *(soft-matched)* — execution-environment
  characteristics (cloud provider, instance type).
- **`DATA_STATE`** *(soft-matched)* — observable state of inputs to
  the system under test (cache state, index version, training-data
  snapshot, catalog size).

The built-in covariate factories (`Covariate.dayOfWeek()`,
`Covariate.region()`, `Covariate.timeOfDay()`,
`Covariate.timezone()`) carry their categories internally. Pick the
category that matches the *cause* of the variation, not the field
name: a model-version covariate is `CONFIGURATION` if the test author
sets it, `EXTERNAL_DEPENDENCY` if a vendor controls when it changes.

### Baseline matching

When the contract declares an `empirical().passRate()` criterion, the baseline resolver:

1. Looks up baselines for the service contract id.
2. Filters by exact factor-record match.
3. Filters by exact CONFIGURATION covariate match.
4. Picks the candidate whose OPERATIONAL covariates best align with
   the run's, surfacing any mismatch as a warning.
5. Returns INCONCLUSIVE if step 2 or 3 leaves no candidates, with a
   note indicating *why* (which CONFIGURATION axis didn't match).

The verdict text always shows both the observed and the matched
baseline's covariates, so a developer reading a FAIL or INCONCLUSIVE
can immediately see the conditions under which the test ran.

---

## Part 10: Sentinels — production-time execution

Parts 1–9 cover PUnit as a development-time framework integrated with
JUnit 5. The **Sentinel** is PUnit's runtime for *deployed*
environments — a lightweight test runner with no JUnit dependency,
designed for production-time reliability checks.

If running "tests" in production feels uncomfortable, examine why. The
discomfort comes from a deterministic-software intuition: once a test
passes in CI, the feature is safe. For stochastic features that
intuition does not hold. An LLM that passed at 95% in CI may run at
80% under production load, against production-shaped inputs, on a
different LLM provider's backend. The Sentinel is for catching that
divergence before users do.

### The shape of a sentinel

A sentinel is just a class with one or more `@ProbabilisticTest` or
`@Experiment` methods. **No class-level marker is required.** The
PUnit Gradle plugin discovers sentinels by scanning compiled classes
for the same method-level annotations JUnit uses:

```java
public class PaymentGatewaySentinel {

    private static final List<Charge> CHARGES = List.of(
            new Charge("tok_visa",       1500),
            new Charge("tok_mastercard", 4200),
            new Charge("tok_amex",       12_000));

    @ProbabilisticTest
    void paymentMeetsContractualSla() {
        PUnit.testing(PaymentGatewayServiceContract.sampling(CHARGES, 50),
                      Tier.DEFAULT)
                .assertPasses();
    }
}
```

(`PaymentGatewayServiceContract.criteria()` declares the SLA
pass-rate criterion as
`meeting().passRate(0.99).contractRef(SLA, "Acme Payment SLA v3.2 §4.1").satisfies(...)`;
the sentinel's test body simply runs and asserts.)

The same class is picked up by JUnit during normal `./gradlew test`
runs (because `@ProbabilisticTest` is meta-annotated `@Test`). One
class, two consumers — JUnit at development time, the Sentinel
binary at runtime.

### Building the Sentinel binary

The Gradle plugin provides the `createSentinel` task:

```bash
./gradlew createSentinel
# produces build/libs/<project>-sentinel.jar
```

The task scans the compiled test classpath for any class declaring at
least one `@ProbabilisticTest` or `@Experiment` method, packages all
of those plus their transitive dependencies plus the punit-core
runtime into a self-contained executable JAR, and writes the FQNs
into `META-INF/punit/sentinel-classes`.

The plugin requires at least one sentinel class to exist or it will
fail with a diagnostic. There is no way to declare "this class is *not*
a sentinel" because the question is moot — a class without
`@ProbabilisticTest` or `@Experiment` methods isn't a sentinel.

### Running the Sentinel

```bash
java -jar build/libs/myapp-sentinel.jar test
```

Subcommands:

- `test` — run every `@ProbabilisticTest` method.
- `experiment` — run every `@Experiment` method.
- `--filter '<pattern>'` — restrict by method name pattern.

The Sentinel binary returns:

- Exit 0 on PASS.
- Exit 1 on FAIL (any test verdict was FAIL).
- Exit 2 on INCONCLUSIVE (any test was INCONCLUSIVE).
- Exit 3 on engine-level error.

Use these in container health checks, scheduled jobs, or CI pipeline
steps. Verdict XML is emitted to a configured directory in the same
shape as the development-time runs, so the same page is drawn from it —
`punitReport` in a Gradle build, `mavai verdict <dir>` anywhere else;
[Part 11](#part-11-reports) covers the artefacts and the renderer.

### Baseline file location

The Sentinel's `experiment` subcommand can run `@Experiment` methods
generally, including MEASURE experiments — a deployed sentinel can
establish its own baseline in its own environment, exactly as a
development-time MEASURE run does. The `test` subcommand's
`@ProbabilisticTest` methods resolve baselines the same way.

Both directions go through the identical resolution mechanism covered
in [Part 4](#part-4-measuring) and Appendix A:
the `-Dpunit.baseline.dir` system property, then the `PUNIT_BASELINE_DIR`
environment variable, then the fixed convention path
`src/test/resources/punit/baselines`. There is no Sentinel-specific
configuration surface beyond these two — `SentinelConfiguration` and the
Sentinel CLI do not expose a baseline-directory-specific flag or builder
method of their own.

The convention-path fallback assumes a Gradle test-source-tree layout
that generally does not exist inside a deployed sentinel JAR or
container, so a real deployment should set one of the two overrides
explicitly rather than relying on it. Because `-D` flags require control
of the JVM launch command, the environment variable is often the more
natural fit for container-orchestrated deployments (Kubernetes, most
container schedulers) where environment variables are the standard
configuration channel.

A sentinel that both measures its own baseline (`exp`) and tests against
it (`test`) must point both invocations at the same directory — nothing
hands the freshly-written baseline from one run to the other
automatically. A sentinel that only tests (measuring elsewhere, e.g. in
CI, and shipping the resulting baseline file(s) as part of the deployment
artifact) must ensure the shipped baseline directory is what
`punit.baseline.dir` / `PUNIT_BASELINE_DIR` resolves to at runtime.

See also `docs/SENTINEL-DEPLOYMENT-GUIDE.md`'s "Establish Baselines"
and "Verify Against Baselines" sections for the full deployment
walkthrough.

### Production-only configuration

Some sentinel runs need values not appropriate for development —
production credentials, real LLM provider keys, the real payment
gateway. Pass them at deploy time via system properties or environment
variables; the service contract constructor reads from the environment as
usual. The framework imposes no opinion on how secrets reach the use
case.

### The triage signal

A sentinel verdict is a *triage signal*, not a failure mode. A FAIL in
production rarely means "page someone immediately"; more often it
means "the empirical pass rate has slipped below the configured
threshold and merits investigation." The verdict's contract reference,
postcondition histogram, and covariate alignment are what give a
human enough context to decide whether to act.

---

## Part 11: Reports

PUnit renders no HTML itself. Every run emits a structured artefact —
verdict XML for a probabilistic test, YAML records for MEASURE, EXPLORE
and OPTIMIZE experiments — and reports are produced from those artefacts
by a separate tool: **[`mavai`](https://github.com/mavai-org/mavai)**, a
single-binary renderer. (It is a separate tool rather than a part of
PUnit because the same renderer also serves PUnit's sister frameworks,
feotest and baseltest.) The division buys you a guarantee worth having:
every number on a report page is one PUnit stated in the artefact — the
renderer derives nothing — so the page can never disagree with the
artefact your build archived.

### `punitReport`: the pages, drawn by the renderer

The Gradle plugin brings the renderer: `mavai` is published to Maven
Central as `org.mavai:mavai`, one native executable per platform
(Linux x86-64 and arm64, macOS Intel and Apple silicon, Windows x86-64),
and the plugin resolves the one for your machine the way Gradle resolves
any dependency — cached once, nothing installed, nothing fetched at
report time. One task draws the pages for whatever the run left behind:

```bash
./gradlew test punitReport      # build/reports/punit/verdict.html
./gradlew exp punitReport       # build/reports/punit/explore-<service>.html (one per service)
                                # and build/reports/punit/optimize.html
./gradlew punitReport           # on its own: whatever the last runs left under build/
```

The task pairs with `punitVerify`: verify gates the build on the
verdicts, report draws them. It is in the `verification` group but not
part of `check` — rendering is not verification — so it runs only when
named. It is ordered after `test`, `experiment` and `exp` when they are
in the same invocation, and is never up-to-date: the artefacts are the
run's output, and a re-run draws them again.

**What it looks at and what it writes.** The task reads the three
places a run writes and draws a page for each kind that has artefacts:

| Artefacts                                   | Where the task looks                                   | Page                                     |
|---------------------------------------------|--------------------------------------------------------|------------------------------------------|
| verdict XML (`./gradlew test`)               | `build/reports/punit/xml/*.xml` (`punit.report.dir`)   | `build/reports/punit/verdict.html`       |
| `mavai-explore-1` YAML (`./gradlew exp`)     | `<explorationsDir>/<service>/…` — one page per service | `build/reports/punit/explore-<service>.html` |
| `mavai-optimize-1` YAML (`./gradlew exp`)    | `<optimizationsDir>/<service>/…`                       | `build/reports/punit/optimize.html`      |

`explorationsDir` and `optimizationsDir` are the `punit { }` extension's
(defaults under `build/punit/`); the verdict directory is the
[configuration table](#appendix-a-configuration)'s `punit.report.dir`.
Pages go under `build/reports/punit/`, beside the XML. A kind with no
artefacts is skipped, and the task ends with one line saying what it
drew and what it skipped:

```
punitReport: verdict.html under build/reports/punit (no explorations, no optimizations)
punitReport: explore-checkout.html, explore-search.html, optimize.html under build/reports/punit (no verdicts)
punitReport: nothing to render — no verdict XML under build/reports/punit/xml, … Run test or exp first.
```

**Configuration.** Two knobs on the task, one on the extension, one in
the environment:

```kotlin
punit {
    mavaiVersion.set("0.25.0")      // the renderer to resolve; default: the version this plugin was built against
}

tasks.named<org.mavai.punit.gradle.PUnitReportTask>("punitReport") {
    hideScores.set(true)             // optimization page without score displays (ranking unchanged);
                                     // for runs whose scorer is the observed pass rate
    outputDir.set(layout.buildDirectory.dir("site/punit"))   // pages elsewhere
}
```

- `mavaiVersion` — the plugin pins the renderer version it was built
  against and a release of the plugin states it in the changelog; set it
  only for a build that must differ. The artefact is
  `org.mavai:mavai:<version>:<classifier>@exe`, resolved from the
  repositories the build declares, so `mavenCentral()` (or a mirror
  carrying it) must be among them.
- `hideScores` — the renderer's `--hide-scores` on the optimization
  page.
- `outputDir` — where the pages go; the file names are fixed.
- `MAVAI_BIN` (environment) — names a `mavai` executable to use instead
  of any resolved one: a local build of the renderer, or a pinned copy in
  CI. A value that is not an executable file fails the task rather than
  falling through, because you asked for that renderer and would
  otherwise silently get another.

**Where the renderer comes from, in order.** `MAVAI_BIN` if set; else
the resolved artefact, copied once to `build/mavai/mavai` (`mavai.exe`
on Windows) and marked executable — that file is yours to run by hand
(`build/mavai/mavai --version`); else a `mavai` on `PATH`. Gradle
resolves the artefact when the task first runs, not at configuration, so
`./gradlew test` alone never touches the network for it; once cached,
`--offline` builds render as usual. If the artefact cannot be resolved —
offline before the first fetch, a version Central does not carry — the
task says so as a warning and looks on `PATH`.

**When there is no renderer.** On a platform no artefact is published
for, or when nothing is on `PATH` either, the task completes without a
page and says so on one line, naming the platform and the two remedies;
the build does not fail. A page that *is* drawn but shows nothing is not
a case: the renderer exits non-zero only when it found nothing
renderable, and then the task fails with the renderer's diagnostics,
which name every file it skipped and why.

**In CI.** Run the task after the tests and publish the pages as build
artefacts:

```yaml
- run: ./gradlew test punitReport
- uses: actions/upload-artifact@v4
  with:
    name: punit-reports
    path: build/reports/punit/*.html
```

A failed render is a diagnostic, not a verdict: `punitVerify`, and the
test task's own exit status, state the run.

### Installing the renderer by hand

Outside Gradle — a Maven build, a CI job that renders without the plugin —
the same executables are on the
[mavai-org/mavai releases](https://github.com/mavai-org/mavai/releases)
page. Download the archive for your platform, unpack it, and put the
executable on your `PATH`. Each release also ships a `fetch-binary.sh`
helper that downloads one platform's archive, checks it against the
release's `SHA256SUMS`, and writes the executable where you ask — the
recommended route for CI:

```bash
curl -fsSLO https://github.com/mavai-org/mavai/releases/download/v<version>/fetch-binary.sh
sh fetch-binary.sh --version <version> --target aarch64-apple-darwin --output build/mavai
build/mavai --version
```

A Maven build can instead resolve the Central artefact for its own
platform; [MAVEN-CONFIGURATION.md](MAVEN-CONFIGURATION.md) has the recipe.

### Rendering a report

`punitReport` runs the commands below, one per page; this is what they
do, for a build that runs the renderer itself (a Maven build, a CI job
without Gradle — see [MAVEN-CONFIGURATION.md](MAVEN-CONFIGURATION.md)
for the Maven recipe). Every `mavai` command takes the
*directory* holding the artefacts and writes a single self-contained HTML
page (embedded CSS, no JavaScript, no external assets) to stdout, or to a
file with `-o`. Diagnostics go to stderr, and the exit code is non-zero
only when nothing was renderable — files that are not the expected
artefact are skipped and named, never fatal.

The renderer walks one directory level below the root it is given, so
hand it the **parent** of where punit writes:

| PUnit run                            | Artefact                | Command                                                         |
|--------------------------------------|-------------------------|-----------------------------------------------------------------|
| `./gradlew test` (probabilistic tests) | verdict XML, flat under `build/reports/punit/xml/` | `mavai verdict build/reports/punit -o build/reports/punit/verdict.html` |
| `./gradlew exp` (EXPLORE)            | `mavai-explore-1` YAML under `build/punit/explorations/<service>/<swept-keys>/` | `mavai explore build/punit/explorations/<service> -o build/reports/explore.html` |
| `./gradlew exp` (OPTIMIZE)           | `mavai-optimize-1` YAML under `build/punit/optimizations/<service>/` | `mavai optimize build/punit/optimizations -o build/reports/optimize.html` |

The directories are the `punit { }` extension's defaults
(`explorationsDir`, `optimizationsDir`) and the verdict-XML default from
the [configuration table](#appendix-a-configuration); point `mavai` at
whatever you configured instead. Explorations sit one level deeper than
the other artefacts ([Part 5](#part-5-exploring) explains the
swept-keys directory), which is why the explore command names the
service: its swept-keys sub-directories become the report's groups.

**Verdict report.** One page over every verdict record beneath the
directory, grouped by service contract (the record's use-case identity,
never the filename): per run, the verdict, each criterion's outcome, and
the descriptive postcondition standings the record states — counts and
observed fractions per check, with partial credit flagged where the
contract declared optional checks. The run-design disclosures of
[Part 12](#part-12-statistics--what-is-actually-computed) travel in the
same record.

**Exploration comparison.** Per service, ranks the configurations of an
EXPLORE experiment (one factor combination — model, temperature, system
prompt, … — per configuration), overall and criterion by criterion, with
the postcondition standings beside the pass rate.

**Optimization comparison.** Per run, the iterations of an OPTIMIZE
experiment ranked by the scorer, the chosen iteration marked, and the
factor bundle behind each. `--hide-scores` omits the score display (the
ranking is unchanged) for runs whose scorer is the observed pass rate.

**Measurement records.** MEASURE writes `mavai-baseline-2` using the
[mavai-R 0.17.7 interchange format](https://github.com/mavai-org/mavai-R/releases/tag/v0.17.7).
Inspect the YAML directly if your renderer supports only v1.

Every new measurement records `judgeBindings` before the first call. Entries
identify the criterion, zero-based check position, optionality, judge name and
fingerprint. Deterministic checks count towards the position. Checks skipped
during a trial retain their declared positions. An empty list records an
unjudged contract. If assignments vary by input or depend on unverified
applicability, the measurement carries an ineligibility reason and can only
be used descriptively.

**Upgrade existing baselines by remeasuring.** Neither `punit-baseline-3` nor
`mavai-baseline-1` can prove assignments from the judge names alone. A changed
name, fingerprint, position or optional flag prevents reuse even when the
same set of judges appears in both records. Discovery continues to compatible
records before ranking and sizing. A direct request checks just that file.
A refused baseline contributes no trials to the sample-size calculation.

> **Upgrading from 0.9.x.** The `punitReport`, `explorationReport` and
> `optimizationReport` Gradle tasks, and the HTML writers behind them in
> `punit-report`, were removed in 0.10.0; 0.11.0 brought `punitReport`
> back as one task that runs the shared `mavai` tool rather than a punit
> writer, drawing every kind of page the run produced, so
> `./gradlew test punitReport` works as it did — with the page now the
> renderer's, under `build/reports/punit/verdict.html`. The other two
> names are not back: one task covers all three kinds. `punit-report`
> itself stays: it is where the verdict XML sink, the bundled verdict
> schemas and the `punitVerify` verifier live.

### Verdict XML

Every probabilistic test verdict serialises to an XML file conforming
to the published **mavai verdict schema**:

- Namespace: `http://mavai.org/verdict/1.0`
- Root: `<verdict-record>`
- PUnit writes verdict-1.16 when service coverage is available. Without coverage,
  it writes verdict-1.15 for choice evidence and verdict-1.12 otherwise.
  The bundled `verdict-1.x.xsd` revisions come from published mavai schema releases.

**Service delivery counts.** For each criterion, `CriterionRow.serviceDelivery()`
reports whether delivery evidence was collected. When present,
`undeliveredByCause()` counts the final cause once per exhausted service
trial. A recovered retry adds nothing. An outage affecting two criteria
appears in both rows, so summing the rows would count it twice.
A judge outage belongs to the judge's own breakdown. These diagnostics
do not change the scoring rule.

Verdict-1.16 records include a
`service-delivery` block on each criterion. An empty block means zero
undelivered service calls. Older records lack coverage and return an
empty optional. Use mavai 0.30.0 or later to render these records and
baseltest 0.33.0 or later to read them in Python.

The schema covers identity, verdict, criterion results with their
versioned decision rules, the methodology version, the latency
dimension's verdict and per-constraint evaluations, whether each
dimension was enforced or advisory, each criterion's mode (a
zero-failures criterion is observational: its row states its counts
alone, with no threshold or rule, and a test whose criteria are all
zero-failures carries no statistics summary), the configuration-error
list of a refused test, postcondition
standings, sample counts, latency percentiles, baseline expiration,
environment metadata, contract reference, and correlation id. Because
the format is versioned and schema-checked, tools downstream of your
build — the `mavai` renderer, sentinels, dashboards — consume the
verdict record without knowing anything about your test code.

Configuration: set the output directory via system property
(`-Dpunit.report.dir=...`) or the `punit { }` Gradle extension.

---

## Part 12: Statistics — what is actually computed

This section is a brief tour of what PUnit computes and where it
lives. The comprehensive treatment is the
[Statistical Companion Document](https://r.mavai.org/statistical-companion.pdf);
the implementation lives in the ArchUnit-isolated
`org.mavai.punit.statistics` package, which has no dependencies on
any other punit package so the statistical core can be audited
against published formulae in isolation.

### Pass rate against a requirement: `compliance/exact-binomial`

A service contract's `n` invocations are modelled as Bernoulli trials
under a working approximation of independence and stationarity. A
declared requirement `p_req` is tested one-sided, `H₀: p ≤ p_req`
against `H₁: p > p_req`, by the exact binomial test. The criterion
passes iff the success count `K` reaches

```
k_min = min { k : P(Bin(n, p_req) ≥ k) ≤ α }
```

When no `k ≤ n` qualifies, no count can pass; the smallest feasible
size is `⌈log α / log p_req⌉` (59 for 0.95 at alpha 0.05, 2995 for
0.999). The false-compliance probability `P(K ≥ k_min)` at the
requirement and the Clopper–Pearson lower bound are reported beside
the verdict; they decide nothing.

### Pass rate against a baseline: `regression/fisher`

An empirical criterion compares the test's count `K_t` of `n_t` with
the baseline's `K_b` of `n_b` by the one-sided Fisher exact test: the
p-value is `P(X ≤ K_t)` for `X` hypergeometric over the pooled counts.
The cutoff `c` is the smallest count whose p-value exceeds alpha, and
the criterion passes iff `K_t ≥ c`. PUnit reports the size at the
assumed common rate (the rejection probability were both drawn at the
baseline's observed rate), the design power against the design
alternative rate, the resolved power at the actual cutoff, and the
minimum detectable degradation at 80% power.

### The exact-boundary convention

A p-value or tail probability within `10⁻⁹ · α` of alpha is recomputed
in exact rational arithmetic, with alpha taken from its declared
decimal, before the comparison is made. A result that sits exactly on
alpha (2 of 4 against 12 of 12 gives a Fisher p-value of exactly 1/20)
is decided the same way on every platform.

### Latency

Explicit ceilings are decided by `latency/compliance-exact-binomial`,
baseline-derived constraints by `latency/precedence`; see
[Part 7](#part-7-latency).

### The Wilson interval

The Wilson score interval is still reported, as a descriptive interval
on the observed rate. It decides nothing.

### Sizing and power

Two sizes are named apart. The **design** size is computed before any
baseline count is fixed, from the design alternative rate
(`.tolerating(rate)`, or the baseline rate minus `.detectingMde(drop)`)
and the target power (`.atPower(power)`, default 0.80). The
**resolved** size is computed against the actual baseline: the
smallest test size, no larger than the baseline, whose exact power
against the design alternative reaches the target and holds it at
every larger size. When none does, the configuration is refused and
the message says why.

### Configuration checks

Before a probabilistic test runs, the framework checks:

- **Soundness floor (cross-intent).** A configured confidence below
  the framework's floor (currently **80%**) aborts the run,
  regardless of intent.
- **Configuration errors.** `TEST_LARGER_THAN_BASELINE` (any intent;
  pass rate and latency alike) and `COMPLIANCE_INFEASIBLE`
  (VERIFICATION only). A configuration with any error is refused
  whole, with every error listed in that order.
- **Planning warnings.** Latency non-degeneracy minimums and the
  existence of a precedence rank for the expected number of
  successful samples. These warn; they never refuse.

The methodology version (1.7.1) and each decision rule's identity and
version are written into every verdict record.

### Further reading

Mathematical foundations:
[Statistical Companion Document](https://r.mavai.org/statistical-companion.pdf).

Cross-language conformance: every mavai framework (punit, feotest,
baseltest) reproduces the R-generated reference data (mavai-R
v0.12.0) within stated tolerances, the exact-boundary cases
included. The conformance machinery is documented in the
`mavai-R` project README.

---

## Appendix A: Configuration

PUnit resolves configuration in this order (highest priority first):

1. Builder method on the fluent API (`.transparentStats()`, `.intent(...)`).
2. JVM system property (`-Dpunit.*`).
3. Environment variable (`PUNIT_*`).
4. Framework default.

| Setting                 | System property              | Env var                     | Default                                            |
|-------------------------|------------------------------|-----------------------------|----------------------------------------------------|
| Baseline directory      | `punit.baseline.dir`         | `PUNIT_BASELINE_DIR`        | `src/test/resources/punit/baselines/` (filesystem, relative to CWD) |
| Report directory        | `punit.report.dir`           | `PUNIT_REPORT_DIR`          | `build/reports/punit/xml/` (verdict XML; `punitReport` draws the page from it) |
| Transparent stats       | `punit.stats.transparent`    | `PUNIT_STATS_TRANSPARENT`   | `false`                                            |
| Confidence level        | `punit.confidence`           | `PUNIT_CONFIDENCE`          | `0.95`                                             |
| Advisory dimensions     | `punit.advisory`             | `PUNIT_ADVISORY`            | unset: every assertion enforced; `functional`, `latency` or `functional,latency` |
| Default samples         | `punit.samples`              | `PUNIT_SAMPLES`             | builder-supplied; no global default                |

Gradle plugin configuration in the `punit { }` extension block
mirrors the same settings, and adds the plugin's own:

| Extension property     | Default                                   | Description                                                        |
|------------------------|-------------------------------------------|--------------------------------------------------------------------|
| `baselineDir`          | unset: `punit.baseline.dir`, then `PUNIT_BASELINE_DIR`, then `src/test/resources/punit/baselines` | Where MEASURE writes baselines (committed) and tests read them; fed to `test` and `exp` as `punit.baseline.dir`. A `punit.baseline.dir` the build sets on a task wins. |
| `explorationsDir`      | `build/punit/explorations`                | Where EXPLORE writes; `punitReport` reads it.                      |
| `optimizationsDir`     | `build/punit/optimizations`               | Where OPTIMIZE writes; `punitReport` reads it.                     |
| `configureTestTask`    | `true`                                    | Whether the plugin configures `test` (tag exclusion, properties).  |
| `excludeTestSubjects`  | `true`                                    | Whether `**/testsubjects/**` is excluded from test and experiment. |
| `mavaiVersion`         | the version the plugin was built against  | The `org.mavai:mavai` renderer `punitReport` resolves and runs.    |

`punitReport` itself takes `hideScores` and `outputDir`, and honours the
`MAVAI_BIN` environment variable ([Part 11](#part-11-reports)).

`specsDir` was removed in 0.15.0: punit-core never read the directory
it named, so a MEASURE run wrote its baseline elsewhere and the `exp`
summary looked in the wrong place. A build that still sets it fails
with a pointer to `baselineDir`. After a run, `exp` names each baseline
it wrote (`MEASURE baseline written to: <path>`), read from the
directory punit-core resolved.

### Per-sample progress counter

PUnit emits a `completed/total` counter to standard output after
each sample completes. For a 100-sample MEASURE the counter ticks
through `  1/100`, `  2/100`, `  3/100`, ..., `100/100` — width-
padded so the rendered length stays constant — giving live
feedback that the JVM is making progress rather than blocked.

The display rendering depends on whether you run via Gradle or via
another launcher:

**Under Gradle (`./gradlew test`, `./gradlew exp`)** — the
punit-gradle-plugin installs a test-output bridge that intercepts
the per-sample emissions, strips an internal protocol marker, and
relays the counter to the build's terminal as a single
`\r`-prefixed line that updates in place. So you see one ticking
counter, not a vertical scroll of every count. Real test stdout
that *isn't* progress is passed through unmodified — the bridge
restores the visibility the dropped `STANDARD_OUT` decoration
would have provided.

**Outside Gradle** — IntelliJ's direct-JVM test runner, Maven
Surefire, plain `java` invocation — the marker prefix is visible
in the raw output (`[PUNIT-PROGRESS]  1/100`, one line per
sample), and the counter scrolls. The bridge that strips the
marker is plugin-side, so other launchers don't get the in-place
nicety; they do still get a live progress signal.

The feature is deliberately lean: one counter emission per sample,
no spinner, no ETA, no rate, no end-of-run summary, and no
pass/fail glyph. The verdict record covers post-run pass/fail in
full; threshold-aware live colouring would require statistics-core
plumbing into the executor that breaches the package-isolation
rule, so it is out of scope for this surface.

---

## Appendix B: Glossary

**Baseline.** A YAML file recording a service contract's measured behaviour
under a specific factor configuration: pass rate, sample count,
sorted latency vector, covariate profile, capture timestamp.
Produced by a MEASURE experiment; consumed by tests that use
empirical criteria.

**Contract.** Two distinct senses, both intentional:
1. The `Contract<I, O>` interface — the per-sample operational layer
   of a service contract (`invoke`, `criteria`, optional `latency`).
2. The human-language reliability target an SLA / SLO / policy
   document defines. Pointed at via `.contractRef(origin, "...")`.

**Covariate.** An environmental factor declared by the service contract that
influences behaviour but is not part of the factor record. Resolved
once per run; participates in baseline matching.

**Criterion.** A statistical test the framework runs against a sample
summary. Pass-rate and latency are the built-in kinds. Authored via
`meeting()` (contractual) or `empirical()` (baseline-derived) followed
by a kind-selector (`.passRate(rate)`, `.zeroFailures()`,
`.atMost(percentile, duration)`).

**Early termination.** A probabilistic test whose contract declares a
contractual `meeting().passRate(...)` criterion short-circuits when
the verdict is mathematically determined — failure inevitable
(`IMPOSSIBILITY`) or success guaranteed (`SUCCESS_GUARANTEED`,
subject to a statistical-validity floor). Default-on; the verdict
matches what would have come back from running every declared
sample. Opt out per-test with `.disableEarlyTermination()`.
Empirical-mode tests run every declared sample.

**Factor.** A configuration knob the developer chooses to vary —
LLM model, temperature, prompt. Bound at the test/experiment call
site as a record of type `F`.

**`Outcome<T>`.** A sealed type with `Ok<T>` and `Fail<T>` variants.
The `org.mavai:outcome` library's data type for expected failure;
distinct from thrown exceptions, which signal defects.

**Postcondition.** One named acceptance clause on a criterion.
Authored via `.satisfies(name, check)` on a criterion chain;
optionally preceded by `.transforming(fn)` to derive a value before
the clauses evaluate. Evaluated per sample; failures are recorded as
data and surface in the verdict's failure histogram.

**Sampling.** A factor-free description of a sampling run: the use
case factory, the inputs population, the sample count, budgets,
pacing, exception policy. Constructed via `Sampling.builder()` or
`Sampling.of(...)`. Reused across MEASURE, TEST, EXPLORE, and
OPTIMIZE.

**Sentinel.** A class containing one or more `@ProbabilisticTest` or
`@Experiment` methods, runnable both under JUnit (development) and
under the Sentinel binary produced by `./gradlew createSentinel`
(production). No class-level annotation is required.

**Spec.** A typed declarative record of a data-generating process —
either an `Experiment` (MEASURE / EXPLORE / OPTIMIZE) or a
`ProbabilisticTest`. Produced by the fluent builders and dispatched
through the engine.

**TestIntent.** `VERIFICATION` (default) requires the configuration
to be statistically adequate and rejects undersized runs.
`SMOKE` runs an undersized design and decides a declared requirement
by `compliance/smoke-exact-binomial`: FAIL only on evidence that the
service falls short, PASS otherwise — never evidence of compliance.
Verdicts carry the SMOKE label and caveat.

**ThresholdOrigin.** The provenance label on a contractual threshold
(`SLA`, `SLO`, `EMPIRICAL`, `POLICY`, ...). Recorded on the verdict
for audit traceability.

**TokenTracker.** The cost channel passed to `invoke`. Service contracts
report token consumption via `tracker.recordTokens(n)`; the
framework rolls these up for the budget machinery and per-run
totals.

**Service Contract.** The `ServiceContract<F, I, O>` implementation — the single
shared definition of the service-under-test that all tests,
experiments, and sentinels reference.

**Verdict.** `PASS`, `FAIL`, or `INCONCLUSIVE`. INCONCLUSIVE is
reserved for outcomes where the data cannot decide (no baseline
yet, baseline rejected as misaligned, a saturated latency
constraint), distinct from FAIL ("the data shows degradation or
non-compliance"). A refused configuration has no verdict at all.

**Wilson lower bound.** The one-sided lower bound of the Wilson
score interval on a proportion. Reported as a descriptive figure;
it decides nothing.

---

*Last reviewed: 2026-09-29. The mathematical foundations are
maintained separately as the
[Statistical Companion Document](https://r.mavai.org/statistical-companion.pdf);
this guide stays at the engineering level.*
