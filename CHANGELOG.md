# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/),
and this project adheres to [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Changed

- MEASURE writes mavai-R 0.17.7 family v2 baselines. TEST and power analysis
  require the same check-to-judge assignments before selecting a measurement
  or using its sample counts (#351). Remeasure legacy baselines before reuse.
- Baseline readers accept fractional millisecond percentiles and samples.
  Use `LatencyStatistics.preciseSortedLatenciesMs()` for fractional data.
  The original integer accessor rejects values it cannot represent.

## [0.20.0] — 2027-01-01

Declare a System One model as a criterion judge. Each selected verdict or undecided cause contributes one observation, with bounded evidence in all four run modes.

## [0.19.0] - 2026-12-31

Declare a decision model in YAML and measure per-occurrence shopping intent outcomes through the System One adapter in punit-lm.

## [0.18.0] - 2026-12-29

Declare per-input operands in `values` and reference them from criterion comparisons and judge rubrics with `from-input`. Existing `inputs[].expected` declarations keep their scoring and emit one deprecation warning per file. Baseline matching includes the complete assessment when a contract consumes a bound value. Measure, test, explore and optimize retain bounded evidence for each input occurrence.

### Added

- **Tests against the mock language-model server.** `punit-lm` gains the
  test task `mockServerTest`, part of `check`: punit's judge and
  language-model service against `mavai-mock-lm`, configured by mavai-R's
  `mock/judged.yaml`. They cover the golden judge requests, a rubric that
  never reaches the service, retry and the stop rule, undecided trials, and
  a judge's tokens and time kept apart from the service's. The build
  downloads the pinned server and checks its SHA-256, or runs the binary
  `MAVAI_MOCK_LM_BIN` names; a build that cannot obtain it fails.

## [0.17.0] - 2026-12-09

Judged criteria: a contract can hand a decision that no comparison can
make to a judge, a language model declared as a service and used as an
instrument. See "Judged criteria" in the user guide.

The HTML report, drawn by renderer 0.25.0, reads these records and shows
a judged check among a criterion's postconditions. It does not yet show a
judge's fingerprint, counts or reasoning; the console and the verdict XML
carry them.

### Added

- **A criterion can be decided by a judge.** `judgedBy(judge)` in the
  Java API, with a rubric per input through `rubric(...)`; the form
  `judge:` and its operand `rubric:` in contract files, wherever a form
  goes. The core types are `Judge`, `JudgeRequest`, `Judgement` (pass,
  fail, cannot-judge) and `JudgeAnswer`. Checks run in the order written,
  and a judge is not asked once an earlier check has failed the trial.
- **Undecided trials.** A cannot-judge, or a judgement that did not
  arrive, leaves the trial undecided: it counts neither for the service
  nor against it. A criterion with undecided trials is decided both ways
  and is INCONCLUSIVE when the two disagree. Baselines record undecided
  trials by cause.
- **The service type `language-model-judge`** in punit-lm, and
  `Judges.configure` for the same judge in code. Its system prompt is
  inline, a file, or a stock instruction: `judge/answers-the-question@1`,
  `judge/equivalent@1`, `judge/refused@1`.
- **Declared `retry`** on both language-model types.
- **A judge's user message can be the author's own.** By default a judge
  is sent a fixed text and one JSON object of the input, the response and
  the rubric. `request-template:` on a `language-model-judge`, inline or
  `{ file: <path> }`, is sent in its place, with `{{input}}`,
  `{{response}}` and `{{rubric}}` replaced exactly and once.
  `{{response}}` is required; any other `{{` is refused at load unless
  written `\{{`; a template with no `{{rubric}}` makes a judge that reads
  no rubric; the key cannot stand beside a stock instruction.
- **A judge can be the service under test.** Each input of a contract
  whose `service:` is a judge is an entry naming what a judge is sent:
  `input:`, `response:` and an optional `rubric:`, each a string. A
  judge's inputs take no other shape, and such an entry is refused in a
  contract whose service is not a judge.
- **A judge is part of a run's identity.** Each judge a contract names
  enters it by a fingerprint of its configuration (RFC 8785, SHA-256, 12
  hexadecimal characters), a declared request template included. A
  baseline measured with one judge is not used with a changed one.

### Changed

- **An HTTP 429 from a language model is a failed sample**
  (`rate-limited`). It used to abort the run.
- **Verdict records are verdict-1.12**, additive over 1.11. A criterion with
  trials a judge left undecided states them in `undecided`, apart from
  `fail`, and states `cause="decided-by-judge-failures"` when they decide
  it. Each judge a criterion names has a `judge` child: its fingerprint,
  its passed, failed, cannot-judge, undelivered and skipped counts, the
  undelivered judgements by delivery cause, the first three failed
  requests and the judge's reasoning for the first three trials it failed,
  with the counts beyond. Standings rows state `cannot-judge` and
  `judge-undelivered`. A judge that retries states its `retries`, and a
  failed request states the HTTP `status` of its last attempt. The token
  rows of `cost` and a budget's owner are not written yet.
- **A run stopped by a judge that cannot be used is recorded before the
  defect surfaces**: termination reason `JUDGE_DEFECT` naming the judge
  and what refused it, each criterion's counts so far, and no verdict
  value.
- **The console and the verbose statistical breakdown disclose each
  judge**: its fingerprint, its counts, the judgements that did not
  arrive and its reasoning for the trials it failed.
- **Conformance is held against mavai-R v0.17.1** (`mavaiRTag` and
  `mavaiRFormatsTag`; they were v0.16.3 and v0.16.1). The format corpus
  now carries judged checks, the judge type, the judged exchange, request
  templates and declared retry, all asserted. Two judged cases are
  declared exemptions beside the earlier ones, because they concern a
  judge's own `pacing:` and `budget:`, which this reader does not read
  yet.
- **`CriterionDecl.postconditions()` and `TransformingDecl.postconditions()`
  return every check declared** (`List<Postcondition<O>>`): plain, matching,
  input-aware and judged alike. They returned `NamedPostcondition` views,
  which cannot represent the new kinds; `NamedPostcondition` is removed.
  Read a check's name with `description()`.
- **Evaluating input-aware and judged checks is the framework's own
  business.** `TrialContext` lives in `org.mavai.punit.api.criterion` and
  is opaque: a contract builds one per trial with `TrialContext.of(contract,
  input, judgedInput)`, and only the framework's criteria read it. The
  `Postcondition.Judged` and `InputAware` declarations expose what they
  declare (`judge()`, `response()`, `rubric()`; `check()`), not how they
  are run. The factories that aggregate a run's judging are not public.
- **A run a judge's defect stops has no verdict, in memory and on record.**
  It is a `StoppedRun`, not a `ProbabilisticTestResult`, so nothing can read
  a verdict from it; the engine hands it to the runtime, which writes its
  record, and the spec is no longer written to (`ProbabilisticTest.stoppedResult()`
  is removed). `ProbabilisticTestVerdict.punitVerdict()` is an
  `Optional<PUnitVerdict>`, empty exactly when a judge's defect stopped the
  run, and such a record has `junitPassed` false. The XML record is
  unchanged. `InputCheck` and `RubricSource` no longer expose the methods
  that run them.
- **A postcondition evaluates only where it can.** `Postcondition` no
  longer declares `evaluate(value)`, `evaluateAll(value)` or
  `asOptional()`: a matching, input-aware or judged check cannot be
  evaluated from the value alone, and threw. `ensure(...)` returns a
  `Postcondition.Leaf`, which keeps `evaluate(value)`; a matching check
  keeps `match(expected, actual)`. A check is made optional with
  `.optional()` on its criterion's declaration.
- **A check made for one contract's inputs is refused under another.**
  `rubric(...)` and `perInput(...)` (and the factories behind them,
  `RubricSource.of` and `InputCheck.of`) remember the contract that made
  them. A trial run under any other contract refuses the check with a
  message naming both, instead of handing it an input of the wrong type. Sources and
  checks made over untyped inputs (`forInputs`, `satisfying`,
  `noRubricFor`) serve any contract.
- **`punitVerify` fails the build on a run a broken judge stopped**, as it
  does on a refused configuration: such a run measured nothing, and its
  record, which has no verdict, must not pass unnoticed. The failure
  message states the record's reason (`stopped on a judge defect: <judge>`).
  `VerdictVerifier.FailedVerdict` carries the verdict as an
  `Optional<PUnitVerdict>`, empty for such a run, and the record's
  `reason`.
- **A criterion that cannot be evaluated as declared ends the run under
  every exception policy** (`CriterionDefectException`, an
  `IllegalStateException`): a check made for another contract, a whole
  value or input sent to a judge that is not text, a matching check with no
  expected value. Under `FAIL_SAMPLE` these were counted as failed samples,
  against the service.
- **A judge's tokens are counted and disclosed.** The tokens a judge
  records on the tracker it is handed are kept apart from the service's:
  each finding carries its judgement's tokens (`JudgeFinding.tokens()`),
  `JudgeActivity.tokens()` sums them per judge and criterion, the console
  line of a judge states them, and the verdict record's `<cost>` carries
  one `<tokens kind="judge" model="unnamed" unsplit="…">` row per judge
  that reported any. `<cost>`'s attributes still count the service under
  test only, and the service's own token row is not written yet; the
  reader does not restore a judge's tokens from `<cost>`.
- **`PostconditionResult` is a sealed type of two kinds.** `Checked` is the
  result of a check that is not judged (`description`, `outcome`,
  `required`, as the record had); `Judged` is the result of a judged check,
  whose `JudgeFinding` decides its `status()`. The finding's `ending()` is
  a sealed `JudgeFinding.Ending`: `Failed`, `CannotJudge` and `Undelivered`
  carry their reason (the judge's explanation, or the failed delivery);
  `Passed` and `Skipped` carry none, so a reason cannot be missing or
  misplaced. `kind()` is derived from the ending, and `Judged.reason()`
  reads the ending's reason. `Postcondition.Judged` holds its rubric source
  as an `Optional`. A skipped or
  undecided judged check is no longer stored as a failed outcome:
  `failure()`, `failureReason()` and `failureName()` are empty for it.
  Construct a plain result with `new PostconditionResult.Checked(...)` or
  the `passed(...)` / `failed(...)` factories, which are unchanged;
  `outcome()` is on `Checked` only.
- **The format conformance tests run again when the corpus pin moves.**
  The fetched corpus was not an input of the test task, so a build after
  a moved pin could reuse the previous corpus's result.

### Fixed

These two fixes were prepared as 0.16.3, which was not published.

- **The verbose statistical breakdown states counts for a zero-failures
  criterion**: its analysis block and its per-criterion row read
  "1 failure in 200 samples (zero failures required)", with no observed
  rate and no threshold.
- **The verdict XML reader reads the `<statistics>` threshold back** as the
  minimum pass rate; it read 0, so a mixed record read and re-written
  stated threshold 0.

## [0.16.2] - 2026-11-16

### Changed

- **The Gradle plugin resolves the mavai renderer 0.25.0** (was 0.24.0),
  which renders a verdict-1.11 zero-failures criterion as decided by
  observation; 0.24.0 refuses a row with no observed rate, as 1.11 writes
  one.
- **Verdict records are verdict-1.11**, additive over 1.10: a criterion
  row states its mode. `verdict-1.11.xsd` (mavai-R v0.16.3) is bundled in
  `punit-report`, and the reader reads the mode back.
- The interchange schemas and conformance cases are fetched at mavai-R
  v0.16.3 (`mavaiRTag`), which carries the 1.11 schema and its
  zero-failures worked examples; punit-report reads and re-writes them.

### Fixed

- **A zero-failures criterion was recorded as a threshold of 1.** Its
  verdict record wrote `threshold="1"` on the criterion row, a
  `<statistics>` threshold of 1.0, `sizing-approach=threshold-first`
  and `sizing-declared-min-pass-rate=1.0`, so the report page read
  "Threshold 1" and "Minimum pass rate 100%". A zero-failures criterion
  is observational (Statistical Companion §1.4.5): it estimates no rate
  and has no threshold. The verdict was always judged correctly; only
  the record misstated it. Now:
  - the row states `mode="observational"` and its counts alone, with
    no `observed-rate`, `threshold`, `decision-rule` or `required-pass`;
  - a test whose criteria are all zero-failures criteria has no
    test-level threshold (not 0 either), no `<statistics>`, and states
    `sizing-declared-samples` only, with no sizing approach and no
    minimum pass rate; its verdict reason reads "no failure in N
    samples" or "F of N samples failed";
  - beside an inferential criterion, `<statistics>` describes the first
    inferential criterion, from its own counts and threshold, and
    `<verdict>` names no single decision rule, since one criterion was
    decided by observation;
  - the undersized-compliance caveat and the SMOKE requirement caveats
    are not applied to a test with no inferential criterion;
  - the sentinel console and the verdict text renderer state the
    failure count ("11 of 3000 samples (zero failures required)") in
    place of a pass rate against a required one, and the verbose
    explanation frames no hypothesis and shows no observed rate.

  Early termination is unchanged: a zero-failures criterion never
  stopped a run early, and a failure still does not.

## [0.16.1] - 2026-11-05

### Added

- Zero-failures criteria in declarative contracts (`mavai-contract/1`
  amendment 2026-11-03): `zero-failures: true` on a criterion compiles
  to `Criteria.meeting().zeroFailures()` — an observational criterion,
  PASS iff no trial failed, with no threshold, confidence or decision
  rule. It is refused beside `threshold:`, `tolerate:` or a
  per-criterion `confidence:`, and for a non-boolean value; it takes no
  part in sizing, so a test whose criteria are all zero-failures
  criteria needs an explicit `.samples(N)` or
  `-Dpunit.samples.<contract>=N`. Materialisation emits the
  `zeroFailures()` call.

### Changed

- The declarative-format corpus is fetched at mavai-R v0.16.1
  (`mavaiRFormatsTag`), which carries the zero-failures cases. The
  mavai-services/1 run-controls and built-in-stepper cases (mavai-R
  0.13.0), not yet implemented by punit-decl, are declared exemptions
  in the format-conformance test: named with their amendment and owning
  work, reported and counted on every run, and failing the build the
  day they start to pass.

- Conformance cases are fetched at mavai-R v0.16.2 (`mavaiRTag`). v0.16.0
  removes the per-criterion denominator policy (withdrawn since
  Statistical Companion 1.3.1) from its informational suites, and no suite
  punit runs changes. v0.16.2 adds the exploration-stem conformance case
  (`naming-explore-stem.yaml`, in the interchange archive), which punit-core
  now fetches and asserts (`ExploreStemConformanceTest`); a local checkout
  can stand in with `-PconformanceInterchangeDir=…/mavai-R/inst/interchange`.

### Removed

- `VerdictTextRenderer.renderStatisticalAnalysisHtml`, the last HTML
  punit produced itself. It was left over from the former HTML report
  and nothing called it; every punit report page is drawn by
  mavai-report through `punitReport`.

### Fixed

- Explore artefact file names are bounded to 200 UTF-8 bytes. Values were
  already truncated one by one, but a configuration with many factors (a
  composite service declared with ten settings) still produced a name over
  the common 255-byte limit, and the run failed with "File name too long"
  after spending all its samples. A longer stem now keeps a readable prefix
  and ends in an 8-character SHA-256 hash of the whole stem, so distinct
  configurations keep distinct names. The artefact's `configuration` carries
  the same bounded stem (EX05 whole-stem bound, explore format amendment
  2026-11-04). Names within the bound are unchanged.

- Materialisation no longer emits a separating comma or closing semicolon
  inside a criterion's trailing `// TODO` comment, which left the emitted
  source uncompilable when a check carrying a TODO ended a criterion
  that was not the last, or the only one.

## [0.16.0] - 2026-10-23

### Fixed

- **Breaking: SMOKE intent had no effect on a declared requirement
  (regression in v0.10.0 to v0.15.1).** Under SMOKE an undersized
  normative test could only FAIL, and stopped after its first sample.
  SMOKE now decides a declared requirement by
  `compliance/smoke-exact-binomial` (and an explicit latency requirement
  by `latency/smoke-compliance-exact-binomial`): FAIL only on evidence
  of falling short (methodology 1.7.1, mavai-R v0.15.0). VERIFICATION
  verdicts are unchanged, but an early-stopped VERIFICATION record now
  reports `k_min` at its planned size.

### Changed

- **SMOKE verdicts say what they are.** The failure message reads
  `FAIL (SMOKE)` and the sentinel console `VERDICT: PASS (SMOKE)`. An
  undersized SMOKE design's caveat says a PASS is not evidence of
  compliance and names the feasibility minimum; a size at which no
  count can FAIL says the result carries no evidence.
- **Verdict records are verdict-1.10** (`methodology-version="1.7.1"`),
  additive over 1.8: a row or latency evaluation may name the two
  SMOKE rules. `verdict-1.10.xsd` is bundled in `punit-report`.
- **The Gradle plugin resolves `org.mavai:mavai:0.24.0`** for
  `punitReport`, which reads verdict-1.10 and words a SMOKE PASS as no
  evidence of falling short. A build that pins `punit { mavaiVersion }`
  keeps its own choice.
- The user guide's test-intent section and glossary state how SMOKE
  decides a declared requirement.

## [0.15.1] - 2026-10-18

### Fixed

- **The `regression/fisher` p-value no longer underflows to 0 far above
  the hypergeometric mode.** The one-sided Fisher p-value summed the
  lower tail downwards from the test's own count. When that count lay
  far above the mode, its probability underflowed to 0, and the p-value
  came back 0 instead of about 1. The cutoff search counted those false
  zeros as failing counts and pushed the cutoff to the test size, so
  only a perfect test could pass. That happened at low baseline pass
  rates with large samples: 100 of 10000 against a test of 10000 gave a
  cutoff of 10000 instead of 78, and 2000 of 10000 gave 10000 instead
  of 1907. Design power, design sizing and the minimum detectable
  degradation inherited those cutoffs. The p-value now sums whichever
  tail is shorter, and above the mean it is one minus the upper tail.
  This also removes a loss of about 1e-10 near p = 1 that let the
  p-value dip as the test count rose. Verdicts and cutoffs change only
  where they were wrong; the high-pass-rate tests most suites declare
  are unaffected. No dependency is added, and sizing costs what it did.

### Changed

- **`org.snakeyaml:snakeyaml-engine` bumped from 3.1.1 to 3.2** in
  `punit-decl`, the declarative reader's YAML parser. Consumers of
  `punit-decl` pick it up on their runtime classpath; `punit-core`'s
  own `org.yaml:snakeyaml` dependency is unchanged.

## [0.15.0] - 2026-10-13

0.14.0 was prepared but never published; its changes ship in this
release.

### Added

- **`assertContract()` and `assertLatency()`** — two asserting
  terminals beside `assertPasses()`, on `PUnit.testing(...)` (both
  builders) and on `PUnit.declared()`. `assertContract()` asserts the
  functional verdict alone, `assertLatency()` the latency verdict
  alone; `assertPasses()` keeps asserting the whole test verdict,
  unchanged. Each terminal runs the test once and maps its verdict as
  `assertPasses()` does (FAIL → `AssertionFailedError`, INCONCLUSIVE →
  `TestAbortedException`, or `AssertionFailedError` when every baseline
  candidate was rejected). A dimension the run makes advisory
  (`punit.advisory`) never fails a terminal and is reported as
  advisory; `assertLatency()` passes on a test with no latency
  constraint; a refused configuration throws
  `ConfigurationRefusedException` from every terminal. Both dimensions
  are decided and the verdict record is written identically whichever
  terminal is called. The failure message names the asserted dimension
  and labels the other dimension's criteria advisory or not asserted;
  a passing per-dimension assertion whose other, enforced dimension did
  not pass says so on stderr (`[PUNIT-UNASSERTED]`).
- `PUnit.Declared` gains `assertContract()` and `assertLatency()`; an
  implementation of that interface outside punit-decl must add them.

### Changed

- **`punit { specsDir }` is replaced by `punit { baselineDir }`.**
  `baselineDir` feeds `punit.baseline.dir` to the `test` and `exp`
  tasks, so tests read where measure wrote; unset, punit-core's own
  resolution applies, and a `punit.baseline.dir` the build sets on a
  task takes precedence. A build that sets `specsDir` fails with a
  message naming `baselineDir`. The plugin no longer passes
  `punit.specs.outputDir`, which nothing read; the Maven configuration
  guide now sets `punit.baseline.dir`.

### Fixed

- **The `exp` summary reports the baseline a MEASURE run wrote.** It
  looked for output under `specsDir`, a directory punit-core never
  writes to, so a successful measure ended with "No output files were
  written." It now reads the directory punit-core resolves
  (`punit.baseline.dir`, including one the build sets on the task, then
  `PUNIT_BASELINE_DIR`, then `src/test/resources/punit/baselines`) and
  names each file: `MEASURE baseline written to: <path>`. "No output
  files were written." appears only when that is true; the EXPLORE and
  OPTIMIZE lines are unchanged.
- **Output after the progress counter starts on its own line.**
  `[PUNIT] baseline recorded: …` and mid-run `[PUNIT-FAIL]` lines used
  to start on the counter's line (`20/20[PUNIT] …`), where Gradle's
  status lines could draw over them. The bridge now ends the counter's
  line first; the last count stays visible.
- **A contract file's `confidence:` now binds its thresholded
  criteria.** A top-level `confidence:` other than 0.95 used to be
  refused at run time whenever a criterion declared a `threshold:`, so
  a normative contract could not be judged at, say, 99 %. It is now
  applied to every such criterion: the derived sample count, the
  derivation gate, the decision, early termination, the measure-time
  normative judgement and the verdict all use it.
- **A contract file's `confidence:` now reaches its empirical
  criteria.** It was accepted and silently ignored; it is now the
  default for every empirical criterion without its own
  `confidence:`, which still wins. A contract that already declared a
  non-default top-level confidence over empirical criteria was judged
  at 0.95 until now, so its verdicts can change.

## [0.13.0] - 2026-10-07

**Every assertion is enforced unless the run makes its dimension
advisory (methodology 1.6.0, Statistical Companion 1.6.0, conformant
with the mavai-R v0.12.0 reference data).** Breaking for readers of
verdict records: punit now writes verdict-1.8.

### Added

- **`punit.advisory` / `PUNIT_ADVISORY`** — a run-time setting naming
  the dimensions that are advisory on this run: `functional`, `latency`,
  or both as `functional,latency` (case-insensitive; the system
  property wins over the environment variable). Unset, every
  functional criterion and every latency constraint — explicit or
  baseline-derived — is enforced, as before. An advisory dimension is
  decided by its own rules on the same samples and reported with its
  verdict, but never fails the test. An unknown value is a
  configuration error raised when the test is built, before any sample
  runs. There is no annotation or builder method for the setting; the
  Gradle plugin forwards `-Dpunit.advisory` like every `punit.*`
  property, and sentinel runs honour it too.
- `AssertionEnforcement` and `EnforcementMode` in
  `org.mavai.punit.api.spec`; `ProbabilisticTest.enforcement()` reports
  the setting the test was built with.

### Changed

- **`VerdictComposition` composes the test verdict from the enforced
  dimensions only**, PASS when none is enforced. It carries both
  dimension verdicts whatever their mode, with `functionalMode()` and
  `latencyMode()`; `compose` takes the run's `AssertionEnforcement`.
  The triggering criteria and constraints and the two Type-I envelopes
  leave advisory decisions out. `assertPasses()` never throws on an
  advisory dimension; its failure message labels an advisory
  criterion's verdict `(advisory)`, and a passing test whose advisory
  dimension did not pass prints a `[PUNIT-ADVISORY]` line on stderr.
  Configuration refusals (`TEST_LARGER_THAN_BASELINE`,
  `COMPLIANCE_INFEASIBLE`) apply whatever the setting. A missing
  baseline under an advisory dimension no longer skips the run, and an
  advisory functional dimension never ends a run early while a latency
  constraint still needs its samples.
- **Verdict records are verdict-1.8** (`methodology-version="1.6.0"`):
  `<per-criterion>/<composite>` and `<latency>` state their `mode`
  (`enforced` or `advisory`); a latency evaluation states its rule's
  outcome as `status` (`PASS`, `FAIL`, `INFEASIBLE`, `SATURATED`) and
  carries no `mode`; `STRICT_FAIL` is now `FAIL`
  (`LatencyEvaluation.Status.FAIL`); `<latency>` no longer carries
  `strict-violations` or `advisory-violations`; `<verdict>/@value` is
  composed from the enforced dimensions, and states a rule only when
  one rule decided every enforced dimension. `verdict-1.8.xsd` is
  bundled in `punit-report`; the reader still reads 1.7 records.
  `LatencyDimension` and `PerCriterionStructure` carry the dimension's
  mode.
- The latency non-degeneracy gate follows the threshold source and the
  intent only (`LatencyRules.decideNondegeneracy` loses its `enforced`
  parameter), and the raw percentile comparison beside an explicit
  ceiling is reported as `rawPercentilePass` (was
  `advisoryPercentilePass`); it decides nothing.
- The conformance suites run against mavai-R v0.12.0 (`mavaiRTag`),
  including the verdict suite's cases for each advisory setting.
- **The Gradle plugin resolves `org.mavai:mavai:0.23.0`** for
  `punitReport`, which reads verdict-1.8 and shows an advisory
  dimension beside the binding verdict, labelled advisory.

### Removed

- The user guide's `punit.latency.enforcement` /
  `PUNIT_LATENCY_ENFORCEMENT` setting, which no code read; see
  `punit.advisory`.

## [0.12.2] - 2026-10-01

**The report renderer is mavai 0.22.0, which reads a verdict as decided by its rules.**

### Changed

- **The Gradle plugin resolves `org.mavai:mavai:0.22.0`** for `punitReport`
  (`mavaiVersion`; the Maven configuration example names the same
  version). The verdict page now leads with the rule that decided each
  criterion and the count it needed, shows a refused test as refused,
  decides an explicit latency requirement by the count within it, and
  keeps the Wilson bound as a descriptive figure only. A build that pins
  `punit { mavaiVersion }` keeps its own choice. Nothing in punit's own
  behaviour or records changes.

## [0.12.1] - 2026-09-30

**Conformant with the mavai-R v0.11.2 reference data.**

### Added

- **The verdict record states the passing count.** Each verdict-1.7
  per-criterion row a pass-rate rule decided carries `required-pass`,
  the smallest passing count under that rule: the Fisher cutoff `c` for
  `regression/fisher`, `k_min` for `compliance/exact-binomial`, so the
  row is PASS iff `pass >= required-pass`. It is the count the engine
  decided with, never recomputed from `threshold`. It is absent when no
  rule decided the criterion (zero-failures, or a gate that fired
  first) and when no count of the run's size can pass (a compliance
  design too small). `CriterionRow` gains a `requiredPass` component
  (`OptionalInt`); its existing constructors keep working and leave it
  empty. `VerdictXmlReader` reads the attribute and `VerdictXmlWriter`
  writes it, so it survives a round trip. The embedded `verdict-1.7.xsd`
  is the v0.11.2 schema (the attribute is optional, so earlier 1.7
  records still validate).

## [0.12.0] - 2026-09-29

**Methodology 1.5.0 (Statistical Companion 1.5.0), conformant with the
mavai-R v0.11.1 reference data.** This release changes how every
verdict is decided. It is a breaking release: decisions, thresholds,
feasibility and the verdict record all move, and the statistics API is
replaced rather than extended.

### Changed

- **Every criterion is decided by an exact, versioned decision rule,
  and the engine owns the decision.** A declared requirement
  (`meeting().passRate(p)`) is decided by the exact one-sided binomial
  test, `compliance/exact-binomial`: PASS iff the count reaches `k_min`,
  the smallest count whose probability under a true rate at the
  requirement is at most alpha. A baseline-derived criterion
  (`empirical().passRate()`) is decided by Fisher's exact test of the
  test's count against the baseline's, `regression/fisher`: PASS iff
  the count reaches the cutoff `c`, the smallest count the one-sided
  test does not reject. Both replace the Wilson lower-bound comparisons
  and the `⌈n·p*⌉` cutoff. The Clopper–Pearson lower bound (compliance)
  and the size at the assumed common rate, design and resolved power
  and minimum detectable degradation (regression) are reported beside
  the verdict and decide nothing. The measure-time normative judgement
  moves to the same exact rule.

- **The exact-boundary convention.** A p-value or tail probability
  within `10⁻⁹·α` of alpha is recomputed in exact rational arithmetic
  (alpha from its declared decimal) before it is compared, so a result
  sitting exactly on alpha is decided the same way everywhere. punit-core
  gains `commons-numbers-gamma` and `commons-numbers-fraction`.

- **A configuration with any invalid part is refused whole.** Two
  configuration errors exist, reported together in a fixed order:
  `TEST_LARGER_THAN_BASELINE` — a test planned with more samples than
  the baseline run it consumes, for pass rate and latency alike,
  whatever the intent — and `COMPLIANCE_INFEASIBLE` — under
  VERIFICATION, a requirement no count of the planned size can
  demonstrate (0.95 at alpha 0.05 needs 59). No sample runs;
  `assertPasses()` throws `ConfigurationRefusedException`
  (`org.mavai.punit.api.spec`, listing the codes), and the refused test
  still writes a verdict record with the codes, no verdict value and
  termination reason `CONFIGURATION_REFUSED`. A declared requirement has
  no upper limit on test size. The feasibility gate's
  `IllegalStateException` for an undersized verification test is gone;
  the confidence soundness floor is unchanged.

- **Latency is decided after the run, on the latencies of the samples
  that passed.** An explicit ceiling is a requirement decided by
  counting the successful latencies within it,
  `latency/compliance-exact-binomial`; the raw percentile comparison is
  still shown, labelled advisory, and decides nothing. A
  baseline-derived constraint is decided by `latency/precedence`: the
  threshold is the baseline rank an undegraded service's test rank
  would exceed with probability at most alpha, for the test's own
  count, replacing the order-statistic upper confidence bound. When no
  rank exists the constraint is *saturated*: INCONCLUSIVE, recorded with
  status `SATURATED` and no threshold. The non-degeneracy minimums and
  the rank's existence are pre-run planning warnings, not refusals; a
  run with too few successful latencies is INCONCLUSIVE (indicative
  under SMOKE). Test latencies are compared in whole milliseconds, as
  the baseline records them. The latency population is now the samples
  that passed every criterion; it previously included failed samples.

- **The test verdict composes the functional and latency dimensions by
  one structural rule** — FAIL if either fails, otherwise INCONCLUSIVE
  if either is inconclusive, otherwise PASS — names the criteria and
  constraints that decided a FAIL or an INCONCLUSIVE, and states the
  Type-I envelopes by direction (false compliance, false degradation
  signal). A latency declaration is no longer counted as a pass-rate
  criterion of its own.

- **Design and resolved sizing are named apart.** `.tolerating(rate)`
  or `.detectingMde(drop)` with `.atPower(power)` sizes an empirical
  test by the exact resolved power against the actual baseline — the
  smallest size, no larger than the baseline, that reaches and holds the
  target — replacing the normal-approximation formula. A sizing that
  cannot be met is refused with the reason (`ZERO_BASELINE`,
  `ALTERNATIVE_NOT_BELOW_BASELINE`, `BASELINE_TOO_SMALL`).

- **Early termination stops at `k_min`.** Success is guaranteed once
  `k_min` samples have passed; the normal-approximation validity floor
  is gone (`EarlyTerminationContext` loses `minSamplesForValidity` and
  gains `successStopAllowed`). A contract that declares a latency
  constraint no longer stops on a guaranteed success, so the latency
  decision has its samples.

- **Verdict records move to verdict-1.7.** Every record states
  `version="1.7"` and the `methodology-version`, the versioned decision
  rule on the verdict and on every criterion row, the latency
  dimension's verdict and per-constraint evaluations (statuses `PASS`,
  `STRICT_FAIL`, `INFEASIBLE`, `SATURATED`), the regression disclosure
  (size at the assumed common rate, design alternative rate, design and
  resolved power), and the configuration-error list of a refused test.
  The normal-approximation `test-statistic` and `p-value` are no longer
  written. `verdict-1.7.xsd` is bundled with `punit-report`, and
  `VerdictXmlReader` reads refused and latency-bearing records.

- **Transparent statistics** show the composed test verdict, each
  criterion's rule, hypotheses, cutoff and calibration statement, and a
  block per latency constraint. The z-test lines are gone.

- **`.atConfidence(c)`** is accepted on every statistical criterion,
  including `meeting()` requirements and contractual latency.

- **The User Guide** documents the rules, the configuration errors, the
  composition, and the precedence rule; advises keeping inputs
  unsorted; and no longer describes an advisory latency mode, which
  punit does not have — a declared latency constraint is enforced.

### Removed

- The Wilson- and normal-approximation-based statistics API in
  `org.mavai.punit.statistics`: `ThresholdDeriver`,
  `DerivationContext`, `DerivedThreshold`, `OperationalApproach`,
  `TestVerdictEvaluator`, `VerdictInterpreter`,
  `VerdictWithConfidence`, `SampleSizeCalculator`,
  `SampleSizeRequirement`, `RiskDrivenSizingCalculator`,
  `SizingRefusedException` and `LatencyThresholdDeriver`; and from
  `BinomialProportionEstimator`, `zTestStatistic`, `oneSidedPValue`,
  `minSamplesForNormalApproximation`, `binomialCdf`,
  `minimumSuccessesToClear` and `lowerBoundFromRate`. In their place: `ComplianceRule`,
  `RegressionRule`, `RegressionSizing`, `LatencyRules`,
  `DecisionRule`, `ConfigurationError` and `Methodology`. The Wilson
  interval stays, as a descriptive interval.
- `ProbabilisticTestVerdict.StatisticalAnalysis.testStatistic()` and
  `pValue()`.

## [0.11.0] - 2026-09-20

### Added

- **`punitReport` is back, and it delegates.** `mavai`, the family's
  shared report tool, is now on Maven Central as `org.mavai:mavai` — one
  native executable per platform, selected by classifier — and the
  Gradle plugin resolves the one for the host and runs it, so adding
  punit to a build brings the reports with it and nothing is installed
  by hand. One task, `punitReport`, draws a page for every kind of
  artefact the run left behind: `verdict.html` over the verdict XML,
  `explore-<service>.html` per service under `explorationsDir`, and
  `optimize.html` over `optimizationsDir`, all under
  `build/reports/punit/`, with one line saying what was drawn and what
  was skipped. `./gradlew test punitReport` works as it did in 0.9 —
  what changed is that the page is the renderer's, not a punit writer's.
  It pairs with `punitVerify` and is not part of `check`. `hideScores`
  on the task omits the optimization page's score displays. The plugin
  pins the renderer version it was built against; `punit { mavaiVersion }`
  overrides it, and `MAVAI_BIN` in the environment names an executable to
  use instead of any resolved one. On a platform no artefact is published
  for, the task says so and completes without a page; a `mavai` on `PATH`
  is used when there is one. The User Guide's Part 11 is rewritten around
  the task, with manual installation as the alternative, and
  `MAVEN-CONFIGURATION.md` gains the `os-maven-plugin` +
  `maven-dependency-plugin` recipe for a Maven build.

## [0.10.0] - 2026-09-07

### Removed

- **PUnit no longer renders HTML; the family's shared `mavai` tool
  does.** The `punitReport`, `explorationReport` and
  `optimizationReport` Gradle tasks are gone, along with the writers
  behind them in `punit-report` (`ReportGenerator`, `HtmlReportWriter`,
  `ReportHtml`, `ComparisonReportHtml`, and the `report.explore` and
  `report.optimize` packages). A framework emits artefacts; turning them
  into a page is one job, done once for punit, feotest and baseltest by
  the [mavai renderer](https://github.com/mavai-org/mavai). Replace
  `./gradlew punitReport` with `mavai verdict build/reports/punit`,
  `explorationReport` with `mavai explore build/punit/explorations/<service>`, and
  `optimizationReport` with `mavai optimize build/punit/optimizations`;
  the User Guide's Part 11 walks through installing the binary and
  rendering each report. `punit-report` remains the home of the verdict
  XML sink, the bundled verdict schemas and the `punitVerify` verifier,
  and no longer depends on snakeyaml. Known gap, recorded rather than
  papered over: `mavai measure` reads `mavai-baseline-1`, while punit
  still writes `punit-baseline-3`, so punit baselines are not yet
  renderable.

### Added

- **A language-model service states how long it will be waited for.**
  The `deadline-ms:` configuration key bounds one exchange — the whole
  exchange, not merely the connection, since the failure it guards
  against is a peer that accepts a request and then goes silent on a
  socket that connected perfectly. Unstated it defaults to 600000 and
  is recorded as such: the deadline is part of the service's identity,
  so it is fingerprinted like any covariate and a baseline measured
  under one deadline does not resolve a test run under another.
  Previously punit set no timeout at either level and such a peer held
  a sample open indefinitely.

- **A failed delivery says what kind of failure it was.** Explore and
  optimize artefacts state `kind` on every failure entry, and a
  delivery entry's condition is its cause — `unreachable`,
  `client-deadline`, `peer-timeout`, `server-error`,
  `unusable-response` — so a configuration whose endpoint was down and
  one whose answers were bad no longer present identically at a pass
  rate of zero. The counting rule is untouched: a failed delivery is a
  failed sample, as before. Authors state a cause from their own
  bindings through `DeliveryCause`.

- **Token usage reaches the artefact cost blocks.** The declarative
  path now listens for token cost: `ConfiguredService` gains an
  additive token-sink invocation default, the language-model type
  reports each exchange's total through it, and the declarative
  contract adapters feed punit's existing token tracking — so the
  explore and optimize artefacts state `totalTokens`/
  `avgTokensPerSample` in their cost blocks whenever a run tracked
  tokens (absent when untracked; token-less artefacts stay
  shape-stable). The shared `mavai` renderer's cost cells show
  "ms · tok" with no renderer change — the interchange fields
  existed all along, waiting to be fed.

- **The programmatic language-model client (`org.mavai.punit.lm.api`).**
  punit-lm opens one exported package: `LanguageModels.configure(Map)`
  takes the services file's `configuration:` block verbatim — the same
  keys, the same validation catalogue and refusal messages, the same
  strict capability gate and provider vetoes, the same
  `mavai.llm.*`/`MAVAI_LLM_*` environment tier — and returns a
  configured `LanguageModel`: one request per invocation, no retries,
  4xx rejection = defect (throws), failed delivery = `Outcome`
  failure. The reply is **usage-bearing**: `LmReply` carries the text
  plus the vendor-reported token usage (input/output/total;
  absent-tolerant), newly extracted from every adapter's wire shape —
  a language model responds with more than a string, and token counts
  feed cost reporting. Providers, wire shapes, and validation stay
  internal; the module's exports pin moves from exports-nothing to
  exports-exactly-`api`.

- **Graduation: the `mavaiMaterialise` task.** For each declared
  contract, emits the equivalent contract as Java source the developer
  owns — the same criteria, thresholds, and declaration order,
  expressed against punit's authoring surface, with a stub invocation
  (graduation transfers invocation ownership) and TODOs where the
  reader's private machinery — selection engines, registered
  predicates, views — becomes the developer's own code. One-shot
  scaffolding under `build/punit/materialised/`: nothing round-trips.
  The emitted source compiles cleanly against punit-core (asserted by
  test). Entry point `ContractMaterialise.run`.

- **The `mavaiCheck` task — zero-sample contract validation.** The
  authoring loop's compile step: `./gradlew mavaiCheck` scans the test
  resource roots for `mavai-contract/1` files and validates every
  load-time join — parse, views, selection expressions, criteria, the
  service definition's strict configuration, the per-input admission
  gate, the exploration grid, the declared optimizations — without
  invoking anything, resolving each contract's conventional
  `MavaiBindings` class when present. One line per validated fact; the
  first failing join fails the task with the same refusal a run would
  give. Includes the **stale-artefact advisory**: exploration artefacts
  no current grid point writes are named (with a multi-vintage note),
  never deleted. The entry point is `ContractCheck.run`, public for
  programmatic use.

- **Named path anchors (declarative contracts and services).** The
  optional top-level `roots:` block declares directory anchors once
  per file — names to relative directories, resolved against the
  declaring file — and every file-referencing position may reach
  through one with `@<name>/…` instead of a `../../..` hop-chain (a
  literal `@`-initial filename is spelled `./@…`; a reference that
  climbs out of its anchor is refused). The `mavai.root.<name>` system
  property, then the `MAVAI_ROOT_<NAME>` environment variable,
  replaces a declared value entirely — the machine-local channel.
  Roots are per-file namespaces. The services format gains its first
  file-referencing position, `system-prompt: {file: <path>}`, resolved
  to the plain string before the type sees the configuration —
  baseline and exploration deltas alike — so identity, provenance,
  and the steppers see the prompt exactly as if written inline.
  Identity is untouched by construction: file inputs fingerprint by
  content, never by path. Per the family amendment (2026-07-29;
  conformance corpus mavai-R v0.10.5 — the gate's known-unmet ledger
  is empty again).

- **The declarative-format conformance gate.** punit-decl's test suite
  now drives the format layer — contract parsing plus the load-time
  construction walk, and full services-file resolution — over every
  case of the family's published conformance corpus, fetched from the
  latest mavai-R release on each build (`fetchPublishedFormats`; local
  override `-PformatsDir`). The corpus manifest's binding obligations
  (outcome, and refusal *category*; wording stays punit's own) are
  asserted case by case, the run diffs its assertions against the full
  obligation so selective assertion fails the build, and obligations
  punit does not yet meet sit on a known-unmet ledger asserted
  inverted — an entry names the directive that retires it, and the
  ledger only shrinks truthfully.

- **Normative judgement at experiment time.** A measure experiment over
  a contract that declares normative criteria (`meeting().passRate(...)`)
  now judges each one against its stipulated threshold using the run's
  own samples — the Wilson one-sided lower confidence bound at the run's
  sample count, at the criterion's confidence. The judgement (met /
  failed / unsupportable-with-feasible-minimum) is rendered in the
  experiment's console output and recorded per criterion in the baseline
  file as an additive `normativeJudgement` marker that resolvers and
  threshold derivation ignore; existing baseline files parse unchanged.
  Empirical criteria remain unjudged at experiment time. `run()`'s
  completion semantics are unchanged — it never fails on a failed
  judgement; the new `assertMeets()` terminal (mutually exclusive with
  `run()`) performs the same run and persistence, then throws
  `AssertionFailedError` on a failed judgement and
  `UnsupportableJudgementException` (a `TestAbortedException` subtype,
  identifying the cause for listeners and report tooling) on an
  unsupportable one, with the baseline artefact on disk before any
  throw.
- **`PUNIT_BASELINE_DIR` environment variable** for baseline-directory
  resolution (`BaselineResolver.defaultDir()`), checked between the
  existing `punit.baseline.dir` system property and the fixed convention
  path. Closes a gap relative to punit's own documented configuration
  resolution order (system property → environment variable → default);
  particularly useful for sentinel deployments in containerized
  environments, where setting an environment variable is typically more
  natural than controlling the JVM launch command line.

### Changed

- **A trial that fails before evaluation counts against every
  criterion.** A failed delivery — or any other apply-level
  `Outcome.fail` — judged nothing, and previously reached no
  criterion's tally at all, so per-criterion pass rates were computed
  over a denominator that silently excluded them and a run where
  nothing was delivered emitted an empty `criteria` block that failed
  schema validation outright. Such a trial is now a failure against
  every declared criterion, on a `applyFail` axis of its own rather
  than folded into condition or transform failures that did not
  happen. Per-criterion rates and verdicts now agree with the
  aggregate, which already counted these failures. Aligns punit with
  the family's Python reader.

- **Exploration output is laid out by swept keys.** Each EXPLORE run
  writes its per-configuration artefacts into an experiment-level
  sub-directory named by the factors the experiment sweeps —
  `explorations/<contract>/temperature/`,
  `…/temperature+model/`, or `…/baseline-only/` when nothing varies —
  so evolving what is swept opens a fresh directory: a superseded
  artefact can never sit beside fresh ones, and a no-sweep run and a
  sweep never share a directory. Artefact contents and filenames
  within a directory are unchanged. Adopts the family layout
  (2026-07-29); existing flat directories are operator-owned working
  output and are not migrated. (The in-punit exploration comparison
  report was left untouched: punit's report module is slated to be
  dropped in favour of the shared `mavai` renderer.)

- **Artefact key discipline and the redesigned `failureDistribution`
  (breaking for exploration and optimization outputs).** The
  `statistics.failureDistribution` block of `mavai-explore-1` and
  `mavai-optimize-1` documents is now a *sequence* of
  `{condition, count}` entries instead of a mapping keyed by
  free-text check identity: each failed trial is attributed to its
  first failing condition, so entry counts sum to the enclosing
  `failures` total, and no mapping key carries unbounded free text.
  Every mapping key punit emits into these artefacts (postcondition
  descriptions in `resultProjection`, criterion names, factor names)
  is now bounded at 256 characters — comfortably under YAML's
  1,024-character implicit-key limit — with over-long keys truncated
  to a bounded prefix plus a short content hash so distinct keys
  stay distinct. Per-input identity remains structural
  (`inputIndex`); input text appears only in values. The vendored
  interchange schemas are re-pinned to the mavai-R v0.9.0
  publication, and the conformance suite now drives a run with a
  >1,024-character input and over-long condition identities to prove
  the emitted document parses and validates.

- **Canonical interchange schemas for experiment artefacts (breaking
  for exploration and optimization outputs).** EXPLORE and OPTIMIZE
  runs now emit the mavai family's canonical interchange formats —
  `mavai-explore-1` (one YAML per explored configuration) and
  `mavai-optimize-1` (one YAML per optimize run) — in place of the
  punit-private `punit-spec-1` shape those two artefacts carried
  before. The service identity field is now `serviceContractId`
  (was `useCaseId`), exploration documents carry the configuration's
  display name in a new body field `configuration` (the same
  human-readable stem used for the filename, so consumers never
  parse filenames), and the per-criterion `statistics.criteria`
  decomposition is always present. The HTML comparison report
  readers follow the new field names and schema identities, so
  reports over newly emitted artefacts work unchanged; documents in
  the old shape are no longer read. Baseline specs (MEASURE) and
  verdict XML are untouched — `punit-spec-1` baselines and the spec
  registry are unaffected. Emitted artefacts are validated in the
  test suite against the pinned published JSON Schemas
  (mavai-R release v0.8.6), including the semantic obligations the
  schemas cannot express (ascending passing-latency vector,
  floor-gated percentile statement, convergence consistency).

### Fixed

- **A declarative service type is found from a consuming project.**
  The `language-model` type is discovered through `ServiceLoader`,
  which was asked for the *context* classloader's view — correct
  inside punit's own build, and empty in a consuming project whose
  test runtime loads punit-decl and punit-lm differently. A first
  declarative test could resolve `type: language-model` in punit and
  not in the project that depends on it. Discovery now uses the
  defining classloader.

- **A declarative project needs no bindings class.** A contract whose
  every service is declared in `mavai-services.yaml` has nothing to
  bind, but the loader still required a `MavaiBindings` class to
  exist and refused when it did not. The bindings artefact is now
  optional, which is what makes the two-YAML-files-and-a-one-line-body
  path in the user guide actually reachable.

- **The Wilson lower bound is exactly zero at a zero rate.** At
  `p̂ = 0` the bound's centre and margin are the same quantity and
  cancel; binary floating point does not reliably deliver that, and
  the residue — invisible against any tolerance — turned a derived
  cutoff of 0 into 1 through `ceil`, demanding one success of a test
  whose baseline could demand none. Now returned exactly, with a
  property test sweeping every sample size at three confidences.

- **Measure output names its persisted artefact.** A recording's
  product is the baseline, not a verdict — every MEASURE run now
  prints `baseline recorded: <path>` as the artefact lands, closing an
  honest-output gap (the shape rule: a recording is labelled, renders
  no composite verdict, and names what it persisted — the first two
  already held, pinned by a new regression test alongside the fix).

- **An `initial:` overlay restating the baseline is now refused.** The
  conformance gate's first catch: an optimization's `initial:` that
  resolves to the baseline configuration's own covariate point changes
  nothing (iteration 0 starts from the baseline by default) and is now
  a load refusal, per the services format.

- **The graded set claim (declarative contracts).** A new composite
  postcondition form, `set-of:`, states a graded membership claim over
  a path's selection as one check: `required:` members must all
  appear, `optional:` members may, `min-present:` sets a floor over
  the distinct optional members (a count, or `"N%"` resolved by
  floor), and `refuse-extras:` (default true) forbids unlisted
  members. Membership semantics throughout — a set is a set:
  duplicates collapse on both sides, an operand duplicate draws a
  load-time console warning (never a refusal), and a duplicated
  subject element is one member present, never an extra. Degenerate
  spellings a sharper form owns are refused naming that form
  (`equals-set:`, `contains-set:`), and the failure reason states the
  arithmetic — missing required members, present-versus-floor count,
  extras — each list bounded. Per the family's graded-set-claims
  amendment (2026-07-29; conformance corpus mavai-R ≥ v0.10.4).

- **Partial credit for optional postconditions.** A criterion check may
  be declared `optional` (programmatic `.optional()`, declarative
  `optional: true`), and the criterion may grant an `optional-slack`
  budget — an absolute count or an `"N%"` floor over the applicable
  optional checks. A trial still resolves to a single Bernoulli
  outcome: it fails when any required check fails, or when the number
  of failed optional checks exceeds the slack budget. Both marks are a
  double opt-in — an `optional` check without a slack budget binds
  exactly as before, and a slack budget with no optional checks is
  inert. Recorded per-check outcomes stay true; only the acceptance
  predicate changes. Per the family partial-credit ruling (2026-07).

- **Postcondition standings.** Every run now states a descriptive
  per-`(input, check)` tally — passed, failed, skipped, and the
  observed fraction — beside the verdict, with the declared
  optional-slack budget verbatim. Descriptive vocabulary only: no
  intervals, no thresholds, no per-check verdicts; the criterion stays
  the only judged unit. The standings surface everywhere a run
  reports: the console verdict, the verdict XML record (schema version
  1.4, first-class `<postcondition-standings>` element), the MEASURE
  baseline YAML, and the per-criterion statistics of the explore and
  optimize artefacts.

- **The default subject view (declarative contracts).** A `path:`-bearing
  check may now omit `in:`: its subject resolves to the view named by the
  owning criterion's single `parses:` form, else the contract's sole
  declared transform, else a load refusal naming the check and both fixes
  — retiring the near-universal `in: <view>` boilerplate line. A path-less
  bare check still judges the raw response, an explicit `in:` always wins,
  and a `path:` can never target `raw`. Resolution happens at parse time,
  so the compiled criterion is indistinguishable from one with `in:`
  spelled. Per the family's 2026-07-27 subject-rule amendment
  (conformance corpus mavai-R ≥ v0.10.0).

- **Named scorers, stated in the optimize artefact.** `Scorer` gains an
  optional identity (`Scorer.name()`, default empty) and a built-in
  named implementation, `Scorer.observedPassRate()`, which scores each
  iteration by the observed pass rate the artefact's statistics block
  states. When an optimize experiment's scorer carries a name, the
  emitted `mavai-optimize-1` document states it in the additive
  `scorer` field (e.g. `scorer: observed-pass-rate`), so downstream
  consumers — the shared `mavai optimize` report — can label what the
  score measures. Ad-hoc lambda scorers remain unnamed and the field
  stays absent: the artefact never claims an identity the author did
  not declare.

### Documentation

- **Corrected baseline-directory guidance in `SENTINEL-DEPLOYMENT-GUIDE.md`
  and `USER-GUIDE.md`.** The deployment guide previously told readers to
  configure the baseline output directory via `-Dpunit.spec.dir` /
  `PUNIT_SPEC_DIR` — those properties are real, but govern a different,
  unrelated subsystem (the `ExecutionSpecification`/spec-resolver
  machinery), not baseline resolution; following the guide's own worked
  example would not have produced the intended effect. The same section
  also claimed baseline resolution was "layered" (environment-local first,
  classpath fallback) — that description applies to specs, not baselines.
  Both are corrected to name `punit.baseline.dir` / `PUNIT_BASELINE_DIR`
  and to describe the actual single-tier resolution. `USER-GUIDE.md` Part
  10 (Sentinels) previously said nothing about baseline file location for
  deployed sentinels at all; it now has a dedicated subsection covering
  both the write side (a sentinel running a MEASURE `@Experiment`) and the
  read side (a sentinel running a `@ProbabilisticTest`). Appendix A's
  configuration table and Part 4's baseline-location paragraph both
  previously described the convention-default path as "on the classpath"
  — it's a filesystem path relative to the working directory, not a
  classpath resource lookup; corrected in both places.

## [0.9.3] - 2026-06-30

### Changed

- **Optimization comparison report lists iterations in run order.** The
  iteration table — previously an "Iteration leaderboard" sorted by score —
  now lists iterations chronologically by iteration index, carrying the
  score rank in a **Rank** column rather than by row order, so the run
  reads as the sequence it actually ran in. The chosen-best iteration is
  highlighted (row tint, green accent, and badge) instead of relying on row
  position, and a low-but-valid score is no longer visually conflated with
  an error — only abnormal termination is flagged. The per-criterion
  comparison columns follow the same run order. Near-equal scores still
  share a rank (read as a repeated rank value in the table); the `≈`
  too-close-to-call marker now appears only in the overview's leading
  cluster, not on the table rows.

## [0.9.2] - 2026-06-30

> **Highlights:** two new **experiment comparison reports** — a
> browser-friendly, self-contained HTML page that ranks the candidates of
> an EXPLORE or OPTIMIZE experiment so you can see which performed best
> without reading the raw YAML.

### Added

- **Exploration comparison report (`explorationReport` task).** Renders a
  single self-contained HTML page comparing the variants of an EXPLORE
  experiment — overall and per criterion. Per service: a ranked
  leaderboard (overall pass rate, then latency, then cost), a per-criterion
  matrix comparing the variants check-by-check, and a latency-distribution
  strip per variant. Variants whose ordering rests on a margin within 5%
  are flagged *too close to call* — a presentational marker, not a
  significance test. Reads the exploration YAML under
  `build/punit/explorations/<service>/` (the `explorationsDir`) and writes
  `build/reports/punit-explorations/html/index.html`.

- **Optimization comparison report (`optimizationReport` task).** Renders a
  single self-contained HTML page summarising an OPTIMIZE experiment's
  iterations, ranked by the scorer (objective-aware: `MAXIMIZE` /
  `MINIMIZE`). Per run: names the service and objective, a score-ranked
  iteration leaderboard with each row expanding to reveal the factor bundle
  that produced it, a per-criterion matrix, and a score trajectory across
  the run, with the chosen best iteration highlighted. Iterations within 5%
  of each other on score are flagged *too close to call*. Reads the
  optimization YAML under `build/punit/optimizations/<service>/` (the
  `optimizationsDir`) and writes
  `build/reports/punit-optimizations/html/index.html`.

  Both reports share the test report's styling and, like it, embed all CSS
  and make no external requests — they open directly from disk with no
  server. Run them after the experiment that produces the data
  (`./gradlew exp -Prun=…`); with no experiments present, the report states
  that none were found rather than failing the build.

## [0.9.1] - 2026-06-08

### Changed

- **Verdict-XML namespace `http://javai.org/verdict/1.0` →
  `http://mavai.org/verdict/1.0` (breaking interchange change).** The
  verdict-XML wire namespace moves off `javai.org` to complete the family
  rename. The writer emits, and the reader accepts, only the `mavai.org`
  namespace — documents in the old namespace are no longer read. Only the
  namespace host changes; the schema shape and all schema versions
  (1.0 / 1.1 / 1.2) are unchanged. Consumers parsing the verdict XML by
  namespace must update. (Released as a patch version by project decision
  despite the breaking nature.)

## [0.9.0] - 2026-05-29

### Changed

- **Coordinate / package / module / plugin-id move to `org.mavai`
  (breaking).** punit has moved off the `org.javai` namespace:
  - Maven coordinates: `org.javai:punit{,-core,-report,-sentinel}` →
    `org.mavai:punit{,-core,-report,-sentinel}`.
  - Java packages: `org.javai.punit.*` → `org.mavai.punit.*`.
  - JPMS modules: `org.javai.punit.{core,report,sentinel}` →
    `org.mavai.punit.{core,report,sentinel}`. Modular consumers update
    their `requires` directives accordingly.
  - Gradle plugin id: `org.javai.punit` → `org.mavai.punit`
    (`plugins { id("org.mavai.punit") }`).
  - The `outcome` dependency follows its own move to
    `org.mavai:outcome`.

  No API surface change — every type, annotation, and method keeps its
  simple name; only the namespace differs. Final `org.javai:punit*`
  releases carry a Maven relocation POM that auto-redirects with a
  deprecation warning; the Gradle Plugin Portal cannot redirect, so a
  final `org.javai.punit` plugin release points at the new id. The
  verdict-XML wire namespace (`http://javai.org/verdict/1.0`) is
  unchanged — it is a cross-framework interchange identifier, not a
  Maven coordinate.

## [0.8.1] - 2026-05-21

> **Highlights:** **baseline expiration** — measured baselines can now
> carry a validity window that surfaces as a verdict caveat, with a
> configurable fail-on-expired policy — and the probabilistic-test
> **inline contract** (`Contract.inline()`), which authors a
> single-artefact contractual test with no separate `ServiceContract`
> class. Also adds expected-value matching and renames "zero tolerance"
> to "zero failures".

### Added

- **Inline contract authoring surface (`Contract.inline()`).** Declares
  a contractual probabilistic test in one method — the service call
  (`invoking` / `returning`), a single criterion (`passRate` /
  `zeroFailures`, refined with `satisfies` / `where` / `contractRef` /
  `latencyAtMost`), and a contract-first `sampling(n, inputs)` terminal —
  with no named `ServiceContract` class. Restricted by design to
  contractual criteria (no empirical path — the absence is enforced at
  compile time) and to a single criterion. Empirical baselines,
  covariates, configurable factors, reuse, and multiple
  independently-thresholded criteria remain the province of a named
  `ServiceContract`, which the inline body lifts into verbatim; `build()`
  yields a `ServiceContract` for the factored explore / optimize path.
  The user-guide quick start now opens with this form.
- **Baseline expiration.** A measured baseline can declare a validity
  window via `MeasureBuilder.expiresInDays(n)`, persisted into the
  `punit-baseline-3` schema. An expired (or soon-to-expire) baseline
  surfaces as a verdict caveat on the typed path
  (`WarningLevel.APPROACHING` / `EXPIRED`), and a configurable policy can
  escalate an expired baseline to a failing verdict.
- **Expected-value matching.** Inputs implementing `Expected<O>` can be
  matched against produced outputs via `ValueMatcher` and the
  `.matchedBy(...)` / `.matchedByEquality()` criterion shape.

### Changed

- **Terminology: "zero tolerance" → "zero failures".** The
  any-failure-fails criterion and its surrounding prose and identifiers
  now use "zero failures" consistently (`zeroFailures()`).
- Removed redundant attribution-licensing references left over from the
  Apache 2.0 relicense.

## [0.8.0] - 2026-05-20

> **🎯 Stable release.** Graduates the 0.7.0-alpha series straight
> to 0.8.0. Highlights since 0.7.0-alpha6: Apache 2.0 relicense
> with DCO contributor model; MEASURE baseline schema bump
> `punit-baseline-2` → `punit-baseline-3` (per-methodology-
> criterion shape); HTML report per-criterion breakdown;
> back-compat constructor cleanup on `ProbabilisticTestResult`
> and `SampleSummary`; verdict-XML 1.1 schema; retirement of
> the legacy `PostconditionBuilder` authoring path in favour of
> the value-form `Criteria.meeting()` / `Criteria.empirical()`
> factory shape. See section headings below for details.

### Changed (license)

- **Relicensed from Attribution Required License (ARL-1.0) to
  Apache License, Version 2.0.** All source, build metadata
  (`punit-core`, `punit-sentinel`, `punit-report`, umbrella POM),
  and documentation now reference Apache 2.0. The `LICENSE` and
  `NOTICE` files at the repository root carry the canonical text.
  Versions of PUnit published prior to this change remain
  available under their original ARL-1.0 terms; the relicense
  applies from this release forward.
- **Contributions now governed by the Developer Certificate of
  Origin (DCO).** The DCO 1.1 text is committed verbatim as
  `dco.txt`; `CONTRIBUTING.md` documents the `git commit -s`
  sign-off requirement. A GitHub Actions workflow
  (`.github/workflows/dco.yml`) blocks unsigned commits on pull
  requests. No separate contributor agreement is required —
  Apache 2.0 §5 (inbound = outbound) combined with the per-commit
  DCO sign-off carries the legal weight.

### Changed (MEASURE baseline schema — per-methodology-criterion shape)

- **Baseline YAML schema bumps from `punit-baseline-2` to
  `punit-baseline-3`.** The `statistics.bernoulli-pass-rate`
  block now nests a `criteria:` sub-map keyed by methodology
  criterion id; each entry carries its own `observedPassRate`
  and `sampleCount`. K=1 contracts (the common case, via the
  legacy `postconditions(ContractBuilder)` path) produce a
  single-entry map keyed by the auto-derived
  `DefaultCriterion.id()`. K&gt;1 contracts (those declaring
  `criteria(CriteriaBuilder)` explicitly) produce one entry
  per methodology criterion in contract declaration order. The
  top-level `latency:` block is unchanged — latency stays at the
  run level, not partitioned by criterion.

- **`BaselineReader` rejects `punit-baseline-2` files with a
  re-MEASURE migration message.** No silent read-time adapter=.
  Files on disk in the older shape must be regenerated i.e. .
  experiments must be re-run.

- **`PerCriterionPassRateStatistics` is a new `BaselineStatistics`
  variant** wrapping `Map<String, PassRateStatistics>`. It is
  what the baseline file's `bernoulli-pass-rate` block
  deserialises to. The `BaselineResolver` unwraps it for callers
  that request `PassRateStatistics.class` (the empirical
  `PassRate` evaluator): single-entry maps yield their lone
  entry; multi-entry maps fast-fail with an
  `IllegalStateException` naming the criteria — multi-criterion
  empirical evaluation awaits the evaluator-inference machinery
  (deferred to a later directive).

- **`BaselineEmitter` composes the per-criterion structure from
  the engine's `SampleSummary.criterionSampleCounts()`**, one
  entry per methodology criterion the engine recorded. No new
  arithmetic — the per-criterion pass / total counts come
  straight from the engine's already-recorded data.

### Added (HTML report — per-criterion breakdown)

- **HTML report renders the methodology-level per-criterion
  decomposition** at the deepest expansion level of each test row.
  When the verdict carries a `<per-criterion>` structure (verdict
  XML 1.2, or in-memory results that produced one), the new
  `Per-criterion breakdown` `<details>` block lists one block per
  criterion, headed by the criterion's identifier. Each block
  shows the three-valued verdict (PASS / FAIL / INCONCLUSIVE) with
  the existing verdict-CSS colouring, the per-outcome sample
  counts (pass / fail / inconclusive / total), the observed
  marginal pass-rate, and the threshold the row was judged
  against. `NaN` observed-rates and thresholds render as a dash.
  The block is omitted entirely for runs that produced no
  per-criterion structure (legacy 1.0 XML, apply-level-failure
  runs).
- **Composite verdict is not duplicated as a separate line.** The
  level-1 verdict column already carries the composite under the
  step-4 cutover (the composite *is* the test's verdict); the new
  block surfaces the rows the composite was composed from.
- **Latency is not added as a per-criterion row.** It remains
  surfaced once, in the dedicated p50 / p95 / p99 columns at
  level 1 and the Statistical Analysis block at level 3.

### Removed (`ProbabilisticTestResult` back-compat constructors)

- **`ProbabilisticTestResult` 5-arg, 6-arg, 7-arg, 8-arg, and 9-arg
  back-compat constructors** withdrawn. Introduced over the rollouts
  that added `CovariateAlignment`, `contractRef`,
  `failuresByPostcondition`, `EngineRunSummary`, and
  `PerCriterionEvaluation` respectively, they have served their
  migration purpose; every caller now passes the canonical 10-arg
  form. The `withCovariates(...)` and `withContractRef(...)`
  copy-on-write methods are unchanged.

### Removed (`SampleSummary` back-compat constructors)

- **`SampleSummary` 9-arg, 10-arg, and 11-arg back-compat
  constructors** withdrawn. Introduced over the step-3 / step-4 /
  step-5 rollout, they have served their migration purpose; every
  caller now passes the full canonical 12-arg form (outcomes,
  elapsed, successes, failures, tokensConsumed, failuresDropped,
  latencyResult, terminationReason, trials, failuresByPostcondition,
  passingLatencyResult, criterionSampleCounts). A follow-on directive
  will revisit the shape of `SampleSummary` itself — the canonical
  arity is the right thing to sweep first, then the shape.

### Removed (legacy-aggregate deprecation close-out)

- **`ProbabilisticTestResult.legacyAggregateVerdict`** —
  the transitional `Optional<Verdict>` field introduced at the
  step-4 cutover for one release as an audit-trail aid for K>1
  contracts whose JUnit outcome changed. The one-release window has
  closed; the field is gone. `ProbabilisticTest.conclude(...)` no
  longer computes the pre-cutover legacy aggregate.

- **`ProbabilisticTestVerdict.legacyAggregateVerdict`** and the
  matching builder setter — same field at the persistence layer, also
  gone.

- **`<legacy-aggregate>` XML element** — the transitional one-release
  child of `<per-criterion>` is withdrawn. The schema bumps from
  `verdict-1.1.xsd` to `verdict-1.2.xsd`; the new schema's
  `PerCriterionType` carries `<criterion>*` and `<composite>` only.
  Both `verdict-1.0.xsd` and `verdict-1.1.xsd` are retained for one
  release each as references. The `VerdictXmlReader` remains
  permissive — a stray `<legacy-aggregate>` element from a 1.1
  emitter still in service is silently ignored at parse, not
  rejected.

- **Transparent-stats audit-trail callout** — the per-criterion block
  no longer emits the "pre-cutover aggregate verdict was X; the
  composite is now authoritative" callout. The block renders the
  per-criterion table and the composite line only.

### Added (verdict-XML 1.1 schema)

- **`verdict-1.1.xsd`** — additive schema bump under the existing
  `http://javai.org/verdict/1.0` namespace. Adds an optional
  `<per-criterion>` bundle under `<verdict-record>` carrying the
  methodology-level decomposition:

  - `<criterion id="…" verdict="PASS|FAIL|INCONCLUSIVE"
       pass="…" fail="…" inconclusive="…" total="…"
       observed-rate="…" threshold="…"/>` — one element per
    criterion the contract declared, in declaration order.
    `observed-rate` and `threshold` are optional attributes omitted
    when the in-memory value is `NaN`.
  - `<composite value="…"/>` — the composite verdict over the rows
    under the FAIL-dominant rule (§1.4.6).
  - `<legacy-aggregate value="…"/>` — transitional one-release
    audit-trail element mirroring `ProbabilisticTestResult.legacyAggregateVerdict()`.
    Present only when the in-memory `Optional` is populated. A
    follow-on directive removes both this element and the in-memory
    field.

  Emitter sets the root `<verdict-record version>` attribute to
  `"1.1"` when 1.1 content is populated, `"1.0"` otherwise.
  `verdict-1.0.xsd` is retained for one release as a reference;
  consumers strictly validating against 1.0 will reject 1.1
  `<per-criterion>` content (the additive-evolution break).

- **`ProbabilisticTestVerdict`** gains
  `Optional<PerCriterionStructure> perCriterion` and
  `Optional<Verdict> legacyAggregateVerdict` components; two
  back-compat constructors (17-arg, 16-arg) layered to preserve
  existing call sites.

- **`VerdictXmlReader`** parses both 1.0 and 1.1 messages
  permissively — the new elements are read when present and absent
  Optionals are preserved otherwise.

### Cross-framework coordination

- Feotest's verdict reader and emitter follow in their own
  directive. The shared schema artefact is the coordination point;
  feotest's update lands when feotest's step-4-equivalent is on
  the runway.

### Changed (behavioural)

- **Composite verdict is now the contract's overall verdict authority.**
  Step 4 of the multi-criterion rollout. `ProbabilisticTestResult.verdict()`
  is now driven by the methodology-level per-criterion composite under
  the FAIL-dominant rule (companion §1.4.6) rather than the legacy
  spec-layer flat-aggregation over the functional verdict-component
  alone. Cross-dimension aggregation (functional + latency) continues
  to flow through `Verdict.compose` — the per-criterion composite
  substitutes the functional verdict-component's verdict, then
  compose handles cross-dimension under the existing INCONCLUSIVE-first
  rule.

  **K=1 contracts:** byte-identical. The per-criterion composite
  over one verdict equals that verdict, so the substitution is a
  no-op.

  **K>1 contracts:** the *hiding result* case — one criterion
  genuinely failing, others passing, flat-aggregation passing — now
  reports FAIL at the harness boundary. Authors of K>1 contracts
  whose JUnit outcome changed should review.

  **Empty per-criterion evaluation** (apply-level-failure runs where
  `Contract.evaluateClauses` never fired): falls back to the legacy
  flat-aggregation result.

### Added

- **`ProbabilisticTestResult.legacyAggregateVerdict`** —
  `Optional<Verdict>` component carrying the pre-cutover
  `Verdict.compose(evaluated)` value. Transitional artefact carried
  for one release so authors of affected K>1 contracts can see what
  the verdict was pre-step-4. A follow-on directive removes it.

- **Transparent-stats audit-trail callout.** When the pre-cutover
  legacy aggregate differs from the composite, the per-criterion
  block in the transparent-stats output emits a line noting the
  pre-cutover verdict and the new authoritative composite. Replaces
  step 3's evidence-gathering callout.

### Deferred to follow-on directive

- **Verdict-XML schema bump to `verdict-1.1.xsd`** — explicit
  per-criterion table and composite element. The existing
  `<verdict>` element correctly carries the composite as the
  authoritative value because `ProbabilisticTestResult.verdict()`
  returns the composite. The XSD bump adds explanatory surfaces
  (per-criterion breakdown, explicit composite element) and is the
  subject of a separate directive after we gather experience from
  this cutover. Cross-framework coordination (feotest reader) lands
  with that directive.

- **Conformance-fixture consumption** from javai-R v0.8.0 remains
  pending per a separate directive.

## [0.7.0-alpha6] - 2026-05-12

> **🧪 Experimental release.** Breaking: renames the authoring-surface
> interface `UseCase` → `ServiceContract` and its companion types.
> See *Changed (breaking)* below for the migration recipe. Wire
> format unchanged.

### Changed (breaking)

- **`UseCase` → `ServiceContract`.** The authoring-surface
  interface renames from `org.javai.punit.api.UseCase<F, I, O>`
  to `org.javai.punit.api.ServiceContract<F, I, O>`. The
  abstract/concrete split with `Contract<I, O>` is preserved:
  `ServiceContract` extends `Contract` exactly as `UseCase` did.
  Companion types follow:
  - `UseCaseOutcome<O>` → `ServiceContractOutcome<O>`
  - `UseCaseAttributes` → `ServiceContractAttributes`

  Builder / factory identifier renames pair with the type
  rename: `useCaseFactory(...)` → `serviceContractFactory(...)`,
  `resolveUseCaseId` → `resolveServiceContractId`, parameter and
  field names `useCase` → `serviceContract` across the API.

  **Migration recipe** (find-and-replace, IDE refactor
  recommended):
  - `UseCase`, `UseCaseOutcome`, `UseCaseAttributes` →
    `ServiceContract`, `ServiceContractOutcome`,
    `ServiceContractAttributes`
  - `useCase`, `useCaseFactory`, `useCaseAttributes` →
    `serviceContract`, `serviceContractFactory`,
    `serviceContractAttributes`

  **Wire format unchanged.** The RP07 verdict XML attribute
  remains `use-case-id`; the YAML baseline / spec field remains
  `useCaseId`. Existing baselines load against the new release
  without regeneration; existing verdict XML validates against
  the unchanged RP07 schema. The Java↔wire asymmetry is
  deliberate — wire-format regeneration is reserved for a
  later, separate release.

  Rationale: "use case" was overloaded across the field (UML /
  Jacobson sense, regulatory deployment-scenario sense, generic
  product-discussion sense) and told a punit author nothing
  about the artefact's purpose in probabilistic-testing context.
  "Service contract" names the thing it is: the specification
  of correct behaviour the framework measures against.

### Documentation

- **`-alpha` exit criterion closed.** Both gaps the original
  0.7.0-alpha CHANGELOG declared as the qualifier's exit criteria
  are now in:
  - *Statistical early termination* (PT09 / PT10) landed via #150
    in 0.7.0-alpha5's window. Failure-inevitable and
    success-guaranteed short-circuits fire from
    `Engine.Aggregator`; `disableEarlyTermination()` on
    `ProbabilisticTest.Builder` covers the opt-out cases.
  - *Wider feasibility-gate audit* — the headline concern,
    "configurations whose implied confidence falls below 80% are
    not yet rejected across all intents," was already closed in
    `Feasibility.check` (the soundness-floor branch aborts before
    the intent-specific path, so VERIFICATION and SMOKE trip the
    same abort). `SoundnessFloorTest` is the end-to-end audit. The
    alpha4 / alpha5 release notes carried the gap text by inertia;
    code-side it had been resolved in the alpha2 feasibility-gate
    arc.
- **Test-class doc:** `PreflightInvariantsTest` class-level
  javadoc previously called the soundness floor "intentionally
  absent — recorded as a gap." That note no longer matched the
  code path; rewritten to point at `SoundnessFloorTest` as the
  dedicated audit and `Feasibility.check`'s cross-intent abort as
  the enforcement seam.

The implication: the original `-alpha` exit criteria are in. The
qualifier itself is **held**, not dropped — the breaking-change
train is not yet complete. The `UseCase` → `ServiceContract`
rename (see the *Changed (breaking)* entry above) lands in this
release; further breaking-shaped work (optimize-experiment API
DX, verdict-catalogue rebuild) still needs to be triaged as
additive or breaking. The qualifier drops when the
breaking-change train is genuinely complete, not on the
mechanical closure of the original criteria — trust in a
stability signal is built slowly and lost in one move; spending
the qualifier to absorb anticipated breaks is the cheaper path.

## [0.7.0-alpha5] - 2026-05-11

> **🧪 Experimental release.** Adopts `org.javai:outcome` 0.3.0,
> which now ships a real `module-info.class`. The build-time
> `extra-java-module-info` shim that 0.7.0-alpha4 used to wrap
> outcome as an automatic module is gone, and so is the
> `org.gradlex.extra-java-module-info` Gradle plugin from
> `punit-core`. Modular consumers of the published artifact pick up
> outcome 0.3.0 transitively and `requires org.javai.outcome`
> resolves to a real named module — no consumer-side shim needed.
>
> No source changes. No API changes.

### Changed
- **`org.javai:outcome` dependency bumped from 0.2.0 to 0.3.0**
  in both `build.gradle.kts` (root) and `punit-core/build.gradle.kts`.
  The bump is the headline reason for this release; classpath
  consumers see nothing new, but the modular-consumer story is now
  honest end-to-end.

### Removed
- **`extra-java-module-info` shim and plugin.** `punit-core` no
  longer applies `org.gradlex.extra-java-module-info` and no longer
  carries the `extraJavaModuleInfo { automaticModule(...) }` block.
  With outcome 0.3.0 providing its own descriptor, the shim's exit
  condition (noted as a `TODO` since alpha4) is met.

## [0.7.0-alpha4] - 2026-05-11

> **🧪 Experimental release.** The 0.7.x public-surface
> consolidation arc: JPMS `module-info.java` on every published
> library module, the `punit-junit5` bundler artifact retired, four
> verdict-side types promoted out of `internal.*` to their natural
> public packages (breaking FQN change), and the orphan declarative
> `@Latency` surface removed in favour of the `PercentileLatency`
> criterion. Conformance coverage extended on the verdict-XML and
> latency oracles.
>
> **Exit criterion for `-alpha`.** The two gaps documented in
> 0.7.0-alpha — statistical early termination (PT09/PT10) and the
> wider feasibility-gate audit (sub-80% implied confidence
> rejection across all intents) — remain the contract for shipping
> 0.7.0 without a qualifier. `-alpha` stays on until both close.

### Added (JPMS module declarations)

Three of punit's four library modules now ship a
`module-info.java` declaring exports, requires, and ServiceLoader
provides/uses. `module-info.class` is the published artifact-level
expression of the public-surface promise the
`org.javai.punit.internal.*` namespace started.

- **`punit-core`** declares module `org.javai.punit.core`. Exports
  every public package (`api`, `api.spec`, `api.covariate`,
  `api.match`, `runtime`, `verdict`, `statistics`,
  `statistics.transparent`). Targeted exports
  (`exports … to <module>`) grant sibling modules the minimum
  internal-package surface they need —
  `internal.engine.emit` to `punit-report`, `internal.reporting`
  to `punit-report` and `punit-sentinel`. `requires static
  org.junit.jupiter.api` keeps JUnit a compile-time-only
  dependency.
- **`punit-report`** declares module `org.javai.punit.report`.
  `provides org.javai.punit.verdict.VerdictSink with
  org.javai.punit.report.VerdictXmlSink` is the JPMS expression of
  the existing `META-INF/services/` ServiceLoader registration.
- **`punit-sentinel`** declares module
  `org.javai.punit.sentinel`. Explicitly omits `requires` for any
  JUnit module — the compiler now enforces the JUnit-free
  invariant as a property of the module declaration, complementing
  `SentinelArchitectureTest`.
- **`punit-junit5`** has been retired as a published artifact —
  see the *Removed* section below.

### Removed (`org.javai:punit-junit5` Maven coordinate)

`org.javai:punit-junit5` was a dependency-bundler with no
production code. The framework's user-facing annotations
(`@ProbabilisticTest`, `@Experiment`) live in `punit-core/api`;
they are meta-annotated with `@org.junit.jupiter.api.Test` (via
`requires static`) and carry no `@ExtendWith`, so a probabilistic
test reaches the framework by calling
`PUnit.testing(useCase).assertPasses()` inside the test body —
nothing in the JUnit lifecycle needs a punit-supplied extension.
The bundler module added nothing beyond a curated `api` group of
JUnit Jupiter + jackson + log4j that consumers can declare
directly, and its sole content was integration tests and test
subjects (now absorbed into `punit-core`'s test source).

**Migration.** Consumers previously declaring:

```kotlin
testImplementation("org.javai:punit-junit5:<version>")
```

replace it with the direct deps the bundler used to pull in. The
minimal set for an author who writes `@ProbabilisticTest` against
`PUnit.testing(...)` and wants verdict XML emission is:

```kotlin
implementation("org.javai:punit-core:<version>")
testImplementation("org.javai:punit-report:<version>")  // XML VerdictSink
testImplementation("org.junit.jupiter:junit-jupiter")    // JUnit Jupiter
```

Add `jackson-databind` / `jackson-dataformat-csv` only if the
test sources use `@InputSource` for JSON/CSV inputs; add
`log4j-core` (or another SLF4J backend) only if punit's runtime
logging needs to land somewhere.

### Consumer impact

- **Modular consumers** (own `module-info.java`, depend on punit
  via modulepath) — the `exports` clauses are now the
  authoritative public surface. Attempting to import a non-exported
  `internal.*` package fails to compile and at runtime throws
  `IllegalAccessError`. Existing modular consumers may need to
  add `requires org.javai.punit.core` (or
  `org.javai.punit.report` / `org.javai.punit.sentinel`) to their
  own `module-info.java`.
- **Unnamed-module consumers** (no `module-info.java`, classpath
  build) — no source changes required. JPMS export visibility is
  not gated on the classpath path; these consumers continue to see
  every class on punit's JARs and remain guarded by the
  `internal.*` namespace prefix and the ArchUnit rules.

### Build infrastructure

- `punit-core` applies `org.gradlex.extra-java-module-info` 1.13
  to wrap `org.javai:outcome` as an automatic module. Every other
  transitive dependency is already JPMS-aware (real `module-info`
  in jackson / snakeyaml / log4j / JUnit / opentest4j;
  `Automatic-Module-Name` in commons-statistics).

### Changed (public-surface promotion — breaking FQN change)

Authoring-time and verdict-shape types that previously lived under
`internal.*` packages have been promoted to their natural public
locations. The motivating principle: a type that appears in a
public method signature on a public class must itself be in a
public package, so a JPMS-modularised consumer can compile against
the verdict API without reaching into framework internals.

- `org.javai.punit.internal.engine.budget.CostBudgetMonitor.TokenMode`
  (enum) → `org.javai.punit.verdict.TokenMode` (top-level). The
  enum is a verdict-side label naming how token cost was measured
  (NONE / STATIC / DYNAMIC); it is a peer to `ThresholdOrigin` and
  `Verdict`, not a sub-concept of the budget monitor.
- `org.javai.punit.internal.engine.pacing.PacingConfiguration`
  (record) → `org.javai.punit.api.PacingConfiguration` (top-level,
  alongside the existing `Pacing` builder type). The record carries
  authoring-time pacing constraints + computed execution plan; it
  is consumed by the builder API and read off the verdict, both
  user-facing.

### Changed (package layout — internal relocations)

Renderers and adapters that had drifted into public packages have
been relocated to their natural internal homes. No external API
change (all are non-public classes); only their FQNs move.

- `org.javai.punit.verdict.VerdictTextRenderer` →
  `org.javai.punit.internal.reporting.VerdictTextRenderer`
- `org.javai.punit.verdict.VerdictAdapter` →
  `org.javai.punit.internal.runtime.VerdictAdapter`
- `org.javai.punit.verdict.VerdictSinkBus` →
  `org.javai.punit.internal.reporting.VerdictSinkBus`

The `VerdictSink` interface itself stays public at
`org.javai.punit.verdict.VerdictSink`; only the dispatcher moved.

### Migration

Consumers that referenced any of the four promoted types by FQN:

- `org.javai.punit.internal.engine.budget.CostBudgetMonitor.TokenMode`
  → `org.javai.punit.verdict.TokenMode`
- `org.javai.punit.internal.engine.pacing.PacingConfiguration`
  → `org.javai.punit.api.PacingConfiguration`
- The three renderer/adapter relocations affect only consumers that
  were already reaching into the framework's internal-shaped types —
  not a supported pattern, no migration documented.

### Removed (declarative latency surface — breaking)

The orphan `@Latency` annotation (declared `@Target({})`, no
processor) and the never-populated `assertions` /
`dimensionSuccesses` / `dimensionFailures` fields on
`LatencyDimension` are gone. Latency is descriptive in the verdict
record; gating is expressed via the `PercentileLatency` criterion
on the typed builder.

- **Wire format.** `<latency>` always emits zero violations and no
  `<evaluations>` block. Readers tolerate legacy `evaluations`
  attributes but do not surface them.
- **Migration.** Consumers that referenced `org.javai.punit.api.Latency`
  by FQN — none in practice, since the annotation had no valid target
  — replace it with a `PercentileLatency` criterion on the builder.

### Added (conformance coverage)

- **`VerdictXmlConformanceTest`** asserts that the emitted verdict
  XML round-trips against the canonical RP07 fixture.
- **`MultiDimensionVerdictIntegrationTest`** exercises the
  multi-dimension verdict path end-to-end.
- **`LatencyConformanceTest`** extended with bootstrap-comparison
  cases against the javai-R oracle.

## [0.7.0-alpha3] - 2026-05-10

> **🧪 Experimental release.** The 0.7.x structural-cleanup arc:
> dead-code excision, package-drift resolution, the
> wire-format alignment with the canonical RP07 schema, and the
> public/internal split made visible at every import statement
> via the new `org.javai.punit.internal.*` namespace. Four merged
> PRs (#140, #141, #142, #143), 25 commits, net ~−4,400 lines.
> Mechanical migration: most consumer changes are find-and-replace
> on import statements. No new framework behaviour; no oracle
> changes.

### Removed (breaking)

- **The `org.javai.punit.contract.*` parallel stack is gone.**
  The package was a stillborn second authoring surface (14
  production classes, 13 test classes) that had been deprecated
  but never excised. Replaced where authors actually used it by
  the new `org.javai.punit.api.match` subpackage carrying
  `ValueMatcher`, `MatchResult`, `StringMatcher`, `JsonMatcher`.
  If you were reaching into `contract.*`, the typed authoring
  surface (`Sampling.matching(...)`, `UseCase.postconditions(...)`)
  is the supported path; `api.match` covers the value-matcher
  use case directly.

### Changed (package layout — breaking FQN change)

- The public/internal split is now structural. Every framework-internal
  package moved under `org.javai.punit.internal.*`:
  - `org.javai.punit.engine.*` → `org.javai.punit.internal.engine.*`
    (criteria, baseline, explore, optimize, covariate, spec, budget,
    pacing, emit, …).
  - `org.javai.punit.reporting` → `org.javai.punit.internal.reporting`.
  - `org.javai.punit.util` → `org.javai.punit.internal.util`.
  - The non-`PUnit` residents of `runtime/` (the emitters
    `BaselineEmitter`, `ExploreEmitter`, `OptimizeEmitter`; the
    resolvers `BaselineProviderResolver`, `TestIdentityResolver`; the
    composer `EmpiricalTestComposer`) moved to
    `org.javai.punit.internal.runtime.*`. `PUnit` itself stays public
    at `org.javai.punit.runtime.PUnit`.
- The public packages — `api`, `api.spec`, `api.covariate`, `api.match`,
  `runtime` (for `PUnit`), `verdict`, `statistics`,
  `statistics.transparent` — keep their FQNs.
- Migration for code that imported any of the moved packages: prepend
  `internal.` to the package path. The migration is mechanical and a
  find-and-replace pattern resolves every affected import:
  - `org.javai.punit.engine` → `org.javai.punit.internal.engine`
  - `org.javai.punit.reporting` → `org.javai.punit.internal.reporting`
  - `org.javai.punit.util` → `org.javai.punit.internal.util`

### Changed (verdict XML wire format — breaking)

- `<statistics>` now carries `wilson-lower` (the one-sided Wilson
  lower bound at the verdict's `confidence-level`). The legacy
  `ci-lower` / `ci-upper` attribute pair has been retired.
  Consumers reading verdict XML must update their parsers; the
  reader rejects documents missing `wilson-lower` with a clear
  diagnostic.
- `ProbabilisticTestVerdict.StatisticalAnalysis.ciLower` /
  `ciUpper` record components renamed to `wilsonLower` (single
  one-sided lower bound). The two-sided
  `BinomialProportionEstimator.estimate(...)` is unchanged and
  still validated against the javai-R `wilson_ci` fixture; only
  the verdict path moves to one-sided.
- Verdict text rendering replaces the "CI lower bound:" label with
  "Wilson lower bound:" and drops the prose framing the value as a
  confidence interval.
- The local `verdict-1.0.xsd` is now diff-clean against the
  canonical RP07 verdict-XML schema.

### Changed (package drift — breaking FQN change)

A coordinated sweep ahead of the internal-namespace move resolved
every long-standing package-drift case. Six steps, mostly mechanical
relocations; consumers that imported any of these specific FQNs need
to update.

- `org.javai.punit.power.PowerAnalysis` folded into
  `org.javai.punit.engine.baseline` (then relocated to
  `internal.engine.baseline` under the namespace move). The class is
  a baseline-resolution bridge; co-locating with its primary
  collaborators removed an awkward single-class package.
- The `org.javai.punit.model.*` catch-all is dispersed:
  - `CovariateProfile` consolidated on the typed
    `api.covariate.CovariateProfile` (the duplicate is gone).
  - Covariate-shaped types moved to `api.covariate.*`.
  - `UseCaseAttributes` moved to `api.*`.
  - Verdict-lifecycle types moved to `verdict.*`.
  - The `model/` directory is deleted.
- `org.javai.punit.controls.budget/pacing` collapsed into
  `org.javai.punit.engine.budget/pacing` (then under
  `internal.engine.*`); `controls/` is deleted.
- The top-level `org.javai.punit.spec.{registry,expiration,model,criteria}`
  runtime tree relocated under `engine.spec.*` (then under
  `internal.engine.spec.*`); `api.spec.*` is the public typed-spec
  surface and is unchanged.
- `org.javai.punit.engine.output` folded into
  `org.javai.punit.engine.emit` (then under
  `internal.engine.emit`); `engine/output/` is deleted.

### Added

- `org.javai.punit.api.match` subpackage with `ValueMatcher`,
  `MatchResult`, `StringMatcher`, `JsonMatcher`. Wired through
  `Sampling.matching(...)` for instance conformance.
- `PackageStructureArchitectureTest` carrying the cleanup-arc rules
  with `FreezingArchRule` violation stores under `archunit_store/`.
  Each rule's frozen exception list shrinks as cleanup commits land;
  the rules become permanent regression guards when the stores
  reach empty.
- `RuntimeArchitectureTest.internalRuntimeMustNotImportJUnit` —
  parallel JUnit-free rule for `internal.runtime`.

### Internal

- ArchUnit rule refresh: `CoreArchitectureTest.statisticsModuleMustBeIsolated`
  and `utilPackageMustBeSelfContained` updated to the post-namespace
  layout. `corePackagesMustNotDependOnJUnitExtensions` renamed to
  `statisticsPackageMustNotDependOnJUnitExtensions` (the rule body
  always covered only the statistics package; the old name was stale).
- Six static methods promoted from package-private to `public` to
  cross the new package boundary out of `runtime/` into
  `internal.runtime/`: `BaselineEmitter.emit`,
  `BaselineProviderResolver.resolveDir`/`resolve`,
  `EmpiricalTestComposer.compose`, `TestIdentityResolver.resolve`,
  the `*Emitter.emit` methods. All inside `internal.*` and so still
  off-limits to authors via `publicMustNotImportInternal`.

### Known follow-up

- The `publicMustNotImportInternal` ArchUnit rule's frozen store is
  not empty at release time (116 entries across three categories):
  `runtime.PUnit` driving internals by design; `verdict/*` types
  embedding `internal.engine.budget` / `internal.engine.pacing`
  configuration state for serialisation (package drift, candidate
  for follow-up); `api.covariate.CovariateDeclaration` reaching into
  `internal.util.HashUtils` (small util reach). The rule is a live
  regression guard via `freeze()`; the residue tracks the remaining
  cross-boundary cleanup. Resolving the verdict-embedding drift is
  the prerequisite for adopting JPMS modularisation.

## [0.7.0-alpha2] - 2026-05-10

> **🧪 Experimental release.** Patch over 0.7.0-alpha. Closes the
> wider feasibility-gate audit listed as a "Known gap" in the
> 0.7.0-alpha entry; corrects the empirical-threshold-derivation
> methodology against the javai-R oracle; tightens cost / UX on
> empirical runs that have no resolvable baseline; and removes
> internal tracking codes from public source. No breaking API
> changes vs 0.7.0-alpha.

### Fixed
- **Empirical threshold derivation now applies Wilson at the test
  sample size**, per Statistical Companion §3.4 / §4.3.2. The 0.7.0-alpha
  path applied Wilson at the baseline sample size and compared the
  test's Wilson lower bound against that; this could yield a
  threshold that the test's own confidence machinery couldn't
  underwrite. The fix matches javai-R's reference implementation;
  the conformance fixtures pass tolerance 1e-6.
- **PowerAnalysis.sampleSize now resolves covariate-stamped
  baselines.** A use case declaring covariates could not use the
  confidence-first authoring pattern — `PowerAnalysis.sampleSize`
  threw `IllegalStateException("no baseline found …")` even when a
  matching covariate-stamped baseline existed and was findable by
  the test pipeline's own resolver. Fixed by threading the use
  case's covariate profile + declarations through to the four-arg
  `BaselineResolver` overload.
- **PowerAnalysis admits perfect baselines.** A two-sided
  precondition rejected baselines whose recorded `observedPassRate`
  sat within `mde` of 1.0 — including the common case of a
  `rate = 1.0` baseline. Relaxed to one-sided so the threshold
  path's existing perfect-baseline two-step is reachable from the
  power path too.
- **INCONCLUSIVE verdicts emit a `[PUNIT-INCONCLUSIVE]` line to
  stderr** before the `TestAbortedException` is thrown. Earlier the
  IDE per-test detail pane showed the explanation but the build
  console saw only the four ⊘ icons; a developer watching the build
  log had no account of why a test was skipped.
- **Empirical runs with no resolvable baseline short-circuit
  pre-flight.** Earlier the framework drove the spec through the
  engine — taking *all configured samples* — before the criterion's
  `evaluate` returned INCONCLUSIVE. Each sample is an LLM API call
  in the typical use case; the framework now skips sampling when the
  verdict is structurally guaranteed to be INCONCLUSIVE-no-baseline.

### Added — feasibility-gate audit closes
- **Pre-flight feasibility now applies to contractual criteria too.**
  0.7.0-alpha's `Feasibility.check` silently early-returned for any
  criterion where `!isEmpirical()`; a contractual test with a 99.99%
  SLA at n=50 produced a verdict instead of aborting. Both
  contractual and empirical paths now go through the same gate.
- **Soundness floor enforced regardless of intent.** A configured
  confidence below `StatisticalDefaults.SOUNDNESS_FLOOR_CONFIDENCE`
  (= 0.80) aborts pre-flight in both VERIFICATION and SMOKE intents.
  This was listed as a known gap in 0.7.0-alpha; closes the wider
  feasibility-gate audit.
- **End-to-end audit tests** in `punit-junit5` cover each pre-flight
  invariant via TestKit, with abort-before-sampling verified by a
  counter probe on the use case. The original regression slipped
  past existing unit tests because the gate was wired only at the
  evaluator level — these guard against the same shape of regression
  recurring.

### Changed
- **Orchestrator-internal requirement codes** (the project family's
  internal feature-tracking shorthand) removed from public source —
  javadoc, inline comments, `@DisplayName` strings, assertion
  messages. These tracking codes are interpretable only via an
  internal catalog and were noise to an open-source reader. An
  ArchUnit-style regression guard scans both production and test
  source to keep them out.

### Known gaps still in this experimental release
- **Statistical early termination** (early termination on
  failure-inevitable / success-guaranteed) is still not wired. The
  supporting model is in place but the per-sample evaluator and the
  builder method that opts out have not yet been re-added. Tracked
  for restoration in a subsequent release.

## [0.7.0-alpha] - 2026-05-07

> **🧪 Experimental release.** The first cut of the 0.7.0 typed-builder API. Core authoring surface and statistical engine are ready for evaluation; some optimisations are deferred — see **Known gaps** below. v0.x means breaking changes are still possible: pin to this exact version if you depend on its surface today, and check the issue tracker before upgrading. Feedback at https://github.com/javai-org/punit/issues.

> **⚠️ Breaking changes** — punit 0.7.0 replaces the annotation-driven authoring style of 0.6.x with a typed, builder-based one. See [MIGRATION-0.6-to-0.7.md](docs/MIGRATION-0.6-to-0.7.md) — it carries a coding-assistant prompt that walks your codebase and applies the migration, plus per-change discussion and FAQ. There is no deprecation cycle and no 0.6.x-compatible shim. Maven coordinates are unchanged.

### Changed (breaking)
- **Annotation attributes move to a typed builder.** Configuration that used to live on `@ProbabilisticTest(...)`, `@MeasureExperiment(...)`, `@ExploreExperiment(...)`, `@OptimizeExperiment(...)` is now expressed via builder calls on `PUnit.testing(...)` / `.measuring(...)` / `.exploring(...)` / `.optimizing(...)` invoked from the method body. The annotations survive as bare markers with no attributes. See [MIGRATION §2.1](docs/MIGRATION-0.6-to-0.7.md#21-parameterised-annotation--unparameterised-annotation--builder).
- **Three experiment annotations consolidated to one.** `@MeasureExperiment`, `@ExploreExperiment`, `@OptimizeExperiment` → single `@Experiment` marker; experiment kind is selected by the body's `PUnit.*` factory call. See [MIGRATION §2.1](docs/MIGRATION-0.6-to-0.7.md#21-parameterised-annotation--unparameterised-annotation--builder).
- **`@UseCase` annotation replaced by the typed `UseCase<FT, I, O>` interface.** A use case is now a class implementing the interface; metadata (`description`, `warmup`, `pacing`, `covariates`, …) becomes method overrides; factor variation is expressed via a factor record passed at construction. See [MIGRATION §2.2](docs/MIGRATION-0.6-to-0.7.md#22-use-cases).
- **Covariate redesign.** `@Covariate`, `@CovariateSource`, `@DayGroup`, `@RegionGroup` annotations are gone. Covariates are now values from the sealed hierarchy under `org.javai.punit.api.covariate` (`DayOfWeekCovariate`, `RegionCovariate`, `TimeOfDayCovariate`, `TimezoneCovariate`, `Covariate.custom(...)`), declared on `UseCase.covariates()` and resolved on `UseCase.customCovariateResolvers()` for project-defined covariates. See [MIGRATION §2.3](docs/MIGRATION-0.6-to-0.7.md#23-covariates).
- **`org.javai.punit.contract` package gone.** `Postcondition`, `PostconditionCheck`, `PostconditionEvaluator`, `PostconditionResult`, `UseCaseOutcome` relocated to `org.javai.punit.api`; `ServiceContract` replaced by the typed `Contract<I, O>`, typically folded into the `UseCase` rather than kept as a separate type. See [MIGRATION §2.4](docs/MIGRATION-0.6-to-0.7.md#24-imports-moved-from-contract-to-api).
- **MEASURE baseline shape — aggregate signal only.** Baseline YAML no longer carries the per-sample `resultProjection:` block. The probabilistic test consumes only pass count, sample total, footprint, fingerprint, derived threshold, and the per-clause failure histogram; the per-sample shape is now carried by EXPLORE / OPTIMIZE outputs only. Baselines produced by 0.6.x are not consumed by 0.7.x — regenerate. File size becomes constant in sample count; the EX10 integrity fingerprint covers only content the resolver reads.
- **Failed contract evaluations emit to `System.err` during MEASURE and probabilistic-test runs.** One `[PUNIT-FAIL]` line per failed clause, written synchronously as the engine processes each sample. The line carries the sample index, the failure kind (`apply` / `match` / `postcondition` / `defect`), the clause name, and a single-line reason. Apply-level failures, match mismatches, postcondition failures, and defects all use the same line shape and channel. Stderr is not intercepted by the progress bridge, so failure detail and the `[PUNIT-PROGRESS]` counter on stdout coexist without interleaving.

### Removed (breaking)
- **`@Sentinel` annotation.** The `punit-sentinel` module scans typed `UseCase` implementations directly; no marker required.
- **`@FactorSetter`, `@FactorGetter`, `@FactorAnnotations`.** Reflection-based factor accessors retire entirely. Factors are typed records consumed at construction. (Deprecated in 0.6.0.)
- **`UseCaseProvider.registerAutoWired(...)`** and `UseCaseFactory.registerAutoWired(...)`. Use `registerWithFactors(...)`. (Deprecated in 0.6.0.)
- **Parameter-level annotations no longer wired by the framework**: `@Factor`, `@FactorSource`, `@Input`, `@InputSource`, `@Config`, `@ConfigSource`, `@ControlFactor`, `@DayGroup`, `@RegionGroup`, `@Latency`, `@ExperimentDesign`, `@ExperimentGoal`. Their `@interface` definitions linger in `api/` for binary compatibility, but the engine reads none of them. Use the typed authoring surface.
- **Types removed from `api/`**: `AdaptiveFactor`, `UseCaseContext`, `ProbabilisticTestBudget`. Subsumed by the typed pipeline (custom `FactorsStepper` for adaptive factors; covariate metadata + `TokenTracker` for context; builder-level budget calls + `BudgetExhaustionPolicy` for budget).
- **`OptimizeExperiment.initialControlFactorValue`** (inline string attribute, could not express typed initial values).
- **`OptimizeExperiment.initialControlFactorSource`** (renamed to **`initialFactor`** with identical semantics — a static no-arg method on the experiment class returning the typed initial value).
- **`@FactorGetter` fallback path** in `OptimizeStrategy`. Initial factor values come solely from the `initialFactor` method.
- **`ExploreExperiment.expiresInDays`**. Baseline expiration is a property of MEASURE-produced baseline specs only.

### Added
- **Typed-builder entry points** in `org.javai.punit.runtime.PUnit`: `testing(...)`, `measuring(...)`, `exploring(...)`, `optimizing(...)`.
- **Typed pipeline types in `org.javai.punit.api`**: `Contract<I, O>`, `ContractBuilder<O>`, `Sampling`, `MatchResult`, `ValueMatcher`, `Expectation`, `InputSupplier`, `FactorBundle`, `FactorValue`, `LatencyResult`, `LatencySpec`, plus value records (`BooleanValue`, `DecimalValue`, `DurationValue`, `EnumValue`, `InstantValue`, `IntegralValue`, `StringValue`, `UriValue`).
- **`org.javai.punit.api.spec` subpackage** with spec / verdict / runtime-result types: `Spec`, `TypedSpec`, `Verdict`, `EngineResult`, `EngineRunSummary`, `ProbabilisticTestResult`, `Trial`, `SampleClassification`, `SampleSummary`, `SampleObserver`, `SampleExecutor`, `FactorsStepper`, `NextFactor` (sealed `Continue` / `Stop`), `Scorer`, `ResourceControls` / `ResourceControlsBuilder`, `Criterion`, `EvaluatedCriterion`, `BaselineProvider`, `BudgetExhaustionPolicy`, `FailureCount`, `FailureExemplar`, `LatencyStatistics`, `PassRateStatistics`, `NoStatistics`, `PercentileLatency`, `PercentileKey`, `TerminationReason`, `DurationViolation`, `ExperimentResult`.
- **`org.javai.punit.api.covariate` subpackage** with the sealed `Covariate` hierarchy.
- **`OptimizeBuilder.disableEarlyTermination()`** — opts a single optimize run out of statistical early termination.
- **Postcondition failure histograms** on `SampleSummary`, `ProbabilisticTestResult`, verdict text, verdict XML (`<postcondition-failures>`), and the HTML report. Failures broken down by named clause with bounded exemplars.
- **`EngineRunSummary` on `ProbabilisticTestResult`** — run-level scalars (planned/executed samples, elapsed, tokens, latency, termination, confidence, matched baseline filename).
- **Covariate-aware best-match baseline selection.** Baseline filenames carry a covariate hash; the resolver picks the best-aligned baseline.
- **Pre-flight feasibility gate.** A VERIFICATION-intent test whose configured (samples, threshold, confidence) tuple cannot underwrite a verification claim aborts pre-flight with an `INFEASIBLE VERIFICATION` diagnostic — no samples execute, no misleading PASS / FAIL is produced. Applies to both contractual (`SLA` / `SLO` / `POLICY`) and empirical thresholds. SMOKE-intent runs are silent: the developer has explicitly opted into the sizing gap.
- **RP07 XML verdict on every test.** Each `@ProbabilisticTest` produces a `{className}.{methodName}.xml` file under `build/reports/punit/xml/` (configurable via `punit.report.dir` / `PUNIT_REPORT_DIR`, suppressible with `punit.report.enabled=false`). The HTML report (`./gradlew punitReport`) consumes these files. See Part 11 of the user guide for the field reference.
- **`BaselineLookup.sourceFile`.** Matched baseline filename threaded from `BaselineResolver` through `Spec.conclude` to the verdict XML's `<provenance spec-filename>` attribute.

### Known gaps in this experimental release

These are the rough edges that justify the `-alpha` qualifier. Each is tracked for restoration in a subsequent release.

- **Statistical early termination is not yet wired.** The 0.6.x sample loop stopped early when the outcome became impossible (failure inevitable) or guaranteed (success guaranteed); the spec-engine refactor preserved the supporting model (the `TerminationReason` enum, scenario fixtures, rendering paths) but the per-sample evaluator and the `disableEarlyTermination()` builder method on the probabilistic-test surface have not yet been re-added. Verdicts are correct — every test runs to its configured sample count and produces the right answer — but configurations that could have terminated after a few samples now run all of them.
- **Wider feasibility-gate audit.** The pre-flight gate (see *Added* above) is wired correctly for the failure shape that motivated this release, but the catalog defines a family of related invariants — soundness floor (implied confidence < 80%, cross-intent), parameter-bounds validation, configuration-coherence checks across the threshold-first / sample-size-first / confidence-first approaches. Some of these remain unchecked. Configurations whose implied confidence falls below 80% are not yet rejected across all intents.

## [0.6.0] - 2026-04-16

### Changed
- **Annotations consolidation (breaking).** All user-facing PUnit annotations — `@ProbabilisticTest`, `@MeasureExperiment`, `@ExploreExperiment`, `@OptimizeExperiment` — now live in `punit-core`. Previously, the three experiment annotations lived in `punit-junit5` because they carried `@ExtendWith(ExperimentExtension.class)`; this meta-annotation is now removed. JUnit wiring is handled entirely via ServiceLoader auto-registration (already in place). Users of the `org.javai.punit` Gradle plugin see no change. Maven users and plain-Gradle users without the plugin must set `junit.jupiter.extensions.autodetection.enabled=true` in `junit-platform.properties` — see `docs/MAVEN-CONFIGURATION.md`. The fully-qualified annotation names (`org.javai.punit.api.MeasureExperiment` etc.) are unchanged; only the publishing module differs. Sentinel specs in modules that depend on `punit-core` (and not `punit-junit5`) now compile without the reflection-based workaround that shipped in 0.5.x.
- **Immutable use case pattern.** `@FactorSetter`, `@FactorGetter`, and `UseCaseProvider.registerAutoWired` are deprecated and scheduled for removal. Mutable factor patterns violate the i.i.d. assumption required for valid statistical inference. Use `UseCaseProvider.registerWithFactors` to configure factors at construction time. See the Immutable Use Cases section in the user guide.
- **Statistics rework for contract-linked latency.** Latencies are now formally categorised by whether the associated service contract passed or failed. This addresses a prior weakness where latency statistics could be computed over a population that mixed successful and failed invocations, distorting percentile estimates. The change is of course synchronised with the Javai oracle project [javai-R](https://github.com/javai-org/javai-R).
- **Experiment output locations split by semantics.** MEASURE specs (inputs to subsequent `@ProbabilisticTest` runs) still default to `src/test/resources/punit/specs/` and are intended to be committed. EXPLORE and OPTIMIZE outputs (human-review artefacts only) now default to `build/punit/explorations/` and `build/punit/optimizations/` respectively. Downstream projects that were relying on the old default locations for EXPLORE/OPTIMIZE outputs must set `punit.explorations.outputDir` / `punit.optimizations.outputDir` explicitly to restore the prior behaviour. See the Experiment Output Directories section in the user guide.

### Added
- `@ConfigSource` and `@InputSource` can now be combined on the same EXPLORE experiment method, enabling exploration across both configuration and input axes simultaneously.
- Additional validation for `@Input` annotation targets, catching misconfiguration at setup time rather than during sample execution.
- Conformance test coverage extended to match the javai-R statistical oracle for additional edge cases.

### Removed
- **`zjsonpatch` dependency.** PUnit no longer depends on `zjsonpatch`. Downstream consumers that relied on the transitive presence of this library must declare it directly.

### Deprecated
- `@FactorSetter`, `@FactorGetter`, `UseCaseProvider.registerAutoWired` — see **Changed** above.

## [0.5.2] - 2026-03-22

### Added
- **Latency distribution always visible** — the HTML report now shows p50, p95, and p99 latency values for every test with successful samples, even when no `@Latency` thresholds are configured. Previously, tests without explicit latency thresholds showed dashes in these columns.
- **Per-cell latency colour coding** — latency cells in the HTML report are colour-coded per percentile: green when an asserted threshold is met, red when exceeded, and muted grey when no threshold is configured (observational only).
- **`punitVerify` Gradle task** — a post-execution verification task (wired into `check`) that reads verdict XMLs and fails the build only when a probabilistic test's statistical verdict is FAIL. Individual sample failures during test execution no longer break the build; they are reported as JUnit "aborted" (skipped) rather than "failed", deferring the pass/fail decision to the aggregate verdict.

### Changed
- Framework console output now routes to stdout/stderr instead of Log4j, ensuring visibility in all build environments without Log4j configuration.

## [0.5.1] - 2026-03-21

### Fixed
- Improved accuracy of baseline threshold derivation for high-reliability use cases. The confidence interval used to compute `minPassRate` in MEASURE experiment specs now uses the Wilson score method consistently, matching the statistical engine used elsewhere in PUnit. Previously generated specs with very high observed pass rates (near 100%) may produce slightly different `minPassRate` values when re-measured. Re-running affected MEASURE experiments is recommended.

## [0.5.0] - 2026-03-13

### Added
- **HTML test report** — standalone HTML report summarising all probabilistic test verdicts from a test run. Generated via `./gradlew punitReport` from XML verdict files produced during test execution. The report groups results by use case, provides expandable per-test detail (verdict summary, statistical analysis, baseline provenance), latency percentiles, and operator guidance for inconclusive verdicts caused by covariate misalignment.
- Statistical assumptions and limitations disclosure in the HTML report header (collapsed by default)
- `punit-report` module containing XML verdict serialisation, HTML report generation, and report configuration
- `punitReport` Gradle task registered automatically by the PUnit plugin

## [0.4.1] - 2026-03-10

### Changed
- Bumped `org.javai:outcome` transitive dependency from 0.1.0 to 0.2.0 — see [outcome 0.2.0 changelog](https://github.com/javai-org/outcome/releases/tag/v0.2.0) for breaking changes to `Failure` record fields (`exception`, `retryAfter`, `correlationId` now return `Optional`)

## [0.4.0] - 2026-03-10

### Added
- **PUnit Sentinel** — a JUnit-free execution engine for running probabilistic tests and experiments in deployed environments (staging, production). The Sentinel runs the same `@ProbabilisticTest` and `@MeasureExperiment` methods defined for development-time testing, producing environment-specific baselines and dispatching verdicts to observability infrastructure.
- `@Sentinel` annotation for marking reliability specification classes consumed by both JUnit and the Sentinel engine
- `SentinelRunner` API for programmatic test and experiment execution with use-case-level filtering
- `SentinelMain` CLI with commands (`test`, `exp`), options (`--list`, `--useCase <id>`, `--verbose`, `--help`), and structured exit codes
- `createSentinel` Gradle task (via the `org.javai.punit` plugin) that builds an executable fat JAR containing all `@Sentinel` classes, their dependencies, and the Sentinel runtime
- `WebhookVerdictSink` for dispatching verdicts as JSON to HTTP endpoints with configurable URL, timeout, and headers
- Environment metadata tagging on verdicts (`PUNIT_ENVIRONMENT`, `PUNIT_INSTANCE_ID`)
- Three-module decomposition: `punit-core` (JUnit-free engine), `punit-junit5` (JUnit 5 extensions), `punit-sentinel` (Sentinel runtime)
- `UseCaseFactory` in `punit-core` for JUnit-free use case registration, independent of `UseCaseProvider`
- `SpecRepository` interface with `LayeredSpecRepository` for environment-local-first spec resolution
- Dimension-scoped assertion API: `UseCaseOutcome.assertContract()`, `assertLatency()`, `assertAll()`
- Per-dimension baselines and spec resolution (functional and latency specs as separate files)
- ArchUnit-enforced module boundaries: `punit-core` and `punit-sentinel` have zero `org.junit` dependencies

### Changed
- Reliability specifications now use the spec-first model: `@Sentinel` classes in production source sets, consumed by both JUnit (via inheritance) and the Sentinel engine (directly)
- Explicit `@Latency` attribute on `@ProbabilisticTest` overrides baseline-derived thresholds without causing a misconfiguration error

## [0.3.1] - 2026-03-02

### Fixed
- Verdict header contradicting verdict body when using spec-derived thresholds — `BernoulliTrialsConfig` was not synced with `TestConfiguration` after baseline `minPassRate` derivation, causing the verdict summary to use stale values

## [0.3.0] - 2026-03-02

### Added
- Latency assertions via `@Latency` annotation with per-percentile thresholds (p50, p90, p95, p99)
- Automatic latency threshold derivation from baseline specs using confidence-interval upper bounds
- Advisory latency mode (default): breaches warn in output but do not fail the test
- Latency enforcement mode (`-Dpunit.latency.enforce=true`) for CI environments with consistent hardware
- Latency feasibility gate for VERIFICATION intent — rejects undersized sample configurations before execution
- Indicative marker for latency results when sample size is below the statistical minimum
- Latency data captured in MEASURE and EXPLORE experiment specs (percentiles, mean, standard deviation, sample count)
- Latency analysis section in transparent statistics output

### Changed
- Improved EXPLORE experiment output format with diff-anchor lines

## [0.2.0] - 2026-02-15

### Added
- Release lifecycle Gradle tasks (`release`, `tagRelease`)
- Centralised version in `gradle.properties`
- `CHANGELOG.md` with validation gate in the release task
- Test intent system: `VERIFICATION` (evidential) and `SMOKE` (sentinel) modes
- Feasibility gate using Wilson score lower bound for verification tests
- Diff-anchor lines in explore experiment output
- Infeasibility fail-fast for infeasible thresholds

## [0.1.0] - 2025-12-15

Initial release of PUnit — a JUnit 5 extension framework for probabilistic
unit testing of non-deterministic systems.

### Added
- `@ProbabilisticTest` annotation with configurable samples, minPassRate, and confidence
- `@MeasureExperiment` and `@ExploreExperiment` for baseline measurement and exploration
- `@OptimizeExperiment` for feedback-driven parameter optimization
- Spec-based workflow: measure baseline, generate YAML spec, derive thresholds statistically
- Early termination (impossibility and success-guaranteed detection)
- Time and token cost budgets (method, class, and suite scopes)
- Covariate-aware baseline selection with environmental, temporal, and operational categories
- Design by Contract support via `ServiceContract` and `UseCaseOutcome`
- `@InputSource` for parameterized test inputs (JSON, CSV)
- Instance conformance checking (JSON schema matching)
- Pacing support to avoid rate limits from LLM/API providers
- Statistical engine with Wilson score confidence intervals and threshold derivation
- Verbose statistical explanation output
- Gradle plugin (`org.javai.punit`) for test/experiment task configuration

[Unreleased]: https://github.com/mavai-org/punit/compare/v0.16.3...HEAD
[0.16.3]: https://github.com/mavai-org/punit/compare/v0.16.2...v0.16.3
[0.16.2]: https://github.com/mavai-org/punit/compare/v0.16.1...v0.16.2
[0.16.1]: https://github.com/mavai-org/punit/compare/v0.16.0...v0.16.1
[0.16.0]: https://github.com/mavai-org/punit/compare/v0.15.1...v0.16.0
[0.15.1]: https://github.com/mavai-org/punit/compare/v0.15.0...v0.15.1
[0.15.0]: https://github.com/mavai-org/punit/compare/v0.13.0...v0.15.0
[0.13.0]: https://github.com/mavai-org/punit/compare/v0.12.2...v0.13.0
[0.12.2]: https://github.com/mavai-org/punit/compare/v0.12.1...v0.12.2
[0.12.1]: https://github.com/mavai-org/punit/compare/v0.12.0...v0.12.1
[0.12.0]: https://github.com/mavai-org/punit/compare/v0.11.0...v0.12.0
[0.11.0]: https://github.com/mavai-org/punit/compare/v0.10.0...v0.11.0
[0.10.0]: https://github.com/mavai-org/punit/compare/v0.9.3...v0.10.0
[0.7.0-alpha5]: https://github.com/javai-org/punit/compare/v0.7.0-alpha4...v0.7.0-alpha5
[0.7.0-alpha4]: https://github.com/javai-org/punit/compare/v0.7.0-alpha3...v0.7.0-alpha4
[0.7.0-alpha3]: https://github.com/javai-org/punit/compare/v0.7.0-alpha2...v0.7.0-alpha3
[0.7.0-alpha2]: https://github.com/javai-org/punit/compare/v0.7.0-alpha...v0.7.0-alpha2
[0.7.0-alpha]: https://github.com/javai-org/punit/compare/v0.6.0...v0.7.0-alpha
[0.6.0]: https://github.com/javai-org/punit/compare/v0.5.2...v0.6.0
[0.5.2]: https://github.com/javai-org/punit/compare/v0.5.1...v0.5.2
[0.5.1]: https://github.com/javai-org/punit/compare/v0.5.0...v0.5.1
[0.5.0]: https://github.com/javai-org/punit/compare/v0.4.1...v0.5.0
[0.4.1]: https://github.com/javai-org/punit/compare/v0.4.0...v0.4.1
[0.4.0]: https://github.com/javai-org/punit/compare/v0.3.1...v0.4.0
[0.3.1]: https://github.com/javai-org/punit/compare/v0.3.0...v0.3.1
[0.3.0]: https://github.com/javai-org/punit/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/javai-org/punit/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/javai-org/punit/releases/tag/v0.1.0
