package io.saasforge.reporting.application.release;

import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.error.ErrorType;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportDependencySelections;
import io.saasforge.reporting.application.port.ReportNativePublicationRepository;
import io.saasforge.reporting.application.compilation.ReportCompiler;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/** Module-owned publication used inside the formal application's atomic transaction. */
public class ReportNativeApplicationService {
    private static final Logger LOG = LoggerFactory.getLogger(ReportNativeApplicationService.class);
    private final ReportAccessPolicy access;
    private final ReportDefinitionRepository definitions;
    private final ReportVersionRepository versions;
    private final ReportVersionDependencyRepository dependencies;
    private final ReportMetadataReleaseService releases;
    private final ReportBiReadPort bi;
    private final ReportNativePublicationRepository publications;
    private final ReportCompiler compiler;
    private final ReportPortableReferenceCodec references;
    private final ReportCanonicalJson json;
    private final ReportDigestService digests;
    private final ReportPlanCache cache;
    private final Clock clock;
    private final LongSupplier ids;

    public ReportNativeApplicationService(ReportAccessPolicy access, ReportDefinitionRepository definitions,
            ReportVersionRepository versions, ReportVersionDependencyRepository dependencies,
            ReportMetadataReleaseService releases, ReportBiReadPort bi, ReportNativePublicationRepository publications, ReportCompiler compiler,
            ReportPortableReferenceCodec references, ReportCanonicalJson json, ReportDigestService digests,
            ReportPlanCache cache, Clock clock, LongSupplier ids) {
        this.access = Objects.requireNonNull(access);
        this.definitions = Objects.requireNonNull(definitions);
        this.versions = Objects.requireNonNull(versions);
        this.dependencies = Objects.requireNonNull(dependencies);
        this.releases = Objects.requireNonNull(releases);
        this.bi = Objects.requireNonNull(bi);
        this.publications = Objects.requireNonNull(publications);
        this.compiler = Objects.requireNonNull(compiler);
        this.references = Objects.requireNonNull(references);
        this.json = Objects.requireNonNull(json);
        this.digests = Objects.requireNonNull(digests);
        this.cache = Objects.requireNonNull(cache);
        this.clock = Objects.requireNonNull(clock);
        this.ids = Objects.requireNonNull(ids);
    }

    @Transactional(readOnly = true)
    public Head inspect(SecurityContext context, Long definitionId) {
        requireAccess(context);
        return head(definitions.findById(context.appId(), definitionId).orElseThrow(() -> failure("REPORT_NATIVE_UNAVAILABLE")));
    }

    public void authorize(SecurityContext context) { requireAccess(context); }

    @Transactional(readOnly = true)
    public boolean canReuse(SecurityContext context, NativeInstallationReference installation, Long installedVersionId,
                            List<NativeDependency> nativeDependencies) {
        requireAccess(context);
        var installed = releases.verifyPrepared(context, installation, installedVersionId);
        var desired = releases.installedParent(context, installation.installationId(), installedVersionId);
        var remapped = references.remap(installed.payload(), remappings(installed, nativeDependencies));
        var compilation = compileSelected(context, remapped, selections(nativeDependencies), desired.enabled(), false);
        requireDependencyOwners(context, nativeDependencies, false, desired.enabled());
        requireValid(compilation);
        requireNativeDependencies(compilation, nativeDependencies);
        var stable = definitions.findById(context.appId(), installed.reportDefinitionId()).orElseThrow();
        return matches(stable, desired) && stable.currentPublishedVersionId() != null
                && versions.findById(context.appId(), stable.currentPublishedVersionId())
                .filter(v -> v.status() == ReportVersionStatus.PUBLISHED
                        && v.currentDefinitionContentDigest().equals(compilation.definitionContentDigest())
                        && v.compiledPlanDigest().equals(compilation.compiledPlanDigest())
                        && sameDependencySelections(context, v, selections(nativeDependencies))).isPresent();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AppliedReport finalizeInstallation(SecurityContext context, NativeInstallationReference installation,
            Long installedVersionId, List<NativeDependency> nativeDependencies, Head expected,
            ReportPublicationDisposition disposition, Long selectedVersionId, boolean replace) {
        requireAccess(context);
        requireTransaction();
        Objects.requireNonNull(disposition, "disposition");
        var installed = releases.verifyPrepared(context, installation, installedVersionId);
        var desired = releases.installedParent(context, installation.installationId(), installedVersionId);
        var selected = selections(nativeDependencies);
        var remapped = references.remap(installed.payload(), remappings(installed, nativeDependencies));
        // Resolve and lock the exact Dataset -> Metric graph before locking its consumer.
        boolean executable = desired.enabled() || disposition == ReportPublicationDisposition.PINNED && expected.enabled();
        var compilation = compileSelected(context, remapped, selected, executable, true);
        requireValid(compilation);
        requireNativeDependencies(compilation, nativeDependencies);
        requireDependencyOwners(context, nativeDependencies, true, executable);
        var stable = definitions.findByIdForUpdate(context.appId(), installed.reportDefinitionId()).orElseThrow();
        var before = head(stable);
        requireHead(before, expected);
        if (!stable.code().equals(desired.code())) throw failure("REPORT_NATIVE_PARENT_CHANGED");
        if (selectedVersionId != null) {
            var existing = versions.findById(context.appId(), selectedVersionId).orElseThrow(() -> failure("REPORT_NATIVE_REUSE_VERSION_CHANGED"));
            if (!existing.reportDefinitionId().equals(stable.id())
                    || existing.status() != ReportVersionStatus.PUBLISHED && existing.status() != ReportVersionStatus.ARCHIVED
                    || !existing.currentDefinitionContentDigest().equals(compilation.definitionContentDigest())
                    || !existing.compiledPlanDigest().equals(compilation.compiledPlanDigest())
                    || !existing.dependencies().equals(compilation.dependencies())
                    || !sameDependencySelections(context, existing, selected)
                    || disposition == ReportPublicationDisposition.CURRENT && (!selectedVersionId.equals(stable.currentPublishedVersionId())
                        || existing.status() != ReportVersionStatus.PUBLISHED || !matches(stable, desired))) {
                throw failure("REPORT_NATIVE_REUSE_VERSION_CHANGED");
            }
            return new AppliedReport(existing, before, before);
        }
        if (disposition == ReportPublicationDisposition.CURRENT && stable.currentPublishedVersionId() != null && !replace)
            throw failure("REPORT_NATIVE_REPLACEMENT_REQUIRED");
        var now = clock.instant();
        Long actor = context.actor().actorId();
        var published = ReportVersion.draft(ids.getAsLong(), context.appId(), stable.id(),
                versions.nextRevisionNo(context.appId(), stable.id()), remapped,
                digests.definitionDigest(json.write(remapped)), actor, now)
                .withValidation(compilation, actor, now).publish(actor, now);
        if (disposition == ReportPublicationDisposition.CURRENT && stable.currentPublishedVersionId() != null) {
            var prior = versions.findById(context.appId(), stable.currentPublishedVersionId()).orElseThrow();
            versions.archive(prior.archive(actor, now), prior.versionNo());
        }
        versions.insert(published);
        dependencies.insertPublishedDependencies(published, published.versionNo(), compilation.dependencies(), now);
        var actual = disposition == ReportPublicationDisposition.PINNED ? published.archive(actor, now) : published;
        if (disposition == ReportPublicationDisposition.PINNED) {
            versions.archive(actual, published.versionNo());
        } else {
            definitions.updateNativeHead(stable.withInstalledState(desired.name(), desired.description(), actual.id(), desired.enabled(),
                    desired.enabled() ? null : now, actor, now), stable.versionNo());
        }
        publications.record(new ReportNativePublication(context.appId(), installation.installationId(), installation.planRevision(),
                installation.materialDigest(), stable.id(), actual.id(), installedVersionId,
                actual.currentDefinitionContentDigest(), actual.compiledPlanDigest(), disposition, actor, now), selected);
        afterCommitCache(actual, disposition == ReportPublicationDisposition.CURRENT ? stable.currentPublishedVersionId() : null);
        return new AppliedReport(actual, before, inspect(context, stable.id()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void withdrawInstallation(SecurityContext context, NativeInstallationReference installation,
            Long versionId, Head expected, String reason) {
        requireAccess(context);
        requireTransaction();
        var version = describeVersion(context, versionId);
        var stable = definitions.findByIdForUpdate(context.appId(), version.reportDefinitionId()).orElseThrow();
        requireHead(head(stable), expected);
        if (versionId.equals(stable.currentPublishedVersionId())) throw failure("REPORT_NATIVE_HEAD_CHANGED");
        publications.find(context.appId(), versionId)
                .filter(value -> value.belongsTo(installation) && value.definitionId().equals(stable.id())
                        && value.contentDigest().equals(version.currentDefinitionContentDigest())
                        && value.compiledPlanDigest().equals(version.compiledPlanDigest()))
                .orElseThrow(() -> failure("REPORT_NATIVE_PUBLICATION_OWNERSHIP_MISSING"));
        var withdrawn = version.withdraw(context.actor().actorId(), clock.instant());
        publications.recordWithdrawal(new ReportNativeWithdrawal(context.appId(), versionId, context.actor().actorId(),
                withdrawn.audit().updatedAt(), reason));
        versions.withdrawNative(withdrawn, version.versionNo());
        afterCommitCache(null, versionId, context.appId());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void restore(SecurityContext context, Head expected, Head previous) {
        requireAccess(context);
        requireTransaction();
        var stable = definitions.findByIdForUpdate(context.appId(), expected.definitionId()).orElseThrow();
        requireHead(head(stable), expected);
        if (!expected.definitionId().equals(previous.definitionId())) throw failure("REPORT_NATIVE_HEAD_CHANGED");
        if (Objects.equals(expected.currentPublishedVersionId(), previous.currentPublishedVersionId())
                && expected.enabled() == previous.enabled() && Objects.equals(expected.name(), previous.name())
                && Objects.equals(expected.description(), previous.description()) && Objects.equals(expected.archivedAt(), previous.archivedAt())) return;
        var now = clock.instant();
        Long actor = context.actor().actorId();
        ReportVersion prior = previous.currentPublishedVersionId() == null ? null
                : versions.findById(context.appId(), previous.currentPublishedVersionId()).orElseThrow();
        if (prior != null) {
            if (!prior.reportDefinitionId().equals(stable.id())) throw failure("REPORT_NATIVE_HEAD_CHANGED");
            var compilation = compilePersistedSelection(context, prior, previous.enabled());
            requireValid(compilation);
            if (!compilation.compiledPlanDigest().equals(prior.compiledPlanDigest())) throw failure("REPORT_NATIVE_DEPENDENCY_CHANGED");
        }
        boolean sameVersion = Objects.equals(stable.currentPublishedVersionId(), previous.currentPublishedVersionId());
        if (!sameVersion && stable.currentPublishedVersionId() != null) {
            var current = versions.findById(context.appId(), stable.currentPublishedVersionId()).orElseThrow();
            versions.archive(current.archive(actor, now), current.versionNo());
        }
        ReportVersion restored = prior == null || sameVersion ? prior : prior.restorePublished(actor, now);
        if (prior != null && !sameVersion) versions.restorePublished(restored, prior.versionNo());
        definitions.updateNativeHead(stable.withInstalledState(previous.name(), previous.description(), previous.currentPublishedVersionId(),
                previous.enabled(), previous.archivedAt(), actor, now), stable.versionNo());
        afterCommitCache(restored, stable.currentPublishedVersionId(), context.appId());
    }

    public ReportVersion describeVersion(SecurityContext context, Long versionId) {
        requireAccess(context);
        return versions.findById(context.appId(), versionId).orElseThrow(() -> failure("REPORT_NATIVE_VERSION_UNAVAILABLE"));
    }

    public void validatePublication(SecurityContext context, Long versionId, ReportPublicationDisposition disposition) {
        requireAccess(context);
        var value = describeVersion(context, versionId);
        var parent = definitions.findById(context.appId(), value.reportDefinitionId()).orElseThrow();
        Objects.requireNonNull(disposition, "disposition");
        if ((value.status() != ReportVersionStatus.PUBLISHED && value.status() != ReportVersionStatus.ARCHIVED)
                || disposition == ReportPublicationDisposition.CURRENT
                && (!versionId.equals(parent.currentPublishedVersionId()) || value.status() != ReportVersionStatus.PUBLISHED))
            throw failure("REPORT_NATIVE_FINAL_HEAD_INVALID");
        var actual = compilePersistedSelection(context, value, parent.enabled());
        requireValid(actual);
        if (!actual.compiledPlanDigest().equals(value.compiledPlanDigest()) || !actual.dependencies().equals(value.dependencies()))
            throw failure("REPORT_NATIVE_DEPENDENCY_CHANGED");
    }

    @Transactional(readOnly = true)
    public ReportDependencySelections describeSelections(SecurityContext context, Long versionId) {
        var version = describeVersion(context, versionId);
        var selected = publications.findSelections(context.appId(), versionId);
        if (selected.isPresent()) return selected.get();
        if (publications.find(context.appId(), versionId).isPresent()) throw failure("REPORT_NATIVE_SELECTION_MISSING");
        // Ordinary author publications declare CURRENT dependencies and own no installation selection record.
        var author = new java.util.LinkedHashMap<ReportDependencySelections.Reference, ReportDependencySelections.Selection>();
        version.dependencies().stream().filter(dependency -> dependency.dependencyType() == ReportDependencyType.BI_DATASET_VERSION
                || dependency.dependencyType() == ReportDependencyType.BI_METRIC_VERSION).forEach(dependency -> author.put(
                        new ReportDependencySelections.Reference(dependency.dependencyType(), dependency.resourceId()),
                        ReportDependencySelections.Selection.CURRENT));
        return new ReportDependencySelections(author);
    }

    private ReportCompilationResult compileSelected(SecurityContext context, ReportDefinitionPayload payload,
            ReportDependencySelections selected, boolean executable, boolean locking) {
        if (executable) return locking ? compiler.compileSelectedPublication(context, payload, selected)
                : compiler.previewSelectedPublication(context, payload, selected);
        return locking ? compiler.compileSelectedContent(context, payload, selected)
                : compiler.previewSelectedContent(context, payload, selected);
    }

    private boolean sameDependencySelections(SecurityContext context, ReportVersion version,
            ReportDependencySelections requested) {
        return requested.equals(describeSelections(context, version.id()));
    }

    private ReportCompilationResult compilePersistedSelection(SecurityContext context, ReportVersion version, boolean executable) {
        return compileSelected(context, version.payload(), describeSelections(context, version.id()), executable, true);
    }

    private Map<ReportPortableReferenceCodec.ReferenceKey, Long> remappings(ReportVersion installed,
            List<NativeDependency> nativeDependencies) {
        Map<ReportPortableReferenceCodec.ReferenceKey, NativeDependency> selected = new HashMap<>();
        nativeDependencies.forEach(dependency -> {
            var key = new ReportPortableReferenceCodec.ReferenceKey(dependency.resourceType(), dependency.installedVersionId());
            var previous = selected.putIfAbsent(key, dependency);
            if (previous != null && !previous.equals(dependency)) throw failure("REPORT_NATIVE_DEPENDENCY_UNRESOLVED");
        });
        var expected = installed.dependencies().stream().filter(dependency ->
                dependency.dependencyType() == ReportDependencyType.BI_DATASET_VERSION
                        || dependency.dependencyType() == ReportDependencyType.BI_METRIC_VERSION)
                .map(dependency -> new ReportPortableReferenceCodec.ReferenceKey(dependency.dependencyType().name(), dependency.resourceId()))
                .collect(java.util.stream.Collectors.toSet());
        if (!expected.equals(selected.keySet())) throw failure("REPORT_NATIVE_DEPENDENCY_UNRESOLVED");
        Map<ReportPortableReferenceCodec.ReferenceKey, Long> mappings = new HashMap<>();
        selected.forEach((key, value) -> mappings.put(key, value.versionId()));
        return Map.copyOf(mappings);
    }

    private static ReportDependencySelections selections(List<NativeDependency> nativeDependencies) {
        Map<ReportDependencySelections.Reference, ReportDependencySelections.Selection> selections = new HashMap<>();
        nativeDependencies.forEach(dependency -> {
            var key = new ReportDependencySelections.Reference(ReportDependencyType.valueOf(dependency.resourceType()), dependency.versionId());
            var previous = selections.putIfAbsent(key, dependency.selection());
            if (previous != null && previous != dependency.selection()) throw failure("REPORT_NATIVE_DEPENDENCY_SELECTION_CHANGED");
        });
        return new ReportDependencySelections(selections);
    }

    private void requireDependencyOwners(SecurityContext context, List<NativeDependency> nativeDependencies, boolean locking, boolean executable) {
        for (var dependency : nativeDependencies.stream().distinct().toList()) {
            var mode = new ReportDependencySelections(Map.of(new ReportDependencySelections.Reference(
                    ReportDependencyType.valueOf(dependency.resourceType()), dependency.versionId()), dependency.selection()))
                    .mode(ReportDependencyType.valueOf(dependency.resourceType()), dependency.versionId(), locking);
            if (!executable) mode = mode.contentOnly();
            Long actual = dependency.resourceType().equals("BI_DATASET_VERSION")
                    ? bi.resolveDatasetForCompilation(context, dependency.versionId(), mode).datasetId()
                    : bi.resolveMetricForCompilation(context, null, dependency.versionId(), mode).metricId();
            if (!dependency.resourceId().equals(actual)) throw failure("REPORT_NATIVE_DEPENDENCY_PARENT_CHANGED");
        }
    }

    private static void requireNativeDependencies(ReportCompilationResult compilation, List<NativeDependency> nativeDependencies) {
        for (var dependency : compilation.dependencies()) {
            if (dependency.dependencyType() != ReportDependencyType.BI_DATASET_VERSION
                    && dependency.dependencyType() != ReportDependencyType.BI_METRIC_VERSION) continue;
            boolean exact = nativeDependencies.stream().anyMatch(d -> d.resourceType().equals(dependency.dependencyType().name())
                    && d.versionId().equals(dependency.resourceId()) && d.digest().equals(dependency.contentDigest()));
            if (!exact) throw failure("REPORT_NATIVE_DEPENDENCY_CHANGED");
        }
    }

    private Head head(ReportDefinition stable) {
        String draftDigest = stable.currentDraftVersionId() == null ? null : versions.findById(stable.appId(), stable.currentDraftVersionId())
                .map(v -> digests.definitionDigest(json.write(List.of(v.id(), v.versionNo(), v.currentDefinitionContentDigest())))).orElseThrow();
        return new Head(stable.id(), stable.currentPublishedVersionId(), stable.currentDraftVersionId(), stable.versionNo(), stable.name(), stable.description(), draftDigest, stable.enabled(), stable.archivedAt());
    }

    private void afterCommitCache(ReportVersion version, Long previous) { afterCommitCache(version, previous, version.appId()); }
    private void afterCommitCache(ReportVersion version, Long previous, Long appId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    if (previous != null) cache.invalidate(appId, previous);
                    if (version != null) cache.put(new ReportPlanCacheKey(appId, version.id(), version.compiledPlanDigest()), version.compiledPlan());
                } catch (RuntimeException exception) {
                    LOG.warn("Formal report application committed; plan cache refresh failed", exception);
                }
            }
        });
    }

    private void requireAccess(SecurityContext context) {
        access.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_WRITE);
        access.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_PUBLISH);
    }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw failure("REPORT_NATIVE_TRANSACTION_REQUIRED");
        }
    }
    private static boolean matches(ReportDefinition stable, ReportMetadataReleaseService.ParentContent desired) {
        if (!stable.code().equals(desired.code())) throw failure("REPORT_NATIVE_PARENT_CHANGED");
        return stable.name().equals(desired.name()) && Objects.equals(stable.description(), desired.description())
                && stable.enabled() == desired.enabled();
    }

    private static void requireHead(Head actual, Head expected) { if (!actual.equals(expected)) throw failure("REPORT_NATIVE_HEAD_CHANGED"); }
    private static void requireValid(ReportCompilationResult compilation) {
        if (compilation == null || !compilation.valid()) throw failure("REPORT_NATIVE_COMPILATION_FAILED");
    }
    private static ApplicationException failure(String code) {
        return new ApplicationException(code.contains("PRIVILEGED") ? ErrorType.FORBIDDEN : ErrorType.CONFLICT, code.split(":", 2)[0], code);
    }

    public record Head(Long definitionId, Long currentPublishedVersionId, Long currentDraftVersionId,
                       long versionNo, String name, String description, String draftDigest, boolean enabled, Instant archivedAt) { }
    public record AppliedReport(ReportVersion version, Head before, Head after) { }
    public record NativeDependency(String resourceType, Long installedVersionId, Long resourceId, Long versionId, String digest,
                                   ReportDependencySelections.Selection selection) {
        public NativeDependency {
            Objects.requireNonNull(selection, "selection");
            if (!List.of("BI_DATASET_VERSION", "BI_METRIC_VERSION").contains(resourceType)
                    || installedVersionId == null || installedVersionId <= 0 || resourceId == null || resourceId <= 0 || versionId == null || versionId <= 0
                    || digest == null || !digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("invalid native dependency");
        }
    }
}
