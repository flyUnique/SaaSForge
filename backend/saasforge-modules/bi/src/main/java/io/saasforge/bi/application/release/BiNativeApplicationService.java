package io.saasforge.bi.application.release;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.common.BiPublicationDependencySelection;
import io.saasforge.bi.application.dataset.BiDatasetValidator;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.metadata.installation.NativeInstallationReference;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Objects;
import java.util.function.LongSupplier;

public class BiNativeApplicationService {
    private final BiDatasetRepository datasets;
    private final BiSemanticRepository semantics;
    private final BiDatasetQueryPort queries;
    private final BiMetadataReleaseService releases;
    private final BiNativePublicationRepository publications;
    private final BiDatasetValidator datasetValidator;
    private final BiSemanticValidator metricValidator;
    private final Clock clock;
    private final LongSupplier ids;

    public BiNativeApplicationService(BiDatasetRepository datasets, BiSemanticRepository semantics,
            BiDatasetQueryPort queries, BiMetadataReleaseService releases, BiNativePublicationRepository publications,
            BiDatasetValidator datasetValidator,
            BiSemanticValidator metricValidator, Clock clock, LongSupplier ids) {
        this.datasets = Objects.requireNonNull(datasets);
        this.semantics = Objects.requireNonNull(semantics);
        this.queries = Objects.requireNonNull(queries);
        this.releases = Objects.requireNonNull(releases);
        this.publications = Objects.requireNonNull(publications);
        this.datasetValidator = Objects.requireNonNull(datasetValidator);
        this.metricValidator = Objects.requireNonNull(metricValidator);
        this.clock = Objects.requireNonNull(clock);
        this.ids = Objects.requireNonNull(ids);
    }

    @Transactional(readOnly = true)
    public Head inspectDataset(SecurityContext context, Long id) {
        require(context, BiPermissionCodes.DATASET_WRITE, BiPermissionCodes.DATASET_PUBLISH);
        return datasetHead(datasets.find(context.appId(), id).orElseThrow(() -> failure("BI_NATIVE_DATASET_UNAVAILABLE")));
    }

    @Transactional(readOnly = true)
    public Head inspectMetric(SecurityContext context, Long id) {
        require(context, BiPermissionCodes.SEMANTIC_WRITE, BiPermissionCodes.SEMANTIC_PUBLISH);
        return metricHead(semantics.findMetric(context.appId(), id).orElseThrow(() -> failure("BI_NATIVE_METRIC_UNAVAILABLE")));
    }

    public void authorizeDataset(SecurityContext context) {
        require(context, BiPermissionCodes.DATASET_WRITE, BiPermissionCodes.DATASET_PUBLISH);
    }
    public void authorizeMetric(SecurityContext context) {
        require(context, BiPermissionCodes.SEMANTIC_WRITE, BiPermissionCodes.SEMANTIC_PUBLISH);
    }

    @Transactional(readOnly = true)
    public boolean canReuseDataset(SecurityContext context, Long installationId, Long installedVersionId, Long nativeQueryVersionId) {
        authorizeDataset(context);
        var installed = releases.verifyDataset(context, installationId, installedVersionId);
        var desired = releases.installedDatasetContent(context, installationId, installedVersionId).parent();
        var query = queries.resolvePublishedQuery(context, nativeQueryVersionId);
        var stable = datasets.find(context.appId(), installed.datasetId()).orElseThrow();
        requireQuery(context, installed, query);
        var candidate = datasetDraft(context, installed, query, installed.versionId(), installed.revisionNo());
        requireValid(datasetValidator.validate(candidate, query));
        return matches(stable.code(), stable.name(), stable.description(), stable.enabled(), desired) && stable.currentPublishedVersionId() != null
                && datasets.findPinnedAggregate(context.appId(), stable.currentPublishedVersionId())
                .filter(v -> v.status() == BiVersionStatus.PUBLISHED && v.contentDigest().equals(candidate.contentDigest())).isPresent();
    }

    @Transactional(readOnly = true)
    public boolean canReuseMetric(SecurityContext context, Long installationId, Long installedVersionId, Long nativeDatasetVersionId) {
        authorizeMetric(context);
        var installed = releases.verifyMetric(context, installationId, installedVersionId);
        var desired = releases.installedMetricContent(context, installationId, installedVersionId).parent();
        var stable = semantics.findMetric(context.appId(), installed.metricId()).orElseThrow();
        var dataset = datasets.find(context.appId(), installed.datasetId()).orElseThrow();
        var nativeDataset = datasets.findPinnedAggregate(context.appId(), nativeDatasetVersionId).orElseThrow();
        var candidate = metricDraft(context, installed, nativeDatasetVersionId, installed.versionId(), installed.revisionNo());
        requireValid(metricValidator.validateMetric(stable, candidate, dataset, nativeDataset,
                new BiPublicationDependencySelection(BiDependencySelection.CURRENT, desired.enabled())));
        return matches(stable.code(), stable.name(), stable.description(), stable.enabled(), desired) && stable.currentPublishedVersionId() != null
                && semantics.findPinnedMetric(context.appId(), stable.currentPublishedVersionId())
                .filter(v -> v.status() == BiVersionStatus.PUBLISHED && v.contentDigest().equals(candidate.contentDigest())).isPresent();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AppliedDataset finalizeDataset(SecurityContext context, NativeInstallationReference installation, Long installedVersionId,
            Long nativeQueryVersionId, BiDependencySelection dependencySelection, Head expected,
            BiPublicationDisposition disposition, boolean replace, Long reuseVersionId) {
        require(context, BiPermissionCodes.DATASET_WRITE, BiPermissionCodes.DATASET_PUBLISH);
        BiInstallationSupport.requireTransaction();
        var installed = releases.verifyDataset(context, installation.installationId(), installedVersionId);
        datasets.findPreparedVersion(context.appId(), installed.datasetId(), installation)
                .filter(value -> value.equals(installed) && value.status() == BiVersionStatus.SEALED)
                .orElseThrow(() -> failure("BI_NATIVE_PREPARATION_CHANGED"));
        var desired = releases.installedDatasetContent(context, installation.installationId(), installedVersionId).parent();
        var selection = nativeSelection(dependencySelection, disposition);
        var query = queries.resolveSelectedQuery(context, nativeQueryVersionId, selection);
        queries.lockSelectedQuery(context, query, selection);
        var stable = datasets.lock(context.appId(), installed.datasetId())
                .orElseThrow(() -> failure("BI_NATIVE_DATASET_UNAVAILABLE"));
        Head before = datasetHead(stable);
        requireHead(before, expected);
        if (!stable.code().equals(desired.code())) throw failure("BI_NATIVE_PARENT_CHANGED");
        requireQuery(context, installed, query);
        var comparison = datasetDraft(context, installed, query, installed.versionId(), installed.revisionNo());
        var validation = datasetValidator.validate(comparison, query);
        requireValid(validation);
        if (reuseVersionId != null) {
            var reusable = BiInstallationSupport.requireNamedVersion(reuseVersionId,
                    () -> datasets.findPinnedAggregate(context.appId(), reuseVersionId), value ->
                            value.appId().equals(context.appId()) && value.datasetId().equals(stable.id())
                            && value.versionId().equals(reuseVersionId)
                            && BiInstallationSupport.publishedContentMatches(value.status(), value.contentDigest(),
                                    value.recalculateContentDigest(), comparison.contentDigest())
                            && (disposition == BiPublicationDisposition.PINNED
                                    || value.status() == BiVersionStatus.PUBLISHED
                                    && value.versionId().equals(stable.currentPublishedVersionId())
                                    && matches(stable.code(), stable.name(), stable.description(), stable.enabled(), desired)));
            return new AppliedDataset(reusable, before, before);
        }
        if (disposition == BiPublicationDisposition.CURRENT && stable.currentPublishedVersionId() != null && !replace)
            throw failure("BI_NATIVE_REPLACEMENT_REQUIRED");
        var draft = datasetDraft(context, installed, query, ids.getAsLong(), datasets.nextRevisionNo(context.appId(), stable.id()));
        var nativeValidation = datasetValidator.validate(draft, query);
        requireValid(nativeValidation);
        var now = clock.instant();
        var published = draft.withValidation(nativeValidation, actor(context), now).publish(actor(context), now);
        var actual = disposition == BiPublicationDisposition.PINNED ? published.archive(actor(context), now) : published;
        boolean saved = disposition == BiPublicationDisposition.PINNED ? datasets.insertPinned(actual, stable.versionNo())
                : datasets.publishNative(actual, stable.withInstalledState(desired.name(), desired.description(),
                actual.versionId(), desired.enabled(), actor(context), now), stable.currentPublishedVersionId(), stable.versionNo());
        if (!saved) {
            throw failure("BI_NATIVE_HEAD_CHANGED");
        }
        recordPublication(context, installation, BiPublicationKind.DATASET, stable.id(), actual.versionId(), installedVersionId,
                actual.contentDigest(), disposition, now);
        return new AppliedDataset(actual, before, inspectDataset(context, stable.id()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AppliedMetric finalizeMetric(SecurityContext context, NativeInstallationReference installation, Long installedVersionId,
            Long nativeDatasetVersionId, BiDependencySelection dependencySelection, Head expected,
            BiPublicationDisposition disposition, boolean replace, Long reuseVersionId) {
        require(context, BiPermissionCodes.SEMANTIC_WRITE, BiPermissionCodes.SEMANTIC_PUBLISH);
        BiInstallationSupport.requireTransaction();
        var installed = releases.verifyMetric(context, installation.installationId(), installedVersionId);
        semantics.findPreparedMetricVersion(context.appId(), installed.metricId(), installation)
                .filter(value -> value.equals(installed) && value.status() == BiVersionStatus.SEALED)
                .orElseThrow(() -> failure("BI_NATIVE_PREPARATION_CHANGED"));
        var desired = releases.installedMetricContent(context, installation.installationId(), installedVersionId).parent();
        var selection = nativeSelection(dependencySelection, disposition);
        var dataset = datasets.lock(context.appId(), installed.datasetId()).orElseThrow();
        var nativeDataset = datasets.findPinnedAggregate(context.appId(), nativeDatasetVersionId).orElseThrow();
        var stable = semantics.lockMetric(context.appId(), installed.metricId())
                .orElseThrow(() -> failure("BI_NATIVE_METRIC_UNAVAILABLE"));
        Head before = metricHead(stable);
        requireHead(before, expected);
        if (!stable.code().equals(desired.code())) throw failure("BI_NATIVE_PARENT_CHANGED");
        if (!installed.appId().equals(context.appId())) throw failure("BI_NATIVE_METRIC_UNAVAILABLE");
        var comparison = metricDraft(context, installed, nativeDatasetVersionId, installed.versionId(), installed.revisionNo());
        var validation = metricValidator.validateMetric(stable, comparison, dataset, nativeDataset,
                BiInstallationSupport.publicationSelection(selection, disposition, desired.enabled(), before.enabled()));
        requireValid(validation);
        if (reuseVersionId != null) {
            var reusable = BiInstallationSupport.requireNamedVersion(reuseVersionId,
                    () -> semantics.findPinnedMetric(context.appId(), reuseVersionId), value ->
                            value.appId().equals(context.appId()) && value.metricId().equals(stable.id())
                            && value.versionId().equals(reuseVersionId)
                            && BiInstallationSupport.publishedContentMatches(value.status(), value.contentDigest(),
                                    value.recalculateContentDigest(), comparison.contentDigest())
                            && (disposition == BiPublicationDisposition.PINNED
                                    || value.status() == BiVersionStatus.PUBLISHED
                                    && value.versionId().equals(stable.currentPublishedVersionId())
                                    && matches(stable.code(), stable.name(), stable.description(), stable.enabled(), desired)));
            return new AppliedMetric(reusable, before, before);
        }
        if (disposition == BiPublicationDisposition.CURRENT && stable.currentPublishedVersionId() != null && !replace)
            throw failure("BI_NATIVE_REPLACEMENT_REQUIRED");
        var draft = metricDraft(context, installed, nativeDatasetVersionId, ids.getAsLong(), semantics.nextMetricRevisionNo(context.appId(), stable.id()));
        var nativeValidation = metricValidator.validateMetric(stable, draft, dataset, nativeDataset,
                BiInstallationSupport.publicationSelection(selection, disposition, desired.enabled(), before.enabled()));
        requireValid(nativeValidation);
        var now = clock.instant();
        var published = draft.withValidation(nativeValidation, actor(context), now).publish(actor(context), now);
        var actual = disposition == BiPublicationDisposition.PINNED ? published.archive(actor(context), now) : published;
        boolean saved = disposition == BiPublicationDisposition.PINNED ? semantics.insertPinnedMetric(actual, stable.versionNo())
                : semantics.publishNativeMetric(actual, stable.withInstalledState(desired.name(), desired.description(),
                actual.versionId(), desired.enabled(), actor(context), now), stable.currentPublishedVersionId(), stable.versionNo());
        if (!saved) {
            throw failure("BI_NATIVE_HEAD_CHANGED");
        }
        recordPublication(context, installation, BiPublicationKind.METRIC, stable.id(), actual.versionId(), installedVersionId,
                actual.contentDigest(), disposition, now);
        return new AppliedMetric(actual, before, inspectMetric(context, stable.id()));
    }

    private static BiDependencySelection nativeSelection(BiDependencySelection selection, BiPublicationDisposition disposition) {
        Objects.requireNonNull(disposition, "disposition");
        Objects.requireNonNull(selection, "dependencySelection");
        if (selection == BiDependencySelection.INSTALLATION
                || disposition == BiPublicationDisposition.CURRENT && selection != BiDependencySelection.CURRENT) {
            throw failure("BI_NATIVE_SELECTION_INVALID");
        }
        return selection;
    }

    private void recordPublication(SecurityContext context, NativeInstallationReference installation, BiPublicationKind kind,
            Long resourceId, Long versionId, Long candidateVersionId, String digest, BiPublicationDisposition disposition,
            java.time.Instant publishedAt) {
        publications.record(new BiNativePublication(context.appId(), installation.installationId(), installation.planRevision(),
                installation.materialDigest(), kind, resourceId, versionId, candidateVersionId, digest, disposition, actor(context), publishedAt));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void withdrawDataset(SecurityContext context, NativeInstallationReference installation, Long versionId, Head expected, String reason) {
        authorizeDataset(context);
        BiInstallationSupport.requireTransaction();
        var version = datasets.findPinnedAggregate(context.appId(), versionId)
                .orElseThrow(() -> failure("BI_NATIVE_DATASET_UNAVAILABLE"));
        var parent = datasets.lock(context.appId(), version.datasetId()).orElseThrow(() -> failure("BI_NATIVE_DATASET_UNAVAILABLE"));
        requireHead(datasetHead(parent), expected);
        if (versionId.equals(parent.currentPublishedVersionId())) throw failure("BI_NATIVE_HEAD_CHANGED");
        requirePublication(context, installation, BiPublicationKind.DATASET, parent.id(), versionId, version.contentDigest());
        var withdrawn = version.withdraw(actor(context), clock.instant());
        publications.recordWithdrawal(new BiNativeWithdrawal(context.appId(), BiPublicationKind.DATASET, versionId,
                actor(context), withdrawn.audit().updatedAt(), reason));
        if (!datasets.withdrawNative(withdrawn, version.versionNo())) throw failure("BI_NATIVE_VERSION_CHANGED");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void withdrawMetric(SecurityContext context, NativeInstallationReference installation, Long versionId, Head expected, String reason) {
        authorizeMetric(context);
        BiInstallationSupport.requireTransaction();
        var version = semantics.findPinnedMetric(context.appId(), versionId)
                .orElseThrow(() -> failure("BI_NATIVE_METRIC_UNAVAILABLE"));
        var parent = semantics.lockMetric(context.appId(), version.metricId()).orElseThrow(() -> failure("BI_NATIVE_METRIC_UNAVAILABLE"));
        requireHead(metricHead(parent), expected);
        if (versionId.equals(parent.currentPublishedVersionId())) throw failure("BI_NATIVE_HEAD_CHANGED");
        requirePublication(context, installation, BiPublicationKind.METRIC, parent.id(), versionId, version.contentDigest());
        var withdrawn = version.withdraw(actor(context), clock.instant());
        publications.recordWithdrawal(new BiNativeWithdrawal(context.appId(), BiPublicationKind.METRIC, versionId,
                actor(context), withdrawn.audit().updatedAt(), reason));
        if (!semantics.withdrawNativeMetric(withdrawn, version.versionNo())) throw failure("BI_NATIVE_VERSION_CHANGED");
    }

    private void requirePublication(SecurityContext context, NativeInstallationReference installation, BiPublicationKind kind,
            Long resourceId, Long versionId, String contentDigest) {
        publications.find(context.appId(), kind, versionId)
                .filter(value -> value.belongsTo(installation) && value.resourceId().equals(resourceId)
                        && value.contentDigest().equals(contentDigest))
                .orElseThrow(() -> failure("BI_NATIVE_PUBLICATION_OWNERSHIP_MISSING"));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreDataset(SecurityContext context, Head expected, Head previous) {
        require(context, BiPermissionCodes.DATASET_WRITE, BiPermissionCodes.DATASET_PUBLISH);
        BiInstallationSupport.requireTransaction();
        var stable = datasets.lock(context.appId(), expected.resourceId()).orElseThrow();
        requireHead(datasetHead(stable), expected);
        if (!expected.resourceId().equals(previous.resourceId())) throw failure("BI_NATIVE_HEAD_CHANGED");
        if (unchanged(expected, previous)) return;
        var now = clock.instant();
        boolean sameVersion = Objects.equals(stable.currentPublishedVersionId(), previous.currentPublishedVersionId());
        var prior = previous.currentPublishedVersionId() == null ? null
                : datasets.findPinnedAggregate(context.appId(), previous.currentPublishedVersionId()).orElseThrow();
        if (prior != null) {
            if (!prior.datasetId().equals(stable.id()) || sameVersion && prior.status() != BiVersionStatus.PUBLISHED)
                throw failure("BI_NATIVE_HEAD_CHANGED");
            if (!sameVersion) prior = prior.restorePublished(actor(context), now);
        }
        if (prior != null) requireValid(datasetValidator.validate(prior,
                queries.resolvePublishedQuery(context, prior.exchangeQueryVersionId())));
        var archived = stable.currentPublishedVersionId() == null ? null
                : datasets.findPinnedAggregate(context.appId(), stable.currentPublishedVersionId()).orElseThrow();
        if (archived != null && !sameVersion) archived = archived.archive(actor(context), now);
        if (!datasets.restoreNative(stable.withInstalledState(previous.name(), previous.description(), previous.currentPublishedVersionId(), previous.enabled(), actor(context), now),
                archived, prior, stable.versionNo())) throw failure("BI_NATIVE_HEAD_CHANGED");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreMetric(SecurityContext context, Head expected, Head previous) {
        require(context, BiPermissionCodes.SEMANTIC_WRITE, BiPermissionCodes.SEMANTIC_PUBLISH);
        BiInstallationSupport.requireTransaction();
        var snapshot = semantics.findMetric(context.appId(), expected.resourceId()).orElseThrow();
        var dataset = datasets.lock(context.appId(), snapshot.datasetId()).orElseThrow();
        var stable = semantics.lockMetric(context.appId(), expected.resourceId()).orElseThrow();
        requireHead(metricHead(stable), expected);
        if (!expected.resourceId().equals(previous.resourceId())) throw failure("BI_NATIVE_HEAD_CHANGED");
        if (unchanged(expected, previous)) return;
        var now = clock.instant();
        boolean sameVersion = Objects.equals(stable.currentPublishedVersionId(), previous.currentPublishedVersionId());
        var prior = previous.currentPublishedVersionId() == null ? null
                : semantics.findPinnedMetric(context.appId(), previous.currentPublishedVersionId()).orElseThrow();
        if (prior != null) {
            if (!prior.metricId().equals(stable.id()) || sameVersion && prior.status() != BiVersionStatus.PUBLISHED)
                throw failure("BI_NATIVE_HEAD_CHANGED");
            if (!sameVersion) prior = prior.restorePublished(actor(context), now);
        }
        if (prior != null) requireValid(metricValidator.validateMetric(stable, prior, dataset,
                datasets.findPinnedAggregate(context.appId(), prior.datasetVersionId()).orElseThrow(),
                new BiPublicationDependencySelection(BiDependencySelection.CURRENT, previous.enabled())));
        var archived = stable.currentPublishedVersionId() == null ? null
                : semantics.findPinnedMetric(context.appId(), stable.currentPublishedVersionId()).orElseThrow();
        if (archived != null && !sameVersion) archived = archived.archive(actor(context), now);
        if (!semantics.restoreNativeMetric(stable.withInstalledState(previous.name(), previous.description(), previous.currentPublishedVersionId(), previous.enabled(), actor(context), now),
                archived, prior, stable.versionNo())) throw failure("BI_NATIVE_HEAD_CHANGED");
    }

    /** Pure native facts checked again after all providers have reached their final heads. */
    public void validateDatasetVersion(SecurityContext context, Long versionId, BiDependencySelection selection) {
        authorizeDataset(context);
        var version = datasets.findPinnedAggregate(context.appId(), versionId)
                .orElseThrow(() -> failure("BI_NATIVE_DATASET_UNAVAILABLE"));
        var parent = datasets.find(context.appId(), version.datasetId()).orElseThrow();
        requireNativeVersion(versionId, parent.currentPublishedVersionId(), version.status(), selection);
        var query = queries.resolveSelectedQuery(context, version.exchangeQueryVersionId(), selection);
        requireQuery(context, version, query);
        requireValid(datasetValidator.validate(version, query));
    }

    public void validateMetricVersion(SecurityContext context, Long versionId, BiDependencySelection selection) {
        authorizeMetric(context);
        var version = semantics.findPinnedMetric(context.appId(), versionId)
                .orElseThrow(() -> failure("BI_NATIVE_METRIC_UNAVAILABLE"));
        var stable = semantics.findMetric(context.appId(), version.metricId()).orElseThrow();
        requireNativeVersion(versionId, stable.currentPublishedVersionId(), version.status(), selection);
        var dataset = datasets.find(context.appId(), version.datasetId()).orElseThrow();
        var selected = datasets.findPinnedAggregate(context.appId(), version.datasetVersionId()).orElseThrow();
        requireValid(metricValidator.validateMetric(stable, version, dataset, selected,
                new BiPublicationDependencySelection(selection, stable.enabled())));
    }

    private static void requireNativeVersion(Long versionId, Long currentId, BiVersionStatus status, BiDependencySelection selection) {
        Objects.requireNonNull(selection, "selection");
        boolean available = selection == BiDependencySelection.CURRENT ? versionId.equals(currentId) && status == BiVersionStatus.PUBLISHED
                : selection == BiDependencySelection.PINNED && (status == BiVersionStatus.PUBLISHED || status == BiVersionStatus.ARCHIVED);
        if (!available) throw failure("BI_NATIVE_VERSION_UNAVAILABLE");
    }

    private static void requireQuery(SecurityContext context, BiDatasetVersion installed,
                                     io.saasforge.bi.application.port.BiPublishedQuery query) {
        if (!installed.appId().equals(context.appId()) || !installed.exchangeQueryId().equals(query.queryId())
                || !installed.exchangeQueryDigest().equals(query.queryVersionDigest())
                || !installed.exchangeDataSourceDigest().equals(query.dataSourceVersionDigest())
                || !installed.querySecurityScopeContractDigest().equals(query.securityScopeContractDigest()))
            throw failure("BI_NATIVE_QUERY_CHANGED");
    }

    private BiDatasetVersion datasetDraft(SecurityContext context, BiDatasetVersion installed,
            io.saasforge.bi.application.port.BiPublishedQuery query, Long id, int revision) {
        return BiDatasetVersion.draft(id, context.appId(), installed.datasetId(), revision, query, installed.parameterBindings(),
                installed.maxRows(), installed.queryTimeoutSeconds(), installed.cacheTtlSeconds(), actor(context), clock.instant());
    }

    private BiMetricVersion metricDraft(SecurityContext context, BiMetricVersion installed, Long nativeDatasetVersionId,
                                       Long id, int revision) {
        return BiMetricVersion.draft(id, context.appId(), installed.metricId(), revision, installed.datasetId(), nativeDatasetVersionId,
                installed.sourceColumn(), installed.aggregation(), installed.resultType(), installed.displayFormat(),
                installed.currencyOrUnit(), installed.emptyValuePolicy(), actor(context), clock.instant());
    }

    private Head datasetHead(BiDataset stable) {
        return new Head(stable.id(), stable.currentPublishedVersionId(), stable.versionNo(), stable.name(), stable.description(),
                datasets.findDraftAggregate(stable.appId(), stable.id()).map(d -> BiContentDigest.sha256(d)).orElse(null), stable.enabled());
    }

    private Head metricHead(BiMetric stable) {
        return new Head(stable.id(), stable.currentPublishedVersionId(), stable.versionNo(), stable.name(), stable.description(),
                semantics.findMetricDraftAggregate(stable.appId(), stable.id()).map(d -> BiContentDigest.sha256(d)).orElse(null), stable.enabled());
    }

    private static boolean unchanged(Head current, Head previous) {
        return Objects.equals(current.currentPublishedVersionId(), previous.currentPublishedVersionId())
                && current.enabled() == previous.enabled()
                && Objects.equals(current.name(), previous.name())
                && Objects.equals(current.description(), previous.description());
    }

    private static boolean matches(String code, String name, String description, boolean enabled, BiPortableContent.Parent desired) {
        if (!code.equals(desired.code())) throw failure("BI_NATIVE_PARENT_CHANGED");
        return name.equals(desired.name()) && Objects.equals(description, desired.description()) && enabled == desired.enabled();
    }

    private static void requireHead(Head current, Head expected) {
        if (!current.equals(expected)) throw failure("BI_NATIVE_HEAD_CHANGED");
    }

    private static void requireValid(BiValidationResult validation) {
        if (!validation.valid()) throw failure("BI_NATIVE_VALIDATION_FAILED:" + validation.issues().getFirst().code());
    }

    private static Long actor(SecurityContext context) { return context.actor().actorId(); }
    private static ApplicationException failure(String code) {
        return new ApplicationException(code.contains("PRIVILEGED") ? ErrorType.FORBIDDEN : ErrorType.CONFLICT, code.split(":", 2)[0], code);
    }

    private static void require(SecurityContext context, String write, String publish) {
        Objects.requireNonNull(context);
        if (context.appId() == null || context.appId() <= 0 || context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasPermission(write) || !context.hasPermission(publish)) throw failure("BI_NATIVE_FORBIDDEN");
    }

    public record Head(Long resourceId, Long currentPublishedVersionId, long versionNo, String name, String description, String draftDigest, boolean enabled) { }
    public record AppliedDataset(BiDatasetVersion version, Head before, Head after) { }
    public record AppliedMetric(BiMetricVersion version, Head before, Head after) { }
}
