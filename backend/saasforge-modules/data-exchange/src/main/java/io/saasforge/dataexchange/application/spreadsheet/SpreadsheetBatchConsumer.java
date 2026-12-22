package io.saasforge.dataexchange.application.spreadsheet;

@FunctionalInterface
public interface SpreadsheetBatchConsumer {

    void accept(SpreadsheetBatch batch);
}
