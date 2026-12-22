package io.saasforge.reporting.adapter.render;

import io.saasforge.reporting.application.port.ReportSpreadsheetPort;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.assertThat;

class WorkbookPdfDocumentTest {
    @Test void rendersEveryRowBothSheetsChineseAndHalfEvenAmounts() throws Exception {
        var style = new ReportSpreadsheetPort.Style("#,##0.00;[Red](#,##0.00);\"—\"", false, false, "RIGHT", "MIDDLE", null, null);
        var rows = IntStream.range(0, 5100).mapToObj(i -> new ReportSpreadsheetPort.Row(i, 18f, List.of(
                new ReportSpreadsheetPort.Cell(0, "財務資料-" + i, null),
                new ReportSpreadsheetPort.Cell(1, new BigDecimal("-1234.565"), style)))).toList();
        var book = new ReportSpreadsheetPort.Workbook("fixture", List.of(
                new ReportSpreadsheetPort.Sheet("損益表", rows, Map.of(0, 10000, 1, 5000), List.of()),
                new ReportSpreadsheetPort.Sheet("資產負債表", List.of(new ReportSpreadsheetPort.Row(0, 22f,
                        List.of(new ReportSpreadsheetPort.Cell(0, "期末完整資料", null)))), Map.of(0, 10000), List.of())));
        byte[] bytes = new WorkbookPdfDocument().write(book);
        try (var document = Loader.loadPDF(bytes)) {
            assertThat(document.getNumberOfPages()).isGreaterThan(100);
            String text = new PDFTextStripper().getText(document);
            assertThat(text).contains("財務資料-0", "財務資料-5099", "(1,234.56)", "期末完整資料", "損益表", "資產負債表");
        }
    }
}
