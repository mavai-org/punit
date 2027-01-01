package org.mavai.punit.internal.engine.baseline;

import java.util.Arrays;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.covariate.CovariateProfile;
import org.mavai.punit.api.criterion.Criterion;
import org.mavai.punit.api.criterion.TrialContext;
import org.mavai.punit.internal.engine.emit.EmittedKeys;

/** The complete declaration, independent of which checks a trial reached. */
public record JudgeBindings(List<Site> sites, String reason, Map<String, String> instruments,
        Map<String, Map<String, String>> decisions) {
    static final String VERSION = "check-judge/1";

    private record Key(String criterion, int slot) implements Comparable<Key> {
        @Override public int compareTo(Key other) {
            int order = Arrays.compare(criterion.codePoints().toArray(), other.criterion.codePoints().toArray());
            return order == 0 ? Integer.compare(slot, other.slot) : order;
        }
    }

    public record Site(String criterion, int slot, boolean optional, String judge, String fingerprint) {
        Key key() { return new Key(criterion, slot); }

        Map<String, Object> fields() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("criterion", criterion);
            row.put("slot", slot);
            row.put("optional", optional);
            row.put("judge", judge);
            row.put("fingerprint", fingerprint);
            return row;
        }
    }

    public static JudgeBindings collect(ServiceContract<?, ?, ?> contract, List<?> inputs) {
        Map<Key, Site> sites = new TreeMap<>();
        Set<String> identifiers = new java.util.HashSet<>();
        Map<String, String> instruments = new LinkedHashMap<>();
        Map<String, Map<String, String>> decisions = new LinkedHashMap<>();
        boolean assessment = contract.assessmentCorpus().isPresent()
                && contract.covariates().stream().anyMatch(c -> c.name().equals(AssessmentBaseline.COVARIATE));
        String reason = null;
        for (var criterion : contract.effectiveCriteria()) {
            String id = EmittedKeys.bound(criterion.id());
            if (!identifiers.add(id)) throw new IllegalArgumentException("Duplicate criterion " + id);
            List<Criterion.JudgeSite> declared = criterion.judgeSites(null);
            Map<Key, Integer> counts = new LinkedHashMap<>();
            for (var check : declared) {
                var judge = check.judge();
                Site site = new Site(id, contract.baselineSlot(check.index()), check.optional(),
                        judge.name(), judge.fingerprint());
                String name = "judge:" + site.judge();
                if (site.judge().isBlank() || site.fingerprint().isBlank()
                        || conflict(instruments, name, site.fingerprint())
                        || conflict(decisions, site.judge(), Map.copyOf(judge.decisionIdentity()))) {
                    throw new IllegalArgumentException("Conflicting or empty identity for " + name);
                }
                if (conflict(sites, site.key(), site)) reason = "heterogeneous-site";
            }
            if (declared.isEmpty() && criterion.judges().isEmpty()) continue;
            if (inputs.isEmpty() || declared.isEmpty()) reason = "unresolved-declaration";
            for (Object input : inputs) {
                var trial = TrialContext.of(contract, input, () -> "");
                for (var check : criterion.judgeSites(trial)) {
                    Site actual = new Site(id, contract.baselineSlot(check.index()), check.optional(),
                            check.judge().name(), check.judge().fingerprint());
                    if (!actual.equals(sites.get(actual.key()))) reason = "heterogeneous-site";
                    counts.merge(actual.key(), 1, Integer::sum);
                }
            }
            for (var check : declared) {
                int count = counts.getOrDefault(new Key(id, contract.baselineSlot(check.index())), 0);
                if (count != inputs.size() && !assessment && reason == null) reason = "unproved-applicability";
            }
        }
        decisions.values().removeIf(Map::isEmpty);
        // A qualification measures a decision service itself, without a criterion judge site.
        var corpus = contract.assessmentCorpus();
        if (corpus.isPresent()) {
            var key = corpus.get();
            for (var entry : key.decisionJudges().entrySet()) {
                if (conflict(decisions, entry.getKey(), entry.getValue())) {
                    throw new IllegalArgumentException("Conflicting decision revision for judge:" + entry.getKey());
                }
                if (!instruments.containsKey("judge:" + entry.getKey())) reason = "unresolved-declaration";
            }
        }
        return new JudgeBindings(List.copyOf(sites.values()), reason,
                java.util.Collections.unmodifiableMap(instruments), Map.copyOf(decisions));
    }

    private static <K, V> boolean conflict(Map<K, V> map, K key, V value) {
        V previous = map.putIfAbsent(key, value);
        return previous != null && !previous.equals(value);
    }

    public CovariateProfile reconcile(CovariateProfile profile) {
        var values = new LinkedHashMap<>(profile.values());
        values.forEach((key, value) -> {
            if (key.startsWith("judge:") && !value.equals(instruments.get(key))
                    && !(reason != null && !instruments.containsKey(key) && decisions.containsKey(key.substring(6)))) {
                throw new IllegalArgumentException("Conflicting or undeclared fingerprint for " + key);
            }
        });
        instruments.forEach(values::putIfAbsent);
        return CovariateProfile.of(values);
    }

    static void validate(Map<String, Object> root) {
        if (!(root.get("judgeBindings") instanceof Map<?, ?> block)) throw invalid("invalid-record");
        if (!VERSION.equals(block.get("version"))) throw invalid("unsupported-component");
        if (block.size() != 2) throw invalid("invalid-record");
        if (block.get("ineligibleReason") instanceof String reason) {
            if (!Set.of("heterogeneous-site", "unproved-applicability", "unresolved-declaration").contains(reason)) {
                throw invalid("invalid-record");
            }
            return;
        }
        if (!(block.get("sites") instanceof List<?> rows)
                || !(root.get("criteria") instanceof Map<?, ?> criteria)
                || !(root.get("covariateProfile") instanceof Map<?, ?> profile)) throw invalid("invalid-record");
        Map<Key, Site> sites = new LinkedHashMap<>();
        Map<String, String> instruments = new LinkedHashMap<>();
        Key previous = null;
        for (Object item : rows) {
            if (!(item instanceof Map<?, ?> row) || row.size() != 5
                    || !(row.get("criterion") instanceof String id) || id.isEmpty()
                    || !(row.get("slot") instanceof Integer index) || index < 0
                    || !(row.get("optional") instanceof Boolean optional)
                    || !(row.get("judge") instanceof String judge) || judge.isEmpty()
                    || !(row.get("fingerprint") instanceof String fingerprint) || fingerprint.isEmpty()) {
                throw invalid("invalid-record");
            }
            Site site = new Site(id, index, optional, judge, fingerprint);
            if (!criteria.containsKey(id) || previous != null && previous.compareTo(site.key()) >= 0) {
                throw invalid("invalid-site");
            }
            previous = site.key();
            sites.put(previous, site);
            if (conflict(instruments, "judge:" + judge, fingerprint)) throw invalid("instrument-conflict");
        }
        for (var entry : profile.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !(entry.getValue() instanceof String value)) {
                throw invalid("invalid-record");
            }
            if (key.startsWith("judge:") && !value.equals(instruments.remove(key))) {
                throw invalid("instrument-conflict");
            }
        }
        if (!instruments.isEmpty()) throw invalid("instrument-conflict");
        for (var entry : criteria.entrySet()) {
            if (!(entry.getKey() instanceof String id) || !(entry.getValue() instanceof Map<?, ?> row)) {
                throw invalid("invalid-record");
            }
            if (!row.containsKey("judgeEvidence")) continue;
            if (!(row.get("judgeEvidence") instanceof List<?> groups)) throw invalid("invalid-record");
            for (var group : groups) {
                if (!(group instanceof Map<?, ?> evidence)
                        || !(evidence.get("checkIndex") instanceof Integer slot)) throw invalid("invalid-record");
                Site site = sites.get(new Key(id, slot));
                if (site == null || !site.judge().equals(evidence.get("judge"))
                        || !site.fingerprint().equals(evidence.get("fingerprint"))) throw invalid("evidence-conflict");
            }
        }
    }

    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException(reason);
    }

    /** Compare the canonical sequences so diagnostics identify the first missing or changed site. */
    String difference(Map<String, Object> recorded) {
        List<?> stored = (List<?>) recorded.get("sites");
        for (int i = 0; i < Math.max(stored.size(), sites.size()); i++) {
            var expected = i < sites.size() ? sites.get(i).fields() : null;
            var actual = i < stored.size() ? (Map<?, ?>) stored.get(i) : null;
            if (!java.util.Objects.equals(expected, actual)) {
                return "binding-mismatch: expected " + describe(expected) + ", recorded " + describe(actual);
            }
        }
        return null;
    }

    private static String describe(Map<?, ?> site) {
        if (site == null) return "no check";
        return site.get("criterion") + " slot " + site.get("slot") + " judge:" + site.get("judge")
                + " fingerprint " + site.get("fingerprint") + " optional=" + site.get("optional");
    }

    public Map<String, Object> block() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("version", VERSION);
        if (reason == null) block.put("sites", sites.stream().map(Site::fields).toList());
        else block.put("ineligibleReason", reason);
        return block;
    }
}
