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

All 2,976 tests passed with none skipped (2,054 core, 491 declaration,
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
assert len(files) == 9
for path in files:
    read_record(path.read_bytes())
reference = next(root.glob("advice.reference*.yaml")).read_bytes()
current = read_record(reference)
assert eligible(reference, current)["execution"]["samplesExecuted"] == 100
try:
    eligible(next(root.glob("advice.other*.yaml")).read_bytes(), current)
except ValueError as exc:
    assert str(exc) == "binding-mismatch"
else:
    raise AssertionError("swapped assignments accepted")
PY
```

The oracle passed eight positive records and 28 selections, rejected eleven
invalid records and passed scalar ordering and six declaration cases. All nine
PUnit exports validated. Qualification remained descriptive only.

## Reader boundary

PUnit read historical v1 assessments from all three producers. Contract-aware
reuse requires proof of assignments, so legacy records require remeasurement.
The baseltest Python reader (`055b515`, `read_baseline`) and feotest Rust reader
(`BaselineSpec::from_yaml`, unchanged between `8f80b47` and `3d5d394`) both
accepted the released v1 museum control. Both explicitly rejected the four
v2 probes (reference, swap, file and museum) as unsupported. Sharing v2
measurements with those readers requires separate consumer upgrades.
