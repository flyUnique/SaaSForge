package io.saasforge.reporting.application.compilation;

import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportCatalogPage;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetFieldContract;
import io.saasforge.reporting.application.port.ReportDatasetLoadRequest;
import io.saasforge.reporting.application.port.ReportDatasetLoadResult;
import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.application.renderer.ReportRendererSchemaValidator;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.renderer.ReportRendererCapability;
import io.saasforge.reporting.domain.renderer.ReportRendererDefinition;
import io.saasforge.reporting.domain.renderer.ReportRendererSlotContract;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellPosition;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportChartSpec;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDatasetOrder;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportMergedRange;
import io.saasforge.reporting.domain.definition.ReportOverflowPolicy;
import io.saasforge.reporting.domain.definition.ReportParameterDefinition;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportRepeatBand;
import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.definition.ReportRepeatRegionLayout;
import io.saasforge.reporting.domain.definition.ReportResultSlot;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportSortDirection;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.formula.BuiltInReportFunctions;
import io.saasforge.reporting.domain.formula.ReportAggregateOperation;
import io.saasforge.reporting.domain.formula.ReportAggregateScope;
import io.saasforge.reporting.domain.formula.ReportBinaryOperator;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.ReportPlanNode;
import io.saasforge.reporting.domain.plan.ReportPlanNodeType;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.node.JsonNodeFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportCompilerTest {

    @Test
    void publicationRejectsUnknownDisplayFormatsButLegacyDefinitionsRemainReadable() {
        ReportCellDefinition original = cell("amount", ReportScalar.number("1"), ReportValueType.NUMBER);
        var cell = new ReportCellDefinition(original.cellKey(), original.position(), original.kind(), original.valueType(),
                original.label(), original.literal(), original.expression(),
                new ReportCellStyle("unsupported", null, false, false, null, null, null, null, true));
        var definition = workbook(cell, List.of(), List.of(), List.of());
        assertThat(compiler().validate(context(), definition).valid()).isTrue();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(compiler().compileForPublication(context(), definition).issues()).extracting(issue -> issue.code())
                    .contains("REPORT_UNSUPPORTED_DISPLAY_FORMAT");
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    @Test
    void rowFilterIsTypedScopedAndStoredInPlan() {
        ReportExpression valid = new ReportExpression.Binary(ReportBinaryOperator.GREATER_THAN,
                new ReportExpression.RowFieldRef("orders", "amount"),
                new ReportExpression.Literal(ReportScalar.number("0")));
        ReportRepeatRegion filtered = filteredRegion(valid);
        ReportCompilationResult result = compiler().validate(context(), workbook(
                cell("amount_copy", new ReportExpression.RowFieldRef("orders", "amount"), ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(filtered), List.of()));
        assertThat(result.valid()).as(result.issues().toString()).isTrue();
        assertThat((ReportPlanNode.RowMapNode) result.plan().nodes().get("rowmap:orders"))
                .extracting(ReportPlanNode.RowMapNode::rowFilter).isEqualTo(valid);
        for (ReportExpression invalid : List.of(
                new ReportExpression.RowFieldRef("orders", "amount"),
                new ReportExpression.Binary(ReportBinaryOperator.GREATER_THAN,
                        new ReportExpression.RowFieldRef("other_region", "amount"),
                        new ReportExpression.Literal(ReportScalar.number("0"))),
                new ReportExpression.Binary(ReportBinaryOperator.GREATER_THAN,
                        new ReportExpression.CellRef("amount_copy"),
                        new ReportExpression.Literal(ReportScalar.number("0"))))) {
            assertThat(compiler().validate(context(), workbook(
                    cell("amount_copy", new ReportExpression.RowFieldRef("orders", "amount"), ReportValueType.NUMBER),
                    List.of(dataset("sales")), List.of(filteredRegion(invalid)), List.of())).valid()).isFalse();
        }
    }

    private static ReportRepeatRegion filteredRegion(ReportExpression filter) {
        return new ReportRepeatRegion("orders", "sales", "row", "order_id", null,
                new ReportRepeatBand(2, 4), null, null, null, null, null,
                100, ReportOverflowPolicy.SHIFT_DOWN, filter);
    }

    @Test
    void customPresentationRequiresRegisteredRenderer() {
        ReportDefinitionPayload definition = definitionWithPresentation(
                ReportPresentation.custom("unknown_report", "v1", objectNode()));

        ReportCompilationResult result = compilerWithRendererCatalog(emptyCatalog()).validate(context(), definition);

        assertThat(result.issues())
                .extracting(ReportValidationIssue::code)
                .contains("REPORT_RENDERER_UNKNOWN");
    }

    @Test
    void customPresentationRejectsKnownRendererWithWrongContractVersion() {
        ReportDefinitionPayload definition = definitionWithPresentation(
                ReportPresentation.custom("operation_summary", "v2", objectNode()));

        ReportCompilationResult result = compilerWithRendererCatalog(catalogWith(
                renderer("operation_summary", "v1", List.of(), List.of(), objectNode())))
                .validate(context(), definition);

        assertThat(result.issues()).extracting(ReportValidationIssue::code)
                .contains("REPORT_RENDERER_CONTRACT_VERSION_MISMATCH");
    }

    @Test
    void customPresentationRequiresScreenCapability() {
        ReportDefinitionPayload definition = definitionWithPresentation(
                ReportPresentation.custom("operation_summary", "v1", objectNode()));

        ReportCompilationResult result = compilerWithRendererCatalog(catalogWith(renderer(
                "operation_summary", "v1", List.of(), List.of(), objectNode(),
                Set.of(ReportRendererCapability.PRINT))))
                .validate(context(), definition);

        assertThat(result.issues()).extracting(ReportValidationIssue::code)
                .contains("REPORT_RENDERER_SCREEN_UNSUPPORTED");
    }

    @Test
    void customPresentationAddsRendererDependency() {
        ReportDefinitionPayload definition = definitionWithPresentation(
                ReportPresentation.custom("operation_summary", "v1", objectNode()));

        ReportCompilationResult result = compilerWithRendererCatalog(catalogWith(
                renderer("operation_summary", "v1", List.of(), List.of(), objectNode())))
                .validate(context(), definition);

        assertThat(result.valid()).isTrue();
        assertThat(result.dependencies())
                .anySatisfy(dependency -> {
                    assertThat(dependency.dependencyType()).isEqualTo(ReportDependencyType.REPORT_RENDERER);
                    assertThat(dependency.resourceKey()).isEqualTo("operation_summary");
                    assertThat(dependency.version()).isEqualTo("v1");
                    assertThat(dependency.contentDigest()).hasSize(64);
                });
    }

    @Test
    void customPresentationRequiresDeclaredResultSlots() {
        ReportDefinitionPayload definition = definitionWithPresentation(
                ReportPresentation.custom("operation_summary", "v1", objectNode()));

        ReportCompilationResult result = compilerWithRendererCatalog(catalogWith(renderer(
                "operation_summary", "v1",
                List.of(new ReportRendererSlotContract("summary", ReportSlotType.SCALAR)), List.of(), objectNode())))
                .validate(context(), definition);

        assertThat(result.issues()).extracting(ReportValidationIssue::code)
                .contains("REPORT_RENDERER_REQUIRED_SLOT_MISSING");
    }

    @Test
    void customPresentationRejectsIncompatibleOptionalSlotType() {
        ReportDefinitionPayload definition = new ReportDefinitionPayload(1, "Report", List.of(), List.of(),
                new ReportWorkbook(List.of(new ReportSheetDefinition("sheet", "Sheet", List.of(
                        cell("result", ReportScalar.text("value"), ReportValueType.TEXT)), List.of(), List.of()))),
                List.of(new ReportResultSlot("summary", ReportSlotType.SCALAR,
                null, null, "result", null, null, null, null)),
                ReportPresentation.custom("operation_summary", "v1", objectNode()), ZoneId.of("UTC"), Locale.ROOT);

        ReportCompilationResult result = compilerWithRendererCatalog(catalogWith(renderer(
                "operation_summary", "v1", List.of(),
                List.of(new ReportRendererSlotContract("summary", ReportSlotType.TABLE)), objectNode())))
                .validate(context(), definition);

        assertThat(result.issues()).extracting(ReportValidationIssue::code)
                .contains("REPORT_RENDERER_SLOT_TYPE_MISMATCH");
    }

    @Test
    void customPresentationRejectsConfigOutsideRendererSchema() {
        ReportDefinitionPayload definition = definitionWithPresentation(ReportPresentation.custom(
                "operation_summary", "v1", objectNode().put("unknown", true)));
        tools.jackson.databind.node.ObjectNode schema = objectNode();
        schema.put("type", "object");
        schema.set("properties", objectNode().set("title", objectNode().put("type", "string")));
        schema.put("additionalProperties", false);

        ReportCompilationResult result = compilerWithRendererCatalog(catalogWith(renderer(
                "operation_summary", "v1", List.of(), List.of(), schema))).validate(context(), definition);

        assertThat(result.issues()).extracting(ReportValidationIssue::code)
                .contains("REPORT_RENDERER_CONFIG_INVALID");
    }

    @Test
    void operationSummaryV2AcceptsItsDefaultConfigAndRejectsInvalidConfigs() {
        ReportRendererCatalog catalog = new ReportRendererCatalog(List.of(new BuiltInReportRendererContributor()));
        ReportCompiler compiler = compilerWithRendererCatalog(catalog);
        ReportPresentation defaultPresentation = ReportPresentation.custom("operation_summary", "v2",
                catalog.find("operation_summary", "v2").orElseThrow().defaultConfig());

        assertThat(compiler.validate(context(), definitionWithPresentation(defaultPresentation)).valid()).isTrue();

        List<ReportPresentation> invalidPresentations = List.of(
                ReportPresentation.custom("operation_summary", "v2", objectNode()
                        .put("density", "SPACIOUS")
                        .put("showSlotTitles", true)
                        .put("emptyText", "暂无数据")
                        .put("tablePageSize", 20)),
                ReportPresentation.custom("operation_summary", "v2", objectNode()
                        .put("showSlotTitles", true)
                        .put("emptyText", "暂无数据")
                        .put("tablePageSize", 20)),
                ReportPresentation.custom("operation_summary", "v2", objectNode()
                        .put("density", "COMFORTABLE")
                        .put("showSlotTitles", true)
                        .put("emptyText", "暂无数据")
                        .put("tablePageSize", 20)
                        .put("unexpected", true)),
                ReportPresentation.custom("operation_summary", "v2", objectNode()
                        .put("density", "COMFORTABLE")
                        .put("showSlotTitles", true)
                        .put("emptyText", "暂无数据")
                        .put("tablePageSize", 20.5))
        );

        assertThat(invalidPresentations)
                .allSatisfy(presentation -> assertThat(compiler.validate(context(), definitionWithPresentation(presentation))
                        .issues())
                        .extracting(ReportValidationIssue::code)
                        .contains("REPORT_RENDERER_CONFIG_INVALID"));
    }

    @Test
    void metric_refs_are_resolved_version_pinned_and_checked_against_report_datasets() {
        RecordingBiPort port = new RecordingBiPort();
        ReportDefinitionPayload definition = workbook(cell("metric_total",
                new ReportExpression.MetricRef(null, 9001L), ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(), List.of());

        ReportCompilationResult result = compiler(port).validate(context(), definition);

        assertThat(result.valid()).isTrue();
        assertThat(result.dependencies()).anySatisfy(dependency -> {
            assertThat(dependency.dependencyType()).isEqualTo(ReportDependencyType.BI_METRIC_VERSION);
            assertThat(dependency.resourceId()).isEqualTo(9001L);
            assertThat(dependency.resourceKey()).isEqualTo("metric:revenue_total");
        });
        assertThat(port.resolvedMetrics).containsExactly("INSPECT:null:9001");

        port.metricDatasetVersionId = 999L;
        ReportCompilationResult mismatch = compiler(port).validate(context(), definition);
        assertThat(mismatch.valid()).isFalse();
        assertThat(mismatch.issues()).extracting(issue -> issue.code())
                .contains("REPORT_METRIC_DATASET_VERSION_MISMATCH");
    }

    @Test
    void nested_data_expressions_are_recursively_rewritten_without_raw_data_refs() {
        ReportExpression expression = new ReportExpression.FunctionCall("ROUND", List.of(
                new ReportExpression.Conditional(
                        new ReportExpression.Binary(ReportBinaryOperator.GREATER_THAN,
                                new ReportExpression.Lookup("sales", "order_id", "amount",
                                        new ReportExpression.RowFieldRef("orders", "order_id"),
                                        new ReportExpression.Literal(ReportScalar.number("0"))),
                                new ReportExpression.Literal(ReportScalar.number("10"))),
                        new ReportExpression.Binary(ReportBinaryOperator.ADD,
                                new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                                        ReportAggregateScope.CURRENT_REGION,
                                        new ReportExpression.RowFieldRef("orders", "amount")),
                                new ReportExpression.MetricRef(900L, null)),
                        new ReportExpression.DatasetFieldRef("sales", "amount")),
                new ReportExpression.Literal(ReportScalar.number("0"))));
        ReportDefinitionPayload definition = workbook(cell("nested", expression, ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(region("orders", "sales")), List.of());

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isTrue();
        CompiledReportPlan plan = result.plan();
        assertThat(containsUnresolvedDataExpression(plan.formulaForCell("nested"))).isFalse();
        assertThat(plan.nodes().values()).filteredOn(node -> node.nodeType() == ReportPlanNodeType.AGGREGATE)
                .extracting(node -> ((ReportPlanNode.AggregateNode) node).operation())
                .contains(ReportAggregateOperation.SUM, ReportAggregateOperation.SUM);
        assertThat(plan.nodes().values()).filteredOn(node -> node.nodeType() == ReportPlanNodeType.LOOKUP_INDEX)
                .hasSize(1);
    }

    @Test
    void dataset_schema_drives_field_validation_and_valid_non_id_row_fields_compile() {
        ReportDefinitionPayload valid = workbook(cell("customer_name",
                new ReportExpression.RowFieldRef("orders", "customer"), ReportValueType.TEXT),
                List.of(new ReportDatasetBinding("sales", 20L, Map.of(),
                        List.of("order_id", "customer"), List.of(new ReportDatasetOrder(
                        "order_id", ReportSortDirection.ASC)), Set.of("order_id"), 100)),
                List.of(region("orders", "sales")), List.of());

        assertThat(compiler().validate(context(), valid).valid()).isTrue();

        ReportDefinitionPayload invalid = workbook(cell("bad",
                new ReportExpression.DatasetFieldRef("sales", "missing"), ReportValueType.NUMBER),
                List.of(new ReportDatasetBinding("sales", 20L, Map.of(),
                        List.of("order_id", "missing"), List.of(new ReportDatasetOrder(
                        "order_id", ReportSortDirection.ASC)), Set.of("order_id"), 100)),
                List.of(region("orders", "sales")), List.of());

        ReportCompilationResult result = compiler().validate(context(), invalid);
        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).extracting(issue -> issue.code())
                .contains("REPORT_DATASET_FIELD_UNKNOWN", "REPORT_DATASET_SELECTED_FIELD_UNKNOWN");
    }

    @Test
    void row_field_refs_require_item_band_and_group_aggregates_require_group_by() {
        ReportDefinitionPayload outside = workbook(cell("outside", 0, 0,
                new ReportExpression.RowFieldRef("orders", "amount"), ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(region("orders", "sales")), List.of());

        ReportCompilationResult outsideResult = compiler().validate(context(), outside);
        assertThat(outsideResult.valid()).isFalse();
        assertThat(outsideResult.issues()).extracting(issue -> issue.code())
                .contains("REPORT_ROW_FIELD_SCOPE");

        ReportDefinitionPayload groupAggregate = workbook(cell("group_sum",
                new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                        ReportAggregateScope.CURRENT_GROUP,
                        new ReportExpression.RowFieldRef("orders", "amount")), ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(region("orders", "sales")), List.of());

        ReportCompilationResult groupResult = compiler().validate(context(), groupAggregate);
        assertThat(groupResult.valid()).isFalse();
        assertThat(groupResult.issues()).extracting(issue -> issue.code())
                .contains("REPORT_GROUP_BY_REQUIRED");
    }

    @Test
    void currentGroupAggregateInGroupFooterCompilesForEachGroup() {
        ReportRepeatRegion grouped = new ReportRepeatRegion(
                "orders", "sales", "row", "order_id", null,
                new ReportRepeatBand(2, 4), "customer", null,
                new ReportRepeatBand(5, 5), null, 100,
                ReportOverflowPolicy.SHIFT_DOWN);
        ReportDefinitionPayload definition = workbook(cell("group_footer", 5, 0,
                new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                        ReportAggregateScope.CURRENT_GROUP,
                        new ReportExpression.RowFieldRef("orders", "amount")), ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(grouped), List.of());

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).as(result.issues().toString()).isTrue();
    }

    @Test
    void slot_sources_are_reflected_in_dependency_keys_and_layers() {
        ReportDefinitionPayload definition = workbook(cell("title", ReportScalar.text("Orders"),
                        ReportValueType.TEXT),
                List.of(dataset("sales")), List.of(region("orders", "sales")),
                List.of(
                        new ReportResultSlot("dataset_table", ReportSlotType.TABLE, "sales",
                                null, null, null, null, null, null),
                        new ReportResultSlot("region_table", ReportSlotType.TABLE, null,
                                "orders", null, null, null, null, null),
                        new ReportResultSlot("copied_table", ReportSlotType.TABLE, null,
                                null, null, "dataset_table", null, null, null),
                        new ReportResultSlot("chart", ReportSlotType.CHART, null, null,
                                null, null, null, null, new ReportChartSpec(
                                "dataset_table", "order_id", List.of("amount")))));

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isTrue();
        assertThat(result.plan().nodes().get("slot:dataset_table").dependencyKeys())
                .containsExactly("dataset:sales");
        assertThat(result.plan().nodes().get("slot:region_table").dependencyKeys())
                .containsExactly("rowmap:orders");
        assertThat(result.plan().nodes().get("slot:copied_table").dependencyKeys())
                .containsExactly("slot:dataset_table");
        assertThat(result.plan().nodes().get("slot:chart").dependencyKeys())
                .containsExactly("slot:dataset_table");
        assertThat(layerIndex(result.plan(), "slot:chart"))
                .isGreaterThan(layerIndex(result.plan(), "slot:dataset_table"));
    }

    @Test
    void cellRangeSlotDependsOnInteriorFormulaCellsInsidePhysicalRectangleOnly() {
        ReportDefinitionPayload definition = workbook(List.of(
                        cell("range_start", 0, 0, ReportScalar.text("start"), ReportValueType.TEXT),
                        cell("inside_formula", 0, 1, new ReportExpression.Literal(ReportScalar.number("7")),
                                ReportValueType.NUMBER),
                        cell("range_end", 0, 2, ReportScalar.text("end"), ReportValueType.TEXT),
                        cell("outside_formula", 1, 1, new ReportExpression.Literal(ReportScalar.number("9")),
                                ReportValueType.NUMBER)),
                List.of(), List.of(), List.of(),
                List.of(new ReportResultSlot("range", ReportSlotType.CELL_RANGE, null, null,
                        null, null, "range_start", "range_end", null)));

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isTrue();
        assertThat(result.plan().nodes().get("slot:range").dependencyKeys())
                .containsExactly("cell:inside_formula");
        assertThat(layerIndex(result.plan(), "slot:range"))
                .isGreaterThan(layerIndex(result.plan(), "cell:inside_formula"));
        assertThat(result.plan().layers().stream().flatMap(layer -> layer.nodeKeys().stream()))
                .doesNotContain("cell:range_start", "cell:range_end");
    }

    @Test
    void crossSheetCellRangeIsRejectedDuringCompilation() {
        ReportResultSlot slot = new ReportResultSlot("cross_sheet", ReportSlotType.CELL_RANGE,
                null, null, null, null, "range_start", "range_end", null);
        ReportDefinitionPayload definition = new ReportDefinitionPayload(
                1,
                "Report",
                List.of(),
                List.of(),
                new ReportWorkbook(List.of(
                        new ReportSheetDefinition("summary", "Summary",
                                List.of(cell("summary", "range_start", 0, 0)), List.of(), List.of()),
                        new ReportSheetDefinition("detail", "Detail",
                                List.of(cell("detail", "range_end", 0, 0)), List.of(), List.of()))),
                List.of(slot),
                new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"),
                Locale.ROOT);

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).anySatisfy(issue -> {
            assertThat(issue.code()).isEqualTo("REPORT_SLOT_RANGE_SHEET");
            assertThat(issue.location()).isEqualTo("resultSlots/cross_sheet/endCellKey");
            assertThat(issue.logicalPath()).containsExactly("resultSlots", "cross_sheet", "endCellKey");
        });
    }

    @Test
    void formula_cell_dependencies_include_referenced_literal_cells_as_static_nodes() {
        ReportDefinitionPayload definition = workbook(List.of(
                        cell("margin_base", 3, 1, ReportScalar.number("100"), ReportValueType.NUMBER),
                        cell("revenue_total", 3, 3, ReportScalar.number("25"), ReportValueType.NUMBER),
                        cell("profit_rate", 3, 4, new ReportExpression.Binary(
                                ReportBinaryOperator.DIVIDE,
                                new ReportExpression.CellRef("revenue_total"),
                                new ReportExpression.CellRef("margin_base")), ReportValueType.NUMBER)),
                List.of(), List.of(), List.of(), List.of());

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isTrue();
        assertThat(result.plan().nodes().keySet())
                .contains("cell:margin_base", "cell:revenue_total", "cell:profit_rate");
        assertThat(result.plan().nodes().get("cell:profit_rate").dependencyKeys())
                .containsExactly("cell:margin_base", "cell:revenue_total");
        assertThat(layerIndex(result.plan(), "cell:margin_base"))
                .isLessThan(layerIndex(result.plan(), "cell:profit_rate"));
        assertThat(layerIndex(result.plan(), "cell:revenue_total"))
                .isLessThan(layerIndex(result.plan(), "cell:profit_rate"));
        assertThat(result.plan().layers().stream().flatMap(layer -> layer.nodeKeys().stream()))
                .allSatisfy(nodeKey -> assertThat(result.plan().nodes()).containsKey(nodeKey));
    }

    @Test
    void governed_dataset_lookup_and_order_contracts_are_enforced() {
        ReportDefinitionPayload badMaximumRows = workbook(cell("ok", ReportScalar.number("1"),
                        ReportValueType.NUMBER),
                List.of(new ReportDatasetBinding("sales", 20L, Map.of(),
                        List.of("order_id"), List.of(new ReportDatasetOrder(
                        "order_id", ReportSortDirection.ASC)), Set.of("order_id"), 501)),
                List.of(), List.of());
        assertThat(compiler().validate(context(), badMaximumRows).issues()).extracting(issue -> issue.code())
                .contains("REPORT_DATASET_ROW_LIMIT");

        ReportDefinitionPayload badLookup = workbook(cell("lookup",
                        new ReportExpression.Lookup("sales", "customer", "missing_value",
                                new ReportExpression.Literal(ReportScalar.text("Acme")), null),
                        ReportValueType.TEXT),
                List.of(dataset("sales")), List.of(), List.of());
        assertThat(compiler().validate(context(), badLookup).issues()).extracting(issue -> issue.code())
                .contains("REPORT_LOOKUP_KEY_NOT_UNIQUE", "REPORT_LOOKUP_VALUE_FIELD_UNKNOWN");

        ReportDefinitionPayload badOrder = workbook(cell("ok", ReportScalar.number("1"),
                        ReportValueType.NUMBER),
                List.of(new ReportDatasetBinding("sales", 20L, Map.of(),
                        List.of("order_id", "amount"), List.of(new ReportDatasetOrder(
                        "day", ReportSortDirection.ASC)), Set.of("customer"), 100)),
                List.of(region("orders", "sales")), List.of());
        assertThat(compiler().validate(context(), badOrder).issues()).extracting(issue -> issue.code())
                .contains("REPORT_DATASET_ORDER_FIELD", "REPORT_DATASET_NONDETERMINISTIC_ORDER");
    }

    @Test
    void merged_ranges_crossing_region_boundaries_and_issue_caps_are_stable() {
        List<ReportCellDefinition> cells = new ArrayList<>();
        cells.add(cell("before", 0, 0, ReportScalar.text("before"), ReportValueType.TEXT));
        cells.add(cell("inside", 2, 0, ReportScalar.text("inside"), ReportValueType.TEXT));
        cells.add(cell("after", 6, 0, ReportScalar.text("after"), ReportValueType.TEXT));
        ReportDefinitionPayload down = workbook(cells, List.of(dataset("sales")),
                List.of(new ReportMergedRange("before", "inside")),
                List.of(region("orders", "sales")), List.of());
        ReportDefinitionPayload up = workbook(cells, List.of(dataset("sales")),
                List.of(new ReportMergedRange("inside", "after")),
                List.of(region("orders", "sales")), List.of());

        assertThat(compiler().validate(context(), down).issues()).extracting(issue -> issue.code())
                .contains("REPORT_MERGED_RANGE_CROSSES_REGION");
        assertThat(compiler().validate(context(), up).issues()).extracting(issue -> issue.code())
                .contains("REPORT_MERGED_RANGE_CROSSES_REGION");

        List<ReportDatasetBinding> tooManyDatasets = new ArrayList<>();
        for (int index = 0; index < 210; index++) {
            tooManyDatasets.add(new ReportDatasetBinding("ds" + index, 20L, Map.of(),
                    List.of("missing" + index), List.of(), Set.of(), 999));
        }
        ReportingProperties properties = new ReportingProperties();
        properties.getLimits().setMaximumValidationIssues(200);
        ReportCompilationResult capped = compiler(new RecordingBiPort(), properties).validate(context(),
                workbook(cell("ok", ReportScalar.number("1"), ReportValueType.NUMBER),
                        tooManyDatasets, List.of(), List.of()));
        assertThat(capped.issues()).hasSize(200);
        assertThat(capped.issues()).extracting(issue -> issue.code())
                .contains("REPORT_VALIDATION_LIMIT_EXCEEDED");
    }

    @Test
    void merged_ranges_crossing_persisted_region_layout_boundaries_are_rejected() {
        ReportRepeatRegion region = new ReportRepeatRegion("orders", "sales", "row", "order_id",
                null, new ReportRepeatBand(2, 4), null, null, null, null,
                new ReportRepeatRegionLayout(1, 1), 100, ReportOverflowPolicy.SHIFT_DOWN);
        ReportDefinitionPayload definition = workbook(List.of(
                cell("merge_start", 2, 0, ReportScalar.text("start"), ReportValueType.TEXT),
                cell("merge_end", 2, 2, ReportScalar.text("end"), ReportValueType.TEXT)),
                List.of(dataset("sales")), List.of(new ReportMergedRange("merge_start", "merge_end")),
                List.of(region), List.of());

        assertThat(compiler().validate(context(), definition).issues()).extracting(issue -> issue.code())
                .contains("REPORT_MERGED_RANGE_CROSSES_REGION");
    }

    @Test
    void aggregate_node_keys_are_digest_derived_and_deterministic() {
        ReportExpression aggregate = new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                ReportAggregateScope.DATASET, new ReportExpression.DatasetFieldRef("sales", "amount"));
        ReportDefinitionPayload first = workbook(cell("total", aggregate, ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(), List.of());
        ReportDefinitionPayload second = workbook(cell("total", aggregate, ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(), List.of());

        ReportCompilationResult firstResult = compiler().validate(context(), first);
        ReportCompilationResult secondResult = compiler().validate(context(), second);

        assertThat(firstResult.valid()).isTrue();
        String aggregateKey = firstResult.plan().nodes().keySet().stream()
                .filter(key -> key.startsWith("aggregate_"))
                .findFirst().orElseThrow();
        assertThat(aggregateKey).matches("aggregate_[0-9a-f]{16}");
        assertThat(aggregateKey).isNotEqualTo("aggregate_"
                + Integer.toUnsignedString(new ReportCanonicalJson().write(aggregate).hashCode(), 36));
        assertThat(secondResult.plan().nodes().keySet()).contains(aggregateKey);
    }

    @Test
    void validation_uses_inspect_and_publication_requires_transaction() {
        RecordingBiPort port = new RecordingBiPort();
        compiler(port).validate(context(), workbook(cell("ok", ReportScalar.number("1"),
                ReportValueType.NUMBER), List.of(dataset("sales")), List.of(), List.of()));

        assertThat(port.datasetModes).containsExactly(ReportDependencyResolutionMode.INSPECT);
        assertThatThrownBy(() -> compiler(port).compileForPublication(context(), workbook(
                cell("ok", ReportScalar.number("1"), ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(), List.of())))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void selectedPublicationUsesIndependentExactCurrentAndPinnedDependencyRules() {
        var port = new RecordingBiPort();
        var definition = workbook(cell("metric_total", new ReportExpression.MetricRef(null, 9001L), ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(), List.of());
        var selections = new ReportDependencySelections(Map.of(
                new ReportDependencySelections.Reference(ReportDependencyType.BI_DATASET_VERSION, 20L),
                ReportDependencySelections.Selection.PINNED,
                new ReportDependencySelections.Reference(ReportDependencyType.BI_METRIC_VERSION, 9001L),
                ReportDependencySelections.Selection.CURRENT));
        var compiler = compiler(port);
        assertThat(compiler.previewSelectedPublication(context(), definition, selections).valid()).isTrue();
        assertThat(port.datasetResolutions).containsExactly("INSPECT_PINNED:20");
        assertThat(port.resolvedMetrics).containsExactly("INSPECT:null:9001");
        port.datasetResolutions.clear();
        port.resolvedMetrics.clear();
        assertThatThrownBy(() -> compiler.compileSelectedPublication(context(), definition, selections))
                .hasMessage("report publication compilation requires an active transaction");
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(compiler.compileSelectedPublication(context(), definition, selections).valid()).isTrue();
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        assertThat(port.datasetResolutions).containsExactly("INSPECT_PINNED:20", "LOCK_PINNED_FOR_PUBLICATION:20");
        assertThat(port.resolvedMetrics).containsExactly("INSPECT:null:9001", "LOCK_FOR_PUBLICATION:null:9001");
        assertThatThrownBy(() -> compiler.previewSelectedPublication(context(), definition,
                new ReportDependencySelections(Map.of())))
                .hasMessage("REPORT_PUBLICATION_SELECTION_INCOMPLETE");
        var extra = new LinkedHashMap<>(selections.selections());
        extra.put(new ReportDependencySelections.Reference(ReportDependencyType.BI_DATASET_VERSION, 30L),
                ReportDependencySelections.Selection.CURRENT);
        assertThatThrownBy(() -> compiler.previewSelectedPublication(context(), definition, new ReportDependencySelections(extra)))
                .hasMessage("REPORT_PUBLICATION_SELECTION_MISMATCH");
    }

    @Test
    void nonExecutableContentKeepsExactIndependentVersionRolesAndLocking() {
        var port = new RecordingBiPort();
        var definition = workbook(cell("metric_total", new ReportExpression.MetricRef(null, 9001L), ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(), List.of());
        var selections = new ReportDependencySelections(Map.of(
                new ReportDependencySelections.Reference(ReportDependencyType.BI_DATASET_VERSION, 20L), ReportDependencySelections.Selection.PINNED,
                new ReportDependencySelections.Reference(ReportDependencyType.BI_METRIC_VERSION, 9001L), ReportDependencySelections.Selection.CURRENT));
        var compiler = compiler(port);
        assertThat(compiler.previewSelectedContent(context(), definition, selections).valid()).isTrue();
        assertThat(port.datasetResolutions).containsExactly("INSPECT_PINNED_CONTENT:20");
        assertThat(port.resolvedMetrics).containsExactly("INSPECT_CONTENT:null:9001");
        port.datasetResolutions.clear();
        port.resolvedMetrics.clear();
        assertThatThrownBy(() -> compiler.compileSelectedContent(context(), definition, selections))
                .hasMessage("report publication compilation requires an active transaction");
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(compiler.compileSelectedContent(context(), definition, selections).valid()).isTrue();
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        assertThat(port.datasetResolutions).containsExactly("INSPECT_PINNED_CONTENT:20", "LOCK_PINNED_CONTENT_FOR_PUBLICATION:20");
        assertThat(port.resolvedMetrics).containsExactly("INSPECT_CONTENT:null:9001", "LOCK_CONTENT_FOR_PUBLICATION:null:9001");
    }

    @Test
    void publication_locks_bi_resources_by_stable_type_and_id_not_report_local_key() {
        RecordingBiPort port = new RecordingBiPort();
        ReportDefinitionPayload definition = workbook(cell("ok", ReportScalar.number("1"),
                        ReportValueType.NUMBER),
                List.of(
                        new ReportDatasetBinding("a_late", 30L, Map.of(),
                                List.of("order_id"), List.of(), Set.of("order_id"), 100),
                        new ReportDatasetBinding("z_early", 20L, Map.of(),
                                List.of("order_id"), List.of(), Set.of("order_id"), 100)),
                List.of(), List.of());

        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            ReportCompilationResult result = compiler(port).compileForPublication(context(), definition);
            assertThat(result.valid()).isTrue();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }

        assertThat(port.datasetResolutions.stream()
                .filter(call -> call.startsWith("LOCK_FOR_PUBLICATION"))
                .toList())
                .containsExactly("LOCK_FOR_PUBLICATION:20",
                        "LOCK_FOR_PUBLICATION:30");
    }

    @Test
    void dataset_parameter_bindings_depend_on_parameter_refs_and_are_source_type_checked() {
        ReportExpression dateBinding = new ReportExpression.FunctionCall("DATE", List.of(
                new ReportExpression.ParameterRef("year"),
                new ReportExpression.Literal(ReportScalar.number("1")),
                new ReportExpression.Literal(ReportScalar.number("1"))));
        ReportDefinitionPayload valid = workbook(List.of(new ReportParameterDefinition(
                        "year", ReportValueType.NUMBER, true, null)),
                cell("ok", ReportScalar.number("1"), ReportValueType.NUMBER),
                List.of(new ReportDatasetBinding("sales", 20L,
                        Map.of("start_date", dateBinding), List.of("order_id"),
                        List.of(), Set.of("order_id"), 100)),
                List.of(), List.of());

        ReportCompilationResult result = compiler().validate(context(), valid);

        assertThat(result.valid()).isTrue();
        assertThat(result.plan().nodes().get("dataset:sales").dependencyKeys())
                .containsExactly("parameter:year");
        assertThat(result.dependencies()).anySatisfy(dependency -> {
            assertThat(dependency.dependencyType()).isEqualTo(ReportDependencyType.REPORT_FUNCTION);
            assertThat(dependency.resourceKey()).isEqualTo("DATE");
        });

        ReportDefinitionPayload unknownParameter = workbook(cell("ok", ReportScalar.number("1"),
                        ReportValueType.NUMBER),
                List.of(new ReportDatasetBinding("sales", 20L,
                        Map.of("start_date", new ReportExpression.ParameterRef("missing")),
                        List.of("order_id"), List.of(), Set.of("order_id"), 100)),
                List.of(), List.of());
        assertThat(compiler().validate(context(), unknownParameter).issues())
                .extracting(issue -> issue.code())
                .contains("REPORT_UNKNOWN_PARAMETER");

        ReportDefinitionPayload badFunction = workbook(cell("ok", ReportScalar.number("1"),
                        ReportValueType.NUMBER),
                List.of(new ReportDatasetBinding("sales", 20L,
                        Map.of("threshold", new ReportExpression.FunctionCall("ABS", List.of(
                                new ReportExpression.Literal(ReportScalar.text("not-number"))))),
                        List.of("order_id"), List.of(), Set.of("order_id"), 100)),
                List.of(), List.of());
        assertThat(compiler().validate(context(), badFunction).issues())
                .extracting(issue -> issue.code())
                .contains("REPORT_FORMULA_TYPE_ERROR");
    }

    @Test
    void compiled_only_function_calls_are_rewritten_into_plan_nodes() {
        ReportExpression expression = new ReportExpression.Binary(ReportBinaryOperator.ADD,
                new ReportExpression.FunctionCall("SUM", List.of(
                        new ReportExpression.RowFieldRef("orders", "amount"))),
                new ReportExpression.FunctionCall("LOOKUP", List.of(
                        new ReportExpression.Literal(ReportScalar.text("sales")),
                        new ReportExpression.Literal(ReportScalar.text("order_id")),
                        new ReportExpression.Literal(ReportScalar.text("amount")),
                        new ReportExpression.RowFieldRef("orders", "order_id"),
                        new ReportExpression.Literal(ReportScalar.number("0")))));
        ReportDefinitionPayload definition = workbook(cell("compiled_functions", expression,
                        ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(region("orders", "sales")), List.of());

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isTrue();
        assertThat(containsCompiledOnlyFunctionCall(result.plan().formulaForCell("compiled_functions")))
                .isFalse();
        assertThat(result.plan().nodes().values()).filteredOn(
                node -> node.nodeType() == ReportPlanNodeType.AGGREGATE).hasSize(1);
        assertThat(result.plan().nodes().values()).filteredOn(
                node -> node.nodeType() == ReportPlanNodeType.LOOKUP_INDEX).hasSize(1);
    }

    @Test
    void aggregate_source_metadata_uses_typed_expression_dependencies_and_rejects_ambiguous_datasets() {
        ReportExpression composite = new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                ReportAggregateScope.CURRENT_REGION,
                new ReportExpression.Binary(ReportBinaryOperator.ADD,
                        new ReportExpression.RowFieldRef("orders", "amount"),
                        new ReportExpression.Literal(ReportScalar.number("1"))));
        ReportDefinitionPayload valid = workbook(cell("composite_sum", composite,
                        ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(region("orders", "sales")), List.of());

        ReportCompilationResult result = compiler().validate(context(), valid);

        assertThat(result.valid()).isTrue();
        ReportPlanNode.AggregateNode aggregateNode = result.plan().nodes().values().stream()
                .filter(node -> node.nodeType() == ReportPlanNodeType.AGGREGATE)
                .map(ReportPlanNode.AggregateNode.class::cast)
                .findFirst().orElseThrow();
        assertThat(aggregateNode.valueType()).isEqualTo(ReportValueType.NUMBER);
        assertThat(aggregateNode.dependencyKeys()).containsExactly("rowmap:orders");

        ReportExpression ambiguous = new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                ReportAggregateScope.DATASET,
                new ReportExpression.Binary(ReportBinaryOperator.ADD,
                        new ReportExpression.DatasetFieldRef("sales", "amount"),
                        new ReportExpression.DatasetFieldRef("products", "amount")));
        ReportDefinitionPayload invalid = workbook(cell("ambiguous", ambiguous,
                        ReportValueType.NUMBER),
                List.of(dataset("sales"), new ReportDatasetBinding("products", 21L,
                        Map.of(), List.of("order_id", "amount"), List.of(),
                        Set.of("order_id"), 100)),
                List.of(), List.of());

        assertThat(compiler().validate(context(), invalid).issues())
                .extracting(issue -> issue.code())
                .contains("REPORT_AGGREGATE_AMBIGUOUS_DATASET");
    }

    @Test
    void aggregate_nodes_require_an_executable_dataset_or_region_row_source() {
        ReportExpression currentRegionWithoutRegion = new ReportExpression.Aggregate(
                ReportAggregateOperation.SUM, ReportAggregateScope.CURRENT_REGION,
                new ReportExpression.Literal(ReportScalar.number("1")));
        ReportCompilationResult noRegionResult = compiler().validate(context(), workbook(
                cell("outside_region_sum", 0, 0, currentRegionWithoutRegion, ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(region("orders", "sales")), List.of()));

        assertThat(noRegionResult.valid()).isFalse();
        assertThat(noRegionResult.issues()).extracting(issue -> issue.code())
                .contains("REPORT_AGGREGATE_ROW_SOURCE_REQUIRED");

        ReportExpression datasetWithoutDatasetSource = new ReportExpression.Aggregate(
                ReportAggregateOperation.SUM, ReportAggregateScope.DATASET,
                new ReportExpression.Literal(ReportScalar.number("1")));
        ReportCompilationResult noDatasetSourceResult = compiler().validate(context(), workbook(
                cell("dataset_sum", datasetWithoutDatasetSource, ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(), List.of()));

        assertThat(noDatasetSourceResult.valid()).isFalse();
        assertThat(noDatasetSourceResult.issues()).extracting(issue -> issue.code())
                .contains("REPORT_AGGREGATE_ROW_SOURCE_REQUIRED");
    }

    @Test
    void dataset_aggregate_with_row_field_uses_backing_dataset_as_row_source() {
        ReportExpression datasetSum = new ReportExpression.Aggregate(
                ReportAggregateOperation.SUM, ReportAggregateScope.DATASET,
                new ReportExpression.RowFieldRef("orders", "amount"));
        ReportDefinitionPayload definition = workbook(cell("dataset_sum", datasetSum,
                        ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(region("orders", "sales")), List.of());

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isTrue();
        ReportPlanNode.AggregateNode aggregateNode = result.plan().nodes().values().stream()
                .filter(node -> node.nodeType() == ReportPlanNodeType.AGGREGATE)
                .map(ReportPlanNode.AggregateNode.class::cast)
                .findFirst().orElseThrow();
        assertThat(aggregateNode.datasetKey()).isEqualTo("sales");
        assertThat(aggregateNode.regionKey()).isNull();
        assertThat(aggregateNode.dependencyKeys()).containsExactly("dataset:sales");
    }

    @Test
    void dataset_aggregate_rewrites_dataset_field_refs_into_row_context_source() {
        ReportExpression datasetSum = new ReportExpression.Aggregate(
                ReportAggregateOperation.SUM, ReportAggregateScope.DATASET,
                new ReportExpression.DatasetFieldRef("sales", "amount"));
        ReportDefinitionPayload definition = workbook(cell("dataset_sum", datasetSum,
                        ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(), List.of());

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isTrue();
        ReportPlanNode.AggregateNode aggregateNode = result.plan().nodes().values().stream()
                .filter(node -> node.nodeType() == ReportPlanNodeType.AGGREGATE)
                .map(ReportPlanNode.AggregateNode.class::cast)
                .findFirst().orElseThrow();
        assertThat(aggregateNode.expression()).isEqualTo(new ReportExpression.RowFieldRef("amount"));
    }

    @Test
    void region_aggregate_can_sum_literal_for_each_row_inside_item_band() {
        ReportExpression literalPerRow = new ReportExpression.Aggregate(
                ReportAggregateOperation.SUM, ReportAggregateScope.CURRENT_REGION,
                new ReportExpression.Literal(ReportScalar.number("1")));
        ReportDefinitionPayload definition = workbook(cell("row_count_like_sum", literalPerRow,
                        ReportValueType.NUMBER),
                List.of(dataset("sales")), List.of(region("orders", "sales")), List.of());

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isTrue();
        ReportPlanNode.AggregateNode aggregateNode = result.plan().nodes().values().stream()
                .filter(node -> node.nodeType() == ReportPlanNodeType.AGGREGATE)
                .map(ReportPlanNode.AggregateNode.class::cast)
                .findFirst().orElseThrow();
        assertThat(aggregateNode.datasetKey()).isEqualTo("sales");
        assertThat(aggregateNode.regionKey()).isEqualTo("orders");
        assertThat(aggregateNode.dependencyKeys()).containsExactly("rowmap:orders");
    }

    @Test
    void equality_rejects_mismatched_non_null_types() {
        ReportDefinitionPayload definition = workbook(cell("bad_compare",
                        new ReportExpression.Binary(ReportBinaryOperator.EQUAL,
                                new ReportExpression.Literal(ReportScalar.text("1")),
                                new ReportExpression.Literal(ReportScalar.number("1"))),
                        ReportValueType.BOOLEAN),
                List.of(), List.of(), List.of());

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).extracting(issue -> issue.code())
                .contains("REPORT_FORMULA_TYPE_ERROR");
    }

    @Test
    void region_with_missing_dataset_returns_validation_issues_instead_of_throwing() {
        ReportDefinitionPayload definition = workbook(cell("ok", ReportScalar.number("1"),
                        ReportValueType.NUMBER),
                List.of(dataset("sales")),
                List.of(new ReportRepeatRegion("missing_region", "missing", "row",
                        "order_id", null, new ReportRepeatBand(2, 4),
                        "customer", null, null, null, 100,
                        ReportOverflowPolicy.SHIFT_DOWN)),
                List.of());

        ReportCompilationResult result = compiler().validate(context(), definition);

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).extracting(issue -> issue.code())
                .contains("REPORT_REPEAT_DATASET", "REPORT_REPEAT_ROW_KEY");
    }

    @Test
    void compiled_plan_limit_uses_final_json_with_compiled_digest() {
        ReportDefinitionPayload definition = workbook(cell("ok", ReportScalar.number("1"),
                ReportValueType.NUMBER), List.of(dataset("sales")), List.of(), List.of());
        ReportCompilationResult baseline = compiler().validate(context(), definition);
        assertThat(baseline.valid()).isTrue();
        int finalBytes = new ReportCanonicalJson().write(baseline.plan())
                .getBytes(StandardCharsets.UTF_8).length;
        ReportingProperties properties = new ReportingProperties();
        properties.getLimits().setCompiledPlanBytes(finalBytes - 1);

        ReportCompilationResult result = compiler(new RecordingBiPort(), properties)
                .validate(context(), definition);

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).extracting(issue -> issue.code())
                .contains("REPORT_COMPILED_PLAN_TOO_LARGE");
    }

    private static boolean containsUnresolvedDataExpression(ReportExpression expression) {
        if (expression instanceof ReportExpression.Aggregate || expression instanceof ReportExpression.Lookup
                || expression instanceof ReportExpression.MetricRef
                || expression instanceof ReportExpression.DatasetFieldRef) {
            return true;
        }
        if (expression instanceof ReportExpression.Unary item) {
            return containsUnresolvedDataExpression(item.operand());
        }
        if (expression instanceof ReportExpression.Binary item) {
            return containsUnresolvedDataExpression(item.left())
                    || containsUnresolvedDataExpression(item.right());
        }
        if (expression instanceof ReportExpression.FunctionCall item) {
            return item.arguments().stream().anyMatch(ReportCompilerTest::containsUnresolvedDataExpression);
        }
        if (expression instanceof ReportExpression.Conditional item) {
            return containsUnresolvedDataExpression(item.condition())
                    || containsUnresolvedDataExpression(item.whenTrue())
                    || containsUnresolvedDataExpression(item.whenFalse());
        }
        if (expression instanceof ReportExpression.IndexedLookup item) {
            return containsUnresolvedDataExpression(item.key())
                    || (item.defaultValue() != null && containsUnresolvedDataExpression(item.defaultValue()));
        }
        return false;
    }

    private static boolean containsCompiledOnlyFunctionCall(ReportExpression expression) {
        if (expression instanceof ReportExpression.FunctionCall call) {
            if (Set.of("SUM", "COUNT", "COUNT_DISTINCT", "AVG", "LOOKUP").contains(call.functionKey())) {
                return true;
            }
            return call.arguments().stream().anyMatch(ReportCompilerTest::containsCompiledOnlyFunctionCall);
        }
        if (expression instanceof ReportExpression.Unary item) {
            return containsCompiledOnlyFunctionCall(item.operand());
        }
        if (expression instanceof ReportExpression.Binary item) {
            return containsCompiledOnlyFunctionCall(item.left())
                    || containsCompiledOnlyFunctionCall(item.right());
        }
        if (expression instanceof ReportExpression.Conditional item) {
            return containsCompiledOnlyFunctionCall(item.condition())
                    || containsCompiledOnlyFunctionCall(item.whenTrue())
                    || containsCompiledOnlyFunctionCall(item.whenFalse());
        }
        if (expression instanceof ReportExpression.IndexedLookup item) {
            return containsCompiledOnlyFunctionCall(item.key())
                    || (item.defaultValue() != null && containsCompiledOnlyFunctionCall(item.defaultValue()));
        }
        return false;
    }

    private static int layerIndex(CompiledReportPlan plan, String nodeKey) {
        for (int index = 0; index < plan.layers().size(); index++) {
            if (plan.layers().get(index).nodeKeys().contains(nodeKey)) {
                return index;
            }
        }
        throw new AssertionError("missing node in layers: " + nodeKey);
    }

    private static ReportCompiler compiler() {
        return compiler(new RecordingBiPort());
    }

    private static ReportCompiler compiler(ReportBiReadPort port) {
        return compiler(port, new ReportingProperties());
    }

    private static ReportCompiler compiler(ReportBiReadPort port, ReportingProperties properties) {
        return new ReportCompiler(port, BuiltInReportFunctions.createRegistry(), properties,
                new ReportCanonicalJson(), new ReportDigestService());
    }

    private static ReportCompiler compilerWithRendererCatalog(ReportRendererCatalog catalog) {
        return new ReportCompiler(new RecordingBiPort(), BuiltInReportFunctions.createRegistry(),
                new ReportingProperties(), new ReportCanonicalJson(), new ReportDigestService(), catalog,
                new ReportRendererSchemaValidator());
    }

    private static ReportRendererCatalog emptyCatalog() {
        return new ReportRendererCatalog(List.of());
    }

    private static ReportRendererCatalog catalogWith(ReportRendererDefinition definition) {
        return new ReportRendererCatalog(List.of(() -> List.of(definition)));
    }

    private static ReportRendererDefinition renderer(
            String rendererKey,
            String contractVersion,
            List<ReportRendererSlotContract> requiredSlots,
            List<ReportRendererSlotContract> optionalSlots,
            tools.jackson.databind.JsonNode schema
    ) {
        return renderer(rendererKey, contractVersion, requiredSlots, optionalSlots, schema,
                Set.of(ReportRendererCapability.SCREEN));
    }

    private static ReportRendererDefinition renderer(
            String rendererKey,
            String contractVersion,
            List<ReportRendererSlotContract> requiredSlots,
            List<ReportRendererSlotContract> optionalSlots,
            tools.jackson.databind.JsonNode schema,
            Set<ReportRendererCapability> capabilities
    ) {
        return new ReportRendererDefinition(rendererKey, contractVersion, "Operation summary", "Summary view",
                requiredSlots, optionalSlots, capabilities, schema, objectNode());
    }

    private static tools.jackson.databind.node.ObjectNode objectNode() {
        return JsonNodeFactory.instance.objectNode();
    }

    private static ReportDefinitionPayload definitionWithPresentation(ReportPresentation presentation) {
        return new ReportDefinitionPayload(1, "Report", List.of(), List.of(), new ReportWorkbook(List.of()),
                List.of(), presentation, ZoneId.of("UTC"), Locale.ROOT);
    }

    private static ReportDefinitionPayload workbook(
            ReportCellDefinition cell,
            List<ReportDatasetBinding> datasets,
            List<ReportRepeatRegion> regions,
            List<ReportResultSlot> slots
    ) {
        return workbook(List.of(cell), datasets, List.of(), regions, slots);
    }

    private static ReportDefinitionPayload workbook(
            List<ReportParameterDefinition> parameters,
            ReportCellDefinition cell,
            List<ReportDatasetBinding> datasets,
            List<ReportRepeatRegion> regions,
            List<ReportResultSlot> slots
    ) {
        return workbook(parameters, List.of(cell), datasets, List.of(), regions, slots);
    }

    private static ReportDefinitionPayload workbook(
            List<ReportCellDefinition> cells,
            List<ReportDatasetBinding> datasets,
            List<ReportMergedRange> mergedRanges,
            List<ReportRepeatRegion> regions,
            List<ReportResultSlot> slots
    ) {
        return workbook(List.of(), cells, datasets, mergedRanges, regions, slots);
    }

    private static ReportDefinitionPayload workbook(
            List<ReportParameterDefinition> parameters,
            List<ReportCellDefinition> cells,
            List<ReportDatasetBinding> datasets,
            List<ReportMergedRange> mergedRanges,
            List<ReportRepeatRegion> regions,
            List<ReportResultSlot> slots
    ) {
        return new ReportDefinitionPayload(1, "Report", parameters, datasets,
                new ReportWorkbook(List.of(new ReportSheetDefinition("sheet", "Sheet",
                        cells, mergedRanges, regions))), slots,
                new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"), Locale.ROOT);
    }

    private static ReportCellDefinition cell(String key, ReportExpression expression, ReportValueType valueType) {
        return cell(key, 2, 0, expression, valueType);
    }

    private static ReportCellDefinition cell(String key, ReportScalar literal, ReportValueType valueType) {
        return cell(key, 0, 0, literal, valueType);
    }

    private static ReportCellDefinition cell(
            String key, int row, int column, ReportExpression expression, ReportValueType valueType
    ) {
        return new ReportCellDefinition(key, new ReportCellPosition("sheet", row, column),
                ReportCellKind.FORMULA, valueType, null, null, expression, style());
    }

    private static ReportCellDefinition cell(
            String key, int row, int column, ReportScalar literal, ReportValueType valueType
    ) {
        return new ReportCellDefinition(key, new ReportCellPosition("sheet", row, column),
                ReportCellKind.VALUE, valueType, null, literal, null, style());
    }

    private static ReportCellDefinition cell(
            String sheetKey, String key, int row, int column
    ) {
        return new ReportCellDefinition(key, new ReportCellPosition(sheetKey, row, column),
                ReportCellKind.VALUE, ReportValueType.TEXT, null, ReportScalar.text(key), null, style());
    }

    private static ReportDatasetBinding dataset(String key) {
        return new ReportDatasetBinding(key, 20L, Map.of(),
                List.of("order_id", "customer", "amount", "day"),
                List.of(new ReportDatasetOrder("order_id", ReportSortDirection.ASC)),
                Set.of("order_id"), 100);
    }

    private static ReportRepeatRegion region(String key, String datasetKey) {
        return new ReportRepeatRegion(key, datasetKey, "row", "order_id",
                null, new ReportRepeatBand(2, 4), null, null, null, null,
                100, ReportOverflowPolicy.SHIFT_DOWN);
    }

    private static ReportCellStyle style() {
        return new ReportCellStyle(null, null, false, false, null, null, null, null, true);
    }

    private static SecurityContext context() {
        return new SecurityContext(new TenantContext(1L, "tenant", "ADMIN", "Tenant", 1L),
                new AppContext(1L, "app-one", "App One", 0L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1L, "designer", "INTERNAL"), Set.of(), Set.of(), List.of(), "trace");
    }

    private static final class RecordingBiPort implements ReportBiReadPort {
        private final List<ReportDependencyResolutionMode> datasetModes = new ArrayList<>();
        private final List<String> datasetResolutions = new ArrayList<>();
        private final List<String> resolvedMetrics = new ArrayList<>();
        private Long metricDatasetVersionId = 20L;

        @Override
        public ReportCatalogPage<ReportDatasetContract> pagePublishedDatasets(
                SecurityContext context, String keyword, int offset, int limit
        ) {
            throw new IllegalStateException();
        }

        @Override
        public ReportCatalogPage<ReportMetricContract> pagePublishedMetrics(
                SecurityContext context, Long datasetId, String keyword, int offset, int limit
        ) {
            throw new IllegalStateException();
        }

        @Override
        public ReportDatasetContract resolveDatasetForCompilation(
                SecurityContext context,
                Long datasetVersionId,
                ReportDependencyResolutionMode mode
        ) {
            datasetModes.add(mode);
            datasetResolutions.add(mode + ":" + datasetVersionId);
            Long datasetId = datasetVersionId == 21L ? 11L : datasetVersionId == 30L ? 20L : 10L;
            String code = datasetId == 11L ? "products" : datasetId == 20L ? "expenses" : "sales";
            return new ReportDatasetContract(datasetId == null ? 10L : datasetId, code,
                    code, datasetVersionId == null ? 20L : datasetVersionId, 1,
                    "a".repeat(64), 500, List.of(), List.of(
                    new ReportDatasetFieldContract("order_id", ReportValueType.NUMBER),
                    new ReportDatasetFieldContract("customer", ReportValueType.TEXT),
                    new ReportDatasetFieldContract("amount", ReportValueType.NUMBER),
                    new ReportDatasetFieldContract("day", ReportValueType.DATE)));
        }

        @Override
        public ReportMetricContract resolveMetricForCompilation(
                SecurityContext context,
                Long metricId,
                Long metricVersionId,
                ReportDependencyResolutionMode mode
        ) {
            resolvedMetrics.add(mode + ":" + metricId + ":" + metricVersionId);
            return new ReportMetricContract(metricId == null ? 900L : metricId,
                    "revenue_total", "Revenue total", metricVersionId == null ? 9001L : metricVersionId,
                    3, 10L, metricDatasetVersionId, "amount", MetricAggregation.SUM,
                    DimensionValueType.DECIMAL, MetricEmptyValuePolicy.ZERO, "b".repeat(64));
        }

        @Override
        public ReportDatasetContract verifyDatasetVersionForExecution(
                SecurityContext context, Long datasetVersionId
        ) {
            throw new IllegalStateException();
        }

        @Override
        public ReportMetricContract verifyMetricVersionForExecution(
                SecurityContext context, Long metricVersionId
        ) {
            throw new IllegalStateException();
        }

        @Override
        public ReportDatasetLoadResult loadPinnedDataset(
                SecurityContext context, ReportDatasetLoadRequest request
        ) {
            throw new IllegalStateException();
        }
    }
}
