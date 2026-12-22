package io.saasforge.fileparsing.core.delivery;

import io.saasforge.event.model.DomainEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record FileParseCompletionEvent(FileParseCompletionFact fact) implements DomainEvent {
    public static final String AGGREGATE_TYPE = "file-parse-request";
    public FileParseCompletionEvent { Objects.requireNonNull(fact, "fact is required"); }
    @Override public String eventType() { return fact.kind().eventType(); }
    @Override public int schemaVersion() { return 1; }
    @Override public String aggregateType() { return AGGREGATE_TYPE; }
    @Override public String aggregateId() { return fact.scope().requestId().toString(); }
    @Override public Map<String, Object> payload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("requestId", aggregateId());
        put(payload, "resultId", fact.resultId());
        put(payload, "candidateItemId", fact.candidateItemId());
        put(payload, "reviewId", fact.reviewId());
        put(payload, "resultDigest", fact.resultDigest());
        payload.put("status", fact.status());
        payload.put("occurredAt", fact.occurredAt().toString());
        payload.put("executionReference", fact.executionReference());
        return Map.copyOf(payload);
    }
    private static void put(Map<String, Object> target, String key, Object value) {
        if (value != null) { target.put(key, value.toString()); }
    }
}
