package io.saasforge.ocr.adapter.provider.huawei;

import io.saasforge.ocr.adapter.provider.OcrLayoutBuilder;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrLayout.BlockKind;
import io.saasforge.ocr.domain.OcrLayout.Cell;
import io.saasforge.ocr.domain.OcrLayout.Point;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrTable;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Converts native shapes only; field semantics and business corrections remain outside OCR. */
final class HuaweiOcrResponseMapper {
    private final OcrLayoutBuilder layout;
    private final List<OcrField> fields = new ArrayList<>();
    private final List<OcrTextBlock> blocks = new ArrayList<>();
    private final List<OcrTable> tables = new ArrayList<>();
    private long tableSlots;

    private HuaweiOcrResponseMapper(OcrProviderRequest request, JsonNode result) {
        Double direction = number(result.path("direction"));
        layout = new OcrLayoutBuilder("huawei", request.imageWidth(), request.imageHeight(),
                direction != null && direction >= 0 && direction < 360 ? direction : null);
    }

    static OcrProviderResult map(JsonNode root, OcrProviderRequest request, String operation, String requestId) {
        if (root == null || !root.isObject()) throw invalid();
        JsonNode result = root.path("result");
        if (root.has("error_code") || result.has("error_code")) {
            throw new ProviderException("HUAWEI_BUSINESS_ERROR", "Huawei OCR recognition failed", false);
        }
        if (!result.isObject()) throw invalid();
        var converter = new HuaweiOcrResponseMapper(request, result);
        switch (operation) {
            case "bank-receipt" -> converter.receipts(result);
            case "general-table" -> converter.regions(result);
            default -> converter.textList(array(result, "words_block_list", "words_block_count"), "/result/words_block_list");
        }
        return new OcrProviderResult(requestId, request.recognitionType().name(), converter.fields, converter.blocks,
                converter.tables, List.of(), converter.layout.build(request.recognitionType()));
    }

    private void receipts(JsonNode result) {
        var receipts = array(result, "bank_receipt_list", "bank_receipt_count");
        for (int i = 0; i < receipts.size(); i++) {
            var receipt = receipts.get(i);
            String path = "/result/bank_receipt_list/" + i;
            var pairs = array(receipt, "kv_pair_list", "kv_pair_count");
            var ids = new ArrayList<String>();
            var labelCounts = new java.util.HashMap<String, Integer>();
            for (var pair : pairs) {
                String label = text(pair.path("key"));
                if (label.isBlank()) throw invalid();
                labelCounts.merge(label, 1, Integer::sum);
            }
            for (int j = 0; j < pairs.size(); j++) {
                var pair = pairs.get(j);
                String nativeKey = text(pair.path("key"));
                var value = pair.path("value");
                if (!(value.isTextual() || value.isNumber() || value.isBoolean())) throw invalid();
                String content = value.asText();
                // Disjoint namespaces preserve unique labels and cannot collide with a label that resembles a generated key.
                String key = labelCounts.get(nativeKey) > 1
                        ? "receiptPairs[" + i + "][" + j + "]." + nativeKey
                        : "receipts[" + i + "]." + nativeKey;
                if (content.isBlank()) continue;
                fields.add(new OcrField(key, content, null));
                // Whole receipt bounds must never masquerade as field-level bounds.
                ids.add(layout.fieldWithId(key, content, null, null, path + "/kv_pair_list/" + j + "/value"));
            }
            layout.group("bank-receipt", layout.region(polygon(receipt.path("bank_receipt_location"))), ids, path);
        }
    }

    private void regions(JsonNode result) {
        var regions = array(result, "words_region_list", "words_region_count");
        for (int i = 0; i < regions.size(); i++) {
            var region = regions.get(i);
            String path = "/result/words_region_list/" + i + "/words_block_list";
            var values = array(region, "words_block_list", "words_block_count");
            switch (text(region.path("type"))) {
                case "text" -> textList(values, path);
                case "table" -> table(values, path);
                default -> throw invalid();
            }
        }
    }

    private void table(JsonNode values, String path) {
        List<Cell> cells = new ArrayList<>();
        int rows = 0, columns = 0;
        for (int i = 0; i < values.size(); i++) {
            var value = values.get(i);
            int[] row = span(value.path("rows")), column = span(value.path("columns"));
            rows = Math.max(rows, row[0] + row[1]); columns = Math.max(columns, column[0] + column[1]);
            if ((long) rows * columns > 1_000_000) throw invalid();
            String nativePath = path + "/" + i;
            String content = text(value.path("words"));
            Double confidence = confidence(value.path("confidence"));
            blocks.add(new OcrTextBlock(content, confidence));
            var refs = new ArrayList<String>();
            // Text bounds and cell bounds are independent native evidence.
            if (value.has("location")) refs.add(textBlock(value, nativePath, false));
            if (value.has("words_list")) {
                var words = array(value, "words_list", null);
                for (int j = 0; j < words.size(); j++) refs.add(textBlock(words.get(j), nativePath + "/words_list/" + j, false));
            }
            cells.add(layout.cell(row[0], column[0], row[1], column[1], content, percent(confidence),
                    layout.region(polygon(value.path("cell_location"))), nativePath + "/words", refs));
        }
        tableSlots += (long) rows * columns;
        if (tableSlots > 1_000_000) throw invalid();
        var grid = new ArrayList<List<String>>();
        boolean[][] occupied = new boolean[rows][columns];
        for (int row = 0; row < rows; row++) grid.add(new ArrayList<>(Collections.nCopies(columns, "")));
        for (var cell : cells) {
            for (int row = cell.row(); row < cell.row() + cell.rowSpan(); row++) {
                for (int column = cell.column(); column < cell.column() + cell.columnSpan(); column++) {
                    if (occupied[row][column]) throw invalid();
                    occupied[row][column] = true;
                }
            }
            grid.get(cell.row()).set(cell.column(), cell.text());
        }
        tables.add(new OcrTable(grid));
        layout.table(rows, columns, cells, null, path);
    }

    private void textList(JsonNode values, String path) {
        for (int i = 0; i < values.size(); i++) textBlock(values.get(i), path + "/" + i, true);
    }
    private String textBlock(JsonNode value, String path, boolean legacy) {
        String content = text(value.path("words"));
        Double confidence = confidence(value.path("confidence"));
        if (legacy) blocks.add(new OcrTextBlock(content, confidence));
        return layout.block(BlockKind.TEXT, content, percent(confidence), layout.region(polygon(value.path("location"))), path + "/words");
    }
    private static int[] span(JsonNode values) {
        if (!values.isArray() || values.isEmpty() || values.size() > 10_000) throw invalid();
        int first = -1;
        for (int i = 0; i < values.size(); i++) {
            var value = values.get(i);
            if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 0 || value.asInt() >= 10_000) throw invalid();
            if (i == 0) first = value.asInt();
            if (value.asInt() != first + i) throw invalid();
        }
        return new int[]{first, values.size()};
    }
    private static JsonNode array(JsonNode object, String name, String countName) {
        var values = object.path(name);
        if (!values.isArray() || values.size() > 50_000) throw invalid();
        if (countName != null && object.has(countName)) {
            var count = object.path(countName);
            if (!count.isIntegralNumber() || !count.canConvertToInt() || count.asInt() != values.size()) throw invalid();
        }
        return values;
    }
    private static String text(JsonNode value) { if (!value.isTextual()) throw invalid(); return value.asText(); }
    private static Double number(JsonNode value) { return value.isNumber() && Double.isFinite(value.asDouble()) ? value.asDouble() : null; }
    private static Double confidence(JsonNode value) {
        Double number = number(value);
        return number != null && number >= 0 && number <= 1 ? number : null;
    }
    private static Double percent(Double confidence) { return confidence == null ? null : confidence * 100; }
    private static List<Point> polygon(JsonNode value) {
        if (!value.isArray() || value.size() < 3 || value.size() > 100) return List.of();
        var points = new ArrayList<Point>();
        for (var pair : value) {
            Double x = number(pair.path(0)), y = number(pair.path(1));
            if (!pair.isArray() || pair.size() != 2 || x == null || y == null) return List.of();
            points.add(new Point(x, y));
        }
        return points;
    }
    private static ProviderException invalid() { return new ProviderException("HUAWEI_INVALID_RESPONSE", "Huawei OCR response is invalid", false); }
}
