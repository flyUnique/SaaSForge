package io.saasforge.cache.core;

import io.saasforge.common.crypto.Sha256Digests;
import java.nio.charset.StandardCharsets;

public record CacheAddress(String digest, String group) {
    public static <K> CacheAddress of(String environment, CacheSceneDefinition<K, ?> scene, CacheDataScope scope, K key, String generation) {
        String group = hash(environment) + ":" + scene.code() + ":" + scene.codecVersion() + ":" + hash(generation) + ":" + scope.keyPart();
        return new CacheAddress(hash(group + ":" + scene.keyEncoder().encode(key)), group);
    }
    public static String hash(String value) {
        if (value == null) throw new IllegalArgumentException("Null cache key");
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }
}
