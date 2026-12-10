package org.mavai.punit.internal.reporting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.mavai.punit.api.spec.JudgeActivity;

/**
 * Text rendering of what a criterion's judges did: each judge with its
 * fingerprint, so a run can be seen to concern the same instrument as
 * the judge's own records, its counts, and whatever calls for
 * investigation — the judgements that did not arrive, and the judge's
 * reasoning for the trials it failed. Stated by the run; rendered
 * verbatim, never derived.
 */
public final class JudgeTextRenderer {

    private JudgeTextRenderer() { }

    /**
     * The line saying that the trials a criterion's judges left
     * undecided decide it, naming each judge that left any.
     */
    public static String decidedByUndecided(String criterionId, List<JudgeActivity> judges) {
        return "criterion '" + criterionId + "' is INCONCLUSIVE: the trials its judge left "
                + "undecided decide it (" + judges.stream()
                        .filter(judge -> judge.undecided() > 0)
                        .map(judge -> "judge '" + judge.judge() + "', "
                                + judge.undecided() + " undecided")
                        .collect(Collectors.joining("; "))
                + ")";
    }

    /** The judges of one criterion as indent-ready lines; empty when it names none. */
    public static List<String> render(String criterionId, List<JudgeActivity> judges) {
        List<String> lines = new ArrayList<>();
        for (JudgeActivity judge : judges) {
            lines.add(String.format(
                    "criterion '%s' · judge '%s' (fingerprint %s): %d passed, %d failed, "
                            + "%d cannot-judge, %d undelivered, %d skipped",
                    criterionId, judge.judge(), judge.fingerprint(), judge.passed(),
                    judge.failed(), judge.cannotJudge(), judge.undelivered(), judge.skipped())
                    + (judge.tokens() > 0 ? String.format(Locale.ROOT, ", %,d tokens", judge.tokens()) : ""));
            if (!judge.undeliveredByCause().isEmpty()) {
                lines.add("  undelivered by cause: " + judge.undeliveredByCause().entrySet().stream()
                        .map(cause -> cause.getKey().token() + " " + cause.getValue())
                        .collect(Collectors.joining(", ")));
            }
            for (JudgeActivity.Error error : judge.errors()) {
                lines.add("  trial " + error.trial() + ", no judgement: " + error.message());
            }
            if (judge.errorsElided() > 0) {
                lines.add("  and " + judge.errorsElided() + " more without a judgement");
            }
            for (JudgeActivity.FailedTrial failed : judge.failedTrials()) {
                lines.add("  trial " + failed.trial() + " (input " + failed.inputIndex()
                        + "), the judge reported a failure: " + failed.reasoning());
            }
            if (judge.failedElided() > 0) {
                lines.add("  and " + judge.failedElided() + " more the judge reported as failures");
            }
        }
        return lines;
    }
}
