package org.mavai.punit.internal.engine.baseline;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.mavai.punit.api.covariate.Covariate;
import org.mavai.punit.api.covariate.CovariateProfile;
import org.mavai.punit.api.spec.BaselineLookup;
import org.mavai.punit.api.spec.BaselineStatistics;
import org.mavai.punit.api.spec.PassRateStatistics;
import org.mavai.punit.api.spec.PerCriterionPassRateStatistics;
import org.mavai.punit.api.spec.ProbabilisticTestResult;
import org.mavai.punit.verdict.ExpirationPolicy;
import org.mavai.punit.verdict.ExpirationStatus;

/**
 * Exact-match baseline resolver. Looks up a baseline by
 * {@code (serviceContractId, factorsFingerprint)}, then projects out the
 * matching {@link BaselineStatistics} entry by criterion name.
 *
 * <p>Stage 4 ships exact-match resolution only. Methodless lookup
 * (no {@code methodName} key in the lookup tuple) is by design —
 * Stage 4 lands ahead of the JUnit extension wiring (Stage 5) and
 * therefore has no spec-method context to drive a method-aware key.
 * The resolver matches the first file whose
 * {@code {serviceContractId}.{methodName}-{factorsFingerprint}.yaml} pattern
 * agrees on the two known segments, regardless of the {@code methodName}
 * segment in between.
 *
 * <p>Future stages may layer covariate-aware closest-match resolution
 * on top of this base. The exact-match contract is forward-compatible:
 * closest-match is strictly more permissive.
 */
public final class BaselineResolver {

    /** System property used to override the baseline directory. */
    public static final String BASELINE_DIR_PROPERTY = "punit.baseline.dir";

    /**
     * Environment variable used to override the baseline directory when
     * {@value #BASELINE_DIR_PROPERTY} is not set. Consulted second, matching
     * the framework's general configuration resolution order (system
     * property → environment variable → default) — see punit's project
     * documentation. Primarily useful for sentinel deployments, where
     * setting an environment variable at container/process launch is
     * typically more natural than controlling the JVM command line.
     */
    public static final String BASELINE_DIR_ENV_VAR = "PUNIT_BASELINE_DIR";

    /** Convention-default directory under the project root. */
    public static final String CONVENTION_PATH = "src/test/resources/punit/baselines";

    /**
     * Resolves the baseline directory from {@value #BASELINE_DIR_PROPERTY}
     * if set, otherwise {@value #BASELINE_DIR_ENV_VAR} if set, otherwise
     * the convention path {@value #CONVENTION_PATH}. The returned path is
     * not required to exist — callers that read or list it must handle a
     * missing directory.
     *
     * <p>Exposed for utilities that consume the same baseline directory
     * the test pipeline does (e.g.
     * {@link PowerAnalysis}). The JUnit
     * extension's {@code BaselineProviderResolver} delegates here too
     * so framework and user code resolve the same path through one
     * implementation.
     */
    public static Path defaultDir() {
        return resolveDir(System.getProperty(BASELINE_DIR_PROPERTY), System.getenv(BASELINE_DIR_ENV_VAR));
    }

    /**
     * Pure precedence logic behind {@link #defaultDir()}: system property,
     * then environment variable, then the convention path. Takes the two
     * already-read values rather than reading them itself, so the
     * precedence order is unit-testable without mutating real system
     * properties or environment variables.
     */
    static Path resolveDir(String systemProperty, String envVar) {
        if (systemProperty != null && !systemProperty.isBlank()) {
            return Paths.get(systemProperty.trim());
        }
        if (envVar != null && !envVar.isBlank()) {
            return Paths.get(envVar.trim());
        }
        return Paths.get(CONVENTION_PATH);
    }

    private final Path baselineDir;
    private final BaselineReader reader;

    private final Map<String, Map<String, String>> decisionJudges;
    private final BaselineIdentity identity;
    private final String serviceName;
    private final String inputsIdentity;

    public BaselineResolver(Path baselineDir) {
        this(baselineDir, new BaselineReader());
    }

    BaselineResolver(Path baselineDir, BaselineReader reader) {
        this(baselineDir, reader, null, null, Map.of());
    }

    BaselineResolver forAssessment(org.mavai.punit.api.ServiceContract.AssessmentCorpus corpus) {
        return new BaselineResolver(baselineDir, reader, corpus.service(), corpus.inputsIdentity(), corpus.decisionJudges());
    }

    public BaselineResolver(Path directory, String serviceName, String inputsIdentity) {
        this(directory, new BaselineReader(), Objects.requireNonNull(serviceName), Objects.requireNonNull(inputsIdentity), Map.of());
    }

    private BaselineResolver(Path baselineDir, BaselineReader reader, String serviceName, String inputsIdentity,
            Map<String, Map<String, String>> decisionJudges) {
        this(baselineDir, reader, serviceName, inputsIdentity, decisionJudges, null);
    }

    boolean isBound() { return identity != null; }

    BaselineResolver forRun(BaselineIdentity identity) {
        return new BaselineResolver(baselineDir, reader, null, null, Map.of(), identity);
    }

    private BaselineResolver(Path baselineDir, BaselineReader reader, String serviceName, String inputsIdentity,
            Map<String, Map<String, String>> decisionJudges, BaselineIdentity identity) {
        this.identity = identity;
        this.decisionJudges = decisionJudges;
        this.serviceName = serviceName;
        this.inputsIdentity = inputsIdentity;
        this.baselineDir = Objects.requireNonNull(baselineDir, "baselineDir");
        this.reader = Objects.requireNonNull(reader, "reader");
    }

    /**
     * Resolve a baseline statistics entry without covariate context.
     *
     * <p>Equivalent to the covariate-aware overload with an empty
     * current profile and empty declarations. Selection limits to
     * baselines whose own profile is empty.
     */
    public <S extends BaselineStatistics> Optional<S> resolve(
            String serviceContractId,
            String factorsFingerprint,
            String criterionName,
            Class<S> statisticsType) {
        return resolve(serviceContractId, factorsFingerprint, criterionName,
                statisticsType, CovariateProfile.empty(), List.of());
    }

    /**
     * Resolve a baseline statistics entry with covariate-aware
     * best-match selection.
     *
     * @param currentProfile the resolved covariate profile for the
     *                       current run; empty when the service contract
     *                       declared no covariates
     * @param declarations   the service contract's covariate declarations,
     *                       in declaration order; empty when the use
     *                       case declared no covariates
     * @return the {@link BaselineStatistics} of the requested kind for
     *         the selected baseline, or {@link Optional#empty()} when
     *         no candidate is selectable (CONFIGURATION mismatch on
     *         every covariate-tagged candidate <i>and</i> no
     *         empty-profile fallback)
     * @throws IllegalStateException when a baseline file matches but
     *         its entry for {@code criterionName} is of a different
     *         {@link BaselineStatistics} flavour than {@code statisticsType}
     */
    public <S extends BaselineStatistics> Optional<S> resolve(
            String serviceContractId,
            String factorsFingerprint,
            String criterionName,
            Class<S> statisticsType,
            CovariateProfile currentProfile,
            List<Covariate> declarations) {
        return lookup(serviceContractId, factorsFingerprint, criterionName,
                statisticsType, currentProfile, declarations).selected();
    }

    /**
     * Like {@link #resolve} but additionally returns selection notes
     * (one per rejected candidate, plus partial-match / fallback
     * announcements) for surfacing through
     * {@link ProbabilisticTestResult#warnings()}.
     */
    public <S extends BaselineStatistics> BaselineLookup<S> lookup(
            String serviceContractId,
            String factorsFingerprint,
            String criterionName,
            Class<S> statisticsType,
            CovariateProfile currentProfile,
            List<Covariate> declarations) {
        Objects.requireNonNull(serviceContractId, "serviceContractId");
        Objects.requireNonNull(factorsFingerprint, "factorsFingerprint");
        Objects.requireNonNull(criterionName, "criterionName");
        Objects.requireNonNull(statisticsType, "statisticsType");
        Objects.requireNonNull(currentProfile, "currentProfile");
        Objects.requireNonNull(declarations, "declarations");

        EnumeratedBaselines enumerated = enumerateCandidates(serviceContractId, factorsFingerprint, currentProfile);
        BaselineSelector.SelectionReport report = select(enumerated, currentProfile, declarations);
        Optional<BaselineRecord> selected = report.selected();
        if (selected.isEmpty()) {
            return new BaselineLookup<>(
                    Optional.empty(), CovariateProfile.empty(), report.notes(),
                    Optional.empty());
        }
        BaselineRecord rec = selected.get();
        Optional<String> sourceFile = Optional.of(enumerated.sourceOf(rec));
        // Evaluate the baseline's validity window once: the same status
        // drives both the human note (warning channel) and the
        // structured `expired` flag the fail-on-expired policy reads.
        ExpirationStatus expirationStatus = expirationStatusOf(rec);
        boolean expired = expirationStatus != null && expirationStatus.isExpired();
        // Surface the integrity warning (if any) for the *selected*
        // candidate only — warnings about candidates that didn't
        // influence the verdict would be noise.
        List<String> notes = withExpirationNote(
                withIntegrityWarning(report.notes(), enumerated, rec),
                rec, expirationStatus);
        CovariateProfile baselineProfile = rec.covariateProfile();
        BaselineStatistics entry = rec.statisticsByCriterionName().get(criterionName);
        if (entry == null) {
            return new BaselineLookup<>(
                    Optional.empty(), baselineProfile, notes, sourceFile, expired);
        }
        // Backward-compat unwrap: callers that still request
        // PassRateStatistics directly (legacy tests, pinned-baseline
        // paths) get the single entry for K=1 baselines. K>1
        // baselines no longer throw — PassRate now declares
        // PerCriterionPassRateStatistics as its baseline shape and
        // does its own per-criterion iteration. The unwrap below is
        // retained for callers that haven't migrated.
        if (entry instanceof PerCriterionPassRateStatistics perCriterion
                && statisticsType == PassRateStatistics.class) {
            Map<String, PassRateStatistics> byCriterion = perCriterion.byCriterion();
            if (byCriterion.isEmpty()) {
                return new BaselineLookup<>(
                        Optional.empty(), baselineProfile, notes, sourceFile, expired);
            }
            if (byCriterion.size() == 1) {
                PassRateStatistics only = byCriterion.values().iterator().next();
                return new BaselineLookup<>(
                        Optional.of(statisticsType.cast(only)), baselineProfile, notes,
                        sourceFile, expired);
            }
            // K>1 + legacy PassRateStatistics request — return empty
            // with a note. Production callers now request
            // PerCriterionPassRateStatistics and skip this branch.
            List<String> notesWithNote = new ArrayList<>(notes);
            notesWithNote.add("K>1 baseline (criteria=" + byCriterion.keySet()
                    + ") cannot be unwrapped to a single PassRateStatistics — "
                    + "callers should request PerCriterionPassRateStatistics");
            return new BaselineLookup<>(
                    Optional.empty(), baselineProfile, notesWithNote, sourceFile, expired);
        }
        if (!statisticsType.isInstance(entry)) {
            throw new IllegalStateException(
                    "Baseline for service contract '" + serviceContractId + "' carries criterion '"
                            + criterionName + "' as " + entry.getClass().getSimpleName()
                            + " but the criterion declares "
                            + statisticsType.getSimpleName()
                            + " — write-side and read-side criterion kinds disagree");
        }
        return new BaselineLookup<>(
                Optional.of(statisticsType.cast(entry)), baselineProfile, notes,
                sourceFile, expired);
    }

    /**
     * Evaluate the selected baseline's validity window, or {@code null}
     * when it declared none ({@code expiresInDays <= 0}).
     */
    private static ExpirationStatus expirationStatusOf(BaselineRecord selected) {
        if (selected.expiresInDays() <= 0) {
            return null;
        }
        return new ExpirationPolicy(selected.expiresInDays(), selected.generatedAt())
                .evaluateAt(Instant.now());
    }

    /**
     * Append a baseline-expiration note when the evaluated status calls
     * for a warning (approaching or expired). The note rides the
     * lookup's notes channel, which the spec layer surfaces as a
     * verdict caveat. No-op when there is no window or the window is
     * comfortably open.
     */
    private static List<String> withExpirationNote(
            List<String> notes, BaselineRecord selected, ExpirationStatus status) {
        if (status == null || !status.requiresWarning()) {
            return notes;
        }
        List<String> combined = new ArrayList<>(notes.size() + 1);
        combined.addAll(notes);
        combined.add(expirationNote(selected, status));
        return combined;
    }

    private static String expirationNote(BaselineRecord selected, ExpirationStatus status) {
        String base = "baseline '" + selected.filename() + "' (measured "
                + selected.generatedAt() + ", validity " + selected.expiresInDays()
                + " days)";
        return switch (status) {
            case ExpirationStatus.Expired e -> base + " has expired "
                    + e.expiredAgo().toDays() + " day(s) ago — re-run the MEASURE "
                    + "experiment to refresh it";
            case ExpirationStatus.ExpiringImminently s -> base + " expires imminently ("
                    + s.remaining().toDays() + " day(s) remaining) — plan to re-run the "
                    + "MEASURE experiment";
            case ExpirationStatus.ExpiringSoon s -> base + " expires soon ("
                    + s.remaining().toDays() + " day(s) remaining) — consider re-running "
                    + "the MEASURE experiment";
            // requiresWarning() gates the call, so Valid / NoExpiration are unreachable;
            // fall back to the base description rather than throwing.
            default -> base;
        };
    }

    private static List<String> withIntegrityWarning(
            List<String> selectionNotes,
            EnumeratedBaselines enumerated,
            BaselineRecord selected) {
        Optional<String> integrity = enumerated.integrityWarningFor(selected.filename());
        if (integrity.isEmpty()) {
            return selectionNotes;
        }
        List<String> combined = new ArrayList<>(selectionNotes.size() + 1);
        combined.addAll(selectionNotes);
        combined.add(integrity.get());
        return combined;
    }

    /**
     * @return the recorded inputs identity from the matching baseline,
     *         or {@link Optional#empty()} when no match exists.
     *         Selects without covariate context — for callers
     *         (typically the empirical-checks identity-match path)
     *         that have not yet threaded covariate state through.
     */
    public Optional<String> resolveInputsIdentity(
            String serviceContractId, String factorsFingerprint) {
        return resolveInputsIdentity(serviceContractId, factorsFingerprint,
                CovariateProfile.empty(), List.of());
    }

    /**
     * Covariate-aware variant of {@link #resolveInputsIdentity(String, String)}.
     */
    public Optional<String> resolveInputsIdentity(
            String serviceContractId, String factorsFingerprint,
            CovariateProfile currentProfile, List<Covariate> declarations) {
        Objects.requireNonNull(serviceContractId, "serviceContractId");
        Objects.requireNonNull(factorsFingerprint, "factorsFingerprint");
        Objects.requireNonNull(currentProfile, "currentProfile");
        Objects.requireNonNull(declarations, "declarations");
        return findAndSelect(serviceContractId, factorsFingerprint,
                currentProfile, declarations)
                .map(BaselineRecord::inputsIdentity);
    }

    private Optional<BaselineRecord> findAndSelect(
            String serviceContractId,
            String factorsFingerprint,
            CovariateProfile currentProfile,
            List<Covariate> declarations) {
        EnumeratedBaselines enumerated = enumerateCandidates(serviceContractId, factorsFingerprint, currentProfile);
        if (enumerated.records().isEmpty()) {
            return Optional.empty();
        }
        return select(enumerated, currentProfile, declarations).selected();
    }

    private BaselineSelector.SelectionReport select(EnumeratedBaselines candidates, CovariateProfile profile,
            List<Covariate> declarations) {
        if (identity != null && candidates.records().isEmpty()) {
            return new BaselineSelector.SelectionReport(Optional.empty(), candidates.rejections());
        }
        if (serviceName != null || identity != null && (identity.assessment()
                || !identity.bindings().sites().isEmpty())) {
            return new BaselineSelector.SelectionReport(candidates.records().stream().findFirst(), candidates.rejections());
        }
        return BaselineSelector.selectWithReport(candidates.records(), identity == null ? profile : identity.profile(), declarations);
    }

    private EnumeratedBaselines enumerateCandidates(
            String serviceContractId, String factorsFingerprint, CovariateProfile profile) {
        if (identity != null) return eligibleCandidates(serviceContractId, factorsFingerprint);
        if (!Files.isDirectory(baselineDir)) {
            return EnumeratedBaselines.empty();
        }
        if (serviceName != null) {
            return assessmentCandidates(serviceContractId, profile);
        }
        if (profile.get(AssessmentBaseline.COVARIATE).isPresent()) {
            return EnumeratedBaselines.empty();
        }
        String prefix = serviceContractId + ".";
        String factorsSegment = "-" + factorsFingerprint;
        String yamlExt = ".yaml";
        try (var stream = Files.list(baselineDir)) {
            List<BaselineRecord> records = new ArrayList<>();
            Map<String, Optional<String>> warnings = new LinkedHashMap<>();
            stream
                    .filter(p -> matchesFactorsFingerprint(
                            p.getFileName().toString(), prefix, factorsSegment, yamlExt))
                    .forEach(p -> {
                        BaselineReader.LoadedBaseline loaded = loadUnchecked(p);
                        if (loaded.record().hasFamilyIdentity()) {
                            return;
                        }
                        records.add(loaded.record());
                        warnings.put(loaded.record().filename(), loaded.integrityWarning());
                    });
            return new EnumeratedBaselines(records, warnings, Map.of());
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "Failed to enumerate baselines in " + baselineDir, e);
        }
    }

    /**
     * Match the {@code -{ff}.yaml} suffix (covariate-insensitive form)
     * and the {@code -{ff}-{cov1}...-{covN}.yaml} extension
     * (covariate-stamped form). Both share the {@code -{ff}} segment
     * immediately followed by either the file extension or another
     * hash component.
     *
     * <p>This method stays exact-match on {@code (serviceContractId,
     * fingerprint)}; when multiple covariate-partitioned files share
     * the same fingerprint, it returns true for each and the caller
     * runs covariate-aware selection over the matching set.
     */
    private static boolean matchesFactorsFingerprint(
            String name, String prefix, String factorsSegment, String yamlExt) {
        if (!name.startsWith(prefix) || !name.endsWith(yamlExt)) {
            return false;
        }
        int idx = name.indexOf(factorsSegment);
        if (idx < 0) {
            return false;
        }
        int afterSegment = idx + factorsSegment.length();
        // The factors-fingerprint segment must be terminated by either
        // ".yaml" (covariate-insensitive case) or "-" (the start of a
        // covariate hash). A bare longer-fingerprint match like
        // -aabbccdd matching a file with fingerprint -aabbccddee would
        // pass startsWith here but fail this terminator check.
        return afterSegment == name.length() - yamlExt.length()
                || name.charAt(afterSegment) == '-';
    }

    private EnumeratedBaselines eligibleCandidates(String contract, String fingerprint) {
        List<BaselineRecord> records = new ArrayList<>();
        Map<BaselineRecord, String> sources = new LinkedHashMap<>();
        List<String> rejections = new ArrayList<>();
        if (!Files.exists(baselineDir)) return EnumeratedBaselines.empty();
        boolean explicit = Files.isRegularFile(baselineDir);
        var profile = identity.profileFor(fingerprint);
        try (var paths = Files.walk(baselineDir)) {
            for (Path path : paths.filter(Files::isRegularFile)
                    .filter(p -> explicit || p.toString().endsWith(".yaml") || p.toString().endsWith(".yml"))
                    .sorted().toList()) {
                String source = explicit ? path.getFileName().toString() : baselineDir.relativize(path).toString();
                try {
                    var record = reader.eligible(path, contract, identity, profile);
                    records.add(record);
                    sources.putIfAbsent(record, source);
                } catch (IllegalArgumentException | java.time.DateTimeException
                        | org.yaml.snakeyaml.error.YAMLException error) {
                    String reason = error instanceof org.yaml.snakeyaml.error.YAMLException ? "invalid-yaml" : error.getMessage();
                    if (explicit || path.getFileName().toString().startsWith(contract + ".")
                            || !("identity-mismatch".equals(reason) || "invalid-yaml".equals(reason))) {
                        rejections.add("rejected " + source + ": " + reason + " for " + identity.bindings().instruments().keySet()
                                + " — remeasure the baseline");
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read baselines in " + baselineDir, e);
        }
        records.sort(java.util.Comparator.comparing(BaselineRecord::generatedAt).reversed());
        return new EnumeratedBaselines(records, Map.of(), sources, rejections);
    }

    private EnumeratedBaselines assessmentCandidates(String contract, CovariateProfile profile) {
        List<BaselineRecord> records = new ArrayList<>();
        Map<BaselineRecord, String> sources = new LinkedHashMap<>();
        try (var paths = Files.walk(baselineDir)) {
            for (Path path : paths.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".yaml") || p.toString().endsWith(".yml"))
                    .sorted().toList()) {
                reader.matchingAssessment(path, contract, serviceName, inputsIdentity, profile, decisionJudges).ifPresent(record -> {
                    records.add(record);
                    sources.put(record, baselineDir.relativize(path).toString());
                });
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot enumerate assessment baselines in " + baselineDir, e);
        }
        records.sort(java.util.Comparator.comparing(BaselineRecord::generatedAt).reversed());
        return new EnumeratedBaselines(records, Map.of(), sources);
    }

    private BaselineReader.LoadedBaseline loadUnchecked(Path file) {
        try {
            return reader.load(file);
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "Failed to read baseline file " + file, e);
        }
    }

    /**
     * Per-enumeration scratch carrying the candidate records the
     * selector chooses among, plus a side-table of integrity
     * warnings keyed by canonical filename. After selection, only
     * the warning matching the chosen record's filename is folded
     * into the lookup notes; non-selected candidates' warnings are
     * dropped (they would be noise — the verdict only depends on
     * the selected baseline).
     */
    private record EnumeratedBaselines(
            List<BaselineRecord> records,
            Map<String, Optional<String>> integrityWarningsByFilename,
            Map<BaselineRecord, String> sources, List<String> rejections) {
        EnumeratedBaselines(List<BaselineRecord> records, Map<String, Optional<String>> warnings,
                Map<BaselineRecord, String> sources) {
            this(records, warnings, sources, List.of());
        }

        String sourceOf(BaselineRecord record) {
            return sources.getOrDefault(record, record.filename());
        }

        Optional<String> integrityWarningFor(String filename) {
            return integrityWarningsByFilename.getOrDefault(filename, Optional.empty());
        }

        static EnumeratedBaselines empty() {
            return new EnumeratedBaselines(List.of(), Map.of(), Map.of());
        }
    }
}
