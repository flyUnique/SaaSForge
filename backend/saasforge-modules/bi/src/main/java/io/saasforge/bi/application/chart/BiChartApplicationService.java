package io.saasforge.bi.application.chart;

import io.saasforge.bi.application.common.BiPostgresqlStorageTime;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.NoopBiMetrics;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartSort;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Application-owned lifecycle for immutable Chart definitions. */
public final class BiChartApplicationService {

    private final BiChartRepository chartRepository;
    private final BiDatasetRepository datasetRepository;
    private final BiSemanticRepository semanticRepository;
    private final BiChartValidator validator;
    private final BiResultShaper resultShaper;
    private final Clock clock;
    private final LongSupplier ids;
    private final TransactionOperations transactions;
    private final BiMetrics metrics;

    public BiChartApplicationService(
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiChartValidator validator,
            BiResultShaper resultShaper,
            Clock clock,
            LongSupplier ids,
            TransactionOperations transactions) {
        this(chartRepository, datasetRepository, semanticRepository, validator, resultShaper,
                clock, ids, transactions, NoopBiMetrics.INSTANCE);
    }

    public BiChartApplicationService(
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiChartValidator validator,
            BiResultShaper resultShaper,
            Clock clock,
            LongSupplier ids,
            TransactionOperations transactions,
            BiMetrics metrics
    ) {
        this.chartRepository = Objects.requireNonNull(chartRepository, "chartRepository");
        this.datasetRepository = Objects.requireNonNull(datasetRepository, "datasetRepository");
        this.semanticRepository = Objects.requireNonNull(
                semanticRepository, "semanticRepository");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.resultShaper = Objects.requireNonNull(resultShaper, "resultShaper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public ChartPage page(
            SecurityContext context,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus,
            int offset,
            int limit
    ) {
        Trusted trusted = trusted(context);
        long total = repositoryCall(() ->
                chartRepository.count(trusted.appId(), keyword, enabled, versionStatus));
        List<BiChart> items = repositoryCall(() ->
                chartRepository.list(
                        trusted.appId(), keyword, enabled, versionStatus, offset, limit));
        return new ChartPage(items, total);
    }

    public BiChart get(SecurityContext context, Long chartId) {
        Trusted trusted = trusted(context);
        return repositoryCall(() -> chartRepository.find(trusted.appId(), chartId))
                .orElseThrow(BiChartApplicationService::notFound);
    }

    public BiChartVersion getVersion(SecurityContext context, Long versionId) {
        Trusted trusted = trusted(context);
        return repositoryCall(() -> chartRepository.findPinnedAggregate(
                trusted.appId(), versionId)).orElseThrow(BiChartApplicationService::notFound);
    }

    public ChartCreation create(SecurityContext context, CreateCommand command) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        BiChart stable = BiChart.create(
                nextId(), trusted.appId(), command.code(), command.name(),
                command.description(), trusted.actorId(), now);
        ChartCreation created;
        try {
            created = inTransactionPreservingIntegrity(() -> {
                Resolved resolved = resolveCommands(
                        trusted.appId(), command.datasetVersionId(),
                        command.dimensions(), command.metrics());
                BiChartVersion draft = BiChartVersion.draft(
                        nextId(), trusted.appId(), stable.id(), 1,
                        resolved.datasetVersionId(),
                        command.chartType(), resolved.dimensions(), resolved.metrics(),
                        command.sort(), command.topN(), command.style(), trusted.actorId(), now);
                repositoryRunPreservingIntegrity(() -> chartRepository.insert(stable));
                repositoryRunPreservingIntegrity(() ->
                        chartRepository.insertDraftAggregate(draft));
                return new ChartCreation(stable, draft);
            });
        } catch (DataIntegrityViolationException exception) {
            throw conflict();
        }
        return created;
    }

    public void updateMetadata(SecurityContext context, UpdateMetadataCommand command) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        inTransaction(() -> {
            requireChart(trusted.appId(), command.chartId());
            if (!repositoryCall(() -> chartRepository.updateChartMetadata(
                    trusted.appId(), command.chartId(), command.name(), command.description(),
                    trusted.actorId(), clock.instant(), command.expectedVersionNo()))) {
                throw versionConflict();
            }
            return null;
        });
    }

    public void enable(SecurityContext context, Long chartId, long expectedVersionNo) {
        Trusted trusted = trusted(context);
        BiChart snapshot = requireChart(trusted.appId(), chartId);
        inTransaction(() -> {
            BiChartVersion current = exactPublished(trusted.appId(), snapshot);
            BiChartDependencies dependencies = lockCurrentClosure(
                    trusted.appId(), current, LockChart.NONE);
            BiChart stable = repositoryCall(() -> chartRepository.lock(
                    trusted.appId(), chartId)).orElseThrow(
                            BiChartApplicationService::notFound);
            if (stable.versionNo() != expectedVersionNo
                    || !Objects.equals(stable.currentPublishedVersionId(), current.versionId())) {
                throw versionConflict();
            }
            requireValid(validator.validate(stable, current, dependencies));
            if (!repositoryCall(() -> chartRepository.updateChartEnabled(
                    trusted.appId(), chartId, true, trusted.actorId(), clock.instant(),
                    expectedVersionNo))) {
                throw versionConflict();
            }
            return null;
        });
    }

    public void disable(SecurityContext context, Long chartId, long expectedVersionNo) {
        Trusted trusted = trusted(context);
        inTransaction(() -> {
            BiChart stable = requireChart(trusted.appId(), chartId);
            if (stable.versionNo() != expectedVersionNo
                    || !repositoryCall(() -> chartRepository.updateChartEnabled(
                    trusted.appId(), chartId, false, trusted.actorId(), clock.instant(),
                    expectedVersionNo))) {
                throw versionConflict();
            }
            return null;
        });
    }

    public BiChartVersion createDraft(SecurityContext context, Long chartId) {
        Trusted trusted = trusted(context);
        DraftCreation<BiChartVersion> draftCreation;
        try {
            draftCreation = inTransactionPreservingIntegrity(() -> {
                BiChart stable = repositoryCall(() -> chartRepository.lock(
                        trusted.appId(), chartId)).orElseThrow(
                                BiChartApplicationService::notFound);
                Optional<BiChartVersion> existingDraft = repositoryCall(() ->
                        chartRepository.findDraftAggregate(trusted.appId(), chartId));
                if (existingDraft.isPresent()) {
                    return new DraftCreation<>(existingDraft.get(), false);
                }
                BiChartVersion published = exactPublished(trusted.appId(), stable);
                BiChartVersion draft = published.cloneDraft(
                        nextId(), published.revisionNo() + 1,
                        trusted.actorId(), clock.instant());
                repositoryRunPreservingIntegrity(() ->
                        chartRepository.insertDraftAggregate(draft));
                return new DraftCreation<>(draft, true);
            });
        } catch (DataIntegrityViolationException exception) {
            Optional<BiChartVersion> racedDraft = repositoryCall(() ->
                    chartRepository.findDraftAggregate(trusted.appId(), chartId));
            if (racedDraft.isPresent()) {
                return racedDraft.get();
            }
            throw conflict();
        }
        return draftCreation.version();
    }

    public BiChartVersion updateDraft(
            SecurityContext context,
            UpdateDraftCommand command
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        BiChartVersion snapshot = requireDraftSnapshot(
                trusted.appId(), command.versionId(), command.expectedVersionNo());
        BiChartVersion edited = inTransaction(() -> {
            Resolved resolved = resolveCommands(
                    trusted.appId(), command.datasetVersionId(),
                    command.dimensions(), command.metrics());
            BiChartVersion locked = lockDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            if (!locked.chartId().equals(snapshot.chartId())) {
                throw versionConflict();
            }
            BiChartVersion updated = locked.edit(
                    resolved.datasetVersionId(), command.chartType(),
                    resolved.dimensions(), resolved.metrics(), command.sort(), command.topN(),
                    command.style(), trusted.actorId(), clock.instant());
            if (!repositoryCall(() -> chartRepository.replaceDraftAggregate(
                    updated, locked.versionNo()))) {
                throw versionConflict();
            }
            return updated;
        });
        return edited;
    }

    public BiValidationResult validate(SecurityContext context, ValidateCommand command) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        BiChartVersion snapshot = requireDraftSnapshot(
                trusted.appId(), command.versionId(), command.expectedVersionNo());
        BiValidationResult result = inTransaction(() -> {
            BiChartDependencies dependencies = lockCurrentClosure(
                    trusted.appId(), snapshot, LockChart.NONE);
            BiChart stable = repositoryCall(() -> chartRepository.lock(
                    trusted.appId(), snapshot.chartId())).orElseThrow(
                            BiChartApplicationService::notFound);
            BiChartVersion locked = lockDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            BiValidationResult validation = validator.validate(stable, locked, dependencies);
            Instant now = clock.instant();
            if (!repositoryCall(() -> chartRepository.saveValidation(
                    trusted.appId(), locked.versionId(), validation, trusted.actorId(), now,
                    locked.versionNo()))) {
                throw versionConflict();
            }
            return validation;
        });
        metrics.recordValidation(BiResourceType.CHART, result.valid()
                ? BiMetrics.ValidationOutcome.VALID : BiMetrics.ValidationOutcome.INVALID);
        return result;
    }

    public BiChartData preview(SecurityContext context, PreviewCommand command) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        BiChartVersion draft = requireDraftSnapshot(
                trusted.appId(), command.versionId(), command.expectedVersionNo());
        return inTransaction(() -> {
            BiChartDependencies dependencies = lockCurrentClosure(
                    trusted.appId(), draft, LockChart.NONE);
            BiChart stable = repositoryCall(() -> chartRepository.lock(
                    trusted.appId(), draft.chartId())).orElseThrow(
                            BiChartApplicationService::notFound);
            BiChartVersion locked = lockDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            if (!locked.chartId().equals(draft.chartId())) {
                throw versionConflict();
            }
            BiValidationResult fresh = validator.validate(stable, locked, dependencies);
            requireValid(fresh);
            BiChartVersion inMemoryValidated = locked.withValidation(fresh, trusted.actorId(), clock.instant());
            return resultShaper.shape(
                    inMemoryValidated, dependencies, command.result(), command.filters());
        });
    }

    public BiChartVersion publish(SecurityContext context, PublishCommand command) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        BiChartVersion snapshot = requireDraftSnapshot(
                trusted.appId(), command.versionId(), command.expectedVersionNo());
        try {
            ChartPublishResult result = inTransaction(() -> {
                BiChartDependencies dependencies = lockCurrentClosure(
                        trusted.appId(), snapshot, LockChart.NONE);
                BiChart stable = repositoryCall(() -> chartRepository.lock(
                        trusted.appId(), snapshot.chartId())).orElseThrow(
                                BiChartApplicationService::notFound);
                if (stable.versionNo() != command.expectedChartVersionNo()) {
                    throw versionConflict();
                }
                BiChartVersion locked = lockDraft(
                        trusted.appId(), command.versionId(), command.expectedVersionNo());
                requirePersistedValidation(locked);
                requireValid(validator.validate(stable, locked, dependencies));
                Long archivedVersionId = stable.currentPublishedVersionId();
                BiChartVersion published = locked.publish(trusted.actorId(), clock.instant());
                if (!repositoryCall(() -> chartRepository.publish(
                        trusted.appId(), stable.id(), published,
                        archivedVersionId, stable.versionNo()))) {
                    throw versionConflict();
                }
                BiChartVersion persisted = repositoryCall(() ->
                        chartRepository.findPinnedAggregate(
                        trusted.appId(), published.versionId()))
                        .filter(candidate -> publishedMatches(candidate, published))
                        .orElseThrow(() -> new BiRepositoryConflictException(
                                "ChartVersion", published.versionId(), "reload published"));
                return new ChartPublishResult(persisted, archivedVersionId);
            });
            metrics.recordPublish(BiResourceType.CHART, BiMetrics.PublishOutcome.SUCCESS);
            return result.version();
        } catch (BiRuntimeException exception) {
            metrics.recordPublish(BiResourceType.CHART, publishOutcome(exception));
            throw exception;
        } catch (BiRepositoryConflictException exception) {
            metrics.recordPublish(BiResourceType.CHART, BiMetrics.PublishOutcome.CONFLICT);
            throw versionConflict();
        }
    }

    public void discardDraft(SecurityContext context, DiscardDraftCommand command) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        inTransaction(() -> {
            BiChartVersion locked = lockDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            if (!repositoryCall(() -> chartRepository.discardDraft(
                    trusted.appId(), locked.versionId(), locked.versionNo()))) {
                throw versionConflict();
            }
            return null;
        });
    }

    private Resolved resolveCommands(
            Long appId,
            Long datasetVersionId,
            List<DimensionBindingCommand> dimensionCommands,
            List<MetricBindingCommand> metricCommands
    ) {
        Long datasetId = lockReviewedDataset(appId, datasetVersionId).stable().id();
        // Resolve the reviewed versions, then lock stable parents in publication order.
        // The command, not database result order, determines the saved column order.
        List<Long> dimensionVersionIds = dimensionCommands.stream()
                .map(DimensionBindingCommand::dimensionVersionId).distinct().toList();
        List<BiDimensionVersion> dimensions = repositoryCall(() ->
                semanticRepository.findPinnedDimensions(appId, dimensionVersionIds));
        if (!dimensions.stream().map(BiDimensionVersion::versionId).collect(Collectors.toSet())
                .containsAll(dimensionVersionIds)) {
            throw dependencyChanged();
        }
        List<Long> dimensionIds = dimensions.stream()
                .map(BiDimensionVersion::dimensionId).distinct().sorted().toList();
        Map<Long, BiDimension> stableDimensions = repositoryCall(() ->
                semanticRepository.lockDimensions(appId, dimensionIds)).stream()
                .collect(Collectors.toMap(BiDimension::id, value -> value));
        for (BiDimensionVersion version : dimensions) {
            BiDimension stable = stableDimensions.get(version.dimensionId());
            if (stable == null || !stable.enabled() || !version.versionId().equals(stable.currentPublishedVersionId())
                    || !appId.equals(stable.appId()) || !appId.equals(version.appId())
                    || version.status() != BiVersionStatus.PUBLISHED || !datasetId.equals(stable.datasetId())
                    || !datasetId.equals(version.datasetId()) || !datasetVersionId.equals(version.datasetVersionId())) {
                throw dependencyChanged();
            }
        }
        List<Long> metricVersionIds = metricCommands.stream()
                .map(MetricBindingCommand::metricVersionId).distinct().toList();
        List<BiMetricVersion> metrics = repositoryCall(() ->
                semanticRepository.findPinnedMetrics(appId, metricVersionIds));
        if (!metrics.stream().map(BiMetricVersion::versionId).collect(Collectors.toSet()).containsAll(metricVersionIds)) {
            throw dependencyChanged();
        }
        List<Long> metricIds = metrics.stream().map(BiMetricVersion::metricId).distinct().sorted().toList();
        Map<Long, BiMetric> stableMetrics = repositoryCall(() ->
                semanticRepository.lockMetrics(appId, metricIds)).stream()
                .collect(Collectors.toMap(BiMetric::id, value -> value));
        for (BiMetricVersion version : metrics) {
            BiMetric stable = stableMetrics.get(version.metricId());
            if (stable == null || !stable.enabled() || !version.versionId().equals(stable.currentPublishedVersionId())
                    || !appId.equals(stable.appId()) || !appId.equals(version.appId())
                    || version.status() != BiVersionStatus.PUBLISHED || !datasetId.equals(stable.datasetId())
                    || !datasetId.equals(version.datasetId()) || !datasetVersionId.equals(version.datasetVersionId())) {
                throw dependencyChanged();
            }
        }
        List<BiChartDimensionBinding> dimensionBindings = new ArrayList<>();
        for (int index = 0; index < dimensionCommands.size(); index++) {
            DimensionBindingCommand command = dimensionCommands.get(index);
            dimensionBindings.add(new BiChartDimensionBinding(command.dimensionVersionId(),
                    command.role(), index, command.timeGranularity()));
        }
        List<BiChartMetricBinding> metricBindings = new ArrayList<>();
        for (int index = 0; index < metricCommands.size(); index++) {
            MetricBindingCommand command = metricCommands.get(index);
            metricBindings.add(new BiChartMetricBinding(command.metricVersionId(), command.role(), index));
        }
        return new Resolved(datasetVersionId, dimensionBindings, metricBindings);
    }

    private DatasetDependency lockReviewedDataset(Long appId, Long datasetVersionId) {
        BiDatasetVersion version = repositoryCall(() -> datasetRepository.findPinnedAggregate(appId, datasetVersionId))
                .orElseThrow(BiChartApplicationService::datasetChanged);
        DatasetDependency dataset = lockCurrentDataset(appId, version.datasetId());
        if (!dataset.version().versionId().equals(datasetVersionId)) {
            throw datasetChanged();
        }
        return dataset;
    }

    private BiChartDependencies lockCurrentClosure(
            Long appId,
            BiChartVersion chart,
            LockChart ignored
    ) {
        DatasetDependency dataset = lockReviewedDataset(appId, chart.datasetVersionId());
        List<BiChartDimensionDependency> dimensions = lockedDimensions(appId, chart);
        List<BiChartMetricDependency> metrics = lockedMetrics(appId, chart);
        return new BiChartDependencies(dataset.stable(), dataset.version(), dimensions, metrics);
    }

    private List<BiChartDimensionDependency> lockedDimensions(
            Long appId,
            BiChartVersion chart
    ) {
        Map<Long, Long> stableByVersion = new LinkedHashMap<>();
        for (BiChartDimensionBinding binding : chart.dimensionBindings()) {
            BiDimensionVersion version = repositoryCall(() ->
                    semanticRepository.findPinnedDimension(
                            appId, binding.dimensionVersionId()))
                    .orElseThrow(BiChartApplicationService::dependencyChanged);
            stableByVersion.put(binding.dimensionVersionId(), version.dimensionId());
        }
        Map<Long, BiDimension> locked = new LinkedHashMap<>();
        stableByVersion.values().stream().distinct().sorted().forEach(id -> locked.put(
                id, repositoryCall(() -> semanticRepository.lockDimension(appId, id))
                        .orElseThrow(BiChartApplicationService::dependencyChanged)));
        List<BiChartDimensionDependency> values = new ArrayList<>();
        for (BiChartDimensionBinding binding : chart.dimensionBindings()) {
            BiDimensionVersion version = repositoryCall(() ->
                    semanticRepository.findPinnedDimension(
                            appId, binding.dimensionVersionId()))
                    .orElseThrow(BiChartApplicationService::dependencyChanged);
            values.add(new BiChartDimensionDependency(locked.get(version.dimensionId()), version));
        }
        return values;
    }

    private List<BiChartMetricDependency> lockedMetrics(Long appId, BiChartVersion chart) {
        Map<Long, Long> stableByVersion = new LinkedHashMap<>();
        for (BiChartMetricBinding binding : chart.metricBindings()) {
            BiMetricVersion version = repositoryCall(() -> semanticRepository.findPinnedMetric(
                    appId, binding.metricVersionId())).orElseThrow(
                            BiChartApplicationService::dependencyChanged);
            stableByVersion.put(binding.metricVersionId(), version.metricId());
        }
        Map<Long, BiMetric> locked = new LinkedHashMap<>();
        stableByVersion.values().stream().distinct().sorted().forEach(id -> locked.put(
                id, repositoryCall(() -> semanticRepository.lockMetric(appId, id))
                        .orElseThrow(BiChartApplicationService::dependencyChanged)));
        List<BiChartMetricDependency> values = new ArrayList<>();
        for (BiChartMetricBinding binding : chart.metricBindings()) {
            BiMetricVersion version = repositoryCall(() -> semanticRepository.findPinnedMetric(
                    appId, binding.metricVersionId())).orElseThrow(
                            BiChartApplicationService::dependencyChanged);
            values.add(new BiChartMetricDependency(locked.get(version.metricId()), version));
        }
        return values;
    }

    private DatasetDependency lockCurrentDataset(Long appId, Long datasetId) {
        BiDataset stable = repositoryCall(() -> datasetRepository.lock(appId, datasetId))
                .orElseThrow(BiChartApplicationService::datasetChanged);
        if (!stable.enabled() || stable.currentPublishedVersionId() == null) {
            throw datasetChanged();
        }
        BiDatasetVersion version = repositoryCall(() -> datasetRepository.findPinnedAggregate(
                appId, stable.currentPublishedVersionId()))
                .filter(value -> value.status() == BiVersionStatus.PUBLISHED)
                .filter(value -> value.datasetId().equals(stable.id()))
                .orElseThrow(BiChartApplicationService::datasetChanged);
        return new DatasetDependency(stable, version);
    }

    private BiChart requireChart(Long appId, Long chartId) {
        return repositoryCall(() -> chartRepository.find(appId, chartId))
                .orElseThrow(BiChartApplicationService::notFound);
    }

    private BiChartVersion exactPublished(Long appId, BiChart stable) {
        if (stable.currentPublishedVersionId() == null) {
            throw noPublishedVersion();
        }
        return repositoryCall(() -> chartRepository.findPinnedAggregate(
                appId, stable.currentPublishedVersionId()))
                .filter(value -> value.chartId().equals(stable.id()))
                .filter(value -> value.status() == BiVersionStatus.PUBLISHED)
                .orElseThrow(BiChartApplicationService::noPublishedVersion);
    }

    private BiChartVersion requireDraftSnapshot(
            Long appId,
            Long versionId,
            long expectedVersionNo
    ) {
        BiChartVersion version = repositoryCall(() -> chartRepository.findPinnedAggregate(
                appId, versionId)).filter(value -> value.status() == BiVersionStatus.DRAFT)
                .orElseThrow(BiChartApplicationService::notFound);
        if (version.versionNo() != expectedVersionNo) {
            throw versionConflict();
        }
        return version;
    }

    private BiChartVersion lockDraft(Long appId, Long versionId, long expectedVersionNo) {
        BiChartVersion version = repositoryCall(() -> chartRepository.lockDraftAggregate(
                appId, versionId)).orElseThrow(BiChartApplicationService::notFound);
        if (version.versionNo() != expectedVersionNo) {
            throw versionConflict();
        }
        return version;
    }

    private static void requirePersistedValidation(BiChartVersion draft) {
        if (draft.validation() == null || !draft.validation().valid()
                || !draft.contentDigest().equals(draft.validation().validatedDigest())) {
            throw configurationInvalid();
        }
    }

    private static void requireValid(BiValidationResult validation) {
        if (!validation.valid()) {
            boolean dataset = validation.issues().stream().anyMatch(issue ->
                    "BI_CHART_DATASET_CHANGED".equals(issue.code()));
            if (dataset) {
                throw datasetChanged();
            }
            boolean dependency = validation.issues().stream().anyMatch(issue ->
                    "BI_CHART_DEPENDENCY_CHANGED".equals(issue.code()));
            if (dependency) {
                throw dependencyChanged();
            }
            throw configurationInvalid();
        }
    }

    private static boolean publishedMatches(
            BiChartVersion candidate,
            BiChartVersion expected
    ) {
        return candidate.status() == BiVersionStatus.PUBLISHED
                && candidate.versionId().equals(expected.versionId())
                && candidate.appId().equals(expected.appId())
                && candidate.chartId().equals(expected.chartId())
                && candidate.revisionNo() == expected.revisionNo()
                && candidate.versionNo() == expected.versionNo() + 1L
                && candidate.datasetVersionId().equals(expected.datasetVersionId())
                && candidate.chartType() == expected.chartType()
                && candidate.dimensionBindings().equals(expected.dimensionBindings())
                && candidate.metricBindings().equals(expected.metricBindings())
                && Objects.equals(candidate.sort(), expected.sort())
                && Objects.equals(candidate.topN(), expected.topN())
                && candidate.style().equals(expected.style())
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
            throw versionConflict();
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
            throw versionConflict();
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
            return versionConflict();
        }
        if (failure instanceof DataIntegrityViolationException exception) {
            return preserveIntegrity ? exception : versionConflict();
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
            throw versionConflict();
        } catch (DataAccessException exception) {
            throw persistenceUnavailable();
        } catch (RuntimeException exception) {
            throw persistenceUnavailable();
        }
    }

    private void repositoryRunPreservingIntegrity(Runnable action) {
        try {
            action.run();
        } catch (BiRuntimeException | DataIntegrityViolationException exception) {
            throw exception;
        } catch (BiRepositoryConflictException exception) {
            throw versionConflict();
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
        return new BiRuntimeException("BI_CONFLICT", "BI conflict");
    }

    private static BiRuntimeException versionConflict() {
        return new BiRuntimeException("BI_VERSION_CONFLICT", "BI version conflict");
    }

    private static BiRuntimeException datasetChanged() {
        return new BiRuntimeException(
                "BI_CHART_DATASET_CHANGED", "Chart Dataset dependency changed");
    }

    private static BiRuntimeException dependencyChanged() {
        return new BiRuntimeException(
                "BI_CHART_DEPENDENCY_CHANGED", "Chart dependency changed");
    }

    private static BiRuntimeException configurationInvalid() {
        return new BiRuntimeException(
                "BI_CONFIGURATION_INVALID", "Chart configuration is invalid");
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

    public record CreateCommand(
            String code,
            String name,
            String description,
            Long datasetVersionId,
            BiChartType chartType,
            List<DimensionBindingCommand> dimensions,
            List<MetricBindingCommand> metrics,
            BiChartSort sort,
            Integer topN,
            BiChartStyle style
    ) {
        public CreateCommand {
            BiChart.requireMetadata(name, description);
            if (datasetVersionId == null || datasetVersionId <= 0) {
                throw new IllegalArgumentException("datasetVersionId must be positive");
            }
            Objects.requireNonNull(chartType, "chartType");
            dimensions = List.copyOf(Objects.requireNonNull(dimensions, "dimensions"));
            metrics = List.copyOf(Objects.requireNonNull(metrics, "metrics"));
            Objects.requireNonNull(style, "style");
            BiChart.create(1L, 1L, code, name, description, 1L, Instant.EPOCH);
        }
    }

    public record DimensionBindingCommand(
            Long dimensionVersionId,
            BiChartDimensionRole role,
            TimeGranularity timeGranularity
    ) {
        public DimensionBindingCommand {
            if (dimensionVersionId == null || dimensionVersionId <= 0) {
                throw new IllegalArgumentException("dimensionVersionId must be positive");
            }
            Objects.requireNonNull(role, "role");
        }
    }

    public record MetricBindingCommand(Long metricVersionId, BiChartMetricRole role) {
        public MetricBindingCommand {
            if (metricVersionId == null || metricVersionId <= 0) {
                throw new IllegalArgumentException("metricVersionId must be positive");
            }
            Objects.requireNonNull(role, "role");
        }
    }

    public record UpdateMetadataCommand(
            Long chartId,
            String name,
            String description,
            long expectedVersionNo
    ) {
        public UpdateMetadataCommand {
            BiChart.requireMetadata(name, description);
        }
    }

    public record UpdateDraftCommand(
            Long versionId,
            long expectedVersionNo,
            Long datasetVersionId,
            BiChartType chartType,
            List<DimensionBindingCommand> dimensions,
            List<MetricBindingCommand> metrics,
            BiChartSort sort,
            Integer topN,
            BiChartStyle style
    ) {
        public UpdateDraftCommand {
            if (datasetVersionId == null || datasetVersionId <= 0) {
                throw new IllegalArgumentException("datasetVersionId must be positive");
            }
            Objects.requireNonNull(chartType, "chartType");
            dimensions = List.copyOf(Objects.requireNonNull(dimensions, "dimensions"));
            metrics = List.copyOf(Objects.requireNonNull(metrics, "metrics"));
            Objects.requireNonNull(style, "style");
        }
    }

    public record ValidateCommand(Long versionId, long expectedVersionNo) {
    }

    public record PreviewCommand(
            Long versionId,
            long expectedVersionNo,
            List<BiDimensionFilter> filters,
            BiDatasetQueryResult result
    ) {
        public PreviewCommand {
            filters = List.copyOf(Objects.requireNonNull(filters, "filters"));
            Objects.requireNonNull(result, "result");
        }
    }

    public record PublishCommand(
            Long versionId,
            long expectedVersionNo,
            long expectedChartVersionNo
    ) {
    }

    public record DiscardDraftCommand(Long versionId, long expectedVersionNo) {
    }

    public record ChartCreation(BiChart chart, BiChartVersion draft) {
        public ChartCreation {
            Objects.requireNonNull(chart, "chart");
            Objects.requireNonNull(draft, "draft");
        }
    }

    public record ChartPage(List<BiChart> items, long total) {
        public ChartPage {
            items = List.copyOf(Objects.requireNonNull(items, "items"));
            if (total < 0) {
                throw new IllegalArgumentException("total must not be negative");
            }
        }
    }

    private record DatasetDependency(BiDataset stable, BiDatasetVersion version) {
    }

    private record Resolved(
            Long datasetVersionId,
            List<BiChartDimensionBinding> dimensions,
            List<BiChartMetricBinding> metrics
    ) {
    }

    private record ChartPublishResult(BiChartVersion version, Long archivedVersionId) {
    }

    private record DraftCreation<T>(T version, boolean created) {
    }

    private record Trusted(Long appId, Long actorId) {
    }

    private enum LockChart { NONE }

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
