package io.saasforge.reporting.application.compilation;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellPosition;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportRepeatBand;
import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.definition.ReportRepeatRegionLayout;
import io.saasforge.reporting.domain.definition.ReportOverflowPolicy;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.formula.ReportAggregateOperation;
import io.saasforge.reporting.domain.formula.ReportAggregateScope;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.ReportPlanLayer;
import io.saasforge.reporting.domain.plan.ReportPlanNode;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportCanonicalJsonTest {

    @Test
    void optionalTypographyAndBordersKeepLegacyStyleDigestInputStable() {
        ReportCanonicalJson json = new ReportCanonicalJson();
        JsonNode legacy = json.tree(definition(new ReportExpression.Literal(ReportScalar.number("1"))));
        assertThat(json.write(legacy)).doesNotContain("fontSize", "fontColor", "borderTop");
        assertThat(json.write(json.readDefinition(legacy))).isEqualTo(json.write(legacy));
        var style = (tools.jackson.databind.node.ObjectNode) legacy.at("/workbook/sheets/0/cells/0/style");
        style.put("fontSize", 18).put("fontColor", "#123456").put("borderBottom", "THIN");
        ReportCellStyle parsed = json.readDefinition(legacy).workbook().sheets().getFirst().cells().getFirst().style();
        assertThat(parsed.fontSize()).isEqualTo(18);
        assertThat(parsed.borderBottom()).isEqualTo(ReportCellStyle.Border.THIN);
        style.put("fontColor", "url(evil)");
        assertThatThrownBy(() -> json.readDefinition(legacy)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void optionalRowFilterPreservesLegacyJsonAndRoundTrips() {
        ReportCanonicalJson json = new ReportCanonicalJson();
        JsonNode legacy = json.tree(definitionWithLayout(new ReportRepeatRegionLayout(1, 3)));
        assertThat(json.write(legacy)).doesNotContain("rowFilter");
        assertThat(json.write(json.readDefinition(legacy))).isEqualTo(json.write(legacy));
        var region = (tools.jackson.databind.node.ObjectNode) legacy.at("/workbook/sheets/0/repeatRegions/0");
        region.set("rowFilter", json.tree(new ReportExpression.Literal(new ReportScalar.BooleanValue(true))));
        assertThat(json.readDefinition(legacy).workbook().sheets().getFirst().repeatRegions().getFirst().rowFilter())
                .isEqualTo(new ReportExpression.Literal(new ReportScalar.BooleanValue(true)));
    }

    @Test
    void readDefinitionAcceptsSheetSizingAndFreezePresentationFields() {
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        JsonNode node = canonicalJson.tree(definition(new ReportExpression.Literal(
                ReportScalar.number("1"))));
        tools.jackson.databind.node.ObjectNode sheet =
                (tools.jackson.databind.node.ObjectNode) node.at("/workbook/sheets/0");
        sheet.putObject("columnWidths").put("0", 180);
        sheet.putObject("rowHeights").put("0", 36);
        sheet.putObject("freeze")
                .put("startRow", 1)
                .put("startColumn", 0)
                .put("ySplit", 1)
                .put("xSplit", 0);

        assertThatCode(() -> canonicalJson.readDefinition(node)).doesNotThrowAnyException();
    }

    @Test
    void readDefinitionAcceptsFrontendRegionTaggedRowFieldReferences() {
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        JsonNode node = canonicalJson.tree(definition(new ReportExpression.RowFieldRef(
                "sales_lines", "amount")));

        ReportDefinitionPayload parsed = canonicalJson.readDefinition(node);

        assertThat(parsed.workbook().sheets().getFirst().cells().getFirst().expression())
                .isEqualTo(new ReportExpression.RowFieldRef("sales_lines", "amount"));
    }

    @Test
    void definitionsRejectStableDatasetSelectorsAndUnqualifiedRowReferences() {
        ReportCanonicalJson json = new ReportCanonicalJson();
        var stable = (tools.jackson.databind.node.ObjectNode) json.tree(
                definition(new ReportExpression.Literal(ReportScalar.number("1"))));
        stable.withArray("datasets").addObject()
                .put("datasetKey", "sales").put("datasetId", 10L).putNull("datasetVersionId")
                .putObject("parameterBindings");
        var dataset = (tools.jackson.databind.node.ObjectNode) stable.at("/datasets/0");
        dataset.putArray("selectedFields"); dataset.putArray("orderBy");
        dataset.putArray("uniqueLookupFields"); dataset.put("maximumRows", 100);
        assertThatThrownBy(() -> json.readDefinition(stable)).isInstanceOf(IllegalArgumentException.class);

        var unqualified = json.tree(definition(new ReportExpression.RowFieldRef("sales_lines", "amount")));
        ((tools.jackson.databind.node.ObjectNode) unqualified.at("/workbook/sheets/0/cells/0/expression"))
                .remove("regionKey");
        assertThatThrownBy(() -> json.readDefinition(unqualified)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void writes_maps_and_numbers_deterministically() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("z", new BigDecimal("1.00"));
        first.put("a", "value");
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("a", "value");
        second.put("z", new BigDecimal("1"));

        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();

        assertThat(canonicalJson.write(first)).isEqualTo(canonicalJson.write(second));
    }

    @Test
    void read_definition_rejects_unknown_and_compiler_only_submitted_fields() throws Exception {
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
        JsonNode definition = canonicalJson.tree(definition(new ReportExpression.Literal(
                ReportScalar.number("1"))));

        JsonNode unknownRoot = mapper.readTree(canonicalJson.write(definition).replace(
                "\"title\":\"Report\"", "\"title\":\"Report\",\"unexpected\":true"));
        JsonNode nodeRefDefinition = mapper.readTree(canonicalJson.write(definition).replace(
                "\"type\":\"LITERAL\"", "\"type\":\"NODE_REF\",\"nodeKey\":\"aggregate:abc\""));
        JsonNode unknownSubtypeField = mapper.readTree(canonicalJson.write(definition).replace(
                "\"value\":{\"type\":\"NUMBER\",\"value\":1}", "\"value\":{\"type\":\"NUMBER\",\"value\":1},\"extra\":true"));

        assertThatThrownBy(() -> canonicalJson.readDefinition(unknownRoot))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported field");
        assertThatThrownBy(() -> canonicalJson.readDefinition(nodeRefDefinition))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("compiler-only expression");
        assertThatThrownBy(() -> canonicalJson.readDefinition(unknownSubtypeField))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported field");
    }

    @Test
    void read_definition_accepts_repeat_region_layout_and_rejects_invalid_bounds() {
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        JsonNode valid = canonicalJson.tree(definitionWithLayout(new ReportRepeatRegionLayout(1, 3)));
        JsonNode invalid = valid.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) invalid.at("/workbook/sheets/0/repeatRegions/0/layout"))
                .put("endColumnIndex", -1);

        ReportDefinitionPayload parsed = canonicalJson.readDefinition(valid);

        assertThat(parsed.workbook().sheets().getFirst().repeatRegions().getFirst().layout())
                .isEqualTo(new ReportRepeatRegionLayout(1, 3));
        assertThatThrownBy(() -> canonicalJson.readDefinition(invalid))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid report definition JSON");
    }

    @Test
    void read_compiled_plan_allows_plan_nodes_and_compiler_only_expressions() {
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        Map<String, ReportPlanNode> nodes = new TreeMap<>();
        nodes.put("parameter:p", new ReportPlanNode.ParameterNode(
                "parameter:p", "p", ReportValueType.NUMBER));
        nodes.put("cell:result", new ReportPlanNode.FormulaNode(
                "cell:result", "result", new ReportExpression.NodeRef("aggregate_abc"),
                ReportValueType.NUMBER, List.of("aggregate_abc")));
        nodes.put("aggregate_abc", new ReportPlanNode.AggregateNode(
                "aggregate_abc", ReportAggregateOperation.SUM,
                ReportAggregateScope.DATASET, "sales", null,
                new ReportExpression.DatasetFieldRef("sales", "amount"),
                ReportValueType.NUMBER, List.of("dataset:sales")));
        CompiledReportPlan plan = new CompiledReportPlan("report-compiler-v1", 1,
                canonicalJson.tree(definition(new ReportExpression.Literal(ReportScalar.number("1")))),
                nodes, List.of(new ReportPlanLayer(List.of("parameter:p")),
                new ReportPlanLayer(List.of("aggregate_abc")),
                new ReportPlanLayer(List.of("cell:result"))),
                List.of(new ReportDependency(ReportDependencyType.BI_DATASET_VERSION,
                        "sales", 20L, "1", "a".repeat(64))),
                "definition-digest", "plan-digest");

        JsonNode node = canonicalJson.tree(plan);

        CompiledReportPlan roundTripped = canonicalJson.readCompiledPlan(node);

        assertThat(roundTripped.formulaForCell("result"))
                .isEqualTo(new ReportExpression.NodeRef("aggregate_abc"));
        assertThat(roundTripped.nodes().get("aggregate_abc"))
                .isInstanceOf(ReportPlanNode.AggregateNode.class);
    }

    private static ReportDefinitionPayload definition(ReportExpression expression) {
        return new ReportDefinitionPayload(1, "Report", List.of(), List.of(),
                new ReportWorkbook(List.of(new ReportSheetDefinition("sheet", "Sheet",
                        List.of(new ReportCellDefinition("result",
                                new ReportCellPosition("sheet", 0, 0), ReportCellKind.FORMULA,
                                ReportValueType.NUMBER, null, null, expression, style())),
                        List.of(), List.of()))),
                List.of(), new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"), Locale.ROOT);
    }

    private static ReportDefinitionPayload definitionWithLayout(ReportRepeatRegionLayout layout) {
        return new ReportDefinitionPayload(1, "Report", List.of(), List.of(),
                new ReportWorkbook(List.of(new ReportSheetDefinition("sheet", "Sheet", List.of(), List.of(),
                        List.of(new ReportRepeatRegion("lines", "sales", "line", "id", null,
                                new ReportRepeatBand(0, 0), null, null, null, null, layout,
                                100, ReportOverflowPolicy.SHIFT_DOWN))))),
                List.of(), new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"), Locale.ROOT);
    }

    private static ReportCellStyle style() {
        return new ReportCellStyle(null, null, false, false, null, null, null, null, true);
    }
}
