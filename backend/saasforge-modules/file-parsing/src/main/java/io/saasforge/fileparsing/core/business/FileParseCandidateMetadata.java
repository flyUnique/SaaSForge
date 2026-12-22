package io.saasforge.fileparsing.core.business;

import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import tools.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.Map;

/** Technical metadata is kept outside the editable business candidate. */
public final class FileParseCandidateMetadata {
    private FileParseCandidateMetadata() { }

    public static int qualityScore(Object value) {
        if (value == null) return 100;
        if (value instanceof JsonNode node) value = node.isNull() ? null : node.asText();
        if (value == null) return 100;
        try {
            int score = new BigDecimal(value.toString()).intValueExact();
            if (score < 0 || score > 100) throw new IllegalArgumentException("qualityScore must be between 0 and 100");
            return score;
        } catch (NumberFormatException | ArithmeticException exception) {
            throw new IllegalArgumentException("qualityScore must be an integer between 0 and 100", exception);
        }
    }

    public static int qualityForGroup(Map<String, Object> inputs, Long groupId) {
        Object scores = inputs.get("groupQualityScores");
        if (groupId != null && scores instanceof Map<?, ?> values && values.containsKey(groupId.toString())) {
            return qualityScore(values.get(groupId.toString()));
        }
        if (groupId != null && scores instanceof JsonNode node && node.has(groupId.toString())) {
            return qualityScore(node.get(groupId.toString()));
        }
        return qualityScore(inputs.get("qualityScore"));
    }

    public static String schemaVersion(FileParseProfileVersion profile, String fallback) {
        if (profile == null) return fallback;
        JsonNode schema = profile.outputSchema();
        JsonNode id = schema == null ? null : schema.get("$id");
        if (id != null && id.isTextual() && !id.asText().isBlank() && id.asText().length() <= 64) return id.asText();
        if (profile.versionNo() < 1) throw new IllegalStateException("target Profile version is unavailable");
        return "v" + profile.versionNo();
    }
}
