package io.saasforge.dataexchange.application.spreadsheet;

@FunctionalInterface
public interface RowBatchSource {

    void readBatches(SpreadsheetBatchConsumer consumer);
}
