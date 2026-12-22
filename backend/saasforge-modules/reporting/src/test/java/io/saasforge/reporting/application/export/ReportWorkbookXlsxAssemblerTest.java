package io.saasforge.reporting.application.export;

import io.saasforge.reporting.application.port.ReportSpreadsheetPort;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellPosition;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportMergedRange;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportRepeatBand;
import io.saasforge.reporting.domain.definition.ReportRepeatRegionLayout;
import io.saasforge.reporting.domain.definition.ReportPairedRegion;
import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.definition.ReportOverflowPolicy;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportWorkbookXlsxAssemblerTest {

    @Test
    void excludesHiddenHelperRowsAndBlanksHiddenCellsInVisibleRows() {
        var hidden = new ReportCellStyle(null, null, false, false, null, null, null, null, false);
        var sheet = new ReportSheetDefinition("summary", "Summary", List.of(valueCell("shown", 0, 0, "shown", style()),
                valueCell("hidden", 0, 1, "hidden-value", hidden), valueCell("helper", 1, 0, "hidden-row", hidden)),
                Map.of(), Map.of(), null, List.of(), List.of());
        var definition = new ReportDefinitionPayload(1, "Export", List.of(), List.of(), new ReportWorkbook(List.of(sheet)),
                List.of(), ReportPresentation.workbook(), ZoneId.of("UTC"), Locale.US);
        var snapshots = mock(ReportSnapshotStore.class);
        var snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(401L);
        when(snapshots.readPayload(snapshot)).thenReturn(new ReportSnapshotPayload(Map.of(), Map.of(), Map.of()));
        var result = new ReportWorkbookXlsxAssembler(mock(ReportSpreadsheetPort.class), snapshots).assemble(definition, snapshot).sheets().getFirst();
        assertThat(result.rows()).hasSize(1);
        assertThat(result.rows().getFirst().cells().get(1).value()).isNull();
    }

    @Test
    void pairedRegionsZipByHeightAndKeepEachSidesMerges() {
        var left = new ReportRepeatRegion("left", "items", "item", "id", null,
                new ReportRepeatBand(1, 1), null, null, null, null, new ReportRepeatRegionLayout(0, 1),
                100, ReportOverflowPolicy.SHIFT_DOWN);
        var right = new ReportRepeatRegion("right", "items", "item", "id", null,
                new ReportRepeatBand(1, 1), null, null, null, null, new ReportRepeatRegionLayout(3, 4),
                100, ReportOverflowPolicy.SHIFT_DOWN);
        var sheet = new ReportSheetDefinition("summary", "Summary", List.of(
                valueCell("header", 0, 0, "header", style()),
                labelCell("left_value", 1, 0, "amount", style()), labelCell("left_end", 1, 1, "amount", style()),
                labelCell("right_value", 1, 3, "amount", style()), labelCell("right_end", 1, 4, "amount", style()),
                valueCell("footer", 2, 0, "footer", style())), Map.of(), Map.of(), null,
                List.of(new ReportMergedRange("left_value", "left_end"), new ReportMergedRange("right_value", "right_end")),
                List.of(left, right), List.of(new ReportPairedRegion("sides", "left", "right")));
        var definition = new ReportDefinitionPayload(1, "Export", List.of(), List.of(), new ReportWorkbook(List.of(sheet)),
                List.of(), ReportPresentation.workbook(), ZoneId.of("UTC"), Locale.US);
        var snapshots = mock(ReportSnapshotStore.class);
        var snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(401L);
        when(snapshots.readPayload(snapshot)).thenReturn(new ReportSnapshotPayload(Map.of(),
                Map.of("left", regionResult(3), "right", regionResult(7)), Map.of()));
        var result = new ReportWorkbookXlsxAssembler(mock(ReportSpreadsheetPort.class), snapshots).assemble(definition, snapshot).sheets().getFirst();
        assertThat(result.rows()).extracting(ReportSpreadsheetPort.Row::index).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8);
        assertThat(result.rows().get(7).cells()).extracting(ReportSpreadsheetPort.Cell::column).containsExactly(3, 4);
        assertThat(result.merges()).hasSize(10).contains(new ReportSpreadsheetPort.Merge(7, 7, 3, 4));
    }

    @Test
    void assemblesSnapshotWorkbookThroughReportingSpreadsheetPort() {
        ReportSpreadsheetPort spreadsheets = mock(ReportSpreadsheetPort.class);
        ReportSnapshotStore snapshots = mock(ReportSnapshotStore.class);
        ReportWorkbookXlsxAssembler assembler = new ReportWorkbookXlsxAssembler(spreadsheets, snapshots);
        ReportDefinitionPayload definition = new ReportDefinitionPayload(1, "Export", List.of(), List.of(),
                new ReportWorkbook(List.of()), List.of(), new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"), Locale.US);
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        org.mockito.Mockito.when(snapshot.id()).thenReturn(401L);

        ReportSpreadsheetPort.Workbook workbook = assembler.assemble(
                definition, snapshot);

        assertThat(workbook).isNotNull();
        verify(snapshots).readPayload(snapshot);
    }

    @Test
    void writesSnapshotWorkbookThroughStreamingSpreadsheetPort() {
        ReportSpreadsheetPort spreadsheets = mock(ReportSpreadsheetPort.class);
        ReportSnapshotStore snapshots = mock(ReportSnapshotStore.class);
        ReportWorkbookXlsxAssembler assembler = new ReportWorkbookXlsxAssembler(spreadsheets, snapshots);
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(401L);
        when(snapshots.readPayload(snapshot)).thenReturn(new ReportSnapshotPayload(Map.of(), Map.of(
                "lines", regionResult(2)), Map.of()));
        when(spreadsheets.write(any(ReportSpreadsheetPort.StreamingWorkbook.class)))
                .thenAnswer(invocation -> {
                    ReportSpreadsheetPort.StreamingWorkbook workbook = invocation.getArgument(0);
                    List<ReportSpreadsheetPort.Row> rows = new ArrayList<>();
                    workbook.sheets().getFirst().rows().readRows(rows::add);
                    assertThat(rows).extracting(ReportSpreadsheetPort.Row::index)
                            .containsExactly(0, 1, 2, 3);
                    assertThat(workbook.sheets().getFirst().merges().get()).containsExactly(
                            new ReportSpreadsheetPort.Merge(0, 0, 0, 1),
                            new ReportSpreadsheetPort.Merge(1, 1, 0, 1),
                            new ReportSpreadsheetPort.Merge(2, 2, 0, 1),
                            new ReportSpreadsheetPort.Merge(3, 3, 0, 1));
                    return new ReportSpreadsheetPort.GeneratedWorkbook(
                            "report.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            new byte[] {1}, "digest");
                });

        ReportSpreadsheetPort.GeneratedWorkbook generated = assembler.write(repeatDefinition(), snapshot);

        assertThat(generated.filename()).isEqualTo("report.xlsx");
        verify(spreadsheets).write(any(ReportSpreadsheetPort.StreamingWorkbook.class));
        verify(spreadsheets, never()).write(any(ReportSpreadsheetPort.Workbook.class));
    }

    @Test
    void exportsLabelOnlyTemplateHeadersWhenSnapshotPayloadOmitsStaticCells() {
        ReportSnapshotStore snapshots = mock(ReportSnapshotStore.class);
        ReportWorkbookXlsxAssembler assembler = new ReportWorkbookXlsxAssembler(
                mock(ReportSpreadsheetPort.class), snapshots);
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(401L);
        when(snapshots.readPayload(snapshot)).thenReturn(new ReportSnapshotPayload(Map.of(), Map.of(
                "lines", new ReportRepeatRegionResult("lines", List.of(
                        new ReportRepeatRowResult(0, ReportScalar.text("1"),
                                Map.of("product", ReportScalar.text("标准版")), Map.of())),
                        List.of(), Map.of())), Map.of()));

        ReportSpreadsheetPort.Sheet sheet = assembler.assemble(labelOnlyHeaderDefinition(), snapshot).sheets().getFirst();

        assertThat(sheet.rows()).extracting(ReportSpreadsheetPort.Row::index)
                .containsExactly(0, 1, 2);
        assertThat(sheet.rows().get(0).cells().getFirst().value()).isEqualTo("期间");
        assertThat(sheet.rows().get(1).cells().getFirst().value()).isEqualTo("产品");
        assertThat(sheet.rows().get(2).cells().getFirst().value()).isEqualTo("标准版");
    }

    @Test
    void expandsRepeatRowsInSnapshotOrderAndShiftsFollowingRows() {
        ReportSnapshotStore snapshots = mock(ReportSnapshotStore.class);
        ReportWorkbookXlsxAssembler assembler = new ReportWorkbookXlsxAssembler(mock(ReportSpreadsheetPort.class), snapshots);
        ReportCellStyle style = new ReportCellStyle(null, null, false, false, null, null, null, null, true);
        ReportCellDefinition repeated = new ReportCellDefinition("line", new ReportCellPosition("summary", 1, 0),
                ReportCellKind.LABEL, ReportValueType.TEXT, "name", ReportScalar.text("fallback"), null, style);
        ReportCellDefinition repeatedEnd = new ReportCellDefinition("line_end", new ReportCellPosition("summary", 1, 1),
                ReportCellKind.LABEL, ReportValueType.TEXT, "name", ReportScalar.text("fallback"), null, style);
        ReportCellDefinition footer = new ReportCellDefinition("footer", new ReportCellPosition("summary", 3, 0),
                ReportCellKind.VALUE, ReportValueType.TEXT, null, ReportScalar.text("total"), null, style);
        ReportCellDefinition footerEnd = new ReportCellDefinition("footer_end", new ReportCellPosition("summary", 3, 1),
                ReportCellKind.VALUE, ReportValueType.TEXT, null, ReportScalar.text("total"), null, style);
        ReportRepeatRegion region = new ReportRepeatRegion("lines", "items", "item", "id", null,
                new ReportRepeatBand(1, 1), null, null, null, null, null, 10, ReportOverflowPolicy.SHIFT_DOWN);
        ReportDefinitionPayload definition = new ReportDefinitionPayload(1, "Export", List.of(), List.of(),
                new ReportWorkbook(List.of(new ReportSheetDefinition("summary", "Summary", List.of(repeated, repeatedEnd, footer, footerEnd),
                        List.of(new ReportMergedRange("line", "line_end"), new ReportMergedRange("footer", "footer_end")), List.of(region)))),
                List.of(), new ReportPresentation(ReportViewType.WORKBOOK, null), ZoneId.of("UTC"), Locale.US);
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(401L);
        when(snapshots.readPayload(snapshot)).thenReturn(new ReportSnapshotPayload(java.util.Map.of(),
                java.util.Map.of("lines", new ReportRepeatRegionResult("lines", List.of(
                        new ReportRepeatRowResult(0, ReportScalar.text("1"), java.util.Map.of("name", ReportScalar.text("first")), java.util.Map.of()),
                        new ReportRepeatRowResult(1, ReportScalar.text("2"), java.util.Map.of("name", ReportScalar.text("second")), java.util.Map.of())), List.of(), java.util.Map.of())), java.util.Map.of()));

        ReportSpreadsheetPort.Sheet sheet = assembler.assemble(definition, snapshot).sheets().getFirst();

        assertThat(sheet.rows()).extracting(ReportSpreadsheetPort.Row::index).containsExactly(1, 2, 4);
        assertThat(sheet.rows().getFirst().cells().getFirst().value()).isEqualTo("first");
        assertThat(sheet.rows().get(1).cells().getFirst().value()).isEqualTo("second");
        assertThat(sheet.merges()).containsExactly(
                new ReportSpreadsheetPort.Merge(1, 1, 0, 1),
                new ReportSpreadsheetPort.Merge(2, 2, 0, 1),
                new ReportSpreadsheetPort.Merge(4, 4, 0, 1));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 3})
    void conformsForZeroOneAndManyRepeatRows(int rowCount) {
        ReportSnapshotStore snapshots = mock(ReportSnapshotStore.class);
        ReportWorkbookXlsxAssembler assembler = new ReportWorkbookXlsxAssembler(
                mock(ReportSpreadsheetPort.class), snapshots);
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(401L);
        when(snapshots.readPayload(snapshot)).thenReturn(new ReportSnapshotPayload(Map.of(), Map.of(
                "lines", regionResult(rowCount)), Map.of()));

        ReportSpreadsheetPort.Sheet sheet = assembler.assemble(repeatDefinition(), snapshot).sheets().getFirst();

        List<Integer> expectedRows = new ArrayList<>();
        expectedRows.add(0);
        IntStream.range(0, rowCount).forEach(index -> expectedRows.add(index + 1));
        expectedRows.add(rowCount + 1);
        assertThat(sheet.rows()).extracting(ReportSpreadsheetPort.Row::index)
                .containsExactlyElementsOf(expectedRows);
        assertThat(sheet.rows().getLast().cells().getFirst().value()).isEqualTo("footer");

        List<ReportSpreadsheetPort.Merge> expectedMerges = new ArrayList<>();
        expectedMerges.add(new ReportSpreadsheetPort.Merge(0, 0, 0, 1));
        IntStream.range(0, rowCount).forEach(index -> expectedMerges.add(
                new ReportSpreadsheetPort.Merge(index + 1, index + 1, 0, 1)));
        expectedMerges.add(new ReportSpreadsheetPort.Merge(rowCount + 1, rowCount + 1, 0, 1));
        assertThat(sheet.merges()).containsExactlyElementsOf(expectedMerges);
    }

    @Test
    void expandsGroupBandsAggregateValuesAndMergesInSnapshotOrder() {
        ReportSnapshotStore snapshots = mock(ReportSnapshotStore.class);
        ReportWorkbookXlsxAssembler assembler = new ReportWorkbookXlsxAssembler(
                mock(ReportSpreadsheetPort.class), snapshots);
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(401L);
        ReportRepeatRowResult hkOne = repeatRow(0, "1", "100");
        ReportRepeatRowResult hkTwo = repeatRow(1, "2", "50");
        ReportRepeatRowResult sg = repeatRow(2, "3", "80");
        ReportRepeatRegionResult result = new ReportRepeatRegionResult("lines", List.of(hkOne, hkTwo, sg), List.of(
                new ReportRepeatGroupResult(ReportScalar.text("HK"), List.of(hkOne, hkTwo),
                        Map.of("group_total", ReportScalar.number("150"))),
                new ReportRepeatGroupResult(ReportScalar.text("SG"), List.of(sg),
                        Map.of("group_total", ReportScalar.number("80")))
        ), Map.of("region_total", ReportScalar.number("230")));
        when(snapshots.readPayload(snapshot)).thenReturn(new ReportSnapshotPayload(
                Map.of(), Map.of("lines", result), Map.of()));

        ReportSpreadsheetPort.Sheet sheet = assembler.assemble(groupedDefinition(), snapshot).sheets().getFirst();

        assertThat(sheet.rows()).extracting(ReportSpreadsheetPort.Row::index)
                .containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8, 9);
        assertThat(sheet.rows()).extracting(row -> row.cells().getFirst().value())
                .containsExactly("header", "HK", number("100"), number("50"),
                        number("150"), "SG", number("80"), number("80"), number("230"), "after");
        assertThat(sheet.merges()).containsExactly(
                new ReportSpreadsheetPort.Merge(1, 1, 0, 1),
                new ReportSpreadsheetPort.Merge(5, 5, 0, 1),
                new ReportSpreadsheetPort.Merge(2, 2, 0, 1),
                new ReportSpreadsheetPort.Merge(3, 3, 0, 1),
                new ReportSpreadsheetPort.Merge(6, 6, 0, 1),
                new ReportSpreadsheetPort.Merge(4, 4, 0, 1),
                new ReportSpreadsheetPort.Merge(7, 7, 0, 1),
                new ReportSpreadsheetPort.Merge(8, 8, 0, 1),
                new ReportSpreadsheetPort.Merge(9, 9, 0, 1));
    }

    private static ReportDefinitionPayload repeatDefinition() {
        ReportCellStyle style = style();
        List<ReportCellDefinition> cells = List.of(
                valueCell("header", 0, 0, "header", style), valueCell("header_end", 0, 1, "header", style),
                labelCell("line", 1, 0, "amount", style), labelCell("line_end", 1, 1, "amount", style),
                valueCell("footer", 2, 0, "footer", style), valueCell("footer_end", 2, 1, "footer", style));
        ReportRepeatRegion region = new ReportRepeatRegion("lines", "items", "item", "id", null,
                new ReportRepeatBand(1, 1), null, null, null, null, null, 10, ReportOverflowPolicy.SHIFT_DOWN);
        return definition(cells, List.of(
                new ReportMergedRange("header", "header_end"),
                new ReportMergedRange("line", "line_end"),
                new ReportMergedRange("footer", "footer_end")), region);
    }

    private static ReportDefinitionPayload labelOnlyHeaderDefinition() {
        ReportCellStyle style = style();
        List<ReportCellDefinition> cells = List.of(
                textLabelCell("period_label", 0, 0, "期间", style),
                textLabelCell("product_header", 1, 0, "产品", style),
                labelCell("product_value", 2, 0, "product", style));
        ReportRepeatRegion region = new ReportRepeatRegion("lines", "items", "item", "id",
                new ReportRepeatBand(1, 1), new ReportRepeatBand(2, 2), null,
                null, null, null, null, 10, ReportOverflowPolicy.SHIFT_DOWN);
        return definition(cells, List.of(), region);
    }

    private static ReportDefinitionPayload groupedDefinition() {
        ReportCellStyle style = style();
        List<ReportCellDefinition> cells = List.of(
                valueCell("header", 0, 0, "header", style),
                labelCell("region", 1, 0, "region", style), valueCell("region_end", 1, 1, "group", style),
                labelCell("line", 2, 0, "amount", style), labelCell("line_end", 2, 1, "amount", style),
                numberCell("group_total", 3, 0, style), numberCell("group_total_end", 3, 1, style),
                numberCell("region_total", 4, 0, style), numberCell("region_total_end", 4, 1, style),
                valueCell("after", 5, 0, "after", style), valueCell("after_end", 5, 1, "after", style));
        ReportRepeatRegion region = new ReportRepeatRegion("lines", "items", "item", "id", null,
                new ReportRepeatBand(2, 2), "region", new ReportRepeatBand(1, 1),
                new ReportRepeatBand(3, 3), new ReportRepeatBand(4, 4), null, 10,
                ReportOverflowPolicy.SHIFT_DOWN);
        return definition(cells, List.of(
                new ReportMergedRange("region", "region_end"),
                new ReportMergedRange("line", "line_end"),
                new ReportMergedRange("group_total", "group_total_end"),
                new ReportMergedRange("region_total", "region_total_end"),
                new ReportMergedRange("after", "after_end")), region);
    }

    private static ReportDefinitionPayload definition(
            List<ReportCellDefinition> cells,
            List<ReportMergedRange> merges,
            ReportRepeatRegion region
    ) {
        return new ReportDefinitionPayload(1, "Export", List.of(), List.of(),
                new ReportWorkbook(List.of(new ReportSheetDefinition(
                        "summary", "Summary", cells, merges, List.of(region)))),
                List.of(), new ReportPresentation(ReportViewType.WORKBOOK, null), ZoneId.of("UTC"), Locale.US);
    }

    private static ReportRepeatRegionResult regionResult(int rowCount) {
        return new ReportRepeatRegionResult("lines", IntStream.range(0, rowCount)
                .mapToObj(index -> repeatRow(index, Integer.toString(index + 1), Integer.toString(index + 10)))
                .toList(), List.of(), Map.of());
    }

    private static ReportRepeatRowResult repeatRow(int index, String id, String amount) {
        return new ReportRepeatRowResult(index, ReportScalar.text(id),
                Map.of("amount", ReportScalar.number(amount)),
                Map.of("line", ReportScalar.number(amount)));
    }

    private static ReportCellDefinition valueCell(
            String key, int row, int column, String value, ReportCellStyle style
    ) {
        return new ReportCellDefinition(key, new ReportCellPosition("summary", row, column),
                ReportCellKind.VALUE, ReportValueType.TEXT, null, ReportScalar.text(value), null, style);
    }

    private static ReportCellDefinition labelCell(
            String key, int row, int column, String label, ReportCellStyle style
    ) {
        return new ReportCellDefinition(key, new ReportCellPosition("summary", row, column),
                ReportCellKind.LABEL, ReportValueType.NUMBER, label, null, null, style);
    }

    private static ReportCellDefinition textLabelCell(
            String key, int row, int column, String label, ReportCellStyle style
    ) {
        return new ReportCellDefinition(key, new ReportCellPosition("summary", row, column),
                ReportCellKind.LABEL, ReportValueType.TEXT, label, null, null, style);
    }

    private static ReportCellDefinition numberCell(String key, int row, int column, ReportCellStyle style) {
        return new ReportCellDefinition(key, new ReportCellPosition("summary", row, column),
                ReportCellKind.VALUE, ReportValueType.NUMBER, null, ReportScalar.number("0"), null, style);
    }

    private static ReportCellStyle style() {
        return new ReportCellStyle(null, null, false, false, null, null, null, null, true);
    }

    private static java.math.BigDecimal number(String value) {
        return ((ReportScalar.NumberValue) ReportScalar.number(value)).value();
    }
}
