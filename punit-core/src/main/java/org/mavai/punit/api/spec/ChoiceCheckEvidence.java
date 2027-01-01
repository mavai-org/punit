package org.mavai.punit.api.spec;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.mavai.punit.api.judge.JudgeFinding;

/** Counts for one declared choice check and its first three evaluated observations. */
public record ChoiceCheckEvidence(int checkIndex, Map<String, Integer> counts, List<Example> examples) {
    public ChoiceCheckEvidence {
        counts = java.util.Collections.unmodifiableMap(new TreeMap<>(counts));
        examples = List.copyOf(examples);
    }

    public int total() {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** Trial numbers start at one. Input positions and declared check positions start at zero. */
    public record Example(int trial, int inputIndex, String cause, String label, BigDecimal probability) {
        Map<String, Object> fields() {
            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("kind", "choice");
            evidence.put("outcome", "pass".equals(label) || "fail".equals(label) ? label : "undecided");
            evidence.put("cause", cause);
            if (label != null) {
                evidence.put("label", label);
                evidence.put("probability", probability);
            }
            return Map.of("trial", trial, "inputIndex", inputIndex, "evidence", evidence);
        }
    }

    /** The group in the shared measure, explore and optimize formats. */
    public Map<String, Object> fields(String judge, String fingerprint) {
        return Map.of("judge", judge, "fingerprint", fingerprint, "checkIndex", checkIndex,
                "total", total(), "counts", counts, "examples", examples.stream().map(Example::fields).toList());
    }

    static final class Builder {
        private final int index;
        private final Map<String, Integer> counts = new TreeMap<>();
        private final List<Example> examples = new ArrayList<>();

        Builder(int index) { this.index = index; }

        void skip() { counts.merge("skipped", 1, Integer::sum); }

        void record(JudgeFinding finding, int trial, int input) {
            if (finding.kind() == JudgeFinding.Kind.SKIPPED) {
                skip();
                return;
            }
            var choice = finding.choice();
            String cause;
            String label = null;
            BigDecimal probability = null;
            if (choice != null) {
                cause = choice.cause();
                label = choice.label();
                probability = choice.probability();
            } else if (finding.ending() instanceof JudgeFinding.Ending.Undelivered delivery) {
                var id = delivery.reason().id();
                cause = DeliveryCause.NAMESPACE.equals(id.namespace())
                        ? DeliveryCause.ofToken(id.name()).map(DeliveryCause::token).orElse("unusable-response")
                        : "unusable-response";
            } else {
                throw new IllegalStateException("Missing decision evidence at choice check " + index);
            }
            counts.merge(label == null ? cause : label, 1, Integer::sum);
            if (examples.size() < JudgeActivity.CAP) {
                examples.add(new Example(trial, input, cause, label, probability));
            }
        }

        ChoiceCheckEvidence build() { return new ChoiceCheckEvidence(index, counts, examples); }
    }
}
