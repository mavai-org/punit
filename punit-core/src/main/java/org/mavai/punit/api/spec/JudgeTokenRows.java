package org.mavai.punit.api.spec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.mavai.punit.api.judge.JudgeAnswer.Usage;

/** The token ledger across criteria, grouped by caller and reported model. */
public final class JudgeTokenRows {
    private JudgeTokenRows() { }

    public static List<Map<String, Object>> from(Stream<JudgeActivity> activities) {
        Map<String, Map<String, Usage>> split = new LinkedHashMap<>();
        Map<String, Long> unsplit = new LinkedHashMap<>();
        activities.forEach(activity -> {
            var models = split.computeIfAbsent(activity.judge(), ignored -> new LinkedHashMap<>());
            long remaining = activity.tokens();
            for (Usage usage : activity.usageByModel().values()) {
                models.merge(usage.model(), usage, Usage::plus);
                remaining -= usage.input() + usage.output();
            }
            if (remaining > 0) unsplit.merge(activity.judge(), remaining, Long::sum);
        });
        List<Map<String, Object>> rows = new ArrayList<>();
        split.forEach((caller, models) -> {
            models.forEach((model, usage) -> {
                Map<String, Object> row = row(caller, model);
                row.put("input", usage.input());
                row.put("output", usage.output());
                if (model.equals("unnamed") && unsplit.containsKey(caller)) row.put("unsplit", unsplit.remove(caller));
                rows.add(row);
            });
            if (unsplit.containsKey(caller)) {
                var row = row(caller, "unnamed");
                row.put("unsplit", unsplit.get(caller));
                rows.add(row);
            }
        });
        return rows;
    }

    private static Map<String, Object> row(String caller, String model) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("caller", caller);
        row.put("kind", "judge");
        row.put("model", model);
        return row;
    }
}
