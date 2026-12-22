package io.saasforge.dataexchange.adapter.spreadsheet.fesod;

import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatch;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatchConsumer;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetReadRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetRow;
import org.apache.fesod.sheet.context.AnalysisContext;
import org.apache.fesod.sheet.event.AnalysisEventListener;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

class FesodBatchReadListener extends AnalysisEventListener<Map<Integer, String>> {

    private final SpreadsheetReadRequest request;
    private final SpreadsheetBatchConsumer consumer;
    private final List<SpreadsheetRow> buffer = new ArrayList<>();
    private List<String> headers = List.of();
    private int emittedRows;

    FesodBatchReadListener(SpreadsheetReadRequest request, SpreadsheetBatchConsumer consumer) {
        this.request = request;
        this.consumer = consumer;
    }

    @Override
    public void invokeHeadMap(Map<Integer, String> headMap, AnalysisContext context) {
        headers = orderedValues(headMap, request.maxColumns());
    }

    @Override
    public void invoke(Map<Integer, String> data, AnalysisContext context) {
        if (emittedRows >= request.maxRows()) {
            throw new SpreadsheetProcessingException("EXCHANGE_SPREADSHEET_ROW_LIMIT_EXCEEDED");
        }
        long rowNumber = request.headerRowNumber() + emittedRows + 1L;
        emittedRows++;
        buffer.add(new SpreadsheetRow(rowNumber, cells(data)));
        if (buffer.size() == request.batchSize()) {
            flush();
        }
    }

    @Override
    public void doAfterAllAnalysed(AnalysisContext context) {
        flush();
    }

    private Map<String, String> cells(Map<Integer, String> data) {
        Map<String, String> row = new LinkedHashMap<>();
        List<String> effectiveHeaders = headers.isEmpty() ? fallbackHeaders(data) : headers;
        for (int column = 0; column < effectiveHeaders.size() && column < request.maxColumns(); column++) {
            row.put(effectiveHeaders.get(column), data.getOrDefault(column, ""));
        }
        return row;
    }

    private List<String> fallbackHeaders(Map<Integer, String> data) {
        int columns = Math.min(request.maxColumns(), data.keySet().stream().mapToInt(Integer::intValue).max().orElse(-1) + 1);
        List<String> fallback = new ArrayList<>();
        for (int column = 0; column < columns; column++) {
            fallback.add("column" + (column + 1));
        }
        return fallback;
    }

    private void flush() {
        if (buffer.isEmpty()) {
            return;
        }
        consumer.accept(new SpreadsheetBatch(List.copyOf(buffer)));
        buffer.clear();
    }

    private static List<String> orderedValues(Map<Integer, String> values, int maxColumns) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<String> ordered = new ArrayList<>();
        int max = values.keySet().stream().mapToInt(Integer::intValue).max().orElse(-1);
        for (int column = 0; column <= max && column < maxColumns; column++) {
            ordered.add(values.getOrDefault(column, "column" + (column + 1)));
        }
        return List.copyOf(ordered);
    }
}
