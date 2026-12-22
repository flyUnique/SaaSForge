package io.saasforge.bi.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.common.BiPublicationDependencySelection;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataSelection;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.LongSupplier;

/** Dimension owns its complete portable contract and isolated native candidates. */
public class BiDimensionInstallationService {
    private final BiDatasetRepository datasets;
    private final BiSemanticRepository semantics;
    private final BiNativePublicationRepository publications;
    private final BiSemanticValidator validator;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final LongSupplier ids;

    public BiDimensionInstallationService(BiDatasetRepository datasets, BiSemanticRepository semantics, BiNativePublicationRepository publications,
            BiSemanticValidator validator, TransactionOperations transactions, Clock clock, LongSupplier ids) {
        this.datasets = Objects.requireNonNull(datasets);
        this.semantics = Objects.requireNonNull(semantics);
        this.publications = Objects.requireNonNull(publications);
        this.validator = Objects.requireNonNull(validator);
        this.transactions = Objects.requireNonNull(transactions);
        this.clock = Objects.requireNonNull(clock);
        this.ids = Objects.requireNonNull(ids);
    }

    public BiPortableContent.Dimension exportExact(SecurityContext context, String resourceCode, int revisionNo) {
        require(context, BiPermissionCodes.SEMANTIC_READ);
        var qualified = BiSemanticResourceCode.parse(resourceCode);
        var dataset = datasets.findByCode(context.appId(), qualified.datasetCode())
                .orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var parent = semantics.findDimensionByCode(context.appId(), dataset.id(), qualified.semanticCode())
                .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        var version = semantics.findDimensionVersionByRevision(context.appId(), parent.id(), revisionNo)
                .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        return exportExact(context, new NativeMetadataSelection(new NativeMetadataOwner(MetadataScope.APP, context.appId(), null),
                resourceCode, version.versionId()));
    }

    public BiPortableContent.Dimension exportExact(SecurityContext context, NativeMetadataSelection selection) {
        require(context, BiPermissionCodes.SEMANTIC_READ);
        if (!new NativeMetadataOwner(MetadataScope.APP, context.appId(), null).equals(selection.owner())) throw failure("OWNER_MISMATCH");
        var version = semantics.findPinnedDimension(context.appId(), selection.versionId())
                .filter(value -> value.status() == BiVersionStatus.PUBLISHED || value.status() == BiVersionStatus.ARCHIVED)
                .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        var parent = semantics.findDimension(context.appId(), version.dimensionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        var dataset = datasets.find(context.appId(), version.datasetId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var dependency = datasets.findPinnedAggregate(context.appId(), version.datasetVersionId())
                .filter(value -> value.status() == BiVersionStatus.PUBLISHED || value.status() == BiVersionStatus.ARCHIVED)
                .orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        if (!version.contentDigest().equals(version.recalculateContentDigest())
                || !dependency.contentDigest().equals(dependency.recalculateContentDigest())) throw failure("CONTENT_CHANGED");
        if (!selection.resourceCode().equals(dataset.code() + "." + parent.code())
                || !dataset.id().equals(parent.datasetId()) || !dataset.id().equals(dependency.datasetId())) throw failure("IDENTITY_MISMATCH");
        return new BiPortableContent.Dimension(new BiPortableContent.Parent(parent.code(), parent.name(), parent.description(), parent.enabled()),
                version.revisionNo(), new BiPortableContent.Reference("BI_DATASET_VERSION", dataset.code(), dependency.revisionNo()),
                version.sourceColumn(), version.valueType(), version.semanticType(), version.timeGranularities(), version.analysisTimeZone(),
                version.temporalSemantics(), version.allowedFilterOperators(), version.nullLabel(), version.displayFormat(), version.defaultSort());
    }

    public BiDimensionVersion prepareInstallation(SecurityContext context, NativeInstallationReference installation,
            BiPortableContent.Dimension content, NativeInstallationReference datasetPreparation, Long datasetVersionId, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        authorize(context);
        Objects.requireNonNull(content, "content");
        var provider = requireDataset(context, installation, content, datasetPreparation, datasetVersionId);
        Instant now = clock.instant();
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            var dataset = datasets.lock(context.appId(), provider.parent().id()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
            // Recheck the immutable seal after acquiring the native dependency lock.
            requireDataset(context, installation, content, datasetPreparation, datasetVersionId);
            var parent = semantics.findDimensionByCode(context.appId(), dataset.id(), content.parent().code()).orElseGet(() -> {
                var created = BiDimension.create(ids.getAsLong(), context.appId(), dataset.id(), content.parent().code(),
                        content.parent().name(), content.parent().description(), context.actor().actorId(), now);
                semantics.insertDimension(created);
                return created;
            });
            var locked = semantics.lockDimension(context.appId(), parent.id()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            var previous = semantics.findPreparedDimensionVersion(context.appId(), locked.id(), installation);
            if (previous.isPresent()) {
                var priorContent = semantics.findInstalledDimensionContent(context.appId(), installation.installationId(), previous.get().versionId());
                if (previous.get().status() != BiVersionStatus.SEALED || priorContent.filter(content::equals).isEmpty()
                        || !previous.get().datasetVersionId().equals(datasetVersionId)) throw failure("RETRY_SUBJECT_CHANGED");
                return previous.get();
            }
            var draft = draft(context, content, locked, provider.version(), ids.getAsLong(),
                    semantics.nextDimensionRevisionNo(context.appId(), locked.id()), now);
            var validation = validator.validateDimension(locked, draft, dataset, provider.version(), BiDependencySelection.INSTALLATION);
            requireValid(validation);
            var sealedAt = clock.instant();
            var sealed = draft.seal(validation, context.actor().actorId(), sealedAt);
            semantics.insertSealedDimension(sealed, content, installation, context.actor().actorId(), sealedAt);
            return sealed;
        }));
    }

    public BiDimensionVersion describePrepared(SecurityContext context, NativeInstallationReference installation, Long versionId) {
        authorize(context);
        var version = semantics.findInstalledDimension(context.appId(), installation.installationId(), versionId)
                .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        semantics.findPreparedDimensionVersion(context.appId(), version.dimensionId(), installation)
                .filter(value -> value.equals(version) && value.status() == BiVersionStatus.SEALED
                        && value.contentDigest().equals(value.recalculateContentDigest()))
                .orElseThrow(() -> failure("PREPARATION_CHANGED"));
        return version;
    }

    public BiValidationResult validateInstallation(SecurityContext context, NativeInstallationReference installation,
            Long versionId, NativeInstallationReference datasetPreparation) {
        authorize(context);
        var version = semantics.findInstalledDimension(context.appId(), installation.installationId(), versionId)
                .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        var exact = semantics.findPreparedDimensionVersion(context.appId(), version.dimensionId(), installation)
                .filter(value -> value.versionId().equals(versionId)).orElseThrow(() -> failure("PREPARATION_CHANGED"));
        var content = semantics.findInstalledDimensionContent(context.appId(), installation.installationId(), versionId)
                .orElseThrow(() -> failure("DIMENSION_CONTENT_UNAVAILABLE"));
        var provider = requireDataset(context, installation, content, datasetPreparation, exact.datasetVersionId());
        var parent = semantics.findDimension(context.appId(), exact.dimensionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        return validator.validateDimension(parent, exact, provider.parent(), provider.version(), BiDependencySelection.INSTALLATION);
    }

    public BiNativeApplicationService.Head inspectHead(SecurityContext context, Long dimensionId) {
        authorize(context);
        var parent = semantics.findDimension(context.appId(), dimensionId).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        return head(parent);
    }

    @Transactional(readOnly = true)
    public BiValidationResult validateNative(SecurityContext context, Long versionId, BiDependencySelection selection) {
        authorize(context);
        if (selection == BiDependencySelection.INSTALLATION) throw failure("NATIVE_SELECTION_INVALID");
        var version = semantics.findPinnedDimension(context.appId(), versionId).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        var parent = semantics.findDimension(context.appId(), version.dimensionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        if (!selection.accepts(true, parent.currentPublishedVersionId(), versionId, version.status())
                || !version.contentDigest().equals(version.recalculateContentDigest())) throw failure("DIMENSION_UNAVAILABLE");
        var dataset = datasets.find(context.appId(), version.datasetId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var provider = datasets.findPinnedAggregate(context.appId(), version.datasetVersionId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        return validator.validateDimension(parent, version, dataset, provider, new BiPublicationDependencySelection(selection, parent.enabled()));
    }

    @Transactional(readOnly = true)
    public boolean canReuse(SecurityContext context, NativeInstallationReference installation, Long candidateVersionId,
            NativeDatasetSelection selected) {
        authorize(context);
        if (selected.mode() != BiDependencySelection.CURRENT) throw failure("NATIVE_SELECTION_INVALID");
        var candidate = describePrepared(context, installation, candidateVersionId);
        var content = semantics.findInstalledDimensionContent(context.appId(), installation.installationId(), candidateVersionId)
                .orElseThrow(() -> failure("DIMENSION_CONTENT_UNAVAILABLE"));
        var parent = semantics.findDimension(context.appId(), candidate.dimensionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        var dataset = datasets.find(context.appId(), candidate.datasetId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var provider = datasets.findPinnedAggregate(context.appId(), selected.versionId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        if (!content.dataset().resourceCode().equals(dataset.code())) throw failure("IDENTITY_MISMATCH");
        var comparison = draft(context, content, parent, provider, candidateVersionId, candidate.revisionNo(), clock.instant());
        requireValid(validator.validateDimension(parent, comparison, dataset, provider,
                new BiPublicationDependencySelection(selected.mode(), content.parent().enabled())));
        return parent.currentPublishedVersionId() != null && parent.enabled() == content.parent().enabled()
                && parent.name().equals(content.parent().name()) && Objects.equals(parent.description(), content.parent().description())
                && semantics.findPinnedDimension(context.appId(), parent.currentPublishedVersionId())
                    .filter(value -> value.status() == BiVersionStatus.PUBLISHED && value.contentDigest().equals(comparison.contentDigest())
                            && value.contentDigest().equals(value.recalculateContentDigest())).isPresent();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AppliedDimension finalizeInstallation(SecurityContext context, NativeInstallationReference installation,
            Long candidateVersionId, NativeDatasetSelection selected, BiNativeApplicationService.Head expected,
            BiPublicationDisposition disposition, boolean replace, Long reuseVersionId) {
        authorize(context);
        requireNativeTransaction();
        Objects.requireNonNull(selected, "selected");
        Objects.requireNonNull(disposition, "disposition");
        if (disposition == BiPublicationDisposition.CURRENT && selected.mode() != BiDependencySelection.CURRENT) {
            throw failure("NATIVE_SELECTION_INVALID");
        }
        var candidate = semantics.findInstalledDimension(context.appId(), installation.installationId(), candidateVersionId)
                .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        semantics.findPreparedDimensionVersion(context.appId(), candidate.dimensionId(), installation)
                .filter(version -> version.versionId().equals(candidateVersionId)).orElseThrow(() -> failure("PREPARATION_CHANGED"));
        var content = semantics.findInstalledDimensionContent(context.appId(), installation.installationId(), candidateVersionId)
                .orElseThrow(() -> failure("DIMENSION_CONTENT_UNAVAILABLE"));
        var dataset = datasets.lock(context.appId(), candidate.datasetId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var nativeDataset = datasets.findPinnedAggregate(context.appId(), selected.versionId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var parent = semantics.lockDimension(context.appId(), candidate.dimensionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        var before = head(parent);
        if (!before.equals(expected)) throw failure("HEAD_CHANGED");
        if (!content.parent().code().equals(parent.code()) || !content.dataset().resourceCode().equals(dataset.code())) throw failure("IDENTITY_MISMATCH");
        var now = clock.instant();
        var comparison = draft(context, content, parent, nativeDataset, candidate.versionId(), candidate.revisionNo(), now);
        var validation = validator.validateDimension(parent, comparison, dataset, nativeDataset,
                BiInstallationSupport.publicationSelection(selected.mode(), disposition, content.parent().enabled(), before.enabled()));
        requireValid(validation);
        if (reuseVersionId != null) {
            var reusable = BiInstallationSupport.requireNamedVersion(reuseVersionId,
                    () -> semantics.findPinnedDimension(context.appId(), reuseVersionId), value ->
                            value.appId().equals(context.appId()) && value.dimensionId().equals(parent.id())
                            && value.versionId().equals(reuseVersionId)
                            && BiInstallationSupport.publishedContentMatches(value.status(), value.contentDigest(),
                                    value.recalculateContentDigest(), comparison.contentDigest())
                            && (disposition == BiPublicationDisposition.PINNED
                                    || value.status() == BiVersionStatus.PUBLISHED
                                    && value.versionId().equals(parent.currentPublishedVersionId()) && parent.enabled() == content.parent().enabled() && parent.name().equals(content.parent().name()) && Objects.equals(parent.description(), content.parent().description())));
            return new AppliedDimension(reusable, before, before);
        }
        if (disposition == BiPublicationDisposition.CURRENT && parent.currentPublishedVersionId() != null && !replace)
            throw failure("REPLACEMENT_REQUIRED");
        var draft = draft(context, content, parent, nativeDataset, ids.getAsLong(),
                semantics.nextDimensionRevisionNo(context.appId(), parent.id()), now);
        var actualValidation = validator.validateDimension(parent, draft, dataset, nativeDataset,
                BiInstallationSupport.publicationSelection(selected.mode(), disposition, content.parent().enabled(), before.enabled()));
        requireValid(actualValidation);
        var publishedAt = clock.instant();
        var published = draft.withValidation(actualValidation, context.actor().actorId(), publishedAt).publish(context.actor().actorId(), publishedAt);
        if (disposition == BiPublicationDisposition.PINNED) {
            var pinned = published.archive(context.actor().actorId(), publishedAt);
            if (!semantics.insertPinnedDimension(pinned, parent.versionNo())) throw failure("HEAD_CHANGED");
            recordPublication(context, installation, candidate, pinned, disposition);
            return new AppliedDimension(pinned, before, inspectHead(context, parent.id()));
        }
        var target = parent.withInstalledState(content.parent().name(), content.parent().description(), published.versionId(),
                content.parent().enabled(), context.actor().actorId(), publishedAt);
        if (!semantics.publishNativeDimension(published, target, parent.currentPublishedVersionId(), parent.versionNo())) throw failure("HEAD_CHANGED");
        recordPublication(context, installation, candidate, published, disposition);
        return new AppliedDimension(published, before, inspectHead(context, parent.id()));
    }

    private void recordPublication(SecurityContext context, NativeInstallationReference installation,
            BiDimensionVersion candidate, BiDimensionVersion nativeVersion, BiPublicationDisposition disposition) {
        publications.record(new BiNativePublication(context.appId(), installation.installationId(), installation.planRevision(),
                installation.materialDigest(), BiPublicationKind.DIMENSION, candidate.dimensionId(), nativeVersion.versionId(),
                candidate.versionId(), nativeVersion.contentDigest(), disposition, context.actor().actorId(), nativeVersion.audit().publishedAt()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BiNativeApplicationService.Head restoreInstallation(SecurityContext context,
            BiNativeApplicationService.Head expected, BiNativeApplicationService.Head previous) {
        authorize(context);
        requireNativeTransaction();
        var snapshot = semantics.findDimension(context.appId(), expected.resourceId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        var dataset = datasets.lock(context.appId(), snapshot.datasetId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var parent = semantics.lockDimension(context.appId(), expected.resourceId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        if (!head(parent).equals(expected) || !previous.resourceId().equals(parent.id())) throw failure("HEAD_CHANGED");
        if (sameState(expected, previous)) return expected;
        var now = clock.instant();
        boolean sameVersion = Objects.equals(parent.currentPublishedVersionId(), previous.currentPublishedVersionId());
        var prior = previous.currentPublishedVersionId() == null ? null
                : semantics.findPinnedDimension(context.appId(), previous.currentPublishedVersionId()).orElseThrow(() -> failure("RESTORE_VERSION_MISSING"));
        if (prior != null && !sameVersion) prior = prior.restorePublished(context.actor().actorId(), now);
        if (prior != null && sameVersion && prior.status() != BiVersionStatus.PUBLISHED) throw failure("RESTORE_VERSION_UNAVAILABLE");
        if (prior != null) {
            var selected = datasets.findPinnedAggregate(context.appId(), prior.datasetVersionId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
            requireValid(validator.validateDimension(parent, prior, dataset, selected,
                    new BiPublicationDependencySelection(BiDependencySelection.CURRENT, previous.enabled())));
        }
        var departing = parent.currentPublishedVersionId() == null ? null
                : semantics.findPinnedDimension(context.appId(), parent.currentPublishedVersionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        if (departing != null && !sameVersion) departing = departing.archive(context.actor().actorId(), now);
        var target = parent.withInstalledState(previous.name(), previous.description(), previous.currentPublishedVersionId(),
                previous.enabled(), context.actor().actorId(), now);
        if (!semantics.restoreNativeDimension(target, departing, prior, parent.versionNo())) throw failure("HEAD_CHANGED");
        return inspectHead(context, parent.id());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void withdrawInstallation(SecurityContext context, NativeInstallationReference installation, Long nativeVersionId,
            BiNativeApplicationService.Head expected, String reason) {
        authorize(context);
        requireNativeTransaction();
        var version = semantics.findPinnedDimension(context.appId(), nativeVersionId).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        var parent = semantics.lockDimension(context.appId(), version.dimensionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
        if (!head(parent).equals(expected) || nativeVersionId.equals(parent.currentPublishedVersionId())) throw failure("HEAD_CHANGED");
        var publication = publications.find(context.appId(), BiPublicationKind.DIMENSION, nativeVersionId)
                .filter(value -> value.belongsTo(installation) && value.resourceId().equals(parent.id())
                        && value.contentDigest().equals(version.contentDigest())).orElseThrow(() -> failure("PUBLICATION_OWNERSHIP_MISSING"));
        var withdrawn = version.withdraw(context.actor().actorId(), clock.instant());
        publications.recordWithdrawal(new BiNativeWithdrawal(context.appId(), publication.kind(), nativeVersionId,
                context.actor().actorId(), withdrawn.audit().updatedAt(), reason));
        if (!semantics.withdrawNativeDimension(withdrawn, version.versionNo())) throw failure("VERSION_CHANGED");
    }

    private static boolean sameState(BiNativeApplicationService.Head a, BiNativeApplicationService.Head b) {
        return a.resourceId().equals(b.resourceId()) && Objects.equals(a.currentPublishedVersionId(), b.currentPublishedVersionId())
                && a.name().equals(b.name()) && Objects.equals(a.description(), b.description()) && a.enabled() == b.enabled()
                && Objects.equals(a.draftDigest(), b.draftDigest());
    }

    private BiNativeApplicationService.Head head(BiDimension parent) {
        return new BiNativeApplicationService.Head(parent.id(), parent.currentPublishedVersionId(), parent.versionNo(), parent.name(), parent.description(),
                semantics.findDimensionDraftAggregate(parent.appId(), parent.id()).map(io.saasforge.bi.domain.version.BiContentDigest::sha256).orElse(null), parent.enabled());
    }

    private static void requireNativeTransaction() {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || !org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            throw failure("TRANSACTION_REQUIRED");
        }
    }

    public record NativeDatasetSelection(Long versionId, BiDependencySelection mode) {
        public NativeDatasetSelection {
            io.saasforge.bi.domain.version.BiContractSupport.requirePositive(versionId, "versionId");
            Objects.requireNonNull(mode, "mode");
            if (mode == BiDependencySelection.INSTALLATION) throw new IllegalArgumentException("native publication cannot select an installation candidate");
        }
    }

    public record AppliedDimension(BiDimensionVersion version, BiNativeApplicationService.Head before, BiNativeApplicationService.Head after) { }

    public void authorize(SecurityContext context) {
        require(context, BiPermissionCodes.SEMANTIC_WRITE);
        require(context, BiPermissionCodes.SEMANTIC_PUBLISH);
    }

    private DatasetDependency requireDataset(SecurityContext context, NativeInstallationReference installation,
            BiPortableContent.Dimension content, NativeInstallationReference provider, Long versionId) {
        Objects.requireNonNull(installation, "installation");
        Objects.requireNonNull(provider, "datasetPreparation");
        if (!installation.installationId().equals(provider.installationId()) || installation.planRevision() != provider.planRevision())
            throw failure("DATASET_PREPARATION_MISMATCH");
        var version = datasets.findInstalledAggregate(context.appId(), provider.installationId(), versionId)
                .filter(value -> value.status() == BiVersionStatus.SEALED && value.contentDigest().equals(value.recalculateContentDigest()))
                .orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var exact = datasets.findPreparedVersion(context.appId(), version.datasetId(), provider)
                .filter(value -> value.versionId().equals(versionId)).orElseThrow(() -> failure("DATASET_PREPARATION_MISMATCH"));
        var parent = datasets.find(context.appId(), exact.datasetId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var source = datasets.findInstalledDatasetContent(context.appId(), provider.installationId(), versionId)
                .orElseThrow(() -> failure("DATASET_CONTENT_UNAVAILABLE"));
        if (!parent.code().equals(content.dataset().resourceCode()) || !source.parent().code().equals(content.dataset().resourceCode())
                || source.sourceRevision() != content.dataset().revisionNo()) throw failure("DATASET_IDENTITY_MISMATCH");
        return new DatasetDependency(parent, exact);
    }

    private static BiDimensionVersion draft(SecurityContext context, BiPortableContent.Dimension content, BiDimension parent,
            BiDatasetVersion dataset, Long id, int revision, Instant now) {
        return BiDimensionVersion.draft(id, context.appId(), parent.id(), revision, dataset.datasetId(), dataset.versionId(),
                content.sourceColumn(), content.valueType(), content.semanticType(), content.timeGranularities(), content.analysisTimeZone(),
                content.temporalSemantics(), content.allowedFilterOperators(), content.nullLabel(), content.displayFormat(), content.defaultSort(),
                context.actor().actorId(), now);
    }

    private static void require(SecurityContext context, String permission) {
        Objects.requireNonNull(context, "context");
        if (context.appId() == null || context.appId() <= 0 || context.tenantId() == null || context.tenantId() <= 0
                || context.actor().actorType() != PrincipalType.SYS_USER || context.actor().actorId() == null
                || context.actor().actorId() <= 0 || !context.hasPermission(permission)) throw failure("FORBIDDEN");
    }

    private static void requireValid(BiValidationResult validation) {
        if (!validation.valid()) throw failure("VALIDATION_FAILED:" + validation.issues().getFirst().code());
    }

    private static IllegalStateException failure(String code) { return new IllegalStateException("BI_INSTALLATION_" + code); }
    private record DatasetDependency(BiDataset parent, BiDatasetVersion version) { }
}
