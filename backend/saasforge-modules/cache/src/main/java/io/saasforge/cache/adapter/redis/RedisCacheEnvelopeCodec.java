package io.saasforge.cache.adapter.redis;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.cache.core.CacheAddress;
import io.saasforge.cache.core.CacheEntry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

public final class RedisCacheEnvelopeCodec {
    public static final int MAX_ENVELOPE_BYTES = 1500000;
    private final ObjectMapper mapper = tools.jackson.databind.json.JsonMapper.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private record Envelope(int protocol, int codec, boolean found, String observed, String expires, String content, String digest) { }
    public String encode(CacheEntry entry) {
        if (entry.bytes().length > 1048576) throw new IllegalArgumentException("Cache entry too large");
        String bytes = Base64.getEncoder().encodeToString(entry.bytes());
        String observed = entry.observedAt().toString(), expires = entry.hardExpiresAt().toString();
        try { return mapper.writeValueAsString(new Envelope(1, entry.codecVersion(), entry.found(), observed, expires, bytes,
                digest(entry.codecVersion(), entry.found(), observed, expires, bytes))); }
        catch (tools.jackson.core.JacksonException ex) { throw new IllegalArgumentException("Invalid cache envelope", ex); }
    }
    public CacheEntry decode(String json) {
        if (json == null || json.getBytes(StandardCharsets.UTF_8).length > MAX_ENVELOPE_BYTES) throw new IllegalArgumentException("Oversized cache envelope");
        try {
            Envelope envelope = mapper.readValue(json, Envelope.class);
            if (envelope.protocol() != 1 || envelope.content() == null || envelope.content().length() > 1398104
                    || !digest(envelope.codec(), envelope.found(), envelope.observed(), envelope.expires(), envelope.content()).equals(envelope.digest())) {
                throw new IllegalArgumentException("Unsupported or corrupt cache envelope");
            }
            byte[] bytes = Base64.getDecoder().decode(envelope.content());
            if (bytes.length > 1048576) throw new IllegalArgumentException("Oversized cache value");
            return new CacheEntry(envelope.found(), bytes, Instant.parse(envelope.observed()), Instant.parse(envelope.expires()), envelope.codec());
        } catch (tools.jackson.core.JacksonException ex) { throw new IllegalArgumentException("Invalid cache envelope", ex); }
    }
    private String digest(int codec, boolean found, String observed, String expires, String content) {
        return CacheAddress.hash(codec + "|" + found + "|" + observed + "|" + expires + "|" + content);
    }
}
