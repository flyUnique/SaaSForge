package io.saasforge.fileparsing.core.quality;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;

/** Shared decoding and recomputation for durable attempts and independent acceptance verification. */
public final class ExtractionStrategyResults {
    public static final String GROUPS_KEY = "extractedCandidateGroups";
    private ExtractionStrategyResults() { }

    public static JsonNode candidate(JsonNode payload, Long groupId) {
        boolean grouped = payload.has(GROUPS_KEY);
        if (grouped && payload.has("extractedCandidate")) throw new IllegalArgumentException("ambiguous strategy delegate candidate payload");
        JsonNode candidate;
        if (grouped) {
            var values = payload.path(GROUPS_KEY);
            if (!values.isArray() || values.size() != 1 || !values.get(0).path("groupId").isString()
                    || !groupId.toString().equals(values.get(0).path("groupId").stringValue()))
                throw new IllegalArgumentException("strategy delegate candidate belongs to a different frozen group");
            candidate = values.get(0).path("candidate");
        } else candidate = payload.path("extractedCandidate");
        if (!candidate.isObject()) throw new IllegalArgumentException("strategy delegate must return an object candidate");
        return candidate;
    }

    public static ExtractionQualityPolicy.Decision decision(JsonNode payload, Long groupId,
            ExtractionStrategyConfiguration.Strategy strategy, ObjectMapper mapper) {
        var decision = payload.path(ExtractionStrategyConfiguration.DECISION_KEY);
        QualityJsonBounds.requireObject(decision, Set.of("accepted", "reasons", "strategyCode"));
        var recomputed = strategy.quality().evaluate(candidate(payload, groupId));
        if (!decision.path("accepted").isBoolean() || !strategy.code().equals(decision.path("strategyCode").asText())
                || recomputed.accepted() != decision.path("accepted").booleanValue()
                || !mapper.valueToTree(recomputed.reasons()).equals(decision.path("reasons")))
            throw new IllegalArgumentException("strategy persisted quality decision conflicts with its candidate");
        return recomputed;
    }
}
