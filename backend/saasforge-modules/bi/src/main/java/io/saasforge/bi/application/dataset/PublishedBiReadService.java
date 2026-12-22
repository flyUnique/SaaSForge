package io.saasforge.bi.application.dataset;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDatasetLoadResult;
import io.saasforge.bi.application.dashboard.BiDatasetLoader;
import io.saasforge.bi.application.dashboard.BiDatasetPlan;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiReleaseAccessPort;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.dataset.DatasetParameterBindingType;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.SecurityContext;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class PublishedBiReadService {

    private static final int MAX_PAGE_SIZE = 100;
    public static final String DATASET_RESOURCE_TYPE = "BI_DATASET_VERSION";
    public static final String METRIC_RESOURCE_TYPE = "BI_METRIC_VERSION";

    private final BiDatasetRepository datasetRepository;
    private final BiSemanticRepository semanticRepository;
    private final BiDatasetLoader datasetLoader;
    private final BiDatasetSchemaContract schemaContract;
    private final BiReleaseAccessPort releaseAccess;

    public PublishedBiReadService(
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDatasetLoader datasetLoader
    ) {
        this(datasetRepository, semanticRepository, datasetLoader, BiReleaseAccessPort.denyAll());
    }

    public PublishedBiReadService(
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            BiDatasetLoader datasetLoader,
            BiReleaseAccessPort releaseAccess
    ) {
        this.datasetRepository = Objects.requireNonNull(datasetRepository, "datasetRepository");
        this.semanticRepository = Objects.requireNonNull(semanticRepository, "semanticRepository");
        this.datasetLoader = Objects.requireNonNull(datasetLoader, "datasetLoader");
        this.releaseAccess = Objects.requireNonNull(releaseAccess, "releaseAccess");
        this.schemaContract = new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper());
    }

    public PublishedBiCatalogPage<PublishedBiDatasetContract> pageDatasetsForReporting(
            SecurityContext context, String keyword, int offset, int limit
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        int pageSize = pageSize(offset, limit);
        long total = datasetRepository.count(
                context.appId(), keyword, true, BiVersionStatus.PUBLISHED);
        var selected = datasetRepository.list(context.appId(), keyword, true, BiVersionStatus.PUBLISHED, offset, pageSize);
        var versions = datasetRepository.findPinnedAggregates(context.appId(), selected.stream().map(item -> item.currentPublishedVersionId())
                .filter(Objects::nonNull).toList()).stream().collect(java.util.stream.Collectors.toMap(BiDatasetVersion::versionId, item -> item));
        List<PublishedBiDatasetContract> items = selected.stream()
                .map(item -> {
                    var version = versions.get(item.currentPublishedVersionId());
                    if (version == null) throw unavailable();
                    return currentDataset(context, item, version);
                })
                .sorted(Comparator.comparing(PublishedBiDatasetContract::datasetCode)
                        .thenComparing(PublishedBiDatasetContract::datasetId))
                .toList();
        return new PublishedBiCatalogPage<>(items, total, offset, pageSize);
    }

    public PublishedBiCatalogPage<PublishedBiMetricContract> pageMetricsForReporting(
            SecurityContext context, Long datasetId, String keyword, int offset, int limit
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        int pageSize = pageSize(offset, limit);
        long total = semanticRepository.countMetrics(
                context.appId(), datasetId, keyword, true, BiVersionStatus.PUBLISHED);
        var selected = semanticRepository.listMetrics(context.appId(), datasetId, keyword, true, BiVersionStatus.PUBLISHED, offset, pageSize);
        var versions = semanticRepository.findPinnedMetrics(context.appId(), selected.stream().map(item -> item.currentPublishedVersionId())
                .filter(Objects::nonNull).toList()).stream().collect(java.util.stream.Collectors.toMap(BiMetricVersion::versionId, item -> item));
        List<PublishedBiMetricContract> items = selected.stream()
                .map(item -> {
                    var version = versions.get(item.currentPublishedVersionId());
                    if (version == null) throw unavailable();
                    return currentMetric(context, item, version);
                })
                .sorted(Comparator.comparing(PublishedBiMetricContract::metricCode)
                        .thenComparing(PublishedBiMetricContract::metricId))
                .toList();
        return new PublishedBiCatalogPage<>(items, total, offset, pageSize);
    }

    public PublishedBiDatasetContract resolveDatasetForReporting(
            SecurityContext context,
            Long datasetId,
            Long datasetVersionId,
            PublishedBiResolutionMode mode
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        requireExactlyOne(datasetId, datasetVersionId);
        Objects.requireNonNull(mode, "mode");
        if ((mode.pinned() || !mode.executable()) && datasetVersionId == null) throw new IllegalArgumentException("BI_PINNED_VERSION_ID_REQUIRED");
        if (datasetId != null) {
            BiDataset dataset = stableDataset(context, datasetId, mode);
            return currentDataset(context, dataset);
        }
        BiDatasetVersion version = datasetRepository.findPinnedAggregate(context.appId(), datasetVersionId)
                .orElseThrow(PublishedBiReadService::unavailable);
        BiDataset dataset = stableDataset(context, version.datasetId(), mode);
        return datasetContract(context, dataset, version, !mode.pinned());
    }

    public PublishedBiMetricContract resolveMetricForReporting(
            SecurityContext context,
            Long metricId,
            Long metricVersionId,
            PublishedBiResolutionMode mode
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        requireExactlyOne(metricId, metricVersionId);
        Objects.requireNonNull(mode, "mode");
        if ((mode.pinned() || !mode.executable()) && metricVersionId == null) throw new IllegalArgumentException("BI_PINNED_VERSION_ID_REQUIRED");
        if (metricId != null) {
            BiMetric metric = stableMetric(context, metricId, mode);
            return currentMetric(context, metric);
        }
        BiMetricVersion version = semanticRepository.findPinnedMetric(context.appId(), metricVersionId)
                .orElseThrow(PublishedBiReadService::unavailable);
        BiMetric metric = stableMetric(context, version.metricId(), mode);
        return metricContract(context, metric, version, !mode.pinned());
    }

    public PublishedBiDatasetContract verifyDatasetVersionForReporting(
            SecurityContext context, Long datasetVersionId
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        Objects.requireNonNull(datasetVersionId, "datasetVersionId");
        BiDatasetVersion version = datasetRepository.findPinnedAggregate(context.appId(), datasetVersionId)
                .filter(candidate -> executionStatus(candidate.status()))
                .orElseThrow(PublishedBiReadService::unavailable);
        BiDataset dataset = stableDataset(
                context, version.datasetId(), PublishedBiResolutionMode.INSPECT);
        return datasetContract(context, dataset, version, false);
    }

    public PublishedBiMetricContract verifyMetricVersionForReporting(
            SecurityContext context, Long metricVersionId
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        Objects.requireNonNull(metricVersionId, "metricVersionId");
        BiMetricVersion version = semanticRepository.findPinnedMetric(context.appId(), metricVersionId)
                .filter(candidate -> executionStatus(candidate.status()))
                .orElseThrow(PublishedBiReadService::unavailable);
        BiMetric metric = stableMetric(
                context, version.metricId(), PublishedBiResolutionMode.INSPECT);
        return metricContract(context, metric, version, false);
    }

    public PublishedBiDatasetContract verifyDatasetVersionForRelease(
            SecurityContext context,
            Long bindingId,
            Long datasetVersionId,
            boolean validationOnly
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        releaseAccess.requireAllowed(
                context, bindingId, DATASET_RESOURCE_TYPE, datasetVersionId, validationOnly);
        BiDatasetVersion version = datasetRepository.findPinnedAggregate(
                context.appId(), datasetVersionId
        ).filter(candidate -> releaseExecutionStatus(candidate.status()))
                .orElseThrow(PublishedBiReadService::unavailable);
        BiDataset dataset = datasetRepository.find(context.appId(), version.datasetId())
                .orElseThrow(PublishedBiReadService::unavailable);
        return releaseDatasetContract(context, dataset, version);
    }

    public PublishedBiMetricContract verifyMetricVersionForRelease(
            SecurityContext context,
            Long bindingId,
            Long metricVersionId,
            boolean validationOnly
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        releaseAccess.requireAllowed(
                context, bindingId, METRIC_RESOURCE_TYPE, metricVersionId, validationOnly);
        BiMetricVersion version = semanticRepository.findPinnedMetric(
                context.appId(), metricVersionId
        ).filter(candidate -> releaseExecutionStatus(candidate.status()))
                .orElseThrow(PublishedBiReadService::unavailable);
        BiMetric metric = semanticRepository.findMetric(context.appId(), version.metricId())
                .orElseThrow(PublishedBiReadService::unavailable);
        return releaseMetricContract(context, metric, version);
    }

    public PublishedBiDatasetContract verifyDatasetVersionForInstallation(
            SecurityContext context,
            Long installationId,
            Long datasetVersionId
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        BiDatasetVersion version = datasetRepository.findInstalledAggregate(
                context.appId(), requirePositive(installationId, "installationId"),
                requirePositive(datasetVersionId, "datasetVersionId")
        ).orElseThrow(PublishedBiReadService::unavailable);
        BiDataset dataset = datasetRepository.find(context.appId(), version.datasetId())
                .orElseThrow(PublishedBiReadService::unavailable);
        return releaseDatasetContract(context, dataset, version);
    }

    public PublishedBiMetricContract verifyMetricVersionForInstallation(
            SecurityContext context,
            Long installationId,
            Long metricVersionId
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        BiMetricVersion version = semanticRepository.findInstalledMetric(
                context.appId(), requirePositive(installationId, "installationId"),
                requirePositive(metricVersionId, "metricVersionId")
        ).orElseThrow(PublishedBiReadService::unavailable);
        BiMetric metric = semanticRepository.findMetric(context.appId(), version.metricId())
                .orElseThrow(PublishedBiReadService::unavailable);
        return releaseMetricContract(context, metric, version);
    }

    public PublishedBiDatasetReadResult loadPinnedDataset(
            SecurityContext context,
            Long datasetVersionId,
            Map<String, BiScalar> parameters,
            boolean forceRefresh
    ) {
        return loadPinnedDataset(context, datasetVersionId, parameters, forceRefresh, Integer.MAX_VALUE);
    }

    public PublishedBiDatasetReadResult loadReleaseDataset(
            SecurityContext context,
            Long bindingId,
            String installedDigest,
            Long datasetVersionId,
            Map<String, BiScalar> parameters,
            boolean forceRefresh,
            int maximumRows,
            boolean validationOnly
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        releaseAccess.requireAllowed(
                context, bindingId, DATASET_RESOURCE_TYPE, datasetVersionId, validationOnly);
        BiDatasetVersion version = datasetRepository.findPinnedAggregate(
                context.appId(), datasetVersionId
        ).filter(candidate -> releaseExecutionStatus(candidate.status()))
                .orElseThrow(PublishedBiReadService::unavailable);
        datasetRepository.find(context.appId(), version.datasetId())
                .orElseThrow(PublishedBiReadService::unavailable);
        Map<String, BiScalar> queryParameters = queryParameters(version, parameters);
        BiDatasetLoadResult loaded = datasetLoader.load(context, new BiDatasetPlan(
                "release-dataset-" + version.versionId(), version, queryParameters,
                List.of(), Map.of(), Map.of(), maximumRows, bindingId, installedDigest,
                validationOnly),
                forceRefresh);
        return new PublishedBiDatasetReadResult(
                version, loaded.result(), loaded.cacheHit(), loaded.refreshedAt(),
                loaded.executionStamp());
    }

    public PublishedBiDatasetReadResult loadPinnedDataset(
            SecurityContext context,
            Long datasetVersionId,
            Map<String, BiScalar> parameters,
            boolean forceRefresh,
            int maximumRows
    ) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        Objects.requireNonNull(datasetVersionId, "datasetVersionId");
        BiDatasetVersion version = datasetRepository.findPinnedAggregate(context.appId(), datasetVersionId)
                .filter(candidate -> executionStatus(candidate.status()))
                .orElseThrow(PublishedBiReadService::unavailable);
        stableDataset(context, version.datasetId(), PublishedBiResolutionMode.INSPECT);
        Map<String, BiScalar> queryParameters = queryParameters(version, parameters);
        BiDatasetLoadResult loaded = datasetLoader.load(context, new BiDatasetPlan(
                "reporting-dataset-" + version.versionId(), version, queryParameters,
                List.of(), Map.of(), Map.of(), maximumRows), forceRefresh);
        return new PublishedBiDatasetReadResult(
                version, loaded.result(), loaded.cacheHit(), loaded.refreshedAt(),
                loaded.executionStamp());
    }

    private Map<String, BiScalar> queryParameters(
            BiDatasetVersion version,
            Map<String, BiScalar> viewerValues
    ) {
        Objects.requireNonNull(viewerValues, "parameters");
        BiDatasetSchemaContract.ValidatedSchemas schemas;
        try {
            schemas = schemaContract.validate(
                    version.parameterSchemaSnapshot(), version.outputSchemaSnapshot());
        } catch (RuntimeException exception) {
            throw new BiRuntimeException("BI_SCHEMA_CHANGED", "BI Dataset schema changed");
        }
        Set<String> allowedFilterKeys = new HashSet<>();
        LinkedHashMap<String, BiScalar> values = new LinkedHashMap<>();
        for (DatasetParameterBinding binding : version.parameterBindings()) {
            BiDatasetSchemaContract.ParameterDefinition definition =
                    schemas.parameters().get(binding.parameterName());
            if (definition == null) {
                throw new BiRuntimeException("BI_SCHEMA_CHANGED", "BI Dataset schema changed");
            }
            if (binding.bindingType() == DatasetParameterBindingType.FIXED) {
                if (!schemaContract.compatible(binding.fixedValue(), definition)) {
                    throw new BiRuntimeException("BI_SCHEMA_CHANGED", "BI Dataset schema changed");
                }
                values.put(binding.parameterName(), binding.fixedValue());
                continue;
            }
            allowedFilterKeys.add(binding.viewerFilterKey());
            boolean supplied = viewerValues.containsKey(binding.viewerFilterKey());
            BiScalar value = supplied ? viewerValues.get(binding.viewerFilterKey())
                    : binding.defaultValue();
            if (supplied && value == null) {
                throw invalidFilter();
            }
            if (value == null) {
                if (binding.required() || definition.required()) {
                    throw new BiRuntimeException(
                            "BI_DATASET_PARAMETER_MISSING",
                            "A required Dataset parameter is missing");
                }
                continue;
            }
            if (!schemaContract.compatible(value, definition)) {
                throw invalidFilter();
            }
            values.put(binding.parameterName(), value);
        }
        for (String key : viewerValues.keySet()) {
            if (key == null || key.startsWith("__") || !allowedFilterKeys.contains(key)) {
                throw invalidFilter();
            }
        }
        return Collections.unmodifiableMap(values);
    }

    private BiDataset stableDataset(
            SecurityContext context, Long datasetId, PublishedBiResolutionMode mode
    ) {
        return (mode.locking()
                ? datasetRepository.lock(context.appId(), datasetId)
                : datasetRepository.find(context.appId(), datasetId))
                .filter(dataset -> !mode.executable() || dataset.enabled())
                .orElseThrow(PublishedBiReadService::unavailable);
    }

    private BiMetric stableMetric(
            SecurityContext context, Long metricId, PublishedBiResolutionMode mode
    ) {
        return (mode.locking()
                ? semanticRepository.lockMetric(context.appId(), metricId)
                : semanticRepository.findMetric(context.appId(), metricId))
                .filter(metric -> !mode.executable() || metric.enabled())
                .orElseThrow(PublishedBiReadService::unavailable);
    }

    private PublishedBiDatasetContract currentDataset(SecurityContext context, BiDataset dataset) {
        if (dataset.currentPublishedVersionId() == null) {
            throw unavailable();
        }
        BiDatasetVersion version = datasetRepository.findPinnedAggregate(
                        context.appId(), dataset.currentPublishedVersionId())
                .orElseThrow(PublishedBiReadService::unavailable);
        return currentDataset(context, dataset, version);
    }

    private PublishedBiDatasetContract currentDataset(
            SecurityContext context, BiDataset dataset, BiDatasetVersion version
    ) {
        return datasetContract(context, dataset, version, true);
    }

    private PublishedBiDatasetContract datasetContract(
            SecurityContext context,
            BiDataset dataset,
            BiDatasetVersion version,
            boolean currentPublishedRequired
    ) {
        if (!version.appId().equals(context.appId())
                || !version.datasetId().equals(dataset.id())
                || currentPublishedRequired && (!version.versionId().equals(dataset.currentPublishedVersionId())
                || version.status() != BiVersionStatus.PUBLISHED)
                || !currentPublishedRequired && !executionStatus(version.status())) {
            throw unavailable();
        }
        BiDatasetSchemaContract.ValidatedSchemas schemas;
        try {
            schemas = schemaContract.validate(
                    version.parameterSchemaSnapshot(), version.outputSchemaSnapshot());
        } catch (RuntimeException exception) {
            throw schemaChanged();
        }
        List<PublishedBiDatasetContract.InputParameter> inputParameters = inputParameters(
                version, schemas.parameters());
        List<PublishedBiDatasetContract.OutputField> outputFields = schemas.columns().stream()
                .map(column -> new PublishedBiDatasetContract.OutputField(
                        column.name(), column.type()))
                .toList();
        return new PublishedBiDatasetContract(dataset.id(), dataset.code(), dataset.name(),
                version.versionId(), version.revisionNo(), version.contentDigest(),
                version.maxRows(), inputParameters, outputFields);
    }

    private static List<PublishedBiDatasetContract.InputParameter> inputParameters(
            BiDatasetVersion version,
            Map<String, BiDatasetSchemaContract.ParameterDefinition> definitions
    ) {
        Map<String, PublishedBiDatasetContract.InputParameter> parameters = new LinkedHashMap<>();
        for (DatasetParameterBinding binding : version.parameterBindings()) {
            BiDatasetSchemaContract.ParameterDefinition definition = definitions.get(
                    binding.parameterName());
            if (definition == null) {
                throw schemaChanged();
            }
            if (binding.bindingType() != DatasetParameterBindingType.VIEWER_FILTER) {
                continue;
            }
            String parameterKey = binding.viewerFilterKey();
            String valueType = definition.type().name();
            boolean required = binding.defaultValue() == null
                    && (binding.required() || definition.required());
            PublishedBiDatasetContract.InputParameter existing = parameters.get(parameterKey);
            if (existing == null) {
                parameters.put(parameterKey, new PublishedBiDatasetContract.InputParameter(
                        parameterKey, valueType, required));
                continue;
            }
            if (!existing.valueType().equals(valueType)) {
                throw schemaChanged();
            }
            if (required && !existing.required()) {
                parameters.put(parameterKey, new PublishedBiDatasetContract.InputParameter(
                        parameterKey, valueType, true));
            }
        }
        return parameters.values().stream()
                .sorted(Comparator.comparing(PublishedBiDatasetContract.InputParameter::parameterKey))
                .toList();
    }

    private PublishedBiMetricContract currentMetric(SecurityContext context, BiMetric metric) {
        if (metric.currentPublishedVersionId() == null) {
            throw unavailable();
        }
        BiMetricVersion version = semanticRepository.findPinnedMetric(
                        context.appId(), metric.currentPublishedVersionId())
                .orElseThrow(PublishedBiReadService::unavailable);
        return currentMetric(context, metric, version);
    }

    private PublishedBiMetricContract currentMetric(
            SecurityContext context, BiMetric metric, BiMetricVersion version
    ) {
        return metricContract(context, metric, version, true);
    }

    private PublishedBiMetricContract metricContract(
            SecurityContext context,
            BiMetric metric,
            BiMetricVersion version,
            boolean currentPublishedRequired
    ) {
        if (!version.appId().equals(context.appId())
                || !version.metricId().equals(metric.id())
                || !version.datasetId().equals(metric.datasetId())
                || currentPublishedRequired && (!version.versionId().equals(metric.currentPublishedVersionId())
                || version.status() != BiVersionStatus.PUBLISHED)
                || !currentPublishedRequired && !executionStatus(version.status())) {
            throw unavailable();
        }
        return new PublishedBiMetricContract(metric.id(), metric.code(), metric.name(),
                version.versionId(), version.revisionNo(), version.datasetId(),
                version.datasetVersionId(), version.sourceColumn(), version.aggregation(),
                version.resultType(), version.emptyValuePolicy(), version.contentDigest());
    }

    private static boolean executionStatus(BiVersionStatus status) {
        return status == BiVersionStatus.PUBLISHED || status == BiVersionStatus.ARCHIVED;
    }

    private static boolean releaseExecutionStatus(BiVersionStatus status) {
        return status == BiVersionStatus.SEALED || executionStatus(status);
    }

    private PublishedBiDatasetContract releaseDatasetContract(
            SecurityContext context,
            BiDataset dataset,
            BiDatasetVersion version
    ) {
        if (!version.appId().equals(context.appId())
                || !version.datasetId().equals(dataset.id())
                || !releaseExecutionStatus(version.status())) {
            throw unavailable();
        }
        BiDatasetSchemaContract.ValidatedSchemas validated;
        try {
            validated = schemaContract.validate(
                    version.parameterSchemaSnapshot(), version.outputSchemaSnapshot());
        } catch (RuntimeException exception) {
            throw schemaChanged();
        }
        return new PublishedBiDatasetContract(
                dataset.id(), dataset.code(), dataset.name(), version.versionId(),
                version.revisionNo(), version.contentDigest(), version.maxRows(),
                inputParameters(version, validated.parameters()),
                validated.columns().stream().map(column ->
                        new PublishedBiDatasetContract.OutputField(
                                column.name(), column.type())).toList());
    }

    private static PublishedBiMetricContract releaseMetricContract(
            SecurityContext context,
            BiMetric metric,
            BiMetricVersion version
    ) {
        if (!version.appId().equals(context.appId())
                || !version.metricId().equals(metric.id())
                || !version.datasetId().equals(metric.datasetId())
                || !releaseExecutionStatus(version.status())) {
            throw unavailable();
        }
        return new PublishedBiMetricContract(
                metric.id(), metric.code(), metric.name(), version.versionId(),
                version.revisionNo(), version.datasetId(), version.datasetVersionId(),
                version.sourceColumn(), version.aggregation(), version.resultType(),
                version.emptyValuePolicy(), version.contentDigest());
    }

    private static int pageSize(int offset, int limit) {
        if (offset < 0 || limit < 1) {
            throw new IllegalArgumentException("catalog page is invalid");
        }
        return Math.min(limit, MAX_PAGE_SIZE);
    }

    private static void requireExactlyOne(Long stableId, Long versionId) {
        if ((stableId == null) == (versionId == null)) {
            throw unavailable();
        }
    }

    private static Long requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }

    private static BiRuntimeException unavailable() {
        return new BiRuntimeException(
                "BI_DEPENDENCY_UNAVAILABLE", "BI Dataset dependency is unavailable");
    }

    private static BiRuntimeException invalidFilter() {
        return new BiRuntimeException(
                "BI_DATASET_FILTER_INVALID", "BI Dataset filter is invalid");
    }

    private static BiRuntimeException schemaChanged() {
        return new BiRuntimeException("BI_SCHEMA_CHANGED", "BI Dataset schema changed");
    }
}
