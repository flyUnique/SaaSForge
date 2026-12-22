package io.saasforge.cache.adapter.serialization;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.cache.core.ValueCodec;

/** Explicit target types only; never enables polymorphic default typing. */
public final class JsonValueCodec<V> implements ValueCodec<V> {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final Class<V> type;

    public JsonValueCodec(Class<V> type) { this.type = type; }

    @Override public byte[] encode(V value) {
        try { return mapper.writeValueAsBytes(value); }
        catch (tools.jackson.core.JacksonException failure) { throw new IllegalArgumentException("Cache value encoding failed", failure); }
    }

    @Override public V decode(byte[] bytes) {
        try { return mapper.readValue(bytes, type); }
        catch (tools.jackson.core.JacksonException failure) { throw new IllegalArgumentException("Cache value decoding failed", failure); }
    }
}
