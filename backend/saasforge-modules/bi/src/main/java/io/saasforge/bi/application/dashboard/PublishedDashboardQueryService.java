package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.chart.BiChartData;
import io.saasforge.bi.application.chart.BiChartResultException;
import io.saasforge.bi.application.chart.BiDimensionFilter;
import io.saasforge.bi.application.chart.BiResultShaper;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.NoopBiMetrics;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiRuntimeLog;
import io.saasforge.bi.application.port.BiRuntimeLogEntry;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public final class PublishedDashboardQueryService {

    private static final int MAX_CANDIDATE_DASHBOARDS = 100;
    private static final int MAX_VISIBLE_DASHBOARDS = 100;
    private static final int MAX_DATASET_CONCURRENCY = 4;
    private static final AtomicInteger DEFAULT_EXECUTOR_THREAD_ID = new AtomicInteger();
    private static final ExecutorService DEFAULT_DATASET_EXECUTOR =
            Executors.newFixedThreadPool(MAX_DATASET_CONCURRENCY, task -> {
                Thread thread = new Thread(task, "bi-dashboard-dataset-"
                        + DEFAULT_EXECUTOR_THREAD_ID.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            });

    private final BiDashboardRepository dashboardRepository;
    private final BiChartRepository chartRepository;
    private final BiDashboardQueryPlanner planner;
    private final BiDatasetLoader datasetLoader;
    private final BiPermissionCatalogPort permissionCatalog;
    private final BiRuntimeLog runtimeLog;
    private final BiMetrics metrics;
    private final Clock clock;
    private final BiResultShaper shaper;
    private final ExecutorService datasetExecutor;

    public PublishedDashboardQueryService(
            BiDashboardRepository dashboardRepository,
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDatasetLoader datasetLoader,
            BiPermissionCatalogPort permissionCatalog,
            BiRuntimeLog runtimeLog,
            Clock clock
    ) {
        this(dashboardRepository, chartRepository, datasetRepository, semanticRepository,
                datasetLoader, permissionCatalog, runtimeLog, clock,
                NoopBiMetrics.INSTANCE, DEFAULT_DATASET_EXECUTOR);
    }

    public PublishedDashboardQueryService(
            BiDashboardRepository dashboardRepository,
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDatasetLoader datasetLoader,
            BiPermissionCatalogPort permissionCatalog,
            BiRuntimeLog runtimeLog,
            Clock clock,
            BiMetrics metrics
    ) {
        this(dashboardRepository, chartRepository, datasetRepository, semanticRepository,
                datasetLoader, permissionCatalog, runtimeLog, clock, metrics,
                DEFAULT_DATASET_EXECUTOR);
    }

    PublishedDashboardQueryService(
            BiDashboardRepository dashboardRepository,
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDatasetLoader datasetLoader,
            BiPermissionCatalogPort permissionCatalog,
            BiRuntimeLog runtimeLog,
            Clock clock,
            ExecutorService datasetExecutor
    ) {
        this(dashboardRepository, chartRepository, datasetRepository, semanticRepository,
                datasetLoader, permissionCatalog, runtimeLog, clock,
                NoopBiMetrics.INSTANCE, datasetExecutor);
    }

    PublishedDashboardQueryService(
            BiDashboardRepository dashboardRepository,
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDatasetLoader datasetLoader,
            BiPermissionCatalogPort permissionCatalog,
            BiRuntimeLog runtimeLog,
            Clock clock,
            BiMetrics metrics,
            ExecutorService datasetExecutor
    ) {
        this.dashboardRepository = Objects.requireNonNull(
                dashboardRepository, "dashboardRepository");
        this.chartRepository = Objects.requireNonNull(chartRepository, "chartRepository");
        this.planner = new BiDashboardQueryPlanner(
                chartRepository, datasetRepository, semanticRepository);
        this.datasetLoader = Objects.requireNonNull(datasetLoader, "datasetLoader");
        this.permissionCatalog = Objects.requireNonNull(permissionCatalog, "permissionCatalog");
        this.runtimeLog = Objects.requireNonNull(runtimeLog, "runtimeLog");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.shaper = new BiResultShaper();
        this.datasetExecutor = Objects.requireNonNull(datasetExecutor, "datasetExecutor");
    }

    public List<BiDashboardDefinitionView> listPublished(SecurityContext context) {
        requireViewer(context);
        ArrayList<BiDashboardDefinitionView> definitions = new ArrayList<>();
        int offset = 0;
        while (definitions.size() < MAX_VISIBLE_DASHBOARDS) {
            List<BiDashboard> candidates = dashboardRepository.listVisiblePublished(
                    context.appId(), offset, MAX_CANDIDATE_DASHBOARDS);
            var versions = dashboardRepository.findPinnedAggregates(context.appId(), candidates.stream()
                    .map(BiDashboard::currentPublishedVersionId).filter(Objects::nonNull).toList()).stream()
                    .collect(java.util.stream.Collectors.toMap(BiDashboardVersion::versionId, item -> item));
            candidates.stream()
                    .map(dashboard -> definition(context, dashboard, Optional.ofNullable(versions.get(dashboard.currentPublishedVersionId()))))
                    .flatMap(Optional::stream)
                    .forEach(definitions::add);
            if (candidates.size() < MAX_CANDIDATE_DASHBOARDS) {
                break;
            }
            offset += MAX_CANDIDATE_DASHBOARDS;
        }
        return definitions.stream()
                .sorted(Comparator
                        .comparing(BiDashboardDefinitionView::isDefault).reversed()
                        .thenComparing(BiDashboardDefinitionView::displayOrder)
                        .thenComparing(BiDashboardDefinitionView::dashboardName)
                        .thenComparing(BiDashboardDefinitionView::dashboardId))
                .limit(MAX_VISIBLE_DASHBOARDS)
                .toList();
    }

    public BiDashboardDefinitionView getPublished(
            SecurityContext context,
            String dashboardCode
    ) {
        requireViewer(context);
        String code = dashboardCode(dashboardCode);
        BiDashboard dashboard = dashboardRepository.findByCode(context.appId(), code)
                .filter(BiDashboard::enabled)
                .orElseThrow(PublishedDashboardQueryService::notFound);
        BiDashboardVersion version = currentPublished(context, dashboard);
        requireExtraPermission(context, version);
        return BiDashboardDefinitionView.of(dashboard, version, chartViews(context, version));
    }

    /** Checks native pinned metadata only; it neither requires filter values nor executes a Dataset. */
    public void requireShareableDependencies(SecurityContext context, List<BiDashboardWidget> widgets) {
        requireViewer(context);
        planner.requireDependencies(context.appId(), widgets);
    }

    public BiDashboardQueryResult query(
            SecurityContext context,
            BiDashboardQueryCommand command
    ) {
        requireViewer(context);
        Objects.requireNonNull(command, "command");
        Instant requestedAt = clock.instant();
        BiDashboard dashboard = enabledDashboard(context, command.dashboardCode());
        BiDashboardVersion version = currentPublished(context, dashboard);
        requireExtraPermission(context, version);
        return queryResolved(context, command, version, requestedAt);
    }

    /** Reads publication metadata for the File admission bridge before it locks the File. */
    public BiDashboardVersion requireCsvPublication(SecurityContext viewer, String code, Long versionId, int revision,
            String widgetKey, boolean lock) {
        var dashboard = enabledDashboard(viewer, code);
        if (lock) {
            String selectedCode = dashboard.code();
            dashboard = dashboardRepository.lock(viewer.appId(), dashboard.id())
                    .filter(candidate -> candidate.enabled() && selectedCode.equals(candidate.code()))
                    .orElseThrow(PublishedDashboardQueryService::notFound);
        }
        var version = currentPublished(viewer, dashboard);
        if (!versionId.equals(version.versionId()) || revision != version.revisionNo()
                || version.widgets().stream().noneMatch(widget -> widget.visible() && widgetKey.equals(widget.widgetKey()))) {
            throw notFound();
        }
        return version;
    }

    public void requireCsvViewer(SecurityContext viewer, BiDashboardVersion version) {
        requireViewer(viewer);
        requireExtraPermission(viewer, version);
    }

    public BiDashboardDefinitionView getShared(
            SecurityContext context,
            String dashboardCode,
            Long dashboardVersionId,
            int revisionNo
    ) {
        requireSharedContext(context);
        BiDashboard dashboard = enabledDashboard(context, dashboardCode);
        BiDashboardVersion version = sharedPublished(context, dashboard, dashboardVersionId, revisionNo);
        return BiDashboardDefinitionView.of(dashboard, version, chartViews(context, version));
    }

    public BiDashboardQueryResult queryShared(
            SecurityContext context,
            BiDashboardQueryCommand command,
            Long dashboardVersionId,
            int revisionNo
    ) {
        requireSharedContext(context);
        Objects.requireNonNull(command, "command");
        Instant requestedAt = clock.instant();
        BiDashboard dashboard = enabledDashboard(context, command.dashboardCode());
        BiDashboardVersion version = sharedPublished(context, dashboard, dashboardVersionId, revisionNo);
        if (command.expectedRevision() != null && command.expectedRevision() != version.revisionNo()) {
            throw new BiRuntimeException(
                    "BI_DASHBOARD_REVISION_CHANGED",
                    "Dashboard revision changed"
            );
        }
        return queryResolved(context, command, version, requestedAt);
    }

    private BiDashboardQueryResult queryResolved(
            SecurityContext context,
            BiDashboardQueryCommand command,
            BiDashboardVersion version,
            Instant requestedAt
    ) {
        BiDashboardQueryPlan plan = planner.plan(context.appId(), version, command);
        List<String> orderedWidgetKeys = new ArrayList<>(plan.widgetsByKey().keySet());
        Map<String, BiWidgetResult> results = new ConcurrentHashMap<>();
        plan.waitingWidgets().forEach((key, code) ->
                results.put(key, BiWidgetResult.waiting(key, code, requestedAt)));
        plan.errorWidgets().forEach((key, code) -> results.put(key,
                BiWidgetResult.error(key, widgetCode(code),
                        widgetMessage(widgetCode(code)), requestedAt)));
        List<CompletableFuture<Void>> futures = plan.datasetPlans().stream()
                .map(datasetPlan -> CompletableFuture.runAsync(
                        () -> loadAndShape(context, datasetPlan, plan, command, results),
                        datasetExecutor))
                .toList();
        futures.forEach(CompletableFuture::join);
        List<BiWidgetResult> widgets = orderedWidgetKeys.stream()
                .map(results::get)
                .filter(Objects::nonNull)
                .toList();
        Instant completedAt = clock.instant();
        Duration duration = Duration.between(requestedAt, completedAt);
        emitLog(context, version, plan, widgets, duration);
        emitMetrics(plan, widgets, duration);
        return new BiDashboardQueryResult(
                version.versionId(), version.revisionNo(), widgets,
                requestedAt, completedAt, context.traceId());
    }

    private void loadAndShape(
            SecurityContext context,
            BiDatasetPlan plan,
            BiDashboardQueryPlan queryPlan,
            BiDashboardQueryCommand command,
            Map<String, BiWidgetResult> results
    ) {
        BiDatasetLoadResult loaded;
        try {
            loaded = datasetLoader.load(context, plan, command.forceRefresh());
        } catch (BiRuntimeException exception) {
            plan.widgetKeys().forEach(key -> results.put(key,
                    BiWidgetResult.error(key, widgetCode(exception.code()),
                            widgetMessage(widgetCode(exception.code())), clock.instant())));
            return;
        } catch (RuntimeException exception) {
            plan.widgetKeys().forEach(key -> results.put(key,
                    BiWidgetResult.error(key, "BI_WIDGET_QUERY_FAILED",
                            widgetMessage("BI_WIDGET_QUERY_FAILED"), clock.instant())));
            return;
        }
        for (String widgetKey : plan.widgetKeys()) {
            try {
                BiChartData data = shaper.shape(
                        plan.chartVersions().get(widgetKey),
                        plan.chartDependencies().get(widgetKey),
                        loaded.result(),
                        filtersFor(queryPlan, command, widgetKey));
                results.put(widgetKey, BiWidgetResult.success(
                        widgetKey, data, loaded.cacheHit(), loaded.refreshedAt()));
            } catch (BiChartResultException exception) {
                results.put(widgetKey, BiWidgetResult.error(
                        widgetKey, widgetCode(exception.code()),
                        widgetMessage(widgetCode(exception.code())), clock.instant()));
            } catch (RuntimeException exception) {
                results.put(widgetKey, BiWidgetResult.error(
                        widgetKey, "BI_WIDGET_QUERY_FAILED",
                        widgetMessage("BI_WIDGET_QUERY_FAILED"), clock.instant()));
            }
        }
    }

    private List<BiDimensionFilter> filtersFor(
            BiDashboardQueryPlan plan,
            BiDashboardQueryCommand command,
            String widgetKey
    ) {
        ArrayList<BiDimensionFilter> filters = new ArrayList<>();
        for (BiDashboardFilterBinding binding : plan.dashboardVersion().filterBindings()) {
            if (!binding.widgetKey().equals(widgetKey) || binding.dimensionVersionId() == null) {
                continue;
            }
            BiDashboardFilter filter = plan.filtersByKey().get(binding.filterKey());
            if (filter == null) {
                throw new BiChartResultException("BI_FILTER_INVALID", "Chart filter is invalid");
            }
            BiFilterValue supplied = command.filters().get(filter.filterKey());
            List<BiScalar> values;
            if (supplied == null) {
                if (filter.defaultValue() == null) {
                    if (filter.required()) {
                        throw new BiChartResultException(
                                "BI_FILTER_INVALID", "Chart filter is invalid");
                    }
                    continue;
                }
                values = List.of(filter.defaultValue());
            } else {
                values = supplied.values();
            }
            filters.add(new BiDimensionFilter(
                    binding.dimensionVersionId(), filter.operator(), values));
        }
        return filters;
    }

    private Optional<BiDashboardDefinitionView> definition(
            SecurityContext context,
            BiDashboard dashboard
    ) {
        return definition(context, dashboard, dashboard.currentPublishedVersionId() == null ? Optional.empty()
                : dashboardRepository.findPinnedAggregate(context.appId(), dashboard.currentPublishedVersionId()));
    }

    private Optional<BiDashboardDefinitionView> definition(SecurityContext context, BiDashboard dashboard,
            Optional<BiDashboardVersion> selected) {
        if (!dashboard.enabled() || dashboard.currentPublishedVersionId() == null) return Optional.empty();
        Optional<BiDashboardVersion> version = selected.filter(candidate -> candidate.status() == BiVersionStatus.PUBLISHED)
                .filter(candidate -> candidate.dashboardId().equals(dashboard.id()));
        if (version.isEmpty() || !extraPermissionAllowed(context, version.get())) {
            return Optional.empty();
        }
        return Optional.of(BiDashboardDefinitionView.of(
                dashboard, version.get(), chartViews(context, version.get())));
    }

    private BiDashboardVersion currentPublished(SecurityContext context, BiDashboard dashboard) {
        if (dashboard.currentPublishedVersionId() == null) {
            throw notFound();
        }
        return dashboardRepository.findPinnedAggregate(
                        context.appId(), dashboard.currentPublishedVersionId())
                .filter(candidate -> candidate.status() == BiVersionStatus.PUBLISHED)
                .filter(candidate -> candidate.dashboardId().equals(dashboard.id()))
                .orElseThrow(PublishedDashboardQueryService::notFound);
    }

    private BiDashboard enabledDashboard(SecurityContext context, String dashboardCode) {
        String code = dashboardCode(dashboardCode);
        return dashboardRepository.findByCode(context.appId(), code)
                .filter(BiDashboard::enabled)
                .orElseThrow(PublishedDashboardQueryService::notFound);
    }

    private BiDashboardVersion sharedPublished(
            SecurityContext context,
            BiDashboard dashboard,
            Long dashboardVersionId,
            int revisionNo
    ) {
        if (dashboardVersionId == null || dashboardVersionId <= 0 || revisionNo <= 0) {
            throw notFound();
        }
        if (!dashboardVersionId.equals(dashboard.currentPublishedVersionId())) {
            throw notFound();
        }
        return dashboardRepository.findPinnedAggregate(context.appId(), dashboardVersionId)
                .filter(candidate -> candidate.status() == BiVersionStatus.PUBLISHED)
                .filter(candidate -> candidate.dashboardId().equals(dashboard.id()))
                .filter(candidate -> candidate.revisionNo() == revisionNo)
                .orElseThrow(PublishedDashboardQueryService::notFound);
    }

    private Map<String, BiDashboardChartView> chartViews(
            SecurityContext context,
            BiDashboardVersion version
    ) {
        LinkedHashMap<String, BiDashboardChartView> values = new LinkedHashMap<>();
        var versions = chartRepository.findPinnedAggregates(context.appId(), version.widgets().stream()
                .map(BiDashboardWidget::chartVersionId).toList()).stream()
                .collect(java.util.stream.Collectors.toMap(BiChartVersion::versionId, item -> item));
        for (BiDashboardWidget widget : version.widgets()) {
            BiChartVersion chartVersion = Optional.ofNullable(versions.get(widget.chartVersionId()))
                    .filter(candidate -> executable(candidate.status()))
                    .orElseThrow(() -> new BiRuntimeException(
                            "BI_DEPENDENCY_UNAVAILABLE", "BI dependency is unavailable"));
            BiChart chart = chartRepository.find(context.appId(), chartVersion.chartId())
                    .filter(BiChart::enabled)
                    .orElseThrow(() -> new BiRuntimeException(
                            "BI_DEPENDENCY_UNAVAILABLE", "BI dependency is unavailable"));
            values.put(widget.widgetKey(), BiDashboardChartView.of(chart, chartVersion));
        }
        return values;
    }

    private static void requireViewer(SecurityContext context) {
        if (context == null || context.appId() == null || context.tenantId() == null
                || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.authMethod() != AuthenticationMethod.BEARER) {
            throw new BiRuntimeException("BI_CONTEXT_INVALID", "BI viewer context is required");
        }
        if (!context.hasPermission("bi:dashboard:view")) {
            throw new BiRuntimeException("BI_PERMISSION_DENIED", "BI permission denied");
        }
    }

    private static void requireSharedContext(SecurityContext context) {
        if (context == null || context.appId() == null || context.appId() <= 0
                || context.tenantId() == null || context.tenantId() <= 0
                || context.actor() == null
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0) {
            throw new BiRuntimeException("BI_CONTEXT_INVALID", "BI shared context is required");
        }
    }

    private void requireExtraPermission(SecurityContext context, BiDashboardVersion version) {
        if (!extraPermissionAllowed(context, version)) {
            throw new BiRuntimeException("BI_PERMISSION_DENIED", "BI permission denied");
        }
    }

    private boolean extraPermissionAllowed(SecurityContext context, BiDashboardVersion version) {
        if (version.viewPermissionCode() == null) {
            return true;
        }
        if (!context.hasPermission(version.viewPermissionCode())) {
            return false;
        }
        try {
            return permissionCatalog.isEnabled(context.appId(), version.viewPermissionCode());
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private void emitLog(
            SecurityContext context,
            BiDashboardVersion version,
            BiDashboardQueryPlan plan,
            List<BiWidgetResult> widgets,
            Duration duration
    ) {
        runtimeLog.dashboardQueryCompleted(new BiRuntimeLogEntry(
                context.traceId(), context.appId(), context.tenantId(),
                context.actor().actorId(), version.versionId(),
                plan.datasetPlans().stream()
                        .flatMap(dataset -> dataset.chartVersions().values().stream())
                        .map(io.saasforge.bi.domain.chart.BiChartVersion::versionId)
                        .distinct().toList(),
                plan.datasetPlans().stream()
                        .map(dataset -> dataset.datasetVersion().versionId())
                        .distinct().toList(),
                plan.datasetPlans().stream()
                        .map(dataset -> dataset.datasetVersion().exchangeQueryVersionId())
                        .distinct().toList(),
                widgets.size(), plan.datasetPlans().size(),
                widgets.stream().map(BiWidgetResult::data).filter(Objects::nonNull)
                        .mapToInt(data -> data.rows().size()).sum(),
                Math.max(0L, duration.toMillis()),
                widgets.stream().anyMatch(BiWidgetResult::cacheHit)
                        ? BiMetrics.CacheOutcome.HIT : BiMetrics.CacheOutcome.MISS,
                widgets.stream().anyMatch(widget -> widget.status() == BiWidgetStatus.ERROR)
                        ? BiMetrics.ErrorClass.UNKNOWN : BiMetrics.ErrorClass.NONE));
    }

    private void emitMetrics(
            BiDashboardQueryPlan plan,
            List<BiWidgetResult> widgets,
            Duration duration
    ) {
        widgets.forEach(widget -> metrics.recordWidget(
                widgetOutcome(widget),
                chartType(plan, widget.widgetKey()),
                errorClass(widget.errorCode())));
        if (plan.datasetPlans().isEmpty()) {
            metrics.recordCache(BiMetrics.CacheOutcome.SKIP);
        }
        BiMetrics.QueryOutcome queryOutcome;
        if (widgets.stream().anyMatch(widget -> widget.status() == BiWidgetStatus.ERROR)) {
            queryOutcome = BiMetrics.QueryOutcome.ERROR;
        } else if (widgets.isEmpty()
                || widgets.stream().allMatch(widget -> widget.status() == BiWidgetStatus.EMPTY)) {
            queryOutcome = BiMetrics.QueryOutcome.EMPTY;
        } else {
            queryOutcome = BiMetrics.QueryOutcome.SUCCESS;
        }
        metrics.recordDashboardQuery(queryOutcome, duration);
    }

    private static BiMetrics.WidgetOutcome widgetOutcome(BiWidgetResult widget) {
        return switch (widget.status()) {
            case SUCCESS -> BiMetrics.WidgetOutcome.SUCCESS;
            case EMPTY -> BiMetrics.WidgetOutcome.EMPTY;
            case WAITING_INPUT -> BiMetrics.WidgetOutcome.WAITING_INPUT;
            case ERROR -> BiMetrics.WidgetOutcome.ERROR;
        };
    }

    private static io.saasforge.bi.domain.chart.BiChartType chartType(
            BiDashboardQueryPlan plan,
            String widgetKey
    ) {
        for (BiDatasetPlan datasetPlan : plan.datasetPlans()) {
            BiChartVersion version = datasetPlan.chartVersions().get(widgetKey);
            if (version != null) {
                return version.chartType();
            }
        }
        return io.saasforge.bi.domain.chart.BiChartType.TABLE;
    }

    private static BiMetrics.ErrorClass errorClass(String code) {
        if (code == null) {
            return BiMetrics.ErrorClass.NONE;
        }
        return switch (code) {
            case "BI_DATA_SCOPE_DENIED" -> BiMetrics.ErrorClass.AUTHORIZATION;
            case "BI_QUERY_TIMEOUT" -> BiMetrics.ErrorClass.QUERY_TIMEOUT;
            case "BI_RESULT_TOO_LARGE" -> BiMetrics.ErrorClass.RESULT_ROW_LIMIT;
            case "BI_RESULT_BYTE_LIMIT" -> BiMetrics.ErrorClass.RESULT_BYTE_LIMIT;
            case "BI_SCHEMA_CHANGED", "BI_QUERY_SCHEMA_CHANGED" ->
                    BiMetrics.ErrorClass.SCHEMA_CHANGED;
            case "BI_DEPENDENCY_UNAVAILABLE", "BI_QUERY_UNAVAILABLE" ->
                    BiMetrics.ErrorClass.DEPENDENCY_UNAVAILABLE;
            default -> BiMetrics.ErrorClass.UNKNOWN;
        };
    }

    private static String widgetCode(String code) {
        return switch (code) {
            case "BI_DATA_SCOPE_DENIED", "BI_DEPENDENCY_UNAVAILABLE", "BI_SCHEMA_CHANGED",
                 "BI_QUERY_SCHEMA_CHANGED", "BI_QUERY_TIMEOUT", "BI_QUERY_UNAVAILABLE",
                 "BI_RESULT_TOO_LARGE", "BI_RESULT_BYTE_LIMIT" -> code;
            default -> "BI_WIDGET_QUERY_FAILED";
        };
    }

    private static String widgetMessage(String code) {
        return switch (code) {
            case "BI_DATA_SCOPE_DENIED" -> "Data scope denied";
            case "BI_DEPENDENCY_UNAVAILABLE" -> "Dashboard dependency is unavailable";
            case "BI_SCHEMA_CHANGED", "BI_QUERY_SCHEMA_CHANGED" -> "Dashboard data schema changed";
            case "BI_QUERY_TIMEOUT" -> "Dashboard query timed out";
            case "BI_QUERY_UNAVAILABLE" -> "Dashboard query is unavailable";
            case "BI_RESULT_TOO_LARGE", "BI_RESULT_BYTE_LIMIT" ->
                    "Dashboard result is too large";
            default -> "Widget query failed";
        };
    }

    private static BiRuntimeException notFound() {
        return new BiRuntimeException("BI_RESOURCE_NOT_FOUND", "Dashboard was not found");
    }

    private static boolean executable(BiVersionStatus status) {
        return status == BiVersionStatus.PUBLISHED || status == BiVersionStatus.ARCHIVED;
    }

    private static String dashboardCode(String value) {
        try {
            return BiContractSupport.requireCode(value, "dashboardCode");
        } catch (RuntimeException exception) {
            throw new BiRuntimeException(
                    "BI_DASHBOARD_CODE_INVALID", "Dashboard code is invalid");
        }
    }
}
