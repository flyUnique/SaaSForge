package io.saasforge.reporting.adapter.bi;

import tools.jackson.databind.JsonNode;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.dataset.PublishedBiCatalogPage;
import io.saasforge.bi.application.dataset.PublishedBiDatasetContract;
import io.saasforge.bi.application.dataset.PublishedBiDatasetReadResult;
import io.saasforge.bi.application.dataset.PublishedBiMetricContract;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.dataset.PublishedBiResolutionMode;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportCatalogPage;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetFieldContract;
import io.saasforge.reporting.application.port.ReportDatasetLoadRequest;
import io.saasforge.reporting.application.port.ReportDatasetLoadResult;
import io.saasforge.reporting.application.port.ReportDatasetReleasePort;

import io.saasforge.reporting.application.port.ReportDatasetParameterContract;
import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.SecurityContext;

import java.util.ArrayList;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public final class BiReportReadAdapter implements ReportBiReadPort {

    private final PublishedBiReadService readService;
    private final ObjectMapper objectMapper;
    private final Supplier<ReportDatasetReleasePort> releases;

    public BiReportReadAdapter(PublishedBiReadService readService, ObjectMapper objectMapper) {
        this(readService, objectMapper, () -> null);
    }

    public BiReportReadAdapter(PublishedBiReadService readService, ObjectMapper objectMapper,
                              Supplier<ReportDatasetReleasePort> releases) {
        this.readService = Objects.requireNonNull(readService, "readService");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.releases = Objects.requireNonNull(releases, "releases");
    }

    @Override
    public ReportCatalogPage<ReportDatasetContract> pagePublishedDatasets(
            SecurityContext context, String keyword, int offset, int limit
    ) {
        PublishedBiCatalogPage<PublishedBiDatasetContract> page =
                readService.pageDatasetsForReporting(context, keyword, offset, limit);
        return new ReportCatalogPage<>(page.items().stream().map(BiReportReadAdapter::dataset).toList(),
                page.total(), page.offset(), page.limit());
    }

    @Override
    public ReportCatalogPage<ReportMetricContract> pagePublishedMetrics(
            SecurityContext context, Long datasetId, String keyword, int offset, int limit
    ) {
        PublishedBiCatalogPage<PublishedBiMetricContract> page =
                readService.pageMetricsForReporting(context, datasetId, keyword, offset, limit);
        return new ReportCatalogPage<>(page.items().stream().map(BiReportReadAdapter::metric).toList(),
                page.total(), page.offset(), page.limit());
    }

    @Override
    public ReportDatasetContract resolveDatasetForCompilation(
            SecurityContext context,
            Long datasetVersionId,
            ReportDependencyResolutionMode mode
    ) {
        if (datasetVersionId == null || datasetVersionId <= 0) {
            throw new IllegalArgumentException("datasetVersionId is required");
        }
        return dataset(readService.resolveDatasetForReporting(context, null, datasetVersionId,
                resolutionMode(mode)));
    }

    @Override
    public ReportMetricContract resolveMetricForCompilation(
            SecurityContext context,
            Long metricId,
            Long metricVersionId,
            ReportDependencyResolutionMode mode
    ) {
        return metric(readService.resolveMetricForReporting(context, metricId, metricVersionId,
                resolutionMode(mode)));
    }

    @Override
    public ReportDatasetContract verifyDatasetVersionForExecution(
            SecurityContext context, Long datasetVersionId
    ) {
        return dataset(readService.verifyDatasetVersionForReporting(context, datasetVersionId));
    }

    @Override
    public ReportMetricContract verifyMetricVersionForExecution(
            SecurityContext context, Long metricVersionId
    ) {
        return metric(readService.verifyMetricVersionForReporting(context, metricVersionId));
    }

    @Override
    public ReportDatasetContract verifyDatasetVersionForInstallation(
            SecurityContext context,
            Long bindingId,
            Long datasetVersionId,
            boolean validationOnly
    ) {
        return dataset(readService.verifyDatasetVersionForInstallation(
                context, bindingId, datasetVersionId));
    }

    @Override
    public ReportMetricContract verifyMetricVersionForInstallation(
            SecurityContext context,
            Long bindingId,
            Long metricVersionId,
            boolean validationOnly
    ) {
        return metric(readService.verifyMetricVersionForInstallation(
                context, bindingId, metricVersionId));
    }

    @Override
    public ReportDatasetLoadResult loadPinnedDataset(
            SecurityContext context,
            ReportDatasetLoadRequest request
    ) {
        Objects.requireNonNull(request, "request");
        PublishedBiDatasetReadResult loaded;
        if (request.routeBindingId() != null) {
            ReportDatasetReleasePort resolver = releases.get();
            if (resolver == null) {
                throw new IllegalStateException("REPORT_RELEASE_DATASET_UNAVAILABLE");
            }
            ReportDatasetReleasePort.DatasetBinding binding = resolver.resolve(
                    context, request.routeBindingId(), request.datasetVersionId());
            if (binding.kind() == io.saasforge.metadatarelease.core.routing.RouteModels.Origin.PREPARED) {
                loaded = readService.loadReleaseDataset(context, binding.environmentBindingRevisionId(),
                        binding.installedDigest(), request.datasetVersionId(), request.parameters(),
                        request.forceRefresh(), request.maximumRows(), false);
            } else {
                if (!Objects.equals(binding.nativeDatasetVersionId(), request.datasetVersionId()))
                    throw new IllegalStateException("REPORT_RELEASE_DATASET_MISMATCH");
                loaded = readNativeDataset(context, request);
                if (!Objects.equals(binding.contentDigest(), loaded.datasetVersion().contentDigest()))
                    throw new IllegalStateException("REPORT_RELEASE_DATASET_MISMATCH");
            }
        } else {
            loaded = readNativeDataset(context, request);
        }
        return new ReportDatasetLoadResult(loaded.datasetVersion().versionId(),
                table(loaded), loaded.cacheHit(), loaded.refreshedAt(),
                loaded.executionStamp().digest());
    }

    private PublishedBiDatasetReadResult readNativeDataset(SecurityContext context, ReportDatasetLoadRequest request) {
        return request.maximumRows() == Integer.MAX_VALUE
                ? readService.loadPinnedDataset(context, request.datasetVersionId(), request.parameters(), request.forceRefresh())
                : readService.loadPinnedDataset(context, request.datasetVersionId(), request.parameters(), request.forceRefresh(), request.maximumRows());
    }

    private ReportTable table(PublishedBiDatasetReadResult loaded) {
        LinkedHashMap<String, ColumnDefinition> definitions = parseOutputSchema(
                loaded.datasetVersion().outputSchemaSnapshot());
        if (!loaded.result().columns().equals(List.copyOf(definitions.keySet()))) {
            throw invalidResult();
        }
        List<ReportColumn> columns = definitions.entrySet().stream()
                .map(entry -> new ReportColumn(entry.getKey(), entry.getValue().type()))
                .toList();
        List<ReportRow> rows = new ArrayList<>();
        for (BiDatasetRow source : loaded.result().rows()) {
            LinkedHashMap<String, ReportScalar> values = new LinkedHashMap<>();
            for (String column : loaded.result().columns()) {
                BiScalar scalar = source.values().get(column);
                values.put(column, scalar(definitions.get(column), scalar));
            }
            rows.add(new ReportRow(values));
        }
        return new ReportTable(columns, rows);
    }

    private LinkedHashMap<String, ColumnDefinition> parseOutputSchema(String source) {
        try {
            JsonNode root = objectMapper.readTree(source);
            if (root == null || !root.isArray() || root.isEmpty()) {
                throw invalidResult();
            }
            LinkedHashMap<String, ColumnDefinition> columns = new LinkedHashMap<>();
            for (JsonNode node : root) {
                if (!node.isObject() || !node.has("name") || !node.has("type")
                        || !node.get("name").isTextual() || !node.get("type").isTextual()) {
                    throw invalidResult();
                }
                String name = node.get("name").textValue();
                if (name == null || name.isBlank() || columns.containsKey(name)) {
                    throw invalidResult();
                }
                columns.put(name, columnDefinition(node.get("type").textValue()));
            }
            return columns;
        } catch (JacksonException exception) {
            throw invalidResult();
        } catch (RuntimeException exception) {
            throw exception;
        }
    }

    private static ColumnDefinition columnDefinition(String type) {
        return switch (type) {
            case "string" -> new ColumnDefinition(ReportValueType.TEXT, BiScalarType.STRING);
            case "boolean" -> new ColumnDefinition(ReportValueType.BOOLEAN, BiScalarType.BOOLEAN);
            case "integer" -> new ColumnDefinition(ReportValueType.NUMBER, BiScalarType.INTEGER);
            case "number", "decimal" -> new ColumnDefinition(
                    ReportValueType.NUMBER, BiScalarType.DECIMAL);
            case "date" -> new ColumnDefinition(ReportValueType.DATE, BiScalarType.DATE);
            case "datetime" -> new ColumnDefinition(ReportValueType.DATETIME, BiScalarType.INSTANT);
            default -> throw invalidResult();
        };
    }

    private static ReportScalar scalar(ColumnDefinition definition, BiScalar source) {
        if (source == null || (source.type() != BiScalarType.NULL
                && source.type() != definition.scalarType())) {
            throw invalidResult();
        }
        return switch (source.type()) {
            case NULL -> ReportScalar.nullValue();
            case STRING -> ReportScalar.text((String) source.value());
            case BOOLEAN -> ReportScalar.bool((Boolean) source.value());
            case INTEGER -> new ReportScalar.NumberValue(
                    BigDecimal.valueOf((Long) source.value()));
            case DECIMAL -> ReportScalar.fromUntyped(source.value());
            case DATE -> ReportScalar.fromUntyped(source.value());
            case INSTANT -> ReportScalar.fromUntyped(source.value());
        };
    }

    private static ReportDatasetContract dataset(PublishedBiDatasetContract source) {
        List<ReportDatasetParameterContract> inputParameters = source.inputParameters().stream()
                .map(parameter -> new ReportDatasetParameterContract(
                        parameter.parameterKey(), parameterType(parameter.valueType()),
                        parameter.required()))
                .toList();
        List<ReportDatasetFieldContract> outputFields = source.outputFields().stream()
                .map(field -> new ReportDatasetFieldContract(
                        field.fieldKey(), columnDefinition(field.valueType()).type()))
                .toList();
        return new ReportDatasetContract(source.datasetId(), source.datasetCode(), source.datasetName(),
                source.datasetVersionId(), source.revisionNo(), source.contentDigest(),
                source.maximumRows(), inputParameters, outputFields);
    }

    private static ReportValueType parameterType(String type) {
        return switch (type) {
            case "STRING" -> ReportValueType.TEXT;
            case "BOOLEAN" -> ReportValueType.BOOLEAN;
            case "INTEGER", "DECIMAL" -> ReportValueType.NUMBER;
            case "DATE" -> ReportValueType.DATE;
            case "INSTANT" -> ReportValueType.DATETIME;
            default -> throw invalidResult();
        };
    }

    private static ReportMetricContract metric(PublishedBiMetricContract source) {
        return new ReportMetricContract(source.metricId(), source.metricCode(), source.metricName(),
                source.metricVersionId(), source.revisionNo(), source.datasetId(),
                source.datasetVersionId(), source.sourceColumn(), source.aggregation(),
                source.resultType(), source.emptyValuePolicy(), source.contentDigest());
    }

    private static PublishedBiResolutionMode resolutionMode(ReportDependencyResolutionMode mode) {
        return switch (Objects.requireNonNull(mode, "mode")) {
            case INSPECT -> PublishedBiResolutionMode.INSPECT;
            case LOCK_FOR_PUBLICATION -> PublishedBiResolutionMode.LOCK_FOR_PUBLICATION;
            case INSPECT_PINNED -> PublishedBiResolutionMode.INSPECT_PINNED;
            case LOCK_PINNED_FOR_PUBLICATION -> PublishedBiResolutionMode.LOCK_PINNED_FOR_PUBLICATION;
            case INSPECT_CONTENT -> PublishedBiResolutionMode.INSPECT_CONTENT;
            case LOCK_CONTENT_FOR_PUBLICATION -> PublishedBiResolutionMode.LOCK_CONTENT_FOR_PUBLICATION;
            case INSPECT_PINNED_CONTENT -> PublishedBiResolutionMode.INSPECT_PINNED_CONTENT;
            case LOCK_PINNED_CONTENT_FOR_PUBLICATION -> PublishedBiResolutionMode.LOCK_PINNED_CONTENT_FOR_PUBLICATION;
        };
    }

    private static IllegalArgumentException invalidResult() {
        return new IllegalArgumentException("Published BI Dataset result is invalid");
    }

    private record ColumnDefinition(ReportValueType type, BiScalarType scalarType) { }
}
