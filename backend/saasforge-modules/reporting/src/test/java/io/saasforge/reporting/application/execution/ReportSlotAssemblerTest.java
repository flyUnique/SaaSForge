package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellPosition;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportResultSlot;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportSlotAssemblerTest {

    @Test
    void executionDefensivelyRejectsACellRangeAcrossSheets() {
        ReportResultSlot slot = new ReportResultSlot("cross_sheet", ReportSlotType.CELL_RANGE,
                null, null, null, null, "range_start", "range_end", null);
        ReportDefinitionPayload definition = new ReportDefinitionPayload(
                1,
                "Report",
                List.of(),
                List.of(),
                new ReportWorkbook(List.of(
                        sheet("summary", cell("summary", "range_start")),
                        sheet("detail", cell("detail", "range_end")))),
                List.of(slot),
                new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"),
                Locale.ROOT);

        assertThatThrownBy(() -> new ReportSlotAssembler().assemble(slot, definition, Map.of()))
                .isInstanceOfSatisfying(ReportExecutionFailure.class,
                        failure -> assertThat(failure.code()).isEqualTo("REPORT_SLOT_RANGE_SHEET"));
    }

    private static ReportSheetDefinition sheet(String sheetKey, ReportCellDefinition cell) {
        return new ReportSheetDefinition(sheetKey, sheetKey, List.of(cell), List.of(), List.of());
    }

    private static ReportCellDefinition cell(String sheetKey, String cellKey) {
        return new ReportCellDefinition(cellKey, new ReportCellPosition(sheetKey, 0, 0),
                ReportCellKind.VALUE, ReportValueType.TEXT, null, ReportScalar.text(cellKey), null,
                new ReportCellStyle(null, null, false, false, null, null, null, null, true));
    }
}
