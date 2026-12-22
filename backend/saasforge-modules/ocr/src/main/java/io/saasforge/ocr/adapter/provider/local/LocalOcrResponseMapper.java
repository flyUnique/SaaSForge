package io.saasforge.ocr.adapter.provider.local;

import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.adapter.provider.OcrLayoutBuilder;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrLayout.BlockKind;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

final class LocalOcrResponseMapper {
    private LocalOcrResponseMapper() { }

    static OcrProviderResult map(JsonNode root, OcrProviderRequest request) {
        if (root == null || !root.isObject() || !root.path("code").isIntegralNumber() || !root.path("code").canConvertToInt()) throw invalid();
        int code = root.path("code").asInt();
        if (code != 200) throw new ProviderException("LOCAL_BUSINESS_ERROR", "Local OCR recognition failed", code == 429 || code >= 500 && code <= 599, true);
        var values = root.path("data").path("raw_out");
        if (!values.isArray() || values.size() > 50_000) throw invalid();
        var layout = new OcrLayoutBuilder("local", request.imageWidth(), request.imageHeight(), null);
        var blocks = new ArrayList<OcrTextBlock>();
        for (int i = 0; i < values.size(); i++) {
            var value = values.get(i);
            if (!value.isArray() || value.size() != 3 || !value.path(1).isTextual()
                    || !value.path(0).isArray() || value.path(0).size() != 5) throw invalid();
            var box = value.path(0);
            for (var component : box) if (number(component) == null) throw invalid();
            if (box.get(2).asDouble() <= 0 || box.get(3).asDouble() <= 0) throw invalid();
            Double confidence = number(value.get(2));
            if (confidence != null && (confidence < 0 || confidence > 1)) confidence = null;
            String text = value.get(1).asText();
            blocks.add(new OcrTextBlock(text, confidence));
            var polygon = OcrGeometry.centeredRectangle(number(box.get(0)), number(box.get(1)), number(box.get(2)), number(box.get(3)), number(box.get(4)));
            layout.block(BlockKind.TEXT, text, confidence == null ? null : confidence * 100, layout.region(polygon), "/data/raw_out/" + i + "/1");
        }
        return new OcrProviderResult(null, request.recognitionType().name(), List.of(), blocks, List.of(), List.of(), layout.build(request.recognitionType()));
    }
    private static Double number(JsonNode value) { return value.isNumber() && Double.isFinite(value.asDouble()) ? value.asDouble() : null; }
    private static ProviderException invalid() { return new ProviderException("LOCAL_INVALID_RESPONSE", "Local OCR response is invalid", false, true); }
}
