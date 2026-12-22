package io.saasforge.fileparsing.adapter.delivery;

import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionEvent;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/** Neutral capability facts; business notification mappings are supplied by business modules. */
public final class FileParseCompletionEventDefinitions implements EventDefinitionProvider {
    @Override public String sourceModule() { return "file-parsing"; }
    @Override public String providerId() { return "file-parsing-completion"; }
    @Override public Collection<EventDefinition> definitions() {
        return Arrays.stream(FileParseCompletionFact.Kind.values()).map(kind -> new EventDefinition(kind.eventType(),
                kind.name(), "File parsing completion fact", sourceModule(), FileParseCompletionEvent.AGGREGATE_TYPE,
                1, true, fields())).toList();
    }
    private static Map<String, EventFieldDefinition> fields() {
        Map<String, EventFieldDefinition> fields = new LinkedHashMap<>();
        fields.put("requestId", field("requestId", EventFieldType.LONG_ID, true));
        for (String id : new String[] {"resultId", "candidateItemId", "reviewId"}) {
            fields.put(id, field(id, EventFieldType.LONG_ID, false));
        }
        fields.put("resultDigest", field("resultDigest", EventFieldType.STRING, false));
        fields.put("status", field("status", EventFieldType.ENUM, true));
        fields.put("occurredAt", field("occurredAt", EventFieldType.DATETIME, true));
        fields.put("executionReference", field("executionReference", EventFieldType.STRING, true));
        return Map.copyOf(fields);
    }
    private static EventFieldDefinition field(String name, EventFieldType type, boolean required) {
        return new EventFieldDefinition(name, type, required, true, true, false, name);
    }
}
