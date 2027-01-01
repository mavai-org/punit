package org.mavai.punit.internal.engine.emit;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.mavai.punit.api.criterion.Criterion;
import org.mavai.punit.api.spec.JudgeActivity;
import org.mavai.punit.api.spec.SampleSummary;

/** Choice evidence shared by the three experiment writers. */
public final class JudgeEvidenceBlocks {
    private JudgeEvidenceBlocks() { }

    /** Record judge usage separately from the subject's cost. */
    public static void addTokenRows(Map<String, Object> cost, SampleSummary<?> summary,
            List<? extends Criterion<?>> criteria) {
        if (criteria.stream().flatMap(c -> c.judges().stream()).noneMatch(j -> !j.decisionIdentity().isEmpty())) return;
        var activities = criteria.stream().flatMap(c -> JudgeActivity.of(c, summary).stream());
        var rows = org.mavai.punit.api.spec.JudgeTokenRows.from(activities);
        if (!rows.isEmpty()) cost.put("tokens", rows);
    }

    public static Map<String, List<Map<String, Object>>> byCriterion(
            SampleSummary<?> summary, List<? extends Criterion<?>> criteria) {
        Map<String, List<Map<String, Object>>> rows = new LinkedHashMap<>();
        for (var criterion : criteria) {
            if (criterion.judges().stream().noneMatch(j -> !j.decisionIdentity().isEmpty())) {
                continue;
            }
            var groups = JudgeActivity.of(criterion, summary).stream()
                    .flatMap(j -> j.choiceChecks().stream().map(group -> group.fields(j.judge(), j.fingerprint())))
                    .sorted(Comparator.comparingInt(group -> (int) group.get("checkIndex"))).toList();
            if (!groups.isEmpty()) {
                rows.put(criterion.id(), groups);
            }
        }
        return rows;
    }
}
