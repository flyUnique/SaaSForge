package io.saasforge.reporting.domain.definition;

import io.saasforge.reporting.domain.formula.ReportBinaryOperator;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportDefinitionPayloadTest {

    @Test
    void movingCellsChangesOnlyTheirPhysicalPosition() {
        ReportExpression margin = new ReportExpression.Binary(
                ReportBinaryOperator.DIVIDE,
                new ReportExpression.CellRef("profit"),
                new ReportExpression.CellRef("revenue")
        );
        ReportCellDefinition before = formulaCell("margin", 3, 3, margin);
        ReportCellDefinition after = formulaCell("margin", 7, 5, margin);

        assertThat(after.expression()).isEqualTo(before.expression());
        assertThat(after.cellKey()).isEqualTo(before.cellKey());
        assertThat(after.position()).isNotEqualTo(before.position());
    }

    @Test
    void definitionRejectsDuplicateLogicalKeysAndNestedRegions() {
        assertThatThrownBy(() -> definitionWithDuplicateCellKey("total"))
                .hasMessage("duplicate cellKey: total");
        assertThatThrownBy(this::nestedRegionDefinition)
                .hasMessage("RepeatRegion nesting is not supported");
    }

    @Test
    void validatesLogicalKeysAndPhysicalPositions() {
        assertThatThrownBy(() -> new ReportCellDefinition(
                "Total", new ReportCellPosition("summary", 0, 0), ReportCellKind.VALUE,
                ReportValueType.NUMBER, null, ReportScalar.number("1"), null, style())
        ).hasMessage("cellKey must match [a-z][a-z0-9_]{0,63}");
        assertThatThrownBy(() -> new ReportCellPosition("summary", -1, 0))
                .hasMessage("rowIndex must be non-negative");
    }

    @Test
    void datasetsRequirePinnedVersionsAndMetricsRequireOneVersionSelector() {
        assertThatThrownBy(() -> dataset("sales", null))
                .hasMessage("datasetVersionId is required");
        assertThatThrownBy(() -> new ReportExpression.MetricRef(1L, 2L))
                .hasMessage("exactly one of metricId or metricVersionId is required");
    }

    @Test
    void immutableDatasetCollectionsPreserveInsertionOrder() {
        Map<String, ReportExpression> bindings = new LinkedHashMap<>();
        bindings.put("first", new ReportExpression.ParameterRef("first"));
        bindings.put("second", new ReportExpression.ParameterRef("second"));
        List<ReportDatasetOrder> order = new ArrayList<>();
        order.add(new ReportDatasetOrder("created_at", ReportSortDirection.DESC));
        ReportDatasetBinding binding = new ReportDatasetBinding(
                "sales", 1L, bindings, List.of("first", "second"), order,
                Set.of("first"), 100
        );
        bindings.clear();
        order.clear();

        assertThat(binding.parameterBindings().keySet()).containsExactly("first", "second");
        assertThat(binding.orderBy()).extracting(ReportDatasetOrder::fieldKey)
                .containsExactly("created_at");
        assertThatThrownBy(() -> binding.orderBy().add(new ReportDatasetOrder(
                "name", ReportSortDirection.ASC))).isInstanceOf(RuntimeException.class);
    }

    @Test
    void rejectsInvalidRepeatAndPresentationShapes() {
        assertThatThrownBy(() -> new ReportRepeatRegion(
                "lines", "sales", "line", "id", new ReportRepeatBand(1, 1),
                new ReportRepeatBand(2, 3), "category,region", null, null, null,
                100, ReportOverflowPolicy.SHIFT_DOWN
        )).hasMessage("groupByField must be a single field key");
        assertThatThrownBy(() -> new ReportRepeatRegion(
                "lines", "sales", "line", "id", null, new ReportRepeatBand(2, 3), null,
                null, null, null, 100, ReportOverflowPolicy.FAIL
        )).hasMessage("overflowPolicy must be SHIFT_DOWN");
        assertThatThrownBy(() -> new ReportPresentation(ReportViewType.CUSTOM, "renderer"))
                .hasMessage("rendererContractVersion is required");
    }

    @Test
    void rejectsOverlappingMergedRangesAndInvalidPayloadMetadata() {
        ReportSheetDefinition sheet = new ReportSheetDefinition(
                "summary", "Summary",
                List.of(
                        valueCell("one", 0, 0), valueCell("two", 0, 1), valueCell("three", 0, 2)
                ),
                List.of(new ReportMergedRange("one", "two"), new ReportMergedRange("two", "three")),
                List.of()
        );
        assertThatThrownBy(() -> new ReportWorkbook(List.of(sheet)))
                .hasMessage("merged ranges must not overlap");
        assertThatThrownBy(() -> payload(2, workbook())).hasMessage("schemaVersion must be 1");
        assertThatThrownBy(() -> payload(1, workbook(), null, Locale.ROOT))
                .hasMessage("zoneId is required");
        assertThatThrownBy(() -> payload(1, workbook(), ZoneId.of("UTC"), null))
                .hasMessage("locale is required");
    }

    @Test
    void slotsAcceptOneSourceShapeAndDefinitionsRejectCompilerOnlyNodes() {
        assertThatThrownBy(() -> new ReportResultSlot(
                "result", ReportSlotType.SCALAR, null, null, "total", "other", null, null, null
        )).hasMessage("SCALAR slot requires exactly one cellKey");
        assertThatThrownBy(() -> payloadWithExpression(new ReportExpression.NodeRef("node")))
                .hasMessage("compiler-only expression nodes are not allowed in definitions");
    }

    @Test
    void payloadConstructorRejectsDuplicateLogicalKeys() {
        assertThatThrownBy(() -> definitionWithDuplicateCellKey("total"))
                .hasMessage("duplicate cellKey: total");
    }

    @Test
    void payloadRejectsUnknownAndInvalidSlotReferences() {
        assertThatThrownBy(() -> payloadWithSlots(List.of(new ReportResultSlot(
                "result", ReportSlotType.TABLE, "missing", null, null, null, null, null, null
        )))).hasMessage("slot references unknown datasetKey: missing");
        assertThatThrownBy(() -> payloadWithSlots(List.of(new ReportResultSlot(
                "result", ReportSlotType.TABLE, null, null, null, "result", null, null, null
        )))).hasMessage("slot must not reference itself: result");
        assertThatThrownBy(() -> payloadWithSlots(List.of(new ReportResultSlot(
                "result", ReportSlotType.TABLE, null, null, null, "missing", null, null, null
        )))).hasMessage("slot references unknown sourceSlotKey: missing");
        assertThatThrownBy(() -> payloadWithSlots(List.of(new ReportResultSlot(
                "result", ReportSlotType.TABLE, null, "missing", null, null, null, null, null
        )))).hasMessage("slot references unknown regionKey: missing");
        assertThatThrownBy(() -> payloadWithSlots(List.of(new ReportResultSlot(
                "result", ReportSlotType.SCALAR, null, null, "missing", null, null, null, null
        )))).hasMessage("slot references unknown cellKey: missing");
        assertThatThrownBy(() -> payloadWithSlots(List.of(
                new ReportResultSlot("value", ReportSlotType.SCALAR, null, null, "total", null, null, null, null),
                new ReportResultSlot("chart", ReportSlotType.CHART, null, null, null, null, null, null,
                        new ReportChartSpec("value", "category", List.of("amount")))
        ))).hasMessage("chart must reference a TABLE slot: value");
    }

    @Test
    void payloadRejectsIndirectResultSlotCycles() {
        assertThatThrownBy(() -> payloadWithSlots(List.of(
                new ReportResultSlot("first", ReportSlotType.TABLE, null, null, null, "second", null, null, null),
                new ReportResultSlot("second", ReportSlotType.TABLE, null, null, null, "first", null, null, null)
        ))).hasMessage("result slot source graph must not contain cycles");
    }

    @Test
    void repeatRegionValidationUsesEveryBandAndRejectsInternalBandOverlap() {
        ReportRepeatRegion first = new ReportRepeatRegion(
                "first", "sales", "first_row", "id", new ReportRepeatBand(1, 1),
                new ReportRepeatBand(2, 2), null, null, null, new ReportRepeatBand(10, 10),
                100, ReportOverflowPolicy.SHIFT_DOWN
        );
        ReportRepeatRegion second = region("second", 10, 11);
        assertThatThrownBy(() -> new ReportWorkbook(List.of(new ReportSheetDefinition(
                "summary", "Summary", List.of(valueCell("total", 0, 0)), List.of(), List.of(first, second)
        )))).hasMessage("RepeatRegion overlap is not supported");
        assertThatThrownBy(() -> new ReportRepeatRegion(
                "invalid", "sales", "line", "id", null, new ReportRepeatBand(3, 4), null,
                null, null, new ReportRepeatBand(2, 2), 100, ReportOverflowPolicy.SHIFT_DOWN
        )).hasMessage("RepeatRegion bands must be ordered and non-overlapping");
    }

    @Test
    void repeatRegionValidationRejectsSideBySideLayoutsThatOwnTheSameRows() {
        ReportRepeatRegion left = new ReportRepeatRegion(
                "left", "sales", "left_row", "id", null, new ReportRepeatBand(5, 5), null,
                null, null, null, new ReportRepeatRegionLayout(0, 1), 100, ReportOverflowPolicy.SHIFT_DOWN
        );
        ReportRepeatRegion right = new ReportRepeatRegion(
                "right", "sales", "right_row", "id", null, new ReportRepeatBand(5, 5), null,
                null, null, null, new ReportRepeatRegionLayout(4, 5), 100, ReportOverflowPolicy.SHIFT_DOWN
        );

        assertThatThrownBy(() -> new ReportWorkbook(List.of(new ReportSheetDefinition(
                "summary", "Summary", List.of(valueCell("total", 0, 0)), List.of(), List.of(left, right)
        )))).hasMessage("RepeatRegion nesting is not supported");
    }

    @Test
    void cellStyleAllowsOnlyTypedPresentationOptionsAndSafeFormatPatterns() {
        assertThatThrownBy(() -> new ReportCellStyle(
                "url(https://example.test/style)", null, false, false, null, null, null, null, true
        )).hasMessage("numberFormat contains unsupported format content");
        assertThatThrownBy(() -> ReportCellStyle.HorizontalAlignment.valueOf("JUSTIFY"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReportCellStyle(
                "https://example.test", null, false, false, null, null, null, null, true
        )).hasMessage("numberFormat contains unsupported format content");
        assertThatThrownBy(() -> new ReportCellStyle(
                null, "url(file:/secret)", false, false, null, null, null, null, true
        )).hasMessage("dateFormat contains unsupported format content");
        assertThatThrownBy(() -> new ReportCellStyle(
                "javascript:alert(1)", null, false, false, null, null, null, null, true
        )).hasMessage("numberFormat contains unsupported format content");
        assertThatThrownBy(() -> new ReportCellStyle(
                null, "data:text/plain,x", false, false, null, null, null, null, true
        )).hasMessage("dateFormat contains unsupported format content");
        assertThatThrownBy(() -> new ReportCellStyle(
                "tel:+85212345678", null, false, false, null, null, null, null, true
        )).hasMessage("numberFormat contains unsupported format content");
        assertThatThrownBy(() -> new ReportCellStyle(
                null, "urn:isbn:9780134685991", false, false, null, null, null, null, true
        )).hasMessage("dateFormat contains unsupported format content");
        assertThatThrownBy(() -> new ReportCellStyle(
                "custom:value", null, false, false, null, null, null, null, true
        )).hasMessage("numberFormat contains unsupported format content");
        ReportCellStyle style = new ReportCellStyle(
                "#,##0.00", "yyyy-MM-dd HH:mm:ss", true, false,
                ReportCellStyle.HorizontalAlignment.RIGHT, ReportCellStyle.VerticalAlignment.MIDDLE,
                ReportCellStyle.Border.THIN, ReportCellStyle.Fill.BLUE, true
        );
        assertThat(style.horizontalAlignment()).isEqualTo(ReportCellStyle.HorizontalAlignment.RIGHT);
    }

    @Test
    void cellStyleRejectsHourTokenPrefixAsUriScheme() {
        assertThatThrownBy(() -> new ReportCellStyle(
                null, "h:value", false, false, null, null, null, null, true
        )).hasMessage("dateFormat contains unsupported format content");
    }

    @Test
    void cellStyleRejectsSecondTokenPrefixAsUriScheme() {
        assertThatThrownBy(() -> new ReportCellStyle(
                null, "s:payload", false, false, null, null, null, null, true
        )).hasMessage("dateFormat contains unsupported format content");
    }

    @Test
    void cellStyleAcceptsColonSeparatedTimePatterns() {
        assertThat(styleWithDateFormat("yyyy-MM-dd HH:mm:ss").dateFormat())
                .isEqualTo("yyyy-MM-dd HH:mm:ss");
        assertThat(styleWithDateFormat("HH:mm").dateFormat()).isEqualTo("HH:mm");
        assertThat(styleWithDateFormat("h:mm a").dateFormat()).isEqualTo("h:mm a");
    }

    private ReportDefinitionPayload definitionWithDuplicateCellKey(String key) {
        return payload(1, new ReportWorkbook(List.of(new ReportSheetDefinition(
                "summary", "Summary", List.of(valueCell(key, 0, 0), valueCell(key, 1, 0)),
                List.of(), List.of()))));
    }

    private ReportDefinitionPayload nestedRegionDefinition() {
        ReportRepeatRegion outer = region("outer", 1, 6);
        ReportRepeatRegion inner = region("inner", 2, 3);
        return payload(1, new ReportWorkbook(List.of(new ReportSheetDefinition(
                "summary", "Summary", List.of(valueCell("total", 0, 0)), List.of(), List.of(outer, inner)))));
    }

    private ReportDefinitionPayload payloadWithExpression(ReportExpression expression) {
        return payload(1, new ReportWorkbook(List.of(new ReportSheetDefinition(
                "summary", "Summary", List.of(formulaCell("total", 0, 0, expression)),
                List.of(), List.of()))));
    }

    private ReportWorkbook workbook() {
        return new ReportWorkbook(List.of(new ReportSheetDefinition(
                "summary", "Summary", List.of(valueCell("total", 0, 0)), List.of(), List.of())));
    }

    private ReportDefinitionPayload payload(int schemaVersion, ReportWorkbook workbook) {
        return payload(schemaVersion, workbook, ZoneId.of("UTC"), Locale.US);
    }

    private ReportDefinitionPayload payloadWithSlots(List<ReportResultSlot> slots) {
        return new ReportDefinitionPayload(
                1, "Sales", List.of(), List.of(dataset("sales", 1L)), workbook(), slots,
                new ReportPresentation(ReportViewType.WORKBOOK, null), ZoneId.of("UTC"), Locale.US
        );
    }

    private ReportDefinitionPayload payload(
            int schemaVersion,
            ReportWorkbook workbook,
            ZoneId zoneId,
            Locale locale
    ) {
        return new ReportDefinitionPayload(
                schemaVersion, "Sales", List.of(), List.of(), workbook, List.of(),
                new ReportPresentation(ReportViewType.WORKBOOK, null), zoneId, locale
        );
    }

    private ReportDatasetBinding dataset(String key, Long datasetVersionId) {
        return new ReportDatasetBinding(
                key, datasetVersionId, Map.of(), List.of("id"), List.of(), Set.of("id"), 100
        );
    }

    private ReportRepeatRegion region(String key, int start, int end) {
        return new ReportRepeatRegion(
                key, "sales", "line", "id", null, new ReportRepeatBand(start, end), null,
                null, null, null, 100, ReportOverflowPolicy.SHIFT_DOWN
        );
    }

    private ReportCellDefinition valueCell(String key, int row, int column) {
        return new ReportCellDefinition(
                key, new ReportCellPosition("summary", row, column), ReportCellKind.VALUE,
                ReportValueType.NUMBER, null, ReportScalar.number("1"), null, style()
        );
    }

    private ReportCellDefinition formulaCell(
            String key,
            int row,
            int column,
            ReportExpression expression
    ) {
        return new ReportCellDefinition(
                key, new ReportCellPosition("summary", row, column), ReportCellKind.FORMULA,
                ReportValueType.NUMBER, null, null, expression, style()
        );
    }

    private ReportCellStyle style() {
        return new ReportCellStyle(null, null, false, false, null, null, null, null, true);
    }

    private ReportCellStyle styleWithDateFormat(String dateFormat) {
        return new ReportCellStyle(null, dateFormat, false, false, null, null, null, null, true);
    }
}
