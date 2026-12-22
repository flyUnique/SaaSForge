package io.saasforge.cache.core;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class CacheSceneRegistry {
    private final Map<String, CacheSceneDefinition<?, ?>> scenes;
    public CacheSceneRegistry(Collection<CacheSceneDefinition<?, ?>> definitions) {
        Map<String, CacheSceneDefinition<?, ?>> values = new LinkedHashMap<>();
        for (var scene : definitions) if (values.putIfAbsent(scene.code(), scene) != null) throw new IllegalArgumentException("Duplicate cache scene: " + scene.code());
        scenes = Map.copyOf(values);
    }
    public CacheSceneDefinition<?, ?> require(String code) {
        var scene = scenes.get(code);
        if (scene == null) throw new IllegalArgumentException("Unregistered cache scene: " + code);
        return scene;
    }
    public List<CacheSceneDefinition<?, ?>> scenes() { return scenes.values().stream().sorted(java.util.Comparator.comparing(CacheSceneDefinition::code)).toList(); }
    public CachePolicy defaultPolicy(String code) {
        var scene = scenes.get(code);
        return scene == null ? CachePolicy.off() : scene.defaultPolicy();
    }
}
