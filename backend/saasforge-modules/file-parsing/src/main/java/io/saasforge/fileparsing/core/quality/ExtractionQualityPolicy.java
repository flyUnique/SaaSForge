package io.saasforge.fileparsing.core.quality;

import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Generic predicates on the actual delegate candidate; no missing evidence is replaced by a synthetic score. */
public record ExtractionQualityPolicy(List<String> requiredPaths, int minimumFieldCount, int minimumTextChars,
        BigDecimal minimumConfidence) {
    private static final Set<String> TECHNICAL_KEYS = Set.of("pages", "layout", "ocrSource", "fieldEvidence", "sourceReferences",
            "warnings", "textBlocks", "text", "tables", "layoutIssues", "providerRequestId", "documentType", "confidence");

    public ExtractionQualityPolicy {
        requiredPaths = List.copyOf(requiredPaths);
        if (requiredPaths.size() > 32 || new HashSet<>(requiredPaths).size() != requiredPaths.size()
                || requiredPaths.stream().anyMatch(path -> !validPointer(path)) || minimumFieldCount < 0 || minimumFieldCount > 10_000
                || minimumTextChars < 0 || minimumTextChars > 1_000_000
                || minimumConfidence != null && (minimumConfidence.signum() < 0 || minimumConfidence.compareTo(BigDecimal.ONE) > 0)) {
            throw new IllegalArgumentException("invalid bounded extraction quality policy");
        }
    }

    public static ExtractionQualityPolicy fromJson(JsonNode node) {
        QualityJsonBounds.requireObject(node, Set.of("requiredPaths", "minimumFieldCount", "minimumTextChars", "minimumConfidence"));
        if (node.isEmpty()) throw new IllegalArgumentException("quality must declare an explicit predicate");
        List<String> paths = new ArrayList<>();
        if (node.has("requiredPaths")) {
            var configured = node.get("requiredPaths");
            if (!configured.isArray() || configured.isEmpty() || configured.size() > 32) throw new IllegalArgumentException("requiredPaths must be bounded nonempty array");
            for (JsonNode path : configured) {
                if (!path.isTextual()) throw new IllegalArgumentException("required path must be a JSON pointer");
                paths.add(path.textValue());
            }
        }
        BigDecimal confidence = null;
        if (node.has("minimumConfidence")) {
            var value = node.get("minimumConfidence");
            if (!value.isNumber() || !Double.isFinite(value.doubleValue())) throw new IllegalArgumentException("confidence threshold must be numeric");
            confidence = value.decimalValue();
        }
        return new ExtractionQualityPolicy(paths, integer(node, "minimumFieldCount", 10_000), integer(node, "minimumTextChars", 1_000_000), confidence);
    }

    public Decision evaluate(JsonNode candidate) {
        QualityJsonBounds.requireBounded(candidate, 32, 50_000, 2_000_000);
        if (!candidate.isObject()) throw new IllegalArgumentException("quality requires an object candidate");
        List<String> reasons = new ArrayList<>();
        for (String path : requiredPaths) if (!populated(candidate.at(path))) reasons.add("REQUIRED_PATH:" + path);
        int fields = fieldCount(candidate);
        int textChars = textChars(candidate);
        if (fields < minimumFieldCount) reasons.add("MINIMUM_FIELD_COUNT");
        if (textChars < minimumTextChars) reasons.add("MINIMUM_TEXT_CHARS");
        if (minimumConfidence != null) {
            List<JsonNode> confidenceValues = new ArrayList<>();
            confidenceValues(candidate, confidenceValues);
            if (confidenceValues.isEmpty() || confidenceValues.stream().anyMatch(value -> value == null || !value.isNumber()
                    || !Double.isFinite(value.doubleValue()) || value.doubleValue() < 0 || value.doubleValue() > 1)) {
                reasons.add("CONFIDENCE_UNAVAILABLE");
            } else if (confidenceValues.stream().anyMatch(value -> value.decimalValue().compareTo(minimumConfidence) < 0)) {
                reasons.add("MINIMUM_CONFIDENCE");
            }
        }
        return new Decision(reasons.isEmpty(), List.copyOf(reasons));
    }

    private static int fieldCount(JsonNode candidate) {
        if (candidate.path("pages").isArray()) {
            int count = 0;
            for (JsonNode page : candidate.path("pages")) count += fieldCount(page);
            return count;
        }
        var fields = candidate.path("fields");
        if (fields.isObject()) return leaves(fields);
        int count = 0;
        for (var entry : candidate.properties()) if (!TECHNICAL_KEYS.contains(entry.getKey())) count += leaves(entry.getValue());
        return count;
    }

    private static int leaves(JsonNode node) {
        if (!populated(node)) return 0;
        if (!(node.isObject() || node.isArray())) return 1;
        int count = 0;
        for (JsonNode value : node) count += leaves(value);
        return count;
    }

    private static int textChars(JsonNode candidate) {
        var blocks = candidate.path("textBlocks");
        if (blocks.isArray()) {
            int chars = 0;
            for (JsonNode block : blocks) {
                if (block.isTextual()) chars += block.textValue().codePointCount(0, block.textValue().length());
                else if (block.path("text").isTextual()) chars += block.path("text").textValue().codePointCount(0, block.path("text").textValue().length());
            }
            return chars;
        }
        if (candidate.path("text").isTextual()) return candidate.path("text").textValue().codePointCount(0, candidate.path("text").textValue().length());
        if (candidate.path("pages").isArray()) {
            int count = 0;
            for (JsonNode page : candidate.path("pages")) count += textChars(page);
            return count;
        }
        int count = 0;
        for (JsonNode page : candidate.path("layout").path("pages")) for (JsonNode block : page.path("blocks")) {
            if (block.path("text").isTextual()) count += block.path("text").textValue().codePointCount(0, block.path("text").textValue().length());
        }
        return count;
    }

    private static void confidenceValues(JsonNode candidate, List<JsonNode> values) {
        if (candidate.has("confidence")) { values.add(candidate.get("confidence")); return; }
        if (candidate.path("fieldEvidence").isArray() && !candidate.path("fieldEvidence").isEmpty()) {
            for (JsonNode evidence : candidate.path("fieldEvidence")) {
                int before = values.size();
                for (JsonNode source : evidence.path("sources")) values.add(source.get("confidence"));
                if (values.size() == before) values.add(null);
            }
            return;
        }
        if (candidate.path("layout").path("pages").isArray() && !candidate.path("layout").path("pages").isEmpty()) {
            for (JsonNode page : candidate.path("layout").path("pages")) {
                int before = values.size();
                for (JsonNode block : page.path("blocks")) values.add(block.get("confidence"));
                if (values.size() == before) values.add(null);
            }
            return;
        }
        if (candidate.path("pages").isArray()) for (JsonNode page : candidate.path("pages")) {
            int before = values.size();
            confidenceValues(page, values);
            if (values.size() == before) values.add(null);
        }
    }

    private static boolean populated(JsonNode value) {
        return value != null && !value.isMissingNode() && !value.isNull() && !(value.isTextual() && value.textValue().isBlank())
                && !((value.isObject() || value.isArray()) && value.isEmpty());
    }

    public static boolean validPointer(String value) {
        return validPointer(value, 256, 32);
    }

    public static boolean validPointer(String value, int maximumLength, int maximumSegments) {
        if (value == null || value.length() > maximumLength || !value.startsWith("/") || value.split("/", -1).length > maximumSegments + 1) return false;
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (Character.isISOControl(current)) return false;
            if (current == '~' && (++index >= value.length() || value.charAt(index) != '0' && value.charAt(index) != '1')) return false;
        }
        return true;
    }

    private static int integer(JsonNode node, String name, int ceiling) {
        if (!node.has(name)) return 0;
        var value = node.get(name);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0 || value.intValue() > ceiling) {
            throw new IllegalArgumentException("quality " + name + " must be a bounded nonnegative integer");
        }
        return value.intValue();
    }

    public record Decision(boolean accepted, List<String> reasons) {
        public Decision { reasons = List.copyOf(reasons); }
    }
}
