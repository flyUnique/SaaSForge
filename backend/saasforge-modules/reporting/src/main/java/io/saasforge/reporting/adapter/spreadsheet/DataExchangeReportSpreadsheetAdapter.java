package io.saasforge.reporting.adapter.spreadsheet;

import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWorkbookWriteRequest;
import io.saasforge.reporting.application.port.ReportSpreadsheetPort;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;

public final class DataExchangeReportSpreadsheetAdapter implements ReportSpreadsheetPort {
    private final SpreadsheetPort spreadsheets;
    public DataExchangeReportSpreadsheetAdapter(SpreadsheetPort spreadsheets) { this.spreadsheets = spreadsheets; }
    @Override public GeneratedWorkbook write(Workbook workbook) {
        SpreadsheetWorkbookWriteRequest request = new SpreadsheetWorkbookWriteRequest(workbook.filenamePrefix(), workbook.sheets().stream().map(this::sheet).toList());
        try (GeneratedSpreadsheet generated = spreadsheets.writeWorkbook(request)) { return new GeneratedWorkbook(generated.filename(), generated.contentType(), Files.readAllBytes(generated.path()), generated.checksumSha256()); }
        catch (IOException exception) { throw new IllegalStateException("Unable to read generated report workbook", exception); }
    }
    @Override public GeneratedWorkbook write(StreamingWorkbook workbook) {
        return write(workbook, null);
    }
    @Override public GeneratedWorkbook write(StreamingWorkbook workbook, Instant createdAt) {
        SpreadsheetWorkbookWriteRequest request = new SpreadsheetWorkbookWriteRequest(
                workbook.filenamePrefix(), workbook.sheets().stream().map(this::streamingSheet).toList(), createdAt);
        try (GeneratedSpreadsheet generated = spreadsheets.writeWorkbook(request)) { return new GeneratedWorkbook(generated.filename(), generated.contentType(), Files.readAllBytes(generated.path()), generated.checksumSha256()); }
        catch (IOException exception) { throw new IllegalStateException("Unable to read generated report workbook", exception); }
    }
    private SpreadsheetWorkbookWriteRequest.Sheet sheet(Sheet value) { return new SpreadsheetWorkbookWriteRequest.Sheet(value.name(), value.rows().stream().map(this::row).toList(), value.columnWidths(), value.merges().stream().map(merge -> new SpreadsheetWorkbookWriteRequest.Merge(merge.firstRow(), merge.lastRow(), merge.firstColumn(), merge.lastColumn())).toList()); }
    private SpreadsheetWorkbookWriteRequest.Sheet streamingSheet(StreamingSheet value) {
        return new SpreadsheetWorkbookWriteRequest.Sheet(value.name(),
                consumer -> value.rows().readRows(row -> consumer.accept(row(row))),
                value.columnWidths(),
                () -> value.merges().get().stream()
                        .map(merge -> new SpreadsheetWorkbookWriteRequest.Merge(
                                merge.firstRow(), merge.lastRow(),
                                merge.firstColumn(), merge.lastColumn()))
                        .toList());
    }
    private SpreadsheetWorkbookWriteRequest.Row row(Row value) { return new SpreadsheetWorkbookWriteRequest.Row(value.index(), value.height(), value.cells().stream().map(cell -> new SpreadsheetWorkbookWriteRequest.Cell(cell.column(), cell.value(), cell.style() == null ? null : cell.style().numberFormat(), cell.style() != null && cell.style().bold(), cell.style() != null && cell.style().italic(), cell.style() == null ? null : cell.style().horizontalAlignment(), cell.style() == null ? null : cell.style().verticalAlignment(), cell.style() == null ? null : cell.style().border(), cell.style() == null ? null : cell.style().fill(),
            cell.style() == null ? null : cell.style().fontSize(), cell.style() == null ? null : cell.style().fontColor(),
            cell.style() == null ? null : cell.style().borderTop(), cell.style() == null ? null : cell.style().borderRight(),
            cell.style() == null ? null : cell.style().borderBottom(), cell.style() == null ? null : cell.style().borderLeft())).toList()); }
}
