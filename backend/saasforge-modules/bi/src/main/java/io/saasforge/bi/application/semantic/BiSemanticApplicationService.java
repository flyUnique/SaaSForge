package io.saasforge.bi.application.semantic;

import io.saasforge.bi.application.common.BiPostgresqlStorageTime;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.NoopBiMetrics;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.BiSemanticText;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiResourceType;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public final class BiSemanticApplicationService {

    private final BiSemanticRepository semanticRepository;
    private final BiDatasetRepository datasetRepository;
    private final BiSemanticValidator validator;
    private final Clock clock;
    private final LongSupplier ids;
    private final TransactionOperations transactions;
    private final BiMetrics metrics;

    public BiSemanticApplicationService(
            BiSemanticRepository semanticRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticValidator validator,
            Clock clock,
            LongSupplier ids,
            TransactionOperations transactions) {
        this(semanticRepository, datasetRepository, validator, clock, ids, transactions, NoopBiMetrics.INSTANCE);
    }

    public BiSemanticApplicationService(
            BiSemanticRepository semanticRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticValidator validator,
            Clock clock,
            LongSupplier ids,
            TransactionOperations transactions,
            BiMetrics metrics
    ) {
        this.semanticRepository = Objects.requireNonNull(
                semanticRepository, "semanticRepository");
        this.datasetRepository = Objects.requireNonNull(datasetRepository, "datasetRepository");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public DimensionPage pageDimensions(
            SecurityContext context,
            Long datasetId,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus,
            int offset,
            int limit
    ) {
        Trusted trusted = trusted(context);
        long total = repositoryCall(() -> semanticRepository.countDimensions(
                trusted.appId(), datasetId, keyword, enabled, versionStatus));
        List<BiDimension> items = repositoryCall(() -> semanticRepository.listDimensions(
                trusted.appId(), datasetId, keyword, enabled, versionStatus, offset, limit));
        return new DimensionPage(items, total);
    }

    public MetricPage pageMetrics(
            SecurityContext context,
            Long datasetId,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus,
            int offset,
            int limit
    ) {
        Trusted trusted = trusted(context);
        long total = repositoryCall(() -> semanticRepository.countMetrics(
                trusted.appId(), datasetId, keyword, enabled, versionStatus));
        List<BiMetric> items = repositoryCall(() -> semanticRepository.listMetrics(
                trusted.appId(), datasetId, keyword, enabled, versionStatus, offset, limit));
        return new MetricPage(items, total);
    }

    public BiDimension getDimension(SecurityContext context, Long dimensionId) {
        Trusted trusted = trusted(context);
        return repositoryCall(() -> semanticRepository.findDimension(
                trusted.appId(), dimensionId)).orElseThrow(BiSemanticApplicationService::notFound);
    }

    public BiMetric getMetric(SecurityContext context, Long metricId) {
        Trusted trusted = trusted(context);
        return repositoryCall(() -> semanticRepository.findMetric(
                trusted.appId(), metricId)).orElseThrow(BiSemanticApplicationService::notFound);
    }

    public BiDimensionVersion getDimensionVersion(SecurityContext context, Long versionId) {
        Trusted trusted = trusted(context);
        return repositoryCall(() -> semanticRepository.findPinnedDimension(
                trusted.appId(), versionId)).orElseThrow(BiSemanticApplicationService::notFound);
    }

    public BiMetricVersion getMetricVersion(SecurityContext context, Long versionId) {
        Trusted trusted = trusted(context);
        return repositoryCall(() -> semanticRepository.findPinnedMetric(
                trusted.appId(), versionId)).orElseThrow(BiSemanticApplicationService::notFound);
    }

    public DimensionCreation createDimension(
            SecurityContext context,
            CreateDimensionCommand command
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        BiDimension dimension = BiDimension.create(
                nextId(), trusted.appId(), command.datasetId(), command.code(),
                command.name(), command.description(), trusted.actorId(), now);
        DimensionCreation created;
        try {
            created = inTransactionPreservingIntegrity(() -> {
                DatasetDependency dataset = lockCurrentDataset(
                        trusted.appId(), command.datasetId());
                BiDimensionVersion draft = BiDimensionVersion.draft(
                        nextId(), trusted.appId(), dimension.id(), 1,
                        dataset.stable().id(), dataset.version().versionId(),
                        command.sourceColumn(), command.valueType(), command.semanticType(),
                        command.timeGranularities(), command.analysisTimeZone(),
                        command.temporalSemantics(), command.allowedFilterOperators(),
                        command.nullLabel(), command.displayFormat(), command.defaultSort(),
                        trusted.actorId(), now);
                repositoryRunPreservingIntegrity(() ->
                        semanticRepository.insertDimension(dimension));
                repositoryRunPreservingIntegrity(() ->
                        semanticRepository.insertDimensionDraft(draft));
                return new DimensionCreation(dimension, draft);
            });
        } catch (DataIntegrityViolationException exception) {
            throw conflict();
        }
        return created;
    }

    public MetricCreation createMetric(
            SecurityContext context,
            CreateMetricCommand command
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        BiMetric metric = BiMetric.create(
                nextId(), trusted.appId(), command.datasetId(), command.code(),
                command.name(), command.description(), trusted.actorId(), now);
        MetricCreation created;
        try {
            created = inTransactionPreservingIntegrity(() -> {
                DatasetDependency dataset = lockCurrentDataset(
                        trusted.appId(), command.datasetId());
                BiMetricVersion draft = BiMetricVersion.draft(
                        nextId(), trusted.appId(), metric.id(), 1,
                        dataset.stable().id(), dataset.version().versionId(),
                        command.sourceColumn(), command.aggregation(), command.resultType(),
                        command.displayFormat(), command.currencyOrUnit(),
                        command.emptyValuePolicy(), trusted.actorId(), now);
                repositoryRunPreservingIntegrity(() -> semanticRepository.insertMetric(metric));
                repositoryRunPreservingIntegrity(() ->
                        semanticRepository.insertMetricDraft(draft));
                return new MetricCreation(metric, draft);
            });
        } catch (DataIntegrityViolationException exception) {
            throw conflict();
        }
        return created;
    }

    public void updateDimensionMetadata(
            SecurityContext context,
            UpdateMetadataCommand command
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        inTransaction(() -> {
            requireDimension(trusted.appId(), command.resourceId());
            if (!repositoryCall(() -> semanticRepository.updateDimensionMetadata(
                    trusted.appId(), command.resourceId(), command.name(),
                    command.description(), trusted.actorId(), clock.instant(),
                    command.expectedVersionNo()))) {
                throw conflict();
            }
            return null;
        });
    }

    public void updateMetricMetadata(
            SecurityContext context,
            UpdateMetadataCommand command
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        inTransaction(() -> {
            requireMetric(trusted.appId(), command.resourceId());
            if (!repositoryCall(() -> semanticRepository.updateMetricMetadata(
                    trusted.appId(), command.resourceId(), command.name(),
                    command.description(), trusted.actorId(), clock.instant(),
                    command.expectedVersionNo()))) {
                throw conflict();
            }
            return null;
        });
    }

    public void enableDimension(
            SecurityContext context,
            Long dimensionId,
            long expectedVersionNo
    ) {
        Trusted trusted = trusted(context);
        BiDimension snapshot = requireDimension(trusted.appId(), dimensionId);
        inTransaction(() -> {
            DatasetDependency dataset = lockCurrentDataset(
                    trusted.appId(), snapshot.datasetId());
            BiDimension stable = repositoryCall(() ->
                    semanticRepository.lockDimension(trusted.appId(), dimensionId))
                    .orElseThrow(BiSemanticApplicationService::notFound);
            if (stable.versionNo() != expectedVersionNo
                    || stable.currentPublishedVersionId() == null) {
                throw conflict();
            }
            BiDimensionVersion published = repositoryCall(() ->
                    semanticRepository.findPinnedDimension(
                            trusted.appId(), stable.currentPublishedVersionId()))
                    .filter(value -> value.status() == BiVersionStatus.PUBLISHED)
                    .orElseThrow(BiSemanticApplicationService::semanticDatasetChanged);
            requireValid(validator.validateDimension(
                    stable, published, dataset.stable(), dataset.version()));
            if (!repositoryCall(() -> semanticRepository.updateDimensionEnabled(
                    trusted.appId(), dimensionId, true, trusted.actorId(), clock.instant(),
                    expectedVersionNo))) {
                throw conflict();
            }
            return null;
        });
    }

    public void enableMetric(
            SecurityContext context,
            Long metricId,
            long expectedVersionNo
    ) {
        Trusted trusted = trusted(context);
        BiMetric snapshot = requireMetric(trusted.appId(), metricId);
        inTransaction(() -> {
            DatasetDependency dataset = lockCurrentDataset(
                    trusted.appId(), snapshot.datasetId());
            BiMetric stable = repositoryCall(() ->
                    semanticRepository.lockMetric(trusted.appId(), metricId))
                    .orElseThrow(BiSemanticApplicationService::notFound);
            if (stable.versionNo() != expectedVersionNo
                    || stable.currentPublishedVersionId() == null) {
                throw conflict();
            }
            BiMetricVersion published = repositoryCall(() -> semanticRepository.findPinnedMetric(
                    trusted.appId(), stable.currentPublishedVersionId()))
                    .filter(value -> value.status() == BiVersionStatus.PUBLISHED)
                    .orElseThrow(BiSemanticApplicationService::semanticDatasetChanged);
            requireValid(validator.validateMetric(
                    stable, published, dataset.stable(), dataset.version()));
            if (!repositoryCall(() -> semanticRepository.updateMetricEnabled(
                    trusted.appId(), metricId, true, trusted.actorId(), clock.instant(),
                    expectedVersionNo))) {
                throw conflict();
            }
            return null;
        });
    }

    public void disableDimension(
            SecurityContext context,
            Long dimensionId,
            long expectedVersionNo
    ) {
        Trusted trusted = trusted(context);
        inTransaction(() -> {
            BiDimension current = requireDimension(trusted.appId(), dimensionId);
            if (current.versionNo() != expectedVersionNo
                    || !repositoryCall(() -> semanticRepository.updateDimensionEnabled(
                    trusted.appId(), dimensionId, false, trusted.actorId(), clock.instant(),
                    expectedVersionNo))) {
                throw conflict();
            }
            return null;
        });
    }

    public void disableMetric(
            SecurityContext context,
            Long metricId,
            long expectedVersionNo
    ) {
        Trusted trusted = trusted(context);
        inTransaction(() -> {
            BiMetric current = requireMetric(trusted.appId(), metricId);
            if (current.versionNo() != expectedVersionNo
                    || !repositoryCall(() -> semanticRepository.updateMetricEnabled(
                    trusted.appId(), metricId, false, trusted.actorId(), clock.instant(),
                    expectedVersionNo))) {
                throw conflict();
            }
            return null;
        });
    }

    public BiDimensionVersion createDimensionDraft(
            SecurityContext context,
            Long dimensionId
    ) {
        Trusted trusted = trusted(context);
        DraftCreation<BiDimensionVersion> draftCreation;
        try {
            draftCreation = inTransactionPreservingIntegrity(() -> {
                BiDimension stable = repositoryCall(() -> semanticRepository.lockDimension(
                        trusted.appId(), dimensionId))
                        .orElseThrow(BiSemanticApplicationService::notFound);
                Optional<BiDimensionVersion> existingDraft = repositoryCall(() ->
                        semanticRepository.findDimensionDraftAggregate(
                                trusted.appId(), dimensionId));
                if (existingDraft.isPresent()) {
                    return new DraftCreation<>(existingDraft.get(), false);
                }
                BiDimensionVersion published = exactPublishedDimension(
                        trusted.appId(), stable);
                BiDimensionVersion draft = published.cloneDraft(
                        nextId(), published.revisionNo() + 1,
                        trusted.actorId(), clock.instant());
                repositoryRunPreservingIntegrity(() ->
                        semanticRepository.insertDimensionDraft(draft));
                return new DraftCreation<>(draft, true);
            });
        } catch (DataIntegrityViolationException exception) {
            Optional<BiDimensionVersion> racedDraft = repositoryCall(() ->
                    semanticRepository.findDimensionDraftAggregate(trusted.appId(), dimensionId));
            if (racedDraft.isPresent()) {
                return racedDraft.get();
            }
            throw conflict();
        }
        return draftCreation.version();
    }

    public BiMetricVersion createMetricDraft(SecurityContext context, Long metricId) {
        Trusted trusted = trusted(context);
        DraftCreation<BiMetricVersion> draftCreation;
        try {
            draftCreation = inTransactionPreservingIntegrity(() -> {
                BiMetric stable = repositoryCall(() -> semanticRepository.lockMetric(
                        trusted.appId(), metricId))
                        .orElseThrow(BiSemanticApplicationService::notFound);
                Optional<BiMetricVersion> existingDraft = repositoryCall(() ->
                        semanticRepository.findMetricDraftAggregate(trusted.appId(), metricId));
                if (existingDraft.isPresent()) {
                    return new DraftCreation<>(existingDraft.get(), false);
                }
                BiMetricVersion published = exactPublishedMetric(trusted.appId(), stable);
                BiMetricVersion draft = published.cloneDraft(
                        nextId(), published.revisionNo() + 1,
                        trusted.actorId(), clock.instant());
                repositoryRunPreservingIntegrity(() ->
                        semanticRepository.insertMetricDraft(draft));
                return new DraftCreation<>(draft, true);
            });
        } catch (DataIntegrityViolationException exception) {
            Optional<BiMetricVersion> racedDraft = repositoryCall(() ->
                    semanticRepository.findMetricDraftAggregate(trusted.appId(), metricId));
            if (racedDraft.isPresent()) {
                return racedDraft.get();
            }
            throw conflict();
        }
        return draftCreation.version();
    }

    public BiDimensionVersion updateDimensionDraft(
            SecurityContext context,
            UpdateDimensionDraftCommand command
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        BiDimensionVersion snapshot = requireDimensionDraftSnapshot(
                trusted.appId(), command.versionId(), command.expectedVersionNo());
        BiDimensionVersion edited = inTransaction(() -> {
            DatasetDependency dataset = lockCurrentDataset(
                    trusted.appId(), snapshot.datasetId());
            BiDimensionVersion locked = lockDimensionDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            BiDimensionVersion updated = locked.edit(
                    dataset.stable().id(), dataset.version().versionId(),
                    command.sourceColumn(), command.valueType(), command.semanticType(),
                    command.timeGranularities(), command.analysisTimeZone(),
                    command.temporalSemantics(), command.allowedFilterOperators(),
                    command.nullLabel(), command.displayFormat(), command.defaultSort(),
                    trusted.actorId(), clock.instant());
            if (!repositoryCall(() -> semanticRepository.replaceDimensionDraft(
                    updated, locked.versionNo()))) {
                throw conflict();
            }
            return updated;
        });
        return edited;
    }

    public BiMetricVersion updateMetricDraft(
            SecurityContext context,
            UpdateMetricDraftCommand command
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        BiMetricVersion snapshot = requireMetricDraftSnapshot(
                trusted.appId(), command.versionId(), command.expectedVersionNo());
        BiMetricVersion edited = inTransaction(() -> {
            DatasetDependency dataset = lockCurrentDataset(
                    trusted.appId(), snapshot.datasetId());
            BiMetricVersion locked = lockMetricDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            BiMetricVersion updated = locked.edit(
                    dataset.stable().id(), dataset.version().versionId(),
                    command.sourceColumn(), command.aggregation(), command.resultType(),
                    command.displayFormat(), command.currencyOrUnit(),
                    command.emptyValuePolicy(), trusted.actorId(), clock.instant());
            if (!repositoryCall(() -> semanticRepository.replaceMetricDraft(
                    updated, locked.versionNo()))) {
                throw conflict();
            }
            return updated;
        });
        return edited;
    }

    public BiValidationResult validateDimension(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo
    ) {
        Trusted trusted = trusted(context);
        BiDimensionVersion snapshot = requireDimensionDraftSnapshot(
                trusted.appId(), versionId, expectedVersionNo);
        BiValidationResult validation = inTransaction(() -> {
            DatasetDependency dataset = lockCurrentDataset(
                    trusted.appId(), snapshot.datasetId());
            BiDimension stable = repositoryCall(() -> semanticRepository.lockDimension(
                    trusted.appId(), snapshot.dimensionId()))
                    .orElseThrow(BiSemanticApplicationService::notFound);
            BiDimensionVersion locked = lockDimensionDraft(
                    trusted.appId(), versionId, expectedVersionNo);
            BiValidationResult result = validator.validateDimension(
                    stable, locked, dataset.stable(), dataset.version());
            if (!repositoryCall(() -> semanticRepository.saveDimensionValidation(
                    trusted.appId(), versionId, result, trusted.actorId(), clock.instant(), locked.versionNo()))) {
                throw conflict();
            }
            return result;
        });
        metrics.recordValidation(BiResourceType.DIMENSION, validation.valid()
                ? BiMetrics.ValidationOutcome.VALID : BiMetrics.ValidationOutcome.INVALID);
        return validation;
    }

    public BiValidationResult validateMetric(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo
    ) {
        Trusted trusted = trusted(context);
        BiMetricVersion snapshot = requireMetricDraftSnapshot(
                trusted.appId(), versionId, expectedVersionNo);
        BiValidationResult validation = inTransaction(() -> {
            DatasetDependency dataset = lockCurrentDataset(
                    trusted.appId(), snapshot.datasetId());
            BiMetric stable = repositoryCall(() -> semanticRepository.lockMetric(
                    trusted.appId(), snapshot.metricId()))
                    .orElseThrow(BiSemanticApplicationService::notFound);
            BiMetricVersion locked = lockMetricDraft(
                    trusted.appId(), versionId, expectedVersionNo);
            BiValidationResult result = validator.validateMetric(
                    stable, locked, dataset.stable(), dataset.version());
            if (!repositoryCall(() -> semanticRepository.saveMetricValidation(
                    trusted.appId(), versionId, result, trusted.actorId(), clock.instant(), locked.versionNo()))) {
                throw conflict();
            }
            return result;
        });
        metrics.recordValidation(BiResourceType.METRIC, validation.valid()
                ? BiMetrics.ValidationOutcome.VALID : BiMetrics.ValidationOutcome.INVALID);
        return validation;
    }

    public BiDimensionVersion publishDimension(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo
    ) {
        return publishDimension(context, versionId, expectedVersionNo, null);
    }

    private BiDimensionVersion publishDimension(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo,
            Long expectedDimensionVersionNo
    ) {
        Trusted trusted = trusted(context);
        BiDimensionVersion snapshot = requireDimensionDraftSnapshot(
                trusted.appId(), versionId, expectedVersionNo);
        try {
            DimensionPublishResult result = inTransaction(() -> {
                DatasetDependency dataset = lockCurrentDataset(
                        trusted.appId(), snapshot.datasetId());
                BiDimension stable = repositoryCall(() -> semanticRepository.lockDimension(
                        trusted.appId(), snapshot.dimensionId()))
                        .orElseThrow(BiSemanticApplicationService::notFound);
                BiDimensionVersion locked = lockDimensionDraft(
                        trusted.appId(), versionId, expectedVersionNo);
                requirePersistedValidation(locked.validation(), locked.contentDigest());
                requireValid(validator.validateDimension(
                        stable, locked, dataset.stable(), dataset.version()));
                if (expectedDimensionVersionNo != null
                        && stable.versionNo() != expectedDimensionVersionNo) {
                    throw conflict();
                }
                Long archivedVersionId = stable.currentPublishedVersionId();
                BiDimensionVersion published = locked.publish(
                        trusted.actorId(), clock.instant());
                if (!repositoryCall(() -> semanticRepository.publishDimension(
                        trusted.appId(), stable.id(), published,
                        archivedVersionId, stable.versionNo()))) {
                    throw conflict();
                }
                BiDimensionVersion persisted = repositoryCall(() ->
                        semanticRepository.findPinnedDimension(
                        trusted.appId(), versionId))
                        .filter(candidate -> dimensionPublishedMatches(candidate, published))
                        .orElseThrow(() -> new BiRepositoryConflictException(
                                "DimensionVersion", versionId, "reload published"));
                return new DimensionPublishResult(persisted, archivedVersionId);
            });
            metrics.recordPublish(BiResourceType.DIMENSION, BiMetrics.PublishOutcome.SUCCESS);
            return result.version();
        } catch (BiRuntimeException exception) {
            metrics.recordPublish(BiResourceType.DIMENSION, publishOutcome(exception));
            throw exception;
        } catch (BiRepositoryConflictException exception) {
            metrics.recordPublish(BiResourceType.DIMENSION, BiMetrics.PublishOutcome.CONFLICT);
            throw conflict();
        }
    }

    public BiDimensionVersion publishDimension(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo,
            long expectedDimensionVersionNo
    ) {
        return publishDimension(
                context, versionId, expectedVersionNo, Long.valueOf(expectedDimensionVersionNo));
    }

    public BiMetricVersion publishMetric(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo
    ) {
        return publishMetric(context, versionId, expectedVersionNo, null);
    }

    private BiMetricVersion publishMetric(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo,
            Long expectedMetricVersionNo
    ) {
        Trusted trusted = trusted(context);
        BiMetricVersion snapshot = requireMetricDraftSnapshot(
                trusted.appId(), versionId, expectedVersionNo);
        try {
            MetricPublishResult result = inTransaction(() -> {
                DatasetDependency dataset = lockCurrentDataset(
                        trusted.appId(), snapshot.datasetId());
                BiMetric stable = repositoryCall(() -> semanticRepository.lockMetric(
                        trusted.appId(), snapshot.metricId()))
                        .orElseThrow(BiSemanticApplicationService::notFound);
                BiMetricVersion locked = lockMetricDraft(
                        trusted.appId(), versionId, expectedVersionNo);
                requirePersistedValidation(locked.validation(), locked.contentDigest());
                requireValid(validator.validateMetric(
                        stable, locked, dataset.stable(), dataset.version()));
                if (expectedMetricVersionNo != null
                        && stable.versionNo() != expectedMetricVersionNo) {
                    throw conflict();
                }
                Long archivedVersionId = stable.currentPublishedVersionId();
                BiMetricVersion published = locked.publish(trusted.actorId(), clock.instant());
                if (!repositoryCall(() -> semanticRepository.publishMetric(
                        trusted.appId(), stable.id(), published,
                        archivedVersionId, stable.versionNo()))) {
                    throw conflict();
                }
                BiMetricVersion persisted = repositoryCall(() ->
                        semanticRepository.findPinnedMetric(
                        trusted.appId(), versionId))
                        .filter(candidate -> metricPublishedMatches(candidate, published))
                        .orElseThrow(() -> new BiRepositoryConflictException(
                                "MetricVersion", versionId, "reload published"));
                return new MetricPublishResult(persisted, archivedVersionId);
            });
            metrics.recordPublish(BiResourceType.METRIC, BiMetrics.PublishOutcome.SUCCESS);
            return result.version();
        } catch (BiRuntimeException exception) {
            metrics.recordPublish(BiResourceType.METRIC, publishOutcome(exception));
            throw exception;
        } catch (BiRepositoryConflictException exception) {
            metrics.recordPublish(BiResourceType.METRIC, BiMetrics.PublishOutcome.CONFLICT);
            throw conflict();
        }
    }

    public BiMetricVersion publishMetric(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo,
            long expectedMetricVersionNo
    ) {
        return publishMetric(
                context, versionId, expectedVersionNo, Long.valueOf(expectedMetricVersionNo));
    }

    public void discardDimensionDraft(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo
    ) {
        Trusted trusted = trusted(context);
        inTransaction(() -> {
            BiDimensionVersion draft = lockDimensionDraft(
                    trusted.appId(), versionId, expectedVersionNo);
            if (!repositoryCall(() -> semanticRepository.discardDimensionDraft(
                    trusted.appId(), versionId, draft.versionNo()))) {
                throw conflict();
            }
            return null;
        });
    }

    public void discardMetricDraft(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo
    ) {
        Trusted trusted = trusted(context);
        inTransaction(() -> {
            BiMetricVersion draft = lockMetricDraft(
                    trusted.appId(), versionId, expectedVersionNo);
            if (!repositoryCall(() -> semanticRepository.discardMetricDraft(
                    trusted.appId(), versionId, draft.versionNo()))) {
                throw conflict();
            }
            return null;
        });
    }

    private DatasetDependency lockCurrentDataset(Long appId, Long datasetId) {
        BiDataset stable = repositoryCall(() -> datasetRepository.lock(appId, datasetId))
                .orElseThrow(BiSemanticApplicationService::semanticDatasetChanged);
        if (!stable.enabled() || stable.currentPublishedVersionId() == null) {
            throw semanticDatasetChanged();
        }
        BiDatasetVersion version = repositoryCall(() -> datasetRepository.findPinnedAggregate(
                appId, stable.currentPublishedVersionId()))
                .filter(value -> value.status() == BiVersionStatus.PUBLISHED)
                .filter(value -> value.datasetId().equals(stable.id()))
                .filter(value -> value.contentDigest().equals(value.recalculateContentDigest()))
                .orElseThrow(BiSemanticApplicationService::semanticDatasetChanged);
        return new DatasetDependency(stable, version);
    }

    private BiDimensionVersion exactPublishedDimension(Long appId, BiDimension stable) {
        if (stable.currentPublishedVersionId() == null) {
            throw noPublishedVersion();
        }
        return repositoryCall(() -> semanticRepository.findPinnedDimension(
                appId, stable.currentPublishedVersionId()))
                .filter(value -> value.dimensionId().equals(stable.id()))
                .filter(value -> value.status() == BiVersionStatus.PUBLISHED)
                .orElseThrow(BiSemanticApplicationService::noPublishedVersion);
    }

    private BiMetricVersion exactPublishedMetric(Long appId, BiMetric stable) {
        if (stable.currentPublishedVersionId() == null) {
            throw noPublishedVersion();
        }
        return repositoryCall(() -> semanticRepository.findPinnedMetric(
                appId, stable.currentPublishedVersionId()))
                .filter(value -> value.metricId().equals(stable.id()))
                .filter(value -> value.status() == BiVersionStatus.PUBLISHED)
                .orElseThrow(BiSemanticApplicationService::noPublishedVersion);
    }

    private BiDimension requireDimension(Long appId, Long dimensionId) {
        return repositoryCall(() -> semanticRepository.findDimension(appId, dimensionId))
                .orElseThrow(BiSemanticApplicationService::notFound);
    }

    private BiMetric requireMetric(Long appId, Long metricId) {
        return repositoryCall(() -> semanticRepository.findMetric(appId, metricId))
                .orElseThrow(BiSemanticApplicationService::notFound);
    }

    private BiDimensionVersion requireDimensionDraftSnapshot(
            Long appId,
            Long versionId,
            long expectedVersionNo
    ) {
        BiDimensionVersion version = repositoryCall(() ->
                semanticRepository.findPinnedDimension(appId, versionId))
                .filter(value -> value.status() == BiVersionStatus.DRAFT)
                .orElseThrow(BiSemanticApplicationService::notFound);
        if (version.versionNo() != expectedVersionNo) {
            throw conflict();
        }
        return version;
    }

    private BiMetricVersion requireMetricDraftSnapshot(
            Long appId,
            Long versionId,
            long expectedVersionNo
    ) {
        BiMetricVersion version = repositoryCall(() ->
                semanticRepository.findPinnedMetric(appId, versionId))
                .filter(value -> value.status() == BiVersionStatus.DRAFT)
                .orElseThrow(BiSemanticApplicationService::notFound);
        if (version.versionNo() != expectedVersionNo) {
            throw conflict();
        }
        return version;
    }

    private BiDimensionVersion lockDimensionDraft(
            Long appId,
            Long versionId,
            long expectedVersionNo
    ) {
        BiDimensionVersion version = repositoryCall(() ->
                semanticRepository.lockDimensionDraftAggregate(appId, versionId))
                .orElseThrow(BiSemanticApplicationService::notFound);
        if (version.versionNo() != expectedVersionNo) {
            throw conflict();
        }
        return version;
    }

    private BiMetricVersion lockMetricDraft(
            Long appId,
            Long versionId,
            long expectedVersionNo
    ) {
        BiMetricVersion version = repositoryCall(() ->
                semanticRepository.lockMetricDraftAggregate(appId, versionId))
                .orElseThrow(BiSemanticApplicationService::notFound);
        if (version.versionNo() != expectedVersionNo) {
            throw conflict();
        }
        return version;
    }

    private static void requirePersistedValidation(
            BiValidationResult validation,
            String digest
    ) {
        if (validation == null || !validation.valid()
                || !digest.equals(validation.validatedDigest())) {
            throw configurationInvalid();
        }
    }

    private static void requireValid(BiValidationResult validation) {
        if (!validation.valid()) {
            boolean datasetChanged = validation.issues().stream().anyMatch(issue ->
                    "BI_SEMANTIC_DATASET_CHANGED".equals(issue.code()));
            if (datasetChanged) {
                throw semanticDatasetChanged();
            }
            throw configurationInvalid();
        }
    }

    private static boolean dimensionPublishedMatches(
            BiDimensionVersion candidate,
            BiDimensionVersion expected
    ) {
        return candidate.status() == BiVersionStatus.PUBLISHED
                && candidate.versionId().equals(expected.versionId())
                && candidate.appId().equals(expected.appId())
                && candidate.dimensionId().equals(expected.dimensionId())
                && candidate.revisionNo() == expected.revisionNo()
                && candidate.versionNo() == expected.versionNo() + 1L
                && candidate.datasetId().equals(expected.datasetId())
                && candidate.datasetVersionId().equals(expected.datasetVersionId())
                && candidate.sourceColumn().equals(expected.sourceColumn())
                && candidate.valueType() == expected.valueType()
                && candidate.semanticType() == expected.semanticType()
                && candidate.timeGranularities().equals(expected.timeGranularities())
                && Objects.equals(candidate.analysisTimeZone(), expected.analysisTimeZone())
                && candidate.temporalSemantics() == expected.temporalSemantics()
                && candidate.allowedFilterOperators().equals(expected.allowedFilterOperators())
                && Objects.equals(candidate.nullLabel(), expected.nullLabel())
                && Objects.equals(candidate.displayFormat(), expected.displayFormat())
                && Objects.equals(candidate.defaultSort(), expected.defaultSort())
                && candidate.contentDigest().equals(expected.contentDigest())
                && Objects.equals(candidate.validation(), expected.validation())
                && auditMatches(candidate.audit(), expected.audit());
    }

    private static boolean metricPublishedMatches(
            BiMetricVersion candidate,
            BiMetricVersion expected
    ) {
        return candidate.status() == BiVersionStatus.PUBLISHED
                && candidate.versionId().equals(expected.versionId())
                && candidate.appId().equals(expected.appId())
                && candidate.metricId().equals(expected.metricId())
                && candidate.revisionNo() == expected.revisionNo()
                && candidate.versionNo() == expected.versionNo() + 1L
                && candidate.datasetId().equals(expected.datasetId())
                && candidate.datasetVersionId().equals(expected.datasetVersionId())
                && Objects.equals(candidate.sourceColumn(), expected.sourceColumn())
                && candidate.aggregation() == expected.aggregation()
                && candidate.resultType() == expected.resultType()
                && Objects.equals(candidate.displayFormat(), expected.displayFormat())
                && Objects.equals(candidate.currencyOrUnit(), expected.currencyOrUnit())
                && candidate.emptyValuePolicy() == expected.emptyValuePolicy()
                && candidate.contentDigest().equals(expected.contentDigest())
                && Objects.equals(candidate.validation(), expected.validation())
                && auditMatches(candidate.audit(), expected.audit());
    }

    private static boolean auditMatches(BiVersionAudit candidate, BiVersionAudit expected) {
        return candidate.createdBy().equals(expected.createdBy())
                && candidate.updatedByType() == expected.updatedByType()
                && Objects.equals(candidate.updatedBy(), expected.updatedBy())
                && candidate.publishedBy().equals(expected.publishedBy())
                && BiPostgresqlStorageTime.roundToMicroseconds(candidate.createdAt()).equals(
                        BiPostgresqlStorageTime.roundToMicroseconds(expected.createdAt()))
                && BiPostgresqlStorageTime.roundToMicroseconds(candidate.updatedAt()).equals(
                        BiPostgresqlStorageTime.roundToMicroseconds(expected.updatedAt()))
                && BiPostgresqlStorageTime.roundToMicroseconds(candidate.publishedAt()).equals(
                        BiPostgresqlStorageTime.roundToMicroseconds(expected.publishedAt()));
    }

    private <T> T inTransaction(Supplier<T> action) {
        try {
            return transactions.execute(status -> transactionAction(action));
        } catch (TransactionActionException exception) {
            throw transactionActionFailure(exception, false);
        } catch (BiRuntimeException exception) {
            throw exception;
        } catch (BiRepositoryConflictException | DataIntegrityViolationException exception) {
            throw conflict();
        } catch (DataAccessException | TransactionException exception) {
            throw persistenceUnavailable();
        } catch (RuntimeException exception) {
            throw persistenceUnavailable();
        }
    }

    private <T> T inTransactionPreservingIntegrity(Supplier<T> action) {
        try {
            return transactions.execute(status -> transactionAction(action));
        } catch (TransactionActionException exception) {
            throw transactionActionFailure(exception, true);
        } catch (BiRuntimeException | DataIntegrityViolationException exception) {
            throw exception;
        } catch (BiRepositoryConflictException exception) {
            throw conflict();
        } catch (DataAccessException | TransactionException exception) {
            throw persistenceUnavailable();
        } catch (RuntimeException exception) {
            throw persistenceUnavailable();
        }
    }

    private static <T> T transactionAction(Supplier<T> action) {
        try {
            return action.get();
        } catch (RuntimeException exception) {
            throw new TransactionActionException(exception);
        }
    }

    private static RuntimeException transactionActionFailure(
            TransactionActionException wrapper,
            boolean preserveIntegrity
    ) {
        RuntimeException failure = wrapper.failure();
        if (failure instanceof BiRuntimeException exception) {
            return exception;
        }
        if (failure instanceof BiRepositoryConflictException) {
            return conflict();
        }
        if (failure instanceof DataIntegrityViolationException exception) {
            return preserveIntegrity ? exception : conflict();
        }
        if (failure instanceof DataAccessException) {
            return persistenceUnavailable();
        }
        return failure;
    }

    private <T> T repositoryCall(Supplier<T> action) {
        try {
            return action.get();
        } catch (BiRuntimeException exception) {
            throw exception;
        } catch (BiRepositoryConflictException | DataIntegrityViolationException exception) {
            throw conflict();
        } catch (DataAccessException exception) {
            throw persistenceUnavailable();
        } catch (RuntimeException exception) {
            throw persistenceUnavailable();
        }
    }

    private void repositoryRunPreservingIntegrity(Runnable action) {
        try {
            action.run();
        } catch (BiRuntimeException exception) {
            throw exception;
        } catch (DataIntegrityViolationException exception) {
            throw exception;
        } catch (BiRepositoryConflictException exception) {
            throw conflict();
        } catch (DataAccessException exception) {
            throw persistenceUnavailable();
        } catch (RuntimeException exception) {
            throw persistenceUnavailable();
        }
    }

    private Trusted trusted(SecurityContext context) {
        if (context == null || context.appId() == null || context.appId() <= 0
                || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0) {
            throw new BiRuntimeException(
                    "BI_CONTEXT_INVALID", "Trusted BI context is required");
        }
        return new Trusted(context.appId(), context.actor().actorId());
    }

    private Long nextId() {
        long value = ids.getAsLong();
        if (value <= 0) {
            throw new IllegalStateException("BI ID generator returned an invalid value");
        }
        return value;
    }

    private static BiRuntimeException notFound() {
        return new BiRuntimeException("BI_RESOURCE_NOT_FOUND", "BI resource was not found");
    }

    private static BiRuntimeException noPublishedVersion() {
        return new BiRuntimeException(
                "BI_NO_PUBLISHED_VERSION", "BI resource has no published version to clone");
    }

    private static BiRuntimeException conflict() {
        return new BiRuntimeException("BI_VERSION_CONFLICT", "BI version conflict");
    }

    private static BiRuntimeException semanticDatasetChanged() {
        return new BiRuntimeException(
                "BI_SEMANTIC_DATASET_CHANGED", "Semantic Dataset dependency changed");
    }

    private static BiRuntimeException configurationInvalid() {
        return new BiRuntimeException(
                "BI_CONFIGURATION_INVALID", "Semantic configuration is invalid");
    }

    private static BiRuntimeException persistenceUnavailable() {
        return new BiRuntimeException(
                "BI_PERSISTENCE_UNAVAILABLE", "BI persistence is unavailable");
    }

    private static BiMetrics.PublishOutcome publishOutcome(BiRuntimeException exception) {
        return switch (exception.code()) {
            case "BI_VERSION_CONFLICT", "BI_CONFLICT" -> BiMetrics.PublishOutcome.CONFLICT;
            default -> BiMetrics.PublishOutcome.REJECTED;
        };
    }

    public record CreateDimensionCommand(
            String code,
            String name,
            String description,
            Long datasetId,
            String sourceColumn,
            DimensionValueType valueType,
            DimensionSemanticType semanticType,
            List<TimeGranularity> timeGranularities,
            String analysisTimeZone,
            TemporalSemantics temporalSemantics,
            List<DimensionFilterOperator> allowedFilterOperators,
            String nullLabel,
            String displayFormat,
            String defaultSort
    ) {
        public CreateDimensionCommand {
            BiSemanticText.requireCode(code);
            BiSemanticText.requireName(name);
            BiSemanticText.requireDescription(description);
            timeGranularities = List.copyOf(Objects.requireNonNull(
                    timeGranularities, "timeGranularities"));
            allowedFilterOperators = List.copyOf(Objects.requireNonNull(
                    allowedFilterOperators, "allowedFilterOperators"));
        }
    }

    public record CreateMetricCommand(
            String code,
            String name,
            String description,
            Long datasetId,
            String sourceColumn,
            MetricAggregation aggregation,
            DimensionValueType resultType,
            String displayFormat,
            String currencyOrUnit,
            MetricEmptyValuePolicy emptyValuePolicy
    ) {
        public CreateMetricCommand {
            BiSemanticText.requireCode(code);
            BiSemanticText.requireName(name);
            BiSemanticText.requireDescription(description);
        }
    }

    public record UpdateMetadataCommand(
            Long resourceId,
            String name,
            String description,
            long expectedVersionNo
    ) {
        public UpdateMetadataCommand {
            BiSemanticText.requireName(name);
            BiSemanticText.requireDescription(description);
        }
    }

    public record UpdateDimensionDraftCommand(
            Long versionId,
            long expectedVersionNo,
            String sourceColumn,
            DimensionValueType valueType,
            DimensionSemanticType semanticType,
            List<TimeGranularity> timeGranularities,
            String analysisTimeZone,
            TemporalSemantics temporalSemantics,
            List<DimensionFilterOperator> allowedFilterOperators,
            String nullLabel,
            String displayFormat,
            String defaultSort
    ) {
        public UpdateDimensionDraftCommand {
            timeGranularities = List.copyOf(Objects.requireNonNull(
                    timeGranularities, "timeGranularities"));
            allowedFilterOperators = List.copyOf(Objects.requireNonNull(
                    allowedFilterOperators, "allowedFilterOperators"));
        }
    }

    public record UpdateMetricDraftCommand(
            Long versionId,
            long expectedVersionNo,
            String sourceColumn,
            MetricAggregation aggregation,
            DimensionValueType resultType,
            String displayFormat,
            String currencyOrUnit,
            MetricEmptyValuePolicy emptyValuePolicy
    ) {
    }

    public record DimensionCreation(BiDimension dimension, BiDimensionVersion draft) {
        public DimensionCreation {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(draft, "draft");
        }
    }

    public record MetricCreation(BiMetric metric, BiMetricVersion draft) {
        public MetricCreation {
            Objects.requireNonNull(metric, "metric");
            Objects.requireNonNull(draft, "draft");
        }
    }

    public record DimensionPage(List<BiDimension> items, long total) {
        public DimensionPage {
            items = List.copyOf(Objects.requireNonNull(items, "items"));
            if (total < 0) {
                throw new IllegalArgumentException("total must not be negative");
            }
        }
    }

    public record MetricPage(List<BiMetric> items, long total) {
        public MetricPage {
            items = List.copyOf(Objects.requireNonNull(items, "items"));
            if (total < 0) {
                throw new IllegalArgumentException("total must not be negative");
            }
        }
    }

    private record DatasetDependency(BiDataset stable, BiDatasetVersion version) {
    }

    private record DimensionPublishResult(
            BiDimensionVersion version,
            Long archivedVersionId
    ) {
    }

    private record MetricPublishResult(
            BiMetricVersion version,
            Long archivedVersionId
    ) {
    }

    private record DraftCreation<T>(T version, boolean created) {
    }

    private record Trusted(Long appId, Long actorId) {
    }

    private static final class TransactionActionException extends RuntimeException {
        private final RuntimeException failure;

        private TransactionActionException(RuntimeException failure) {
            super(null, failure, false, false);
            this.failure = Objects.requireNonNull(failure, "failure");
        }

        RuntimeException failure() {
            return failure;
        }
    }
}
