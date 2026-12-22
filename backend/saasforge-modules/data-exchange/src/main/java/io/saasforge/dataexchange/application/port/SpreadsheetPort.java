package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.RowBatchSource;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatchConsumer;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFillRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetReadRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetTemplateStampRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationResult;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWriteRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWorkbookWriteRequest;

public interface SpreadsheetPort {

    SpreadsheetValidationResult validate(SpreadsheetValidationRequest request);

    void readBatches(SpreadsheetReadRequest request, SpreadsheetBatchConsumer consumer);

    GeneratedSpreadsheet writeDirect(SpreadsheetWriteRequest request, RowBatchSource rows);

    GeneratedSpreadsheet writeWorkbook(SpreadsheetWorkbookWriteRequest request);

    GeneratedSpreadsheet fillTemplate(SpreadsheetFillRequest request, RowBatchSource rows);

    GeneratedSpreadsheet stampTemplate(SpreadsheetTemplateStampRequest request);
}
