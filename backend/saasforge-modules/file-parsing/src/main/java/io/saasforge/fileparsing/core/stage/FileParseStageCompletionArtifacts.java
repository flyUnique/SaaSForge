package io.saasforge.fileparsing.core.stage;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class FileParseStageCompletionArtifacts {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private FileParseStageCompletionArtifacts() {
    }

    public static void requirePreparedOutputUploadsMatch(
            Map<String, Object> preparedOutputRefs,
            List<CompletedArtifactRef> completedArtifacts
    ) {
        requirePreparedOutputUploadsMatch(preparedOutputRefs, completedArtifacts, true);
    }

    public static void requirePreparedOutputUploadsMatch(
            Map<String, Object> preparedOutputRefs,
            List<CompletedArtifactRef> completedArtifacts,
            boolean requireAllPreparedUploads
    ) {
        Map<String, Map<String, Object>> expectedByFileCode = expectedUploadsByFileCode(preparedOutputRefs);
        Set<String> completedFileCodes = new HashSet<>();
        for (CompletedArtifactRef artifact : completedArtifacts) {
            if (!completedFileCodes.add(artifact.fileCode())) {
                throw new IllegalStateException("duplicate completed artifact fileCode");
            }
            Map<String, Object> expected = expectedByFileCode.get(artifact.fileCode());
            if (expected == null
                    || !artifact.fileCode().equals(requiredText(expected, "fileCode"))
                    || !artifact.artifactRole().equals(requiredText(expected, "artifactRole"))
                    || !allowedContentTypes(expected).contains(artifact.contentType())
                    || artifact.sizeBytes() > requiredLong(expected, "maximumBytes")) {
                throw new IllegalStateException("file parse stage completed artifact does not match prepared output upload");
            }
        }
        if (requireAllPreparedUploads) {
            for (Map<String, Object> expected : expectedByFileCode.values()) {
                if (requiredUpload(expected) && !completedFileCodes.contains(requiredText(expected, "fileCode"))) {
                    throw new IllegalStateException("file parse stage completed artifacts do not match prepared output uploads");
                }
            }
        }
    }

    public static String aggregateOutputDigest(List<CompletedArtifactRef> artifacts) {
        List<Map<String, Object>> values = new ArrayList<>();
        for (CompletedArtifactRef artifact : artifacts) {
            values.add(Map.of(
                    "fileCode", artifact.fileCode(),
                    "artifactRole", artifact.artifactRole(),
                    "contentType", artifact.contentType(),
                    "sizeBytes", artifact.sizeBytes(),
                    "checksumSha256", artifact.checksumSha256()
            ));
        }
        return "sha256:" + CanonicalJson.sha256Hex(OBJECT_MAPPER.valueToTree(values));
    }

    private static Map<String, Map<String, Object>> expectedUploadsByFileCode(Map<String, Object> outputArtifactRefs) {
        Map<String, Map<String, Object>> expectedByFileCode = new HashMap<>();
        for (Object value : outputArtifactRefs.values()) {
            Map<String, Object> upload = objectMap(value, "prepared output upload");
            String fileCode = requiredText(upload, "fileCode");
            if (expectedByFileCode.put(fileCode, upload) != null) {
                throw new IllegalStateException("duplicate prepared output fileCode");
            }
        }
        return Map.copyOf(expectedByFileCode);
    }

    private static Map<String, Object> objectMap(Object value, String fieldName) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalStateException(fieldName + " must be an object");
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                throw new IllegalStateException(fieldName + " contains invalid field");
            }
            copy.put(key, entry.getValue());
        }
        return Map.copyOf(copy);
    }

    private static String requiredText(Map<String, Object> map, String fieldName) {
        Object value = map.get(fieldName);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalStateException(fieldName + " must not be blank");
        }
        return value.toString();
    }

    private static long requiredLong(Map<String, Object> map, String fieldName) {
        Object value = map.get(fieldName);
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.parseLong(text);
        }
        throw new IllegalStateException(fieldName + " must be a number");
    }

    private static boolean requiredUpload(Map<String, Object> map) {
        Object value = map.get("required");
        if (value == null) {
            return true;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        throw new IllegalStateException("required must be boolean");
    }

    private static List<String> allowedContentTypes(Map<String, Object> map) {
        Object value = map.get("allowedContentTypes");
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalStateException("allowedContentTypes must be a non-empty array");
        }
        return list.stream()
                .map(item -> {
                    if (item == null || item.toString().isBlank()) {
                        throw new IllegalStateException("allowedContentTypes contains blank item");
                    }
                    return item.toString().toLowerCase(Locale.ROOT);
                })
                .toList();
    }
}
