package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.LongValueContract;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class FileParseCandidateGroupPayloads {

    static final String EXTRACTED = "extractedCandidateGroups";
    static final String NORMALIZED = "normalizedCandidateGroups";

    private FileParseCandidateGroupPayloads() {
    }

    static boolean contains(Map<String, Object> inputs, String fieldName) {
        return inputs.containsKey(fieldName);
    }

    static List<GroupCandidate> read(
            ObjectMapper objectMapper,
            Map<String, Object> inputs,
            String fieldName
    ) {
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        JsonNode groups = objectMapper.valueToTree(inputs.get(fieldName));
        if (!groups.isArray() || groups.isEmpty()) {
            throw new IllegalArgumentException(fieldName + " must be a non-empty array");
        }
        List<GroupCandidate> candidates = new ArrayList<>(groups.size());
        Set<Long> groupIds = new LinkedHashSet<>();
        for (JsonNode group : groups) {
            if (!group.isObject()) {
                throw new IllegalArgumentException(fieldName + " entries must be objects");
            }
            long groupId = positiveLong(group.get("groupId"), fieldName + ".groupId");
            if (!groupIds.add(groupId)) {
                throw new IllegalArgumentException(fieldName + " contains duplicate groupId " + groupId);
            }
            JsonNode candidate = group.get("candidate");
            if (candidate == null || !candidate.isObject()) {
                throw new IllegalArgumentException(fieldName + ".candidate must be an object");
            }
            candidates.add(new GroupCandidate(groupId, candidate));
        }
        return List.copyOf(candidates);
    }

    static List<Map<String, Object>> write(List<GroupCandidate> candidates) {
        return candidates.stream().map(candidate -> {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("groupId", candidate.groupId().toString());
            values.put("candidate", candidate.candidate());
            return Map.copyOf(values);
        }).toList();
    }

    private static long positiveLong(JsonNode value, String fieldName) {
        return LongValueContract.positiveString(value != null && value.isTextual() ? value.textValue() : null, fieldName);
    }

    record GroupCandidate(Long groupId, JsonNode candidate) {

        GroupCandidate {
            if (groupId == null || groupId < 1) {
                throw new IllegalArgumentException("groupId must be positive");
            }
            candidate = Objects.requireNonNull(candidate, "candidate must not be null").deepCopy();
            if (!candidate.isObject()) {
                throw new IllegalArgumentException("candidate must be an object");
            }
        }

        @Override
        public JsonNode candidate() {
            return candidate.deepCopy();
        }
    }
}
