# PUnit #351 verification · 1 January 2027

Test checkpoint `bccdbf46` reproduced ten failures. The implementation integrates
PUnit main through `b7e6be85` and uses the published mavai-R 0.17.7 fixtures.
Run `git show --stat` on the implementation commit for the changed paths.

## Binding and sizing evidence

- `JudgeBaselineIdentityIntegrationTest` covers automatic discovery, conflicts
  before dispatch, skipped, optional and repeated checks, rename, fingerprint
  changes, additions, removals, same-set swaps and unjudged fallback. The emitted
  `mavai-baseline-2` record has `judgeBindings.version = check-judge/1`.
  The reference binds advice slots 0 and 1 to safety and clarity respectively.
  Both sites are required. Their fingerprints also appear under
  `covariateProfile` as `judge:safety` and `judge:clarity`.
- `JudgedFormRunTest` keeps both checks on the fixed criterion unchanged and
  swaps only the advice assignments. The refusal names `judge:mentions-aspirin`.
- Both forms select the matching 100 observations. A swapped measurement with
  1,000 observations contributes zero. A request for 101 fails with
  `TEST_LARGER_THAN_BASELINE` before any calls. Code-based power analysis agrees
  with `RegressionSizing.resolvedSizing(100, 100, 0.8, 0.05, 0.8)`.
- `JudgeBindingConformanceTest` replays all 28 released selection cases through
  PUnit, checking source files, sample counts and refusal reasons. It also
  rejects duplicate sites and extra instruments after recomputing integrity.

## Validation follow-up (T352)

The verifier reproduced an invalid selection on `ccd9411d` by changing
`confidenceLevel` to 2.0 and recomputing the content fingerprint. The v2
reader now applies the bundled draft 2020-12 schema before it projects
statistics. A test compares the bundled bytes to the pinned release ZIP.
The validator and its Jackson 3 dependency now ship at runtime. Validation
requires no network access.

The original probe now refuses explicit lookup with `invalid-record` at
`/confidenceLevel` and selects `1-valid.yaml` in the mixed directory.
The automated regression uses a newer invalid 1,000-sample candidate and
a valid three-sample control. Only the three observations contribute.
Invalid-only discovery reports the refusal and supplies no statistics.
Further tests cover both open confidence bounds, negative planned sample
counts, an out-of-range Wilson bound and declarative judge rename, addition
and removal before dispatch.

## Reverse-reader regression (T355)

The files under `punit-core/src/test/resources/baselines/feotest/` are
unaltered public feotest MEASURE outputs from the T354 worktree. The SHA-256
digests are `0338fff5a6a9c621cbdae315368afe1113638ec95fd495fb7e59475d41b83901`
(reference) and `047a5d0b1aee2c40aa925616ac7ec421381ab9ccbb2e2f8ca6c7b8624e775d2b`
(swap). Both carry ten samples and decimal zeros for latency. The tests read
both files, verify the source chosen in each direction, reject the opposite
assignment, and exercise the public declarative size limit.

V2 latency percentiles are read as milliseconds into Java Duration at the
nearest nanosecond. Ordered samples and empirical thresholds use double
milliseconds. Use `LatencyStatistics.preciseSortedLatenciesMs()` for this
vector. The original whole-millisecond accessor refuses fractional values.
The criterion preserves sub-millisecond observations against a fractional
sample vector. Native whole-millisecond comparisons retain their prior scale.
Verdict XML 1.8 still uses integer milliseconds for evaluation attributes.
Use the criterion detail for the fractional threshold and observation.

The T355 regressions cover fractional p50, p90, p95 and p99, ordered and
out-of-order fractional samples, and the original integer-percentile control
with one 0.25 ms sample. Against a constant 0.25 ms baseline, 0.25 ms passes
and 0.251 ms fails. Neither the observations nor the threshold are rounded
before the comparison.

A deterministic emission regression passes 100 successful 0.25 ms trials
through the native MEASURE latency builder. It checks that percentiles and
the sorted vector use the same whole-millisecond scale. A second control
uses the imported double vector and preserves 0.25 ms in both places.

## Offline replay

With the Gradle dependencies and release ZIPs cached, set
`PUNIT_ASSESSMENT_BASELINE` to the path-separated v1 assessment files from
baseltest, feotest and PUnit. Set `MAVAI_MOCK_LM_BIN` and
`MAVAI_DECISION_MOCK_BIN` to the local mock executables. Use an empty export
directory for each run.

```sh
export PUNIT_BINDING_EXPORT="$PWD/build/exports"
export MAVAI_DECISION_RECORDS="$PUNIT_BINDING_EXPORT/choice"
mkdir -p "$MAVAI_DECISION_RECORDS"
./gradlew --offline --no-daemon --console=plain :punit-core:test :punit-decl:test \
  :punit-report:test --continue :punit-lm:test :punit-lm:mockServerTest \
  --tests '*MuseumDecisionJudgeTest*' --rerun-tasks
```

All 2,986 tests passed with none skipped (2,063 core, 492 declaration,
170 report, 260 LM unit, one museum mock test). Only scripted and local
mock services were used.

From the extracted interchange ZIP, run the following with PyYAML and
jsonschema installed.

```sh
python3 -B scripts/judge_bindings/replay.py
python3 -B scripts/judge_bindings/check_invariants.py
PYTHONPATH=scripts/judge_bindings python3 -B - <<'PY'
import os
from pathlib import Path
from replay import eligible
from validate_record import read_record
root = Path(os.environ["PUNIT_BINDING_EXPORT"])
files = [*root.glob("*.yaml"), *root.glob("choice/baseline/*.yaml")]
assert len(files) == 10
for path in files:
    read_record(path.read_bytes())
for original, changed in [("advice.reference*.yaml", "advice.other*.yaml"),
                          ("file.yaml", "file-swap.yaml")]:
    reference = next(root.glob(original)).read_bytes()
    swapped = next(root.glob(changed)).read_bytes()
    current = read_record(reference)
    assert eligible(reference, current)["execution"]["samplesExecuted"] == 100
    assert eligible(swapped, read_record(swapped))["execution"]["samplesExecuted"] == 1000
    try:
        eligible(swapped, current)
    except ValueError as exc:
        assert str(exc) == "binding-mismatch"
    else:
        raise AssertionError("swapped assignments accepted")
PY
```

The oracle passed eight positive records and 28 selections, rejected eleven
invalid records and passed scalar ordering and six declaration cases. All ten
PUnit exports validated. Qualification remained descriptive only.

## Historical reader boundary before T353 and T354

PUnit read historical v1 assessments from all three producers. Contract-aware
reuse requires proof of assignments, so legacy records require remeasurement.
The baseltest Python reader (`055b515`, `read_baseline`) and feotest Rust reader
(`BaselineSpec::from_yaml`, unchanged between `8f80b47` and `3d5d394`) both
accepted the released v1 museum control. Both explicitly rejected the four
v2 probes (reference, swap, file and museum) as unsupported. Sharing v2
measurements with those readers requires separate consumer upgrades.
