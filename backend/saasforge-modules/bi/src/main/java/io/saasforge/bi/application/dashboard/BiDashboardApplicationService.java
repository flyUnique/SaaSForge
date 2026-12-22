package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.common.BiDependencySelection;

import io.saasforge.bi.application.chart.BiChartDependencies;
import io.saasforge.bi.application.chart.BiChartDimensionDependency;
import io.saasforge.bi.application.chart.BiChartMetricDependency;
import io.saasforge.bi.application.common.BiPostgresqlStorageTime;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiResourceType;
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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Application-owned lifecycle for immutable Dashboard definitions. */
public final class BiDashboardApplicationService {

    private final BiDashboardRepository dashboardRepository;
    private final BiChartRepository chartRepository;
    private final BiDatasetRepository datasetRepository;
    private final BiSemanticRepository semanticRepository;
    private final BiDashboardValidator validator;
    private final Clock clock;
    private final LongSupplier ids;
    private final TransactionOperations transactions;
    private final BiMetrics metrics;

    public BiDashboardApplicationService(
            BiDashboardRepository dashboardRepository,
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDashboardValidator validator,
            Clock clock,
            LongSupplier ids,
            TransactionOperations transactions,
            BiMetrics metrics
    ) {
        this.dashboardRepository = Objects.requireNonNull(
                dashboardRepository, "dashboardRepository");
        this.chartRepository = Objects.requireNonNull(chartRepository, "chartRepository");
        this.datasetRepository = Objects.requireNonNull(
                datasetRepository, "datasetRepository");
        this.semanticRepository = Objects.requireNonNull(
                semanticRepository, "semanticRepository");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public DashboardPage page(
            SecurityContext context,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus,
            int offset,
            int limit
    ) {
        Trusted trusted = trusted(context, "bi:dashboard:read");
        long total = repositoryCall(() ->
                dashboardRepository.count(trusted.appId(), keyword, enabled, versionStatus));
        List<BiDashboard> items = repositoryCall(() ->
                dashboardRepository.list(
                        trusted.appId(), keyword, enabled, versionStatus, offset, limit));
        return new DashboardPage(items, total);
    }

    public BiDashboard get(SecurityContext context, Long dashboardId) {
        Trusted trusted = trusted(context, "bi:dashboard:read");
        return repositoryCall(() -> dashboardRepository.find(trusted.appId(), dashboardId))
                .orElseThrow(BiDashboardApplicationService::notFound);
    }

    public BiDashboardVersion getVersion(SecurityContext context, Long versionId) {
        Trusted trusted = trusted(context, "bi:dashboard:read");
        return repositoryCall(() -> dashboardRepository.findPinnedAggregate(
                trusted.appId(), versionId)).orElseThrow(BiDashboardApplicationService::notFound);
    }

    public DashboardCreation create(SecurityContext context, CreateCommand command) {
        Trusted trusted = trusted(context, "bi:dashboard:write");
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        BiDashboard stable = BiDashboard.create(
                nextId(), trusted.appId(), command.code(), command.name(),
                command.description(), trusted.actorId(), now);
        DashboardCreation created;
        try {
            created = inTransactionPreservingIntegrity(() -> {
                BiDashboardDependencies dependencies = resolveCurrentDependencies(
                        trusted.appId(), command.widgets());
                BiDashboardVersion draft = BiDashboardVersion.draft(
                        nextId(), trusted.appId(), stable.id(), 1, command.title(),
                        command.subtitle(), command.versionDescription(),
                        command.viewPermissionCode(), command.rendererSpec(),
                        command.layout(), command.widgets(), command.filters(),
                        command.filterBindings(), trusted.actorId(), now);
                requireValid(validator.validate(stable, draft, dependencies, BiDependencySelection.CURRENT));
                repositoryRunPreservingIntegrity(() -> dashboardRepository.insert(stable));
                repositoryRunPreservingIntegrity(() ->
                        dashboardRepository.insertDraftAggregate(draft));
                return new DashboardCreation(stable, draft);
            });
        } catch (DataIntegrityViolationException exception) {
            throw conflict();
        }
        return created;
    }

    public void updateMetadata(SecurityContext context, UpdateMetadataCommand command) {
        Trusted trusted = trusted(context, "bi:dashboard:write");
        Objects.requireNonNull(command, "command");
        inTransaction(() -> {
            requireDashboard(trusted.appId(), command.dashboardId());
            if (!repositoryCall(() -> dashboardRepository.updateDashboardMetadata(
                    trusted.appId(), command.dashboardId(), command.name(),
                    command.description(), trusted.actorId(), clock.instant(),
                    command.expectedVersionNo()))) {
                throw versionConflict();
            }
            return null;
        });
    }

    public BiDashboardVersion createDraft(SecurityContext context, Long dashboardId) {
        Trusted trusted = trusted(context, "bi:dashboard:write");
        Optional<BiDashboardVersion> existingDraft = inTransactionPreservingIntegrity(() ->
                repositoryCall(() -> dashboardRepository.findDraftAggregate(
                        trusted.appId(), dashboardId)));
        if (existingDraft.isPresent()) {
            return existingDraft.get();
        }
        BiDashboardVersion createdDraft;
        try {
            createdDraft = inTransactionPreservingIntegrity(() -> {
                BiDashboard stable = repositoryCall(() -> dashboardRepository.lock(
                        trusted.appId(), dashboardId)).orElseThrow(
                                BiDashboardApplicationService::notFound);
                BiDashboardVersion published = exactPublished(trusted.appId(), stable);
                BiDashboardVersion draft = published.cloneDraft(
                        nextId(), published.revisionNo() + 1, trusted.actorId(),
                        clock.instant());
                repositoryRunPreservingIntegrity(() ->
                        dashboardRepository.insertDraftAggregate(draft));
                return draft;
            });
        } catch (DataIntegrityViolationException exception) {
            Optional<BiDashboardVersion> racedDraft = inTransactionPreservingIntegrity(() ->
                    repositoryCall(() -> dashboardRepository.findDraftAggregate(
                            trusted.appId(), dashboardId)));
            if (racedDraft.isPresent()) {
                return racedDraft.get();
            }
            throw conflict();
        }
        return createdDraft;
    }

    public BiDashboardVersion updateDraft(SecurityContext context, UpdateDraftCommand command) {
        Trusted trusted = trusted(context, "bi:dashboard:write");
        Objects.requireNonNull(command, "command");
        BiDashboardVersion snapshot = requireDraftSnapshot(
                trusted.appId(), command.versionId(), command.expectedVersionNo());
        BiDashboardVersion edited = inTransaction(() -> {
            BiDashboardVersion locked = lockDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            if (!locked.dashboardId().equals(snapshot.dashboardId())) {
                throw versionConflict();
            }
            BiDashboardDependencies dependencies = resolveCurrentDependencies(
                    trusted.appId(), command.widgets());
            BiDashboardVersion updated = locked.edit(
                    command.title(), command.subtitle(), command.description(),
                    command.viewPermissionCode(), command.rendererSpec(), command.layout(),
                    command.widgets(), command.filters(), command.filterBindings(),
                    trusted.actorId(), clock.instant());
            requireValid(validator.validate(
                    requireDashboard(trusted.appId(), locked.dashboardId()),
                    updated, dependencies, BiDependencySelection.CURRENT));
            if (!repositoryCall(() -> dashboardRepository.replaceDraftAggregate(
                    updated, locked.versionNo()))) {
                throw versionConflict();
            }
            return updated;
        });
        return edited;
    }

    public BiValidationResult validate(SecurityContext context, ValidateCommand command) {
        Trusted trusted = trusted(context, "bi:dashboard:write");
        Objects.requireNonNull(command, "command");
        BiDashboardVersion snapshot = requireDraftSnapshot(
                trusted.appId(), command.versionId(), command.expectedVersionNo());
        BiValidationResult validation = inTransaction(() -> {
            BiDashboardDependencies dependencies = resolveCurrentDependencies(
                    trusted.appId(), snapshot.widgets());
            BiDashboard stable = repositoryCall(() -> dashboardRepository.lock(
                    trusted.appId(), snapshot.dashboardId())).orElseThrow(
                            BiDashboardApplicationService::notFound);
            BiDashboardVersion locked = lockDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            BiValidationResult result = validator.validate(
                    stable, locked, dependencies, BiDependencySelection.CURRENT);
            if (!repositoryCall(() -> dashboardRepository.saveValidation(
                    trusted.appId(), locked.versionId(), result, trusted.actorId(), clock.instant(),
                    locked.versionNo()))) {
                throw versionConflict();
            }
            return result;
        });
        metrics.recordValidation(BiResourceType.DASHBOARD, validation.valid()
                ? BiMetrics.ValidationOutcome.VALID : BiMetrics.ValidationOutcome.INVALID);
        return validation;
    }

    public DashboardPreview managementPreview(SecurityContext context, PreviewCommand command) {
        Trusted trusted = trusted(context, "bi:dashboard:write");
        Objects.requireNonNull(command, "command");
        BiDashboardVersion draft = requireDraftSnapshot(
                trusted.appId(), command.versionId(), command.expectedVersionNo());
        return inTransaction(() -> {
            BiDashboardDependencies dependencies = resolveCurrentDependencies(
                    trusted.appId(), draft.widgets());
            BiDashboard stable = repositoryCall(() -> dashboardRepository.lock(
                    trusted.appId(), draft.dashboardId())).orElseThrow(
                            BiDashboardApplicationService::notFound);
            BiDashboardVersion locked = lockDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            BiValidationResult validation = validator.validate(stable, locked, dependencies, BiDependencySelection.CURRENT);
            return new DashboardPreview(locked, validation);
        });
    }

    public BiDashboardVersion publish(SecurityContext context, PublishCommand command) {
        Trusted trusted = trusted(context, "bi:dashboard:read", "bi:dashboard:publish");
        Objects.requireNonNull(command, "command");
        BiDashboardVersion snapshot = requireDraftSnapshot(
                trusted.appId(), command.versionId(), command.expectedVersionNo());
        try {
            DashboardPublishResult result = inTransaction(() -> {
                BiDashboardDependencies dependencies = resolveCurrentDependencies(
                        trusted.appId(), snapshot.widgets());
                BiDashboard stable = repositoryCall(() -> dashboardRepository.lock(
                        trusted.appId(), snapshot.dashboardId())).orElseThrow(
                                BiDashboardApplicationService::notFound);
                if (stable.versionNo() != command.expectedDashboardVersionNo()) {
                    throw versionConflict();
                }
                BiDashboardVersion locked = lockDraft(
                        trusted.appId(), command.versionId(), command.expectedVersionNo());
                requirePersistedValidation(locked);
                requireValid(validator.validate(stable, locked, dependencies, BiDependencySelection.CURRENT));
                Long archivedVersionId = stable.currentPublishedVersionId();
                BiDashboardVersion nextPublished = locked.publish(
                        trusted.actorId(), clock.instant());
                if (!repositoryCall(() -> dashboardRepository.publish(
                        trusted.appId(), stable.id(), nextPublished,
                        archivedVersionId, stable.versionNo()))) {
                    throw versionConflict();
                }
                BiDashboardVersion persisted = repositoryCall(() ->
                        dashboardRepository.findPinnedAggregate(
                        trusted.appId(), nextPublished.versionId()))
                        .filter(candidate -> publishedMatches(candidate, nextPublished))
                        .orElseThrow(() -> new BiRepositoryConflictException(
                                "Dashboard", nextPublished.versionId(), "reload published"));
                return new DashboardPublishResult(persisted, archivedVersionId);
            });
            metrics.recordPublish(BiResourceType.DASHBOARD, BiMetrics.PublishOutcome.SUCCESS);
            return result.version();
        } catch (BiRepositoryConflictException exception) {
            metrics.recordPublish(BiResourceType.DASHBOARD, BiMetrics.PublishOutcome.CONFLICT);
            throw versionConflict();
        } catch (BiRuntimeException exception) {
            metrics.recordPublish(BiResourceType.DASHBOARD, publishOutcome(exception));
            throw exception;
        }
    }

    public void discardDraft(SecurityContext context, DiscardDraftCommand command) {
        Trusted trusted = trusted(context, "bi:dashboard:write");
        Objects.requireNonNull(command, "command");
        inTransaction(() -> {
            BiDashboardVersion locked = lockDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            if (!repositoryCall(() -> dashboardRepository.discardDraft(
                    trusted.appId(), locked.versionId(), locked.versionNo()))) {
                throw versionConflict();
            }
            return null;
        });
    }

    public void enable(SecurityContext context, Long dashboardId, long expectedVersionNo) {
        Trusted trusted = trusted(context, "bi:dashboard:publish");
        BiDashboard snapshot = requireDashboard(trusted.appId(), dashboardId);
        inTransaction(() -> {
            BiDashboard stable = repositoryCall(() -> dashboardRepository.lock(
                    trusted.appId(), dashboardId)).orElseThrow(
                            BiDashboardApplicationService::notFound);
            if (stable.versionNo() != expectedVersionNo
                    || !Objects.equals(stable.currentPublishedVersionId(),
                    snapshot.currentPublishedVersionId())) {
                throw versionConflict();
            }
            BiDashboardVersion current = exactPublished(trusted.appId(), stable);
            BiDashboardDependencies dependencies = resolveCurrentDependencies(
                    trusted.appId(), current.widgets());
            requireValid(validator.validate(stable, current, dependencies, BiDependencySelection.CURRENT));
            if (!repositoryCall(() -> dashboardRepository.updateDashboardEnabled(
                    trusted.appId(), dashboardId, true, trusted.actorId(), clock.instant(),
                    expectedVersionNo))) {
                throw versionConflict();
            }
            return null;
        });
    }

    public void disable(SecurityContext context, Long dashboardId, long expectedVersionNo) {
        Trusted trusted = trusted(context, "bi:dashboard:publish");
        inTransaction(() -> {
            BiDashboard stable = requireDashboard(trusted.appId(), dashboardId);
            if (stable.versionNo() != expectedVersionNo
                    || !repositoryCall(() -> dashboardRepository.updateDashboardEnabled(
                    trusted.appId(), dashboardId, false, trusted.actorId(), clock.instant(),
                    expectedVersionNo))) {
                throw versionConflict();
            }
            return null;
        });
    }

    public void updateNavigation(SecurityContext context, NavigationCommand command) {
        Trusted trusted = trusted(context, "bi:dashboard:publish");
        Objects.requireNonNull(command, "command");
        inTransaction(() -> {
            BiDashboard stable = requireDashboard(trusted.appId(), command.dashboardId());
            if (!stable.enabled() || stable.currentPublishedVersionId() == null) {
                throw configurationInvalid();
            }
            if (!repositoryCall(() -> dashboardRepository.updateNavigation(
                    trusted.appId(), command.dashboardId(), command.isDefault(),
                    command.displayOrder(), trusted.actorId(), clock.instant(),
                    command.expectedVersionNo()))) {
                throw versionConflict();
            }
            return null;
        });
    }

    private BiDashboardDependencies resolveCurrentDependencies(
            Long appId,
            List<BiDashboardWidget> widgets
    ) {
        Map<Long, BiChartVersion> chartVersions = new LinkedHashMap<>();
        widgets.stream().map(BiDashboardWidget::chartVersionId).distinct().sorted()
                .forEach(versionId -> chartVersions.put(versionId, repositoryCall(() ->
                        chartRepository.findPinnedAggregate(appId, versionId))
                        .orElseThrow(BiDashboardApplicationService::dependencyChanged)));

        Map<Long, BiDatasetVersion> datasetVersions = new LinkedHashMap<>();
        chartVersions.values().stream().map(BiChartVersion::datasetVersionId).distinct().sorted()
                .forEach(versionId -> datasetVersions.put(versionId, repositoryCall(() ->
                        datasetRepository.findPinnedAggregate(appId, versionId))
                        .orElseThrow(BiDashboardApplicationService::dependencyChanged)));
        Map<Long, BiDataset> datasets = new LinkedHashMap<>();
        datasetVersions.values().stream().map(BiDatasetVersion::datasetId).distinct().sorted()
                .forEach(datasetId -> datasets.put(datasetId, repositoryCall(() ->
                        datasetRepository.lock(appId, datasetId))
                        .orElseThrow(BiDashboardApplicationService::dependencyChanged)));

        Map<Long, BiDimensionVersion> dimensionVersions = new LinkedHashMap<>();
        chartVersions.values().stream()
                .flatMap(chart -> chart.dimensionBindings().stream())
                .map(binding -> binding.dimensionVersionId()).distinct().sorted()
                .forEach(versionId -> dimensionVersions.put(versionId, repositoryCall(() ->
                        semanticRepository.findPinnedDimension(appId, versionId))
                        .orElseThrow(BiDashboardApplicationService::dependencyChanged)));
        Map<Long, BiDimension> dimensions = new LinkedHashMap<>();
        dimensionVersions.values().stream().map(BiDimensionVersion::dimensionId)
                .distinct().sorted().forEach(dimensionId -> dimensions.put(
                        dimensionId, repositoryCall(() -> semanticRepository.lockDimension(
                                appId, dimensionId)).orElseThrow(
                                        BiDashboardApplicationService::dependencyChanged)));

        Map<Long, BiMetricVersion> metricVersions = new LinkedHashMap<>();
        chartVersions.values().stream()
                .flatMap(chart -> chart.metricBindings().stream())
                .map(binding -> binding.metricVersionId()).distinct().sorted()
                .forEach(versionId -> metricVersions.put(versionId, repositoryCall(() ->
                        semanticRepository.findPinnedMetric(appId, versionId))
                        .orElseThrow(BiDashboardApplicationService::dependencyChanged)));
        Map<Long, BiMetric> metrics = new LinkedHashMap<>();
        metricVersions.values().stream().map(BiMetricVersion::metricId)
                .distinct().sorted().forEach(metricId -> metrics.put(
                        metricId, repositoryCall(() -> semanticRepository.lockMetric(
                                appId, metricId)).orElseThrow(
                                        BiDashboardApplicationService::dependencyChanged)));

        Map<Long, BiChart> charts = new LinkedHashMap<>();
        chartVersions.values().stream().map(BiChartVersion::chartId).distinct().sorted()
                .forEach(chartId -> charts.put(chartId, repositoryCall(() ->
                        chartRepository.lock(appId, chartId))
                        .orElseThrow(BiDashboardApplicationService::dependencyChanged)));

        Map<Long, BiDashboardDependencies.BiDashboardChartDependency> values =
                new LinkedHashMap<>();
        chartVersions.forEach((versionId, chartVersion) -> {
            BiDatasetVersion datasetVersion = datasetVersions.get(chartVersion.datasetVersionId());
            BiDataset dataset = datasets.get(datasetVersion.datasetId());
            List<BiChartDimensionDependency> dimensionDependencies = chartVersion
                    .dimensionBindings().stream().map(binding -> {
                        BiDimensionVersion version = dimensionVersions.get(
                                binding.dimensionVersionId());
                        return new BiChartDimensionDependency(
                                dimensions.get(version.dimensionId()), version);
                    }).distinct().sorted(Comparator.comparing(value -> value.stable().id()))
                    .toList();
            List<BiChartMetricDependency> metricDependencies = chartVersion.metricBindings()
                    .stream().map(binding -> {
                        BiMetricVersion version = metricVersions.get(binding.metricVersionId());
                        return new BiChartMetricDependency(
                                metrics.get(version.metricId()), version);
                    }).distinct().sorted(Comparator.comparing(value -> value.stable().id()))
                    .toList();
            values.put(versionId, new BiDashboardDependencies.BiDashboardChartDependency(
                    charts.get(chartVersion.chartId()), chartVersion,
                    new BiChartDependencies(dataset, datasetVersion,
                            dimensionDependencies, metricDependencies)));
        });
        return new BiDashboardDependencies(List.copyOf(values.values()), 0);
    }

    private BiDashboard requireDashboard(Long appId, Long dashboardId) {
        return repositoryCall(() -> dashboardRepository.find(appId, dashboardId))
                .orElseThrow(BiDashboardApplicationService::notFound);
    }

    private BiDashboardVersion exactPublished(Long appId, BiDashboard stable) {
        if (stable.currentPublishedVersionId() == null) {
            throw noPublishedVersion();
        }
        return repositoryCall(() -> dashboardRepository.findPinnedAggregate(
                appId, stable.currentPublishedVersionId()))
                .filter(value -> value.dashboardId().equals(stable.id()))
                .filter(value -> value.status() == BiVersionStatus.PUBLISHED)
                .orElseThrow(BiDashboardApplicationService::noPublishedVersion);
    }

    private BiDashboardVersion requireDraftSnapshot(
            Long appId,
            Long versionId,
            long expectedVersionNo
    ) {
        BiDashboardVersion version = repositoryCall(() -> dashboardRepository.findPinnedAggregate(
                appId, versionId)).filter(value -> value.status() == BiVersionStatus.DRAFT)
                .orElseThrow(BiDashboardApplicationService::notFound);
        if (version.versionNo() != expectedVersionNo) {
            throw versionConflict();
        }
        return version;
    }

    private BiDashboardVersion lockDraft(
            Long appId,
            Long versionId,
            long expectedVersionNo
    ) {
        BiDashboardVersion version = repositoryCall(() -> dashboardRepository.lockDraftAggregate(
                appId, versionId)).orElseThrow(BiDashboardApplicationService::notFound);
        if (version.versionNo() != expectedVersionNo) {
            throw versionConflict();
        }
        return version;
    }

    private static void requirePersistedValidation(BiDashboardVersion draft) {
        if (draft.validation() == null || !draft.validation().valid()
                || !draft.contentDigest().equals(draft.validation().validatedDigest())) {
            throw configurationInvalid();
        }
    }

    private static void requireValid(BiValidationResult validation) {
        if (!validation.valid()) {
            boolean dependency = validation.issues().stream().anyMatch(issue ->
                    "BI_DASHBOARD_DEPENDENCY_CHANGED".equals(issue.code()));
            if (dependency) {
                throw dependencyChanged();
            }
            throw configurationInvalid();
        }
    }

    private static boolean publishedMatches(
            BiDashboardVersion candidate,
            BiDashboardVersion expected
    ) {
        return candidate.status() == BiVersionStatus.PUBLISHED
                && candidate.versionId().equals(expected.versionId())
                && candidate.appId().equals(expected.appId())
                && candidate.dashboardId().equals(expected.dashboardId())
                && candidate.revisionNo() == expected.revisionNo()
                && candidate.versionNo() == expected.versionNo() + 1L
                && candidate.title().equals(expected.title())
                && Objects.equals(candidate.subtitle(), expected.subtitle())
                && Objects.equals(candidate.description(), expected.description())
                && Objects.equals(candidate.viewPermissionCode(), expected.viewPermissionCode())
                && candidate.rendererSpec().equals(expected.rendererSpec())
                && candidate.gridColumns() == expected.gridColumns()
                && candidate.rowHeight() == expected.rowHeight()
                && candidate.gridGap() == expected.gridGap()
                && candidate.widgets().equals(expected.widgets())
                && candidate.filters().equals(expected.filters())
                && candidate.filterBindings().equals(expected.filterBindings())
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

    private static BiMetrics.PublishOutcome publishOutcome(BiRuntimeException exception) {
        return switch (exception.code()) {
            case "BI_VERSION_CONFLICT", "BI_CONFLICT" -> BiMetrics.PublishOutcome.CONFLICT;
            default -> BiMetrics.PublishOutcome.REJECTED;
        };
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
        return persistenceUnavailable();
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

    private Trusted trusted(SecurityContext context, String... permissions) {
        if (context == null || context.appId() == null || context.appId() <= 0
                || context.tenantContext() == null
                || !"ADMIN".equals(context.tenantContext().tenantType())
                || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0) {
            throw new BiRuntimeException(
                    "BI_CONTEXT_INVALID", "Trusted ADMIN BI context is required");
        }
        for (String permission : permissions) {
            if (!context.hasPermission(permission)) {
                throw new BiRuntimeException("BI_PERMISSION_DENIED", "BI permission denied");
            }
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
                "BI_NO_PUBLISHED_VERSION", "Dashboard has no published version to clone");
    }

    private static BiRuntimeException conflict() {
        return new BiRuntimeException("BI_CONFLICT", "BI conflict");
    }

    private static BiRuntimeException versionConflict() {
        return new BiRuntimeException("BI_VERSION_CONFLICT", "BI version conflict");
    }

    private static BiRuntimeException dependencyChanged() {
        return new BiRuntimeException(
                "BI_DASHBOARD_DEPENDENCY_CHANGED", "Dashboard dependency changed");
    }

    private static BiRuntimeException configurationInvalid() {
        return new BiRuntimeException(
                "BI_CONFIGURATION_INVALID", "Dashboard configuration is invalid");
    }

    private static BiRuntimeException persistenceUnavailable() {
        return new BiRuntimeException(
                "BI_PERSISTENCE_UNAVAILABLE", "BI persistence is unavailable");
    }

    public record CreateCommand(
            String code,
            String name,
            String description,
            String title,
            String subtitle,
            String versionDescription,
            String viewPermissionCode,
            BiDashboardRendererSpec rendererSpec,
            DashboardLayout layout,
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> filterBindings
    ) {
        public CreateCommand(
                String code,
                String name,
                String description,
                String title,
                String subtitle,
                String versionDescription,
                String viewPermissionCode,
                DashboardLayout layout,
                List<BiDashboardWidget> widgets,
                List<BiDashboardFilter> filters,
                List<BiDashboardFilterBinding> filterBindings
        ) {
            this(code, name, description, title, subtitle, versionDescription,
                    viewPermissionCode, BiDashboardRendererSpec.grid(), layout,
                    widgets, filters, filterBindings);
        }

        public CreateCommand {
            rendererSpec = rendererSpec == null ? BiDashboardRendererSpec.grid() : rendererSpec;
            BiDashboard.create(1L, 1L, code, name, description, 1L, Instant.EPOCH);
            BiDashboardVersion.draft(
                    1L, 1L, 1L, 1, title, subtitle, versionDescription,
                    viewPermissionCode, rendererSpec, layout, widgets, filters, filterBindings,
                    1L, Instant.EPOCH);
        }
    }

    public record UpdateMetadataCommand(
            Long dashboardId,
            String name,
            String description,
            long expectedVersionNo
    ) {
        public UpdateMetadataCommand {
            BiDashboard.create(1L, 1L, "DASHBOARD", name, description, 1L, Instant.EPOCH);
        }
    }

    public record UpdateDraftCommand(
            Long versionId,
            long expectedVersionNo,
            String title,
            String subtitle,
            String description,
            String viewPermissionCode,
            BiDashboardRendererSpec rendererSpec,
            DashboardLayout layout,
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> filterBindings
    ) {
        public UpdateDraftCommand(
                Long versionId,
                long expectedVersionNo,
                String title,
                String subtitle,
                String description,
                String viewPermissionCode,
                DashboardLayout layout,
                List<BiDashboardWidget> widgets,
                List<BiDashboardFilter> filters,
                List<BiDashboardFilterBinding> filterBindings
        ) {
            this(versionId, expectedVersionNo, title, subtitle, description,
                    viewPermissionCode, BiDashboardRendererSpec.grid(), layout,
                    widgets, filters, filterBindings);
        }

        public UpdateDraftCommand {
            rendererSpec = rendererSpec == null ? BiDashboardRendererSpec.grid() : rendererSpec;
            BiDashboardVersion.draft(
                    1L, 1L, 1L, 1, title, subtitle, description, viewPermissionCode,
                    rendererSpec, layout, widgets, filters, filterBindings,
                    1L, Instant.EPOCH);
        }
    }

    public record ValidateCommand(Long versionId, long expectedVersionNo) {
    }

    public record PreviewCommand(Long versionId, long expectedVersionNo) {
    }

    public record PublishCommand(
            Long versionId,
            long expectedVersionNo,
            long expectedDashboardVersionNo
    ) {
    }

    public record DiscardDraftCommand(Long versionId, long expectedVersionNo) {
    }

    public record NavigationCommand(
            Long dashboardId,
            boolean isDefault,
            int displayOrder,
            long expectedVersionNo
    ) {
        public NavigationCommand {
            if (displayOrder < 0) {
                throw new IllegalArgumentException("displayOrder must not be negative");
            }
        }
    }

    public record DashboardCreation(BiDashboard dashboard, BiDashboardVersion draft) {
        public DashboardCreation {
            Objects.requireNonNull(dashboard, "dashboard");
            Objects.requireNonNull(draft, "draft");
        }
    }

    public record DashboardPage(List<BiDashboard> items, long total) {
        public DashboardPage {
            items = List.copyOf(Objects.requireNonNull(items, "items"));
            if (total < 0) {
                throw new IllegalArgumentException("total must not be negative");
            }
        }
    }

    public record DashboardPreview(BiDashboardVersion definition, BiValidationResult validation) {
        public DashboardPreview {
            Objects.requireNonNull(definition, "definition");
            Objects.requireNonNull(validation, "validation");
        }
    }

    private record DashboardPublishResult(
            BiDashboardVersion version,
            Long archivedVersionId
    ) {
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
