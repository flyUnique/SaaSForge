package io.saasforge.ocr.adapter.provider.volcengine;

import io.saasforge.ocr.adapter.provider.OcrDocumentFields;
import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.adapter.provider.OcrLayoutBuilder;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrLayout.BlockKind;
import io.saasforge.ocr.domain.OcrLayout.Point;
import io.saasforge.ocr.domain.OcrLayout.Region;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/** Maps documented OCRNormal and IDCard v3 payloads without inferring missing geometry or confidence. */
final class VolcengineOcrResponseMapper {
    private VolcengineOcrResponseMapper() { }

    static OcrProviderResult map(JsonNode root, OcrProviderRequest request) {
        if (root == null || !root.isObject()) throw invalid();
        var metadata = root.path("ResponseMetadata");
        if (!metadata.isMissingNode() && !metadata.isNull()) {
            String code = metadata.path("Error").path("Code").asText("");
            if (code.equals("Throttling") || code.startsWith("Throttling.") || code.equals("RequestLimitExceeded")) {
                throw new ProviderException("VOLCENGINE_THROTTLED", "Volcengine OCR rate limit exceeded", true, true);
            }
            if (code.equals("InternalError") || code.equals("ServiceUnavailable")) {
                throw new ProviderException("VOLCENGINE_SERVICE_ERROR", "Volcengine OCR service is unavailable", true, true);
            }
            throw new ProviderException("VOLCENGINE_OPENAPI_ERROR", "Volcengine OCR OpenAPI request failed", false, true);
        }
        if (!root.path("code").isIntegralNumber() || !root.path("code").canConvertToInt()) throw invalid();
        int code = root.path("code").asInt();
        if (code != 10000) {
            throw new ProviderException("VOLCENGINE_BUSINESS_ERROR", "Volcengine OCR recognition failed",
                    code == 50429 || code == 50430 || code == 50500 || code == 50501, true);
        }
        JsonNode data = root.path("data");
        if (!data.isObject()) throw invalid();
        var layout = new OcrLayoutBuilder("volcengine", request.imageWidth(), request.imageHeight(), null);
        List<OcrField> fields = new ArrayList<>();
        List<OcrTextBlock> blocks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (request.recognitionType() == OcrRecognitionType.ID_CARD) {
            var front = data.path("card_front");
            var back = data.path("card_back");
            if ((!data.has("card_front") && !data.has("card_back")) || !optionalObject(front) || !optionalObject(back)) throw invalid();
            addField(front, "name", "name", "card_front", fields, layout);
            addField(front, "gender", "sex", "card_front", fields, layout);
            addField(front, "ethnicity", "ethnicity", "card_front", fields, layout);
            addField(front, "date_of_birth", "birthDate", "card_front", fields, layout);
            addField(front, "domicile", "address", "card_front", fields, layout);
            addField(front, "id_number", "idNumber", "card_front", fields, layout);
            addField(back, "issue_authority", "issueAuthority", "card_back", fields, layout);
            addField(back, "valid_period", "validPeriod", "card_back", fields, layout);
            if (data.path("quality_codes").isArray()) {
                for (var quality : data.path("quality_codes")) {
                    if (quality.isIntegralNumber() && quality.canConvertToInt() && quality.asInt() != 0) {
                        warnings.add("volcengine:quality:" + quality.asInt());
                    }
                }
            }
        } else {
            JsonNode texts = data.path("line_texts");
            if (!texts.isArray() || texts.size() > 100_000) throw invalid();
            for (int i = 0; i < texts.size(); i++) {
                if (!texts.path(i).isTextual()) throw invalid();
                String text = texts.path(i).asText();
                if (text.isBlank()) continue;
                Double probability = number(data.path("line_probs").path(i));
                if (probability != null && (probability < 0 || probability > 1)) probability = null;
                blocks.add(new OcrTextBlock(text, probability));
                Region region = layout.region(polygon(data.path("polygons").path(i)));
                if (region == null) {
                    var rect = data.path("line_rects").path(i);
                    region = layout.region(OcrGeometry.rectangle(number(rect.path("x")), number(rect.path("y")),
                            number(rect.path("width")), number(rect.path("height"))));
                }
                layout.block(BlockKind.TEXT, text, probability == null ? null : probability * 100, region, "/data/line_texts/" + i);
            }
        }
        return new OcrProviderResult(root.path("request_id").asText(null), request.recognitionType().name(),
                OcrDocumentFields.normalize(request.recognitionType(), fields), blocks, List.of(), warnings, layout.build(request.recognitionType()));
    }

    private static void addField(JsonNode object, String nativeKey, String key, String side, List<OcrField> fields, OcrLayoutBuilder layout) {
        JsonNode value = object.path(nativeKey);
        if (value.isMissingNode() || value.isNull()) return;
        if (!value.isTextual()) throw invalid();
        if (value.asText().isBlank()) return;
        fields.add(new OcrField(key, value.asText(), null));
        layout.field(key, value.asText(), null, null, "/data/" + side + "/" + nativeKey);
    }

    private static List<Point> polygon(JsonNode value) {
        if (!value.isArray() || value.size() < 3 || value.size() > 100) return List.of();
        List<Point> points = new ArrayList<>();
        for (var pair : value) {
            if (!pair.isArray() || pair.size() != 2) return List.of();
            Double x = number(pair.path(0)), y = number(pair.path(1));
            if (x == null || y == null) return List.of();
            points.add(new Point(x, y));
        }
        return points;
    }

    private static Double number(JsonNode value) {
        return value.isNumber() && Double.isFinite(value.asDouble()) ? value.asDouble() : null;
    }

    private static boolean optionalObject(JsonNode value) {
        return value.isObject() || value.isMissingNode() || value.isNull();
    }

    private static ProviderException invalid() {
        return new ProviderException("VOLCENGINE_INVALID_RESPONSE", "Volcengine OCR response is invalid", false, true);
    }
}
