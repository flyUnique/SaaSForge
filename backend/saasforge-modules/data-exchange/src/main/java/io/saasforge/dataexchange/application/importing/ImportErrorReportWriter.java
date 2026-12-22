package io.saasforge.dataexchange.application.importing;

import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatch;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetRow;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWriteRequest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ImportErrorReportWriter {

    private static final List<String> HEADERS = List.of("rowNumber", "columnName", "errorCode", "message");

    private final SpreadsheetPort spreadsheets;

    public ImportErrorReportWriter(SpreadsheetPort spreadsheets) {
        this.spreadsheets = Objects.requireNonNull(spreadsheets, "spreadsheets must not be null");
    }

    public Optional<GeneratedSpreadsheet> write(List<ImportError> errors, String filenamePrefix) {
        List<ImportError> safeErrors = errors == null ? List.of() : List.copyOf(errors);
        if (safeErrors.isEmpty()) {
            return Optional.empty();
        }
        List<SpreadsheetRow> rows = new ArrayList<>(safeErrors.size());
        for (ImportError error : safeErrors) {
            Map<String, String> cells = new LinkedHashMap<>();
            cells.put("rowNumber", Long.toString(error.rowNumber()));
            cells.put("columnName", error.columnName() == null ? "" : error.columnName());
            cells.put("errorCode", error.errorCode());
            cells.put("message", error.message());
            rows.add(new SpreadsheetRow(error.rowNumber(), cells));
        }
        GeneratedSpreadsheet generated = spreadsheets.writeDirect(
                new SpreadsheetWriteRequest(
                        SpreadsheetFormat.XLSX,
                        "Import Errors",
                        HEADERS,
                        Math.max(1, safeErrors.size()),
                        filenamePrefix == null || filenamePrefix.isBlank() ? "import-errors" : filenamePrefix
                ),
                consumer -> consumer.accept(new SpreadsheetBatch(rows))
        );
        return Optional.of(generated);
    }
}
