# PUnit GitHub issue review

31 December 2026 · [origin/main at c61de286](https://github.com/mavai-org/punit/tree/c61de28636e1a5a71180bd85d40f07970dcc24f3) · 0.19.1-SNAPSHOT

**Fix #351 and #352 first.** A changed judge can silently invalidate a comparison.
A broken judge can also make a healthy service look unreliable. Both violate
documented guarantees. The other open reports cover documentation and four
capabilities that need product decisions.

| Issue | Assessment | Recommended action |
| --- | --- | --- |
| [#351](https://github.com/mavai-org/punit/issues/351) Judge identity | Confirmed defect | Require matching judge identities before selecting a baseline |
| [#352](https://github.com/mavai-org/punit/issues/352) Checked exceptions | Confirmed defect | Classify exceptions at the judge boundary |
| [#330](https://github.com/mavai-org/punit/issues/330) Documentation audit | Substantially valid, with corrections | Repair runnable examples and configuration reference first |
| [#348](https://github.com/mavai-org/punit/issues/348) Service delivery causes | Valid reporting gap | Add counts independently of scoring changes |
| [#353](https://github.com/mavai-org/punit/issues/353) Human review | Valid evidence gap | Offer opt-in, per-check export |
| [#349](https://github.com/mavai-org/punit/issues/349) Undecided service calls | Valid use case, changes verdict semantics | Agree the statistical contract before implementation |
| [#350](https://github.com/mavai-org/punit/issues/350) Candidate superiority | Valid use case, new experiment design | Specify a paired comparison separately |
| [#156](https://github.com/mavai-org/punit/issues/156) Ignored matcher | Closed and superseded | No further action |

## Judge defects

### [#351](https://github.com/mavai-org/punit/issues/351) Code-defined judge omitted from baseline identity

[The user guide](USER-GUIDE.md#L1143) and `Judge` promise that changing a judge
prevents baseline reuse. In a temporary copy of `JudgedTrialsEngineIntegrationTest.baselineRecordsUndecidedByCause`,
I set the scripted judge's fingerprint to `aaaaaaaaaaa1`. The ten-trial MEASURE
baseline contained the three undecided trials but omitted that fingerprint.

`BaselineEmitter` resolves the service contract's declared covariates.
`DeclaredRun.withJudges` and `JudgeResolver` supply `judge:<name>` entries for
file-based contracts. A code-defined judged check has no equivalent automatic
step. Recording the fingerprint in `JudgeActivity` only helps after selection.
The changed-judge TEST result follows from source inspection. I did not rerun
the reporter's full two-run example. A second risk is explicit in
`BaselineSelectorTest.fallbackToEmpty`, where a baseline without covariates
survives configuration mismatches.

**Remedy.** Derive a stable mapping from criterion and check to judge name and
fingerprint from the effective contract before MEASURE and TEST, including
checks skipped during execution. Reconcile existing declarative entries and
reject conflicting identities. Require exact judge agreement before ordinary
covariate ranking or fallback. Explain mismatches in the lookup diagnostic and
request remeasurement for legacy judged baselines missing identity.

**Acceptance.** Round-trip both contract forms. Unchanged judges match. A rename,
fingerprint change, swapped assignment, added or removed judge, or an empty legacy
profile cannot bypass the check. Preserve fallback for genuinely unjudged runs.

### [#352](https://github.com/mavai-org/punit/issues/352) Checked exception escapes the judge boundary

A Kotlin judge can throw a checked exception despite Java's interface signature.
In a copy of `JudgedTrialsEngineIntegrationTest.judgeDefectEndsTheRun` I replaced
the unchecked exception with a `SocketTimeoutException` thrown through a generic
Java helper. Both MEASURE variants failed the expected `JudgeDefectException`
assertion.

| Policy | Probe result | Consequence in `Engine.onDefect` |
| --- | --- | --- |
| `ABORT_TEST` | Plain `RuntimeException` wrapping the timeout at line 317 | Bypasses the judge stop record |
| `FAIL_SAMPLE` | Run returned normally | Synthesises a failed service sample |

**Remedy.** In `TrialChecks.ask` (lines 106–112), retain the explicit
`JudgeDefectException` rethrow and widen the next catch to `Exception` around
the judge call only. Preserve the cause and judge name. Let JVM errors propagate.
A judge returning a delivery failure still produces an undecided judgement.

**Acceptance.** Test both policies in TEST and MEASURE. Assert immediate stop,
criterion attribution, original cause, a partial `JUDGE_DEFECT` record where
supported and zero additional service failures. Keep controls for a returned
timeout and a thrown runtime exception.

## Documentation

### [#330](https://github.com/mavai-org/punit/issues/330) Documentation drift audit

The December audit still identifies real onboarding failures. Apply its edits
selectively against the current release.

| Finding | Verification and remedy |
| --- | --- |
| Installation and coverage | Five pins in [README](../README.md#L84) and two in [Quick start](USER-GUIDE.md#L111) still say `0.12.1`. Use the published release after checking availability, currently listed as `0.19.0` in the [changelog](../CHANGELOG.md). Align the XML example with its `punit-report` dependency. Add `punit-decl` and `punit-lm` to the README and Sentinel tables, show coordinates beside the declarative example and link the developer, flow and deployment guides. The LM build exports `punit-decl`. |
| Commands and examples | [Operational Flow](OPERATIONAL-FLOW.md#L210) repeats “Service Contract”, calls an unshown sampling helper and invokes `measure` at lines 256 and 412. Define the helper or use `Sampling.of`. Use `./gradlew exp -Prun=JsonGenerationExperiment` as the plugin registers `exp` and `experiment`. |
| Navigation | [Developer API](DEVELOPER-API.md#L34) links to `#use-case-and-contract`. The heading at line 212 yields `#service-contract-and-contract`. |
| Unsupported settings | No production readers found for the global confidence and sample pairs in [Appendix A](USER-GUIDE.md#L2563). Remove those rows. Document `punit.samples.<contract>` from `Sizing` and the per-configuration and per-iteration variants in `DeclaredRun`. |
| Corrections to the audit | `TransparentStatsConfig` reads environment equivalents `PUNIT_STATS_DETAIL_LEVEL` and `PUNIT_STATS_FORMAT`. `SuiteBudgetManager` lines 90–108 resolve time, tokens **and** `punit.suite.onBudgetExhausted`, with environment fallbacks. I found no production caller of the manager. Verify enforcement with a multi-test budget exhaustion case before advertising these controls. Wire the manager into execution or qualify the README claim if the test fails. |

Correct “Prepartion” at Operational Flow line 492 and distinguish a persisted
baseline from a spec in prose. Treat governance placement, spelling, wrapping,
glossary pruning and removal of migration notes as editorial choices.
`LayeredSpecRepository` does read `punit.spec.dir`, so the Sentinel warning is
accurate. The audit reports no publication leak. I did not repeat a full
publication scan. Check the revised examples in a clean consumer build and
validate Markdown anchors in CI.

## Reporting and evidence

### [#348](https://github.com/mavai-org/punit/issues/348) Service delivery failures by cause

`FailureDistributions` recognises the delivery namespace for exploration and
optimisation. In TEST, `Engine.recordApplyFailure` increments each criterion's
aggregate apply failures without retaining the cause there. `VerdictXmlWriter`
writes a by-cause breakdown under judges only (version 1.12, lines 335 onward).
Readers cannot distinguish an outage from other invocation failures by cause.

**Remedy.** Carry the final service delivery cause through criterion counts and
the verdict adapter. Agree a versioned XML extension with the schema owner and
update readers and renderers. Use existing `DeliveryCause` tokens. Count each
affected criterion once per exhausted trial, regardless of retries or scoring.
Test mixed causes, a recovered retry, a synthetic defect and a judge outage.
Only the exhausted service deliveries should contribute. Keep verdicts unchanged.

### [#353](https://github.com/mavai-org/punit/issues/353) Complete judgement history for human review

`JudgeActivity.CAP` is three for each example list. Totals survive, but a
reviewer cannot reconstruct every pass, failure and abstention. The bounded
observations in XML can elide values and lack a full request and answer history.

**Remedy.** Keep the summary bounded. Offer an opt-in callback or streamed
sidecar for TEST, MEASURE and EXPLORE. Join the request and answer to run,
configuration, trial, input occurrence, criterion, check and judge identity.
Include outcome, reasoning or delivery cause, with explicit skipped and stopped
states. Make raw input, response and rubric capture separately configurable
with redaction and retention controls. Indicate incomplete exports on write
failure. Verify reconciliation with summary counts across repeated inputs,
parallel trials, more than three failures and an early stop.

## Statistical design decisions

### [#349](https://github.com/mavai-org/punit/issues/349) Treat selected undelivered service calls as undecided

Current apply failures count against every criterion. The proposed option keeps
the denominator fixed. With 24 passes and two outages, evaluate 24/26 and 26/26.
For a fixed threshold of 95%, the answers disagree, so correctness is
INCONCLUSIVE. An independent availability criterion still scores 24/26.
This measures uncertainty about missing responses, not accuracy conditional
on delivery.

**Remedy.** Keep failure as the default. Require an availability criterion
covering the same trials and allow only explicit service delivery causes.
Extend the two-bound decision to early stopping and final evaluation. Persist
policy and counts separately from judge abstentions in MEASURE. Reject
incompatible baselines and evaluate uncertainty on both sides of empirical
comparisons. Specify the rule with mavai-R before release. Test agreement at
both extremes, disagreement, all outages and mixed judge/service failures.
For a fixed target a PASS must also hold under the pessimistic assignment.

### [#350](https://github.com/mavai-org/punit/issues/350) One-sided comparison of two live configurations

`Experiment.Kind` offers MEASURE, EXPLORE and OPTIMIZE. `RegressionRule` uses
a lower-tail Fisher comparison with a stored baseline. Complementing counts
reverses the direction but discards which trials were paired. Equal arm totals
can conceal very different numbers of discordant pairs.

**Remedy.** Design a separate paired run. Randomise arm order within each input
occurrence and record both arm totals and all four paired outcomes per criterion.
For independent pairs with exchangeable wins under the null, consider a one-sided
exact McNemar test. With candidate-only wins W and current-only wins L, use the
upper tail at W of Binomial(W + L, 0.5). No discordant pairs yield no evidence
of superiority. Report “superiority demonstrated” or “superiority not established”.
Predefine handling of missing pairs, repeated or clustered inputs, multiple
criteria and stopping. Validate calibration for the chosen design before shipping.
Test identical arms, reversed arms and equal margins with different pairing.

## Closed report and verification

### [#156](https://github.com/mavai-org/punit/issues/156) Sampling matcher ignored

The original defect was legitimate. [PR 157](https://github.com/mavai-org/punit/pull/157)
merged as `d1f73470` and propagated fixture settings to both builders. The old
`Sampling.Builder.matching` surface has since gone. Current contracts use
`Expected` and `CriterionDecl.matchedBy`. Keep closed.

The GitHub search covered open and closed issues, excluding pull requests,
and the sole discussion comment on #156. The two temporary test copies above
produced three failed assertions as described. After removing them, all 35
existing tests in the following selection passed on JDK 25. No production
changes or full-suite run were part of this review.

```sh
./gradlew :punit-core:test --tests '*JudgedTrialsEngineIntegrationTest' \
  --tests '*JudgeActivityEngineIntegrationTest' --tests '*BaselineSelectorTest'
```
