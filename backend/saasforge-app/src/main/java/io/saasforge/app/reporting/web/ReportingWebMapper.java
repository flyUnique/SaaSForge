package io.saasforge.app.reporting.web;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.reporting.application.catalog.ReportCatalogApplicationService;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.share.ReportSnapshotShareApplicationService;
import io.saasforge.reporting.application.execution.ReportRendererSnapshotView;
import io.saasforge.reporting.application.preview.ReportPreviewResult;
import io.saasforge.reporting.application.operations.ReportOperationsOverview;
import io.saasforge.reporting.application.operations.ReportOperationsQuotaView;
import io.saasforge.reporting.application.operations.ReportOperationsTrends;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetFieldContract;
import io.saasforge.reporting.application.port.ReportDatasetParameterContract;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.domain.definition.ReportChartSpec;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.execution.ReportCellRangeSlotValue;
import io.saasforge.reporting.domain.execution.ReportChartSlotValue;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;
import io.saasforge.reporting.domain.renderer.ReportRendererDefinition;
import io.saasforge.reporting.domain.renderer.ReportRendererSlotContract;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

public final class ReportingWebMapper {

    private static final ReportCanonicalJson CANONICAL_JSON = new ReportCanonicalJson();
    private static final Set<String> DEFINITION_ID_FIELDS = Set.of(
            "datasetId", "datasetVersionId", "metricId", "metricVersionId");

    private ReportingWebMapper() {
    }

    static DefinitionView definition(ReportDefinition value) {
        return new DefinitionView(
                id(value.id()), value.code(), value.name(), value.description(), value.enabled(),
                id(value.currentDraftVersionId()), id(value.currentPublishedVersionId()),
                id(value.versionNo()), value.createdAt(), value.updatedAt(), value.archivedAt()
        );
    }

    static VersionSummaryView versionSummary(ReportVersion value) {
        return new VersionSummaryView(
                id(value.id()), id(value.reportDefinitionId()), value.revisionNo(),
                value.status().name(), value.currentDefinitionContentDigest(),
                validation(value), id(value.versionNo()), value.audit().createdAt(),
                value.audit().updatedAt(), value.audit().publishedAt(), value.audit().archivedAt()
        );
    }

    static VersionDetailView versionDetail(ReportVersion value, ReportCanonicalJson canonicalJson) {
        VersionSummaryView summary = versionSummary(value);
        return new VersionDetailView(
                summary.id(), summary.reportDefinitionId(), summary.revisionNo(), summary.status(),
                summary.definitionContentDigest(), summary.validation(), summary.versionNo(),
                summary.createdAt(), summary.updatedAt(), summary.publishedAt(),
                summary.archivedAt(), definitionForWeb(canonicalJson.tree(value.payload()))
        );
    }

    private static JsonNode definitionForWeb(JsonNode definition) {
        if (definition instanceof ObjectNode object) {
            object.properties().iterator().forEachRemaining(field -> {
                JsonNode value = field.getValue();
                if (DEFINITION_ID_FIELDS.contains(field.getKey()) && value.isIntegralNumber()) {
                    object.put(field.getKey(), value.asText());
                } else {
                    definitionForWeb(value);
                }
            });
        } else if (definition.isArray()) {
            definition.forEach(ReportingWebMapper::definitionForWeb);
        }
        return definition;
    }

    static PreviewView preview(ReportPreviewResult value) {
        return new PreviewView(
                scalars(value.cellValues()), regions(value.regionResults()), slots(value.slotResults()),
                value.diagnostics().stream().map(ReportingWebMapper::issue).toList(),
                value.dependencies().stream().map(ReportingWebMapper::dependency).toList(),
                value.datasetExecutionStamps()
        );
    }

    static ExecutionView execution(ReportExecution value) {
        return new ExecutionView(
                id(value.id()), id(value.reportDefinitionId()), id(value.reportVersionId()),
                id(value.asyncJobId()), value.triggerType().name(), value.status().name(),
                value.errorCode(), value.errorMessage(), value.submittedAt(), value.startedAt(),
                value.finishedAt(), id(value.snapshotId()), value.snapshotId() != null,
                id(value.versionNo())
        );
    }

    static SnapshotView snapshot(ReportResultSnapshot value) {
        ReportSnapshotPayload payload = value.payload();
        return snapshot(value, payload == null
                ? new ReportSnapshotPayload(Map.of(), Map.of(), Map.of()) : payload);
    }

    static SnapshotView snapshot(ReportSnapshotApplicationService.SnapshotResult value) {
        return snapshot(value.snapshot(), value.payload());
    }

    static SnapshotView snapshot(ReportRendererSnapshotView value) {
        return new SnapshotView(
                id(value.snapshotId()), id(value.manifest().executionId()), id(value.reportDefinitionId()),
                id(value.reportVersionId()), presentation(value.presentation()), manifest(value.manifest()),
                scalars(value.cellValues()), Map.of(), slots(value.inlineSlots()), value.createdAt()
        );
    }

    static SharedSnapshotView viewerSnapshot(ReportSnapshotApplicationService.ViewerResult value) {
        ReportRendererSnapshotView renderer = value.rendererSnapshot();
        ReportSnapshotPayload payload = value.snapshotResult().payload();
        return new SharedSnapshotView(
                id(renderer.snapshotId()), id(renderer.manifest().executionId()), id(renderer.reportDefinitionId()),
                id(renderer.reportVersionId()), presentation(renderer.presentation()), manifest(renderer.manifest()),
                scalars(payload.cellValues()), regions(payload.regionResults()), slots(payload.slotResults()), renderer.createdAt(),
                value.workbookProjection() == null ? null : CANONICAL_JSON.tree(value.workbookProjection()));
    }

    static SharedSnapshotView sharedSnapshot(ReportSnapshotShareApplicationService.SharedReportSnapshotView value) {
        SnapshotView snapshot = snapshot(value.snapshot());
        return new SharedSnapshotView(
                snapshot.id(), snapshot.executionId(), snapshot.reportDefinitionId(), snapshot.reportVersionId(),
                snapshot.presentation(), publicManifest(snapshot.manifest()), snapshot.cellValues(),
                regions(value.regionResults()), snapshot.slotResults(), snapshot.createdAt(),
                value.workbookProjection() == null ? null : CANONICAL_JSON.tree(value.workbookProjection()));
    }

    public static SharedSnapshotView businessSnapshot(io.saasforge.reporting.application.business.ReportBusinessSnapshotView value) {
        SnapshotView snapshot = snapshot(value.snapshot());
        return new SharedSnapshotView(snapshot.id(), snapshot.executionId(), snapshot.reportDefinitionId(), snapshot.reportVersionId(),
                snapshot.presentation(), publicManifest(snapshot.manifest()), snapshot.cellValues(), regions(value.regionResults()),
                snapshot.slotResults(), snapshot.createdAt(), value.workbookProjection() == null ? null : CANONICAL_JSON.tree(value.workbookProjection()));
    }

    private static SnapshotManifestView publicManifest(SnapshotManifestView value) {
        return new SnapshotManifestView(
                value.schemaVersion(), value.executionId(), value.reportDefinitionId(), value.reportVersionId(),
                value.definitionContentDigest(), value.compiledPlanDigest(), value.compilerVersion(), value.executedAt(),
                value.zoneId(), value.locale(), Map.of(), value.slotSchemas(), value.repeatRegionRowCounts(),
                value.encodedPayloadBytes());
    }

    private static SnapshotView snapshot(ReportResultSnapshot value, ReportSnapshotPayload payload) {
        return new SnapshotView(
                id(value.id()), id(value.executionId()), id(value.reportDefinitionId()),
                id(value.reportVersionId()), null, manifest(value.manifest()),
                scalars(payload.cellValues()),
                regions(payload.regionResults()),
                slots(payload.slotResults()),
                value.createdAt()
        );
    }

    public static ExportView export(ReportExport value) {
        return new ExportView(id(value.id()), id(value.snapshotId()), value.format().name(), value.status().name(),
                id(value.asyncJobId()), value.fileCode(), value.errorCode(), value.errorMessage(), value.createdAt(), value.finishedAt());
    }

    static OperationsOverviewView operationsOverview(ReportOperationsOverview value) {
        return new OperationsOverviewView(
                value.activeExecutions(),
                value.activeExports(),
                value.recentFailures(),
                operationsCache(value.cache()),
                value.storage().stream().map(ReportingWebMapper::operationsStorage).toList(),
                value.failures().stream().map(ReportingWebMapper::operationsFailure).toList()
        );
    }

    static List<OperationsQuotaView> operationsQuotas(List<ReportOperationsQuotaView> values) {
        return values.stream().map(ReportingWebMapper::operationsQuota).toList();
    }

    static OperationsTrendsView operationsTrends(ReportOperationsTrends value) {
        return new OperationsTrendsView(value.buckets().stream()
                .map(ReportingWebMapper::operationsTrendBucket)
                .toList());
    }

    static OperationsCacheView operationsCache(ReportOperationsOverview.Cache value) {
        return new OperationsCacheView(value.hits(), value.misses(), value.puts(), value.invalidations(),
                value.degraded(), value.estimatedSize(), value.hitRate());
    }

    private static OperationsStorageView operationsStorage(ReportOperationsOverview.Storage value) {
        return new OperationsStorageView(value.storageType(), value.snapshotCount(), value.payloadBytes(),
                value.maxPayloadBytes());
    }

    private static OperationsFailureView operationsFailure(ReportOperationsOverview.Failure value) {
        return new OperationsFailureView(id(value.executionId()), id(value.reportDefinitionId()),
                value.reportCode(), value.reportName(), id(value.reportVersionId()), value.reportRevisionNo(),
                value.reportVersionStatus(), value.errorCode(), value.submittedAt(), value.finishedAt());
    }

    private static OperationsQuotaView operationsQuota(ReportOperationsQuotaView value) {
        return new OperationsQuotaView(value.operation().name(), value.scope().name(), value.limit(), value.current(),
                value.allowed(), value.reasonCode());
    }

    private static OperationsTrendBucketView operationsTrendBucket(ReportOperationsTrends.Bucket value) {
        return new OperationsTrendBucketView(value.bucketStart(), value.executions(), value.failedExecutions(),
                value.exports(), value.snapshots(), value.snapshotBytes());
    }

    static DatasetCatalogView dataset(ReportDatasetContract value) {
        return new DatasetCatalogView(
                id(value.datasetId()), value.datasetCode(), value.datasetName(),
                id(value.datasetVersionId()), value.revisionNo(), value.contentDigest(),
                value.maximumRows(), value.inputParameters().stream()
                        .map(ReportingWebMapper::datasetParameter).toList(),
                value.outputFields().stream()
                        .map(ReportingWebMapper::datasetField).toList()
        );
    }

    static MetricCatalogView metric(ReportMetricContract value) {
        return new MetricCatalogView(
                id(value.metricId()), value.metricCode(), value.metricName(),
                id(value.metricVersionId()), value.revisionNo(), id(value.datasetId()),
                id(value.datasetVersionId()), value.sourceColumn(), value.aggregation().name(),
                value.resultType().name(), value.emptyValuePolicy().name(), value.contentDigest()
        );
    }

    static FunctionCatalogView function(ReportCatalogApplicationService.FunctionCatalogEntry value) {
        return new FunctionCatalogView(
                value.name(), value.contractVersion(), value.parameters().stream()
                        .map(ReportingWebMapper::functionParameter).toList(),
                value.returnType() == null ? null : value.returnType().name(),
                value.returnInference().name(),
                value.allowedScopes().stream().map(Enum::name).sorted().toList(),
                value.deterministic()
        );
    }

    static LimitsView limits(ReportCatalogApplicationService.ReportLimitsCatalog value) {
        return new LimitsView(
                value.maximumDatasets(), value.hardMaximumDatasets(),
                value.maximumSheets(), value.hardMaximumSheets(),
                value.maximumDagNodes(), value.hardMaximumDagNodes(),
                value.previewRowsPerDataset(), value.hardPreviewRowsPerDataset(),
                value.maximumRepeatRows(), value.hardMaximumRepeatRows(),
                id(value.inlineSnapshotBytes()), id(value.hardInlineSnapshotBytes()),
                value.definitionBytes(), value.hardDefinitionBytes(),
                value.compiledPlanBytes(), value.hardCompiledPlanBytes(),
                value.parameterBytes(), value.hardParameterBytes(),
                value.validationBytes(), value.hardValidationBytes(),
                value.manifestBytes(), value.hardManifestBytes(),
                value.maximumValidationIssues(), value.hardMaximumValidationIssues(),
                duration(value.previewTimeout()), duration(value.hardPreviewTimeout())
        );
    }

    static RendererDefinitionView rendererDefinition(ReportRendererDefinition value) {
        return new RendererDefinitionView(
                value.rendererKey(), value.contractVersion(), value.displayName(), value.description(),
                value.requiredSlots().stream().map(ReportingWebMapper::rendererSlotContract).toList(),
                value.optionalSlots().stream().map(ReportingWebMapper::rendererSlotContract).toList(),
                value.capabilities().stream().map(Enum::name).sorted().toList(),
                value.configSchema(), value.defaultConfig()
        );
    }

    private static RendererSlotContractView rendererSlotContract(ReportRendererSlotContract value) {
        return new RendererSlotContractView(value.slotKey(), value.slotType().name());
    }

    private static ValidationView validation(ReportVersion value) {
        if (value.validation() == null) {
            return null;
        }
        return new ValidationView(
                value.validation().successful(), value.validation().definitionContentDigest(),
                value.validation().compiledPlanDigest(),
                value.validation().dependencies().stream().map(ReportingWebMapper::dependency).toList(),
                value.validation().issues().stream().map(ReportingWebMapper::issue).toList(),
                value.validation().validatedAt()
        );
    }

    private static SnapshotManifestView manifest(ReportSnapshotManifest value) {
        return new SnapshotManifestView(
                value.schemaVersion(), id(value.executionId()), id(value.reportDefinitionId()),
                id(value.reportVersionId()), value.definitionContentDigest(),
                value.compiledPlanDigest(), value.compilerVersion(), value.executedAt(),
                value.zoneId().getId(), value.locale().toLanguageTag(),
                value.datasetExecutionStamps(), value.slotSchemas(),
                value.repeatRegionRowCounts().entrySet().stream().collect(
                        java.util.stream.Collectors.toUnmodifiableMap(
                                Map.Entry::getKey, entry -> id(entry.getValue()))),
                id(value.encodedPayloadBytes())
        );
    }

    private static SnapshotManifestView manifest(ReportRendererSnapshotView.Manifest value) {
        return new SnapshotManifestView(
                value.schemaVersion(), id(value.executionId()), id(value.reportDefinitionId()),
                id(value.reportVersionId()), value.definitionContentDigest(), value.compiledPlanDigest(),
                value.compilerVersion(), value.executedAt(), value.zoneId(), value.locale(),
                value.datasetExecutionStamps(), value.slotSchemas(), value.repeatRegionRowCounts().entrySet().stream().collect(
                        java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> id(entry.getValue()))),
                id(value.encodedPayloadBytes()));
    }

    private static PresentationView presentation(io.saasforge.reporting.domain.definition.ReportPresentation value) {
        return new PresentationView(value.viewType().name(), value.rendererKey(), value.rendererContractVersion(), value.rendererConfig());
    }

    private static Map<String, SlotView> slots(Map<String, ReportSlotResult> values) {
        return mapValues(values, ReportingWebMapper::slot);
    }

    public static TablePageRowView tablePageRow(Object value) {
        if (value instanceof ReportRow row) {
            return tableRow(row);
        }
        if (value instanceof ReportRepeatRowResult row) {
            return repeatRow(row);
        }
        throw unexpectedResult();
    }

    private static SlotView slot(ReportSlotResult value) {
        SlotValueView mapped = switch (value.type()) {
            case SCALAR -> scalarValue(value.value());
            case TABLE -> tableResult(value.value());
            case CELL_RANGE -> cellRangeValue(value.value());
            case CHART -> chartValue(value.value());
        };
        return new SlotView(value.slotKey(), value.type().name(), mapped);
    }

    private static SlotValueView scalarValue(Object value) {
        if (value instanceof ReportScalar scalar) {
            return scalar(scalar);
        }
        if (value instanceof Map<?, ?> encoded) {
            return scalar(scalar(encoded));
        }
        throw unexpectedResult();
    }

    private static TableResultView tableResult(Object value) {
        if (value instanceof ReportTable table) {
            return table(table);
        }
        if (value instanceof ReportRepeatRegionResult region) {
            return region(region);
        }
        if (value instanceof Map<?, ?> encoded) {
            try {
                JsonNode node = CANONICAL_JSON.tree(encoded);
                return encoded.containsKey("regionKey")
                        ? region(CANONICAL_JSON.read(node, ReportRepeatRegionResult.class))
                        : table(CANONICAL_JSON.read(node, ReportTable.class));
            } catch (RuntimeException exception) {
                throw unexpectedResult();
            }
        }
        throw unexpectedResult();
    }

    private static TableView table(ReportTable value) {
        return new TableView(
                value.columns().stream().map(ReportingWebMapper::column).toList(),
                value.rows().stream().map(ReportingWebMapper::tableRow).toList(),
                Integer.toString(value.rowCount() == null ? value.rows().size() : value.rowCount())
        );
    }

    private static TableColumnView column(ReportColumn value) {
        return new TableColumnView(value.columnKey(), value.valueType().name());
    }

    private static TableRowView tableRow(ReportRow value) {
        return new TableRowView(scalars(value.values()));
    }

    private static Map<String, RepeatRegionView> regions(
            Map<String, ReportRepeatRegionResult> values
    ) {
        return mapValues(values, ReportingWebMapper::region);
    }

    private static RepeatRegionView region(ReportRepeatRegionResult value) {
        return new RepeatRegionView(
                value.regionKey(),
                value.rows().stream().map(ReportingWebMapper::repeatRow).toList(),
                value.groups().stream().map(ReportingWebMapper::repeatGroup).toList(),
                scalars(value.regionAggregates()), Integer.toString(value.totalRows())
        );
    }

    public static RepeatRowView repeatRow(ReportRepeatRowResult value) {
        return new RepeatRowView(
                value.rowIndex(), scalar(value.rowKey()), scalars(value.sourceValues()),
                scalars(value.calculatedCells()), value.groupValue() == null ? null : scalar(value.groupValue())
        );
    }

    private static RepeatGroupView repeatGroup(ReportRepeatGroupResult value) {
        return new RepeatGroupView(
                scalar(value.groupValue()),
                value.rows().stream().map(ReportingWebMapper::repeatRow).toList(),
                scalars(value.aggregates()),
                Integer.toString(value.rowCount() == null ? value.rows().size() : value.rowCount())
        );
    }

    private static CellRangeSlotView cellRange(ReportCellRangeSlotValue value) {
        return new CellRangeSlotView(
                value.startCellKey(), value.endCellKey(), scalars(value.values()));
    }

    private static CellRangeSlotView cellRangeValue(Object value) {
        if (value instanceof ReportCellRangeSlotValue range) {
            return cellRange(range);
        }
        if (value instanceof Map<?, ?> encoded) {
            try {
                return cellRange(CANONICAL_JSON.read(CANONICAL_JSON.tree(encoded), ReportCellRangeSlotValue.class));
            } catch (RuntimeException exception) {
                throw unexpectedResult();
            }
        }
        throw unexpectedResult();
    }

    private static ChartSlotView chart(ReportChartSlotValue value) {
        return new ChartSlotView(chartSpec(value.chartSpec()), tableResult(value.tableValue()));
    }

    private static ChartSlotView chartValue(Object value) {
        if (value instanceof ReportChartSlotValue chart) {
            return chart(chart);
        }
        if (value instanceof Map<?, ?> encoded) {
            try {
                return chart(CANONICAL_JSON.read(CANONICAL_JSON.tree(encoded), ReportChartSlotValue.class));
            } catch (RuntimeException exception) {
                throw unexpectedResult();
            }
        }
        throw unexpectedResult();
    }

    private static ChartSpecView chartSpec(ReportChartSpec value) {
        return new ChartSpecView(
                value.tableSlotKey(), value.dimensionColumnKey(), value.measureColumnKeys());
    }

    private static Map<String, ScalarView> scalars(Map<String, ReportScalar> values) {
        return mapValues(values, ReportingWebMapper::scalar);
    }

    private static ScalarView scalar(ReportScalar value) {
        return switch (value) {
            case ReportScalar.NullValue ignored -> new NullScalarView("NULL");
            case ReportScalar.NumberValue number -> new NumberScalarView("NUMBER", number.value());
            case ReportScalar.TextValue text -> new TextScalarView("TEXT", text.value());
            case ReportScalar.BooleanValue bool -> new BooleanScalarView("BOOLEAN", bool.value());
            case ReportScalar.DateValue date -> new DateScalarView("DATE", date.value());
            case ReportScalar.DateTimeValue dateTime ->
                    new DateTimeScalarView("DATETIME", dateTime.value());
            case ReportScalar.ErrorValue error ->
                    new ErrorScalarView("ERROR", error.code(), error.message());
        };
    }

    private static ReportScalar scalar(Map<?, ?> encoded) {
        if (encoded.containsKey("type")) {
            try {
                return CANONICAL_JSON.read(CANONICAL_JSON.tree(encoded), ReportScalar.class);
            } catch (RuntimeException exception) {
                throw unexpectedResult();
            }
        }
        if (encoded.isEmpty()) {
            return ReportScalar.nullValue();
        }
        if (encoded.size() == 1 && encoded.containsKey("value")) {
            return scalarFromRaw(encoded.get("value"));
        }
        if (encoded.size() == 2 && encoded.containsKey("code") && encoded.containsKey("message")) {
            Object code = encoded.get("code");
            Object message = encoded.get("message");
            if (code instanceof String codeText && message instanceof String messageText) {
                return new ReportScalar.ErrorValue(codeText, messageText);
            }
        }
        throw unexpectedResult();
    }

    private static ReportScalar scalarFromRaw(Object value) {
        if (value == null) {
            return ReportScalar.nullValue();
        }
        if (value instanceof BigDecimal decimal) {
            return new ReportScalar.NumberValue(decimal);
        }
        if (value instanceof Number number) {
            return new ReportScalar.NumberValue(new BigDecimal(number.toString()));
        }
        if (value instanceof String text) {
            return ReportScalar.text(text);
        }
        if (value instanceof Boolean bool) {
            return ReportScalar.bool(bool);
        }
        throw unexpectedResult();
    }

    private static <S, T> Map<String, T> mapValues(
            Map<String, S> values,
            Function<S, T> mapper
    ) {
        LinkedHashMap<String, T> mapped = new LinkedHashMap<>();
        values.forEach((key, value) -> mapped.put(key, mapper.apply(value)));
        return Collections.unmodifiableMap(mapped);
    }

    private static <T> T throwUnexpectedResult() {
        throw unexpectedResult();
    }

    private static ReportingRuntimeException unexpectedResult() {
        return new ReportingRuntimeException(
                ReportingErrorCode.INTERNAL_FAILURE,
                ReportingErrorCode.INTERNAL_FAILURE.externalCode()
        );
    }

    private static DatasetFieldView datasetField(ReportDatasetFieldContract value) {
        return new DatasetFieldView(value.fieldKey(), value.valueType().name());
    }

    private static DatasetParameterView datasetParameter(ReportDatasetParameterContract value) {
        return new DatasetParameterView(
                value.parameterKey(), value.valueType().name(), value.required());
    }

    private static FunctionParameterView functionParameter(
            ReportCatalogApplicationService.FunctionParameterContract value
    ) {
        return new FunctionParameterView(
                value.minimumArguments(), value.maximumArguments(),
                value.positionalTypes().stream()
                        .map(types -> types.stream().map(Enum::name).sorted().toList())
                        .toList(),
                value.variadicTypes().stream().map(Enum::name).sorted().toList()
        );
    }

    private static DependencyView dependency(ReportDependency value) {
        return new DependencyView(
                value.dependencyType().name(), value.resourceKey(), id(value.resourceId()),
                value.version(), value.contentDigest()
        );
    }

    private static IssueView issue(ReportValidationIssue value) {
        return new IssueView(value.code(), value.message(), value.location(), value.logicalPath());
    }

    private static String duration(Duration value) {
        return value == null ? null : value.toString();
    }

    private static String id(Long value) {
        return value == null ? null : value.toString();
    }

    private static String id(long value) {
        return Long.toString(value);
    }

    record DefinitionView(
            String id,
            String code,
            String name,
            String description,
            boolean enabled,
            String currentDraftVersionId,
            String currentPublishedVersionId,
            String versionNo,
            Instant createdAt,
            Instant updatedAt,
            Instant archivedAt
    ) {
    }

    record VersionSummaryView(
            String id,
            String reportDefinitionId,
            int revisionNo,
            String status,
            String definitionContentDigest,
            ValidationView validation,
            String versionNo,
            Instant createdAt,
            Instant updatedAt,
            Instant publishedAt,
            Instant archivedAt
    ) {
    }

    record VersionDetailView(
            String id,
            String reportDefinitionId,
            int revisionNo,
            String status,
            String definitionContentDigest,
            ValidationView validation,
            String versionNo,
            Instant createdAt,
            Instant updatedAt,
            Instant publishedAt,
            Instant archivedAt,
            JsonNode definition
    ) {
    }

    record ValidationView(
            boolean successful,
            String definitionContentDigest,
            String compiledPlanDigest,
            List<DependencyView> dependencies,
            List<IssueView> issues,
            Instant validatedAt
    ) {
    }

    record PreviewView(
            Map<String, ScalarView> cellValues,
            Map<String, RepeatRegionView> regionResults,
            Map<String, SlotView> slotResults,
            List<IssueView> diagnostics,
            List<DependencyView> dependencies,
            Map<String, String> datasetExecutionStamps
    ) {
    }

    record ExecutionView(
            String id,
            String reportDefinitionId,
            String reportVersionId,
            String asyncJobId,
            String triggerType,
            String status,
            String errorCode,
            String errorMessage,
            Instant submittedAt,
            Instant startedAt,
            Instant finishedAt,
            String snapshotId,
            boolean snapshotAvailable,
            String versionNo
    ) {
    }

    record SnapshotView(
            String id,
            String executionId,
            String reportDefinitionId,
            String reportVersionId,
            PresentationView presentation,
            SnapshotManifestView manifest,
            Map<String, ScalarView> cellValues,
            Map<String, RepeatRegionView> regionResults,
            Map<String, SlotView> slotResults,
            Instant createdAt
    ) {
    }

    public record SharedSnapshotView(
            String id,
            String executionId,
            String reportDefinitionId,
            String reportVersionId,
            PresentationView presentation,
            SnapshotManifestView manifest,
            Map<String, ScalarView> cellValues,
            Map<String, RepeatRegionView> regionResults,
            Map<String, SlotView> slotResults,
            Instant createdAt,
            JsonNode workbookProjection
    ) {
    }

    record PresentationView(String viewType, String rendererKey, String rendererContractVersion, JsonNode rendererConfig) {
    }

    public record ExportView(String id, String snapshotId, String format, String status, String asyncJobId,
                      String fileCode, String errorCode, String errorMessage, Instant createdAt, Instant finishedAt) {
    }

    record OperationsOverviewView(
            long activeExecutions,
            long activeExports,
            long recentFailures,
            OperationsCacheView cache,
            List<OperationsStorageView> storage,
            List<OperationsFailureView> failures
    ) {
    }

    record OperationsCacheView(
            long hits,
            long misses,
            long puts,
            long invalidations,
            long degraded,
            long estimatedSize,
            double hitRate
    ) {
    }

    record OperationsStorageView(String storageType, long snapshotCount, long payloadBytes, long maxPayloadBytes) {
    }

    record OperationsFailureView(
            String executionId,
            String reportDefinitionId,
            String reportCode,
            String reportName,
            String reportVersionId,
            Integer reportRevisionNo,
            String reportVersionStatus,
            String errorCode,
            Instant submittedAt,
            Instant finishedAt
    ) {
    }

    record OperationsQuotaView(
            String operation,
            String scope,
            long limit,
            long current,
            boolean allowed,
            String reasonCode
    ) {
    }

    record OperationsTrendsView(List<OperationsTrendBucketView> buckets) {
    }

    record OperationsTrendBucketView(
            Instant bucketStart,
            long executions,
            long failedExecutions,
            long exports,
            long snapshots,
            long snapshotBytes
    ) {
    }

    record SnapshotManifestView(
            int schemaVersion,
            String executionId,
            String reportDefinitionId,
            String reportVersionId,
            String definitionContentDigest,
            String compiledPlanDigest,
            String compilerVersion,
            Instant executedAt,
            String zoneId,
            String locale,
            Map<String, String> datasetExecutionStamps,
            Map<String, List<String>> slotSchemas,
            Map<String, String> repeatRegionRowCounts,
            String encodedPayloadBytes
    ) {
    }

    record SlotView(String slotKey, String type, SlotValueView value) {
    }

    sealed interface SlotValueView permits ScalarView, TableResultView,
            CellRangeSlotView, ChartSlotView {
    }

    sealed interface ScalarView extends SlotValueView permits NullScalarView,
            NumberScalarView, TextScalarView, BooleanScalarView, DateScalarView,
            DateTimeScalarView, ErrorScalarView {
    }

    record NullScalarView(String type) implements ScalarView {
    }

    record NumberScalarView(String type,
                            @tools.jackson.databind.annotation.JsonSerialize(using = tools.jackson.databind.ser.std.ToStringSerializer.class) BigDecimal value) implements ScalarView {
    }

    record TextScalarView(String type, String value) implements ScalarView {
    }

    record BooleanScalarView(String type, Boolean value) implements ScalarView {
    }

    record DateScalarView(String type, LocalDate value) implements ScalarView {
    }

    record DateTimeScalarView(String type, Instant value) implements ScalarView {
    }

    record ErrorScalarView(String type, String code, String message) implements ScalarView {
    }

    sealed interface TableResultView extends SlotValueView permits TableView, RepeatRegionView {
    }

    record TableView(
            List<TableColumnView> columns,
            List<TableRowView> rows,
            String rowCount
    ) implements TableResultView {
    }

    record TableColumnView(String columnKey, String valueType) {
    }

    public sealed interface TablePageRowView permits TableRowView, RepeatRowView {
    }

    record TableRowView(Map<String, ScalarView> values) implements TablePageRowView {
    }

    record RepeatRegionView(
            String regionKey,
            List<RepeatRowView> rows,
            List<RepeatGroupView> groups,
            Map<String, ScalarView> regionAggregates,
            String rowCount
    ) implements TableResultView {
    }

    public record RepeatRowView(
            int rowIndex,
            ScalarView rowKey,
            Map<String, ScalarView> sourceValues,
            Map<String, ScalarView> calculatedCells,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) ScalarView groupValue
    ) implements TablePageRowView {
    }

    record RepeatGroupView(
            ScalarView groupValue,
            List<RepeatRowView> rows,
            Map<String, ScalarView> aggregates,
            String rowCount
    ) {
    }

    record CellRangeSlotView(
            String startCellKey,
            String endCellKey,
            Map<String, ScalarView> values
    ) implements SlotValueView {
    }

    record ChartSlotView(
            ChartSpecView chartSpec,
            TableResultView tableValue
    ) implements SlotValueView {
    }

    record ChartSpecView(
            String tableSlotKey,
            String dimensionColumnKey,
            List<String> measureColumnKeys
    ) {
    }

    record DatasetCatalogView(
            String datasetId,
            String datasetCode,
            String datasetName,
            String datasetVersionId,
            int revisionNo,
            String contentDigest,
            int maximumRows,
            List<DatasetParameterView> inputParameters,
            List<DatasetFieldView> outputFields
    ) {
    }

    record DatasetParameterView(String parameterKey, String valueType, boolean required) {
    }

    record DatasetFieldView(String fieldKey, String valueType) {
    }

    record MetricCatalogView(
            String metricId,
            String metricCode,
            String metricName,
            String metricVersionId,
            int revisionNo,
            String datasetId,
            String datasetVersionId,
            String sourceColumn,
            String aggregation,
            String resultType,
            String emptyValuePolicy,
            String contentDigest
    ) {
    }

    record FunctionCatalogView(
            String name,
            String contractVersion,
            List<FunctionParameterView> parameters,
            String returnType,
            String returnInference,
            List<String> allowedScopes,
            boolean deterministic
    ) {
    }

    record FunctionParameterView(
            int minimumArguments,
            int maximumArguments,
            List<List<String>> positionalTypes,
            List<String> variadicTypes
    ) {
    }

    record LimitsView(
            int maximumDatasets,
            int hardMaximumDatasets,
            int maximumSheets,
            int hardMaximumSheets,
            int maximumDagNodes,
            int hardMaximumDagNodes,
            int previewRowsPerDataset,
            int hardPreviewRowsPerDataset,
            int maximumRepeatRows,
            int hardMaximumRepeatRows,
            String inlineSnapshotBytes,
            String hardInlineSnapshotBytes,
            int definitionBytes,
            int hardDefinitionBytes,
            int compiledPlanBytes,
            int hardCompiledPlanBytes,
            int parameterBytes,
            int hardParameterBytes,
            int validationBytes,
            int hardValidationBytes,
            int manifestBytes,
            int hardManifestBytes,
            int maximumValidationIssues,
            int hardMaximumValidationIssues,
            String previewTimeout,
            String hardPreviewTimeout
    ) {
    }

    record RendererDefinitionView(
            String rendererKey,
            String contractVersion,
            String displayName,
            String description,
            List<RendererSlotContractView> requiredSlots,
            List<RendererSlotContractView> optionalSlots,
            List<String> capabilities,
            JsonNode configSchema,
            JsonNode defaultConfig
    ) {
    }

    record RendererSlotContractView(String slotKey, String slotType) {
    }

    record DependencyView(
            String dependencyType,
            String resourceKey,
            String resourceId,
            String version,
            String contentDigest
    ) {
    }

    record IssueView(String code, String message, String location, List<String> logicalPath) {
    }
}
