package io.saasforge.cache.core;

import java.time.Clock;
import java.time.Duration;

public final class DefaultCachePolicyResolver implements CachePolicyResolver {
    private final AtomicCachePolicySnapshotStore store;
    private final Clock clock;
    private final Duration maximumStale;
    private final CacheSceneRegistry scenes;
    public DefaultCachePolicyResolver(AtomicCachePolicySnapshotStore store, Clock clock, Duration maximumStale, CacheSceneRegistry scenes) {
        this.store = store; this.clock = clock; this.maximumStale = maximumStale; this.scenes = scenes;
    }
    @Override public ResolvedCachePolicy resolve(String sceneCode, CacheDataScope scope) {
        var state = store.state(); var snapshot = state.snapshot();
        if (!snapshot.initialized() || state.unsafe() || snapshot.verifiedAt().isAfter(clock.instant())
                || !clock.instant().isBefore(snapshot.verifiedAt().plus(maximumStale))) return new ResolvedCachePolicy(CachePolicy.off(), "unavailable");
        var global = CachePolicyScope.global();
        var app = scope.appId() == null ? null : CachePolicyScope.app(scope.appId());
        var selected = app == null ? null : snapshot.policies().get(new CachePolicyKey(app, sceneCode));
        if (selected == null) selected = snapshot.policies().get(new CachePolicyKey(global, sceneCode));
        long globalRevision = snapshot.revisions().getOrDefault(global, 0L);
        long appRevision = app == null ? 0 : snapshot.revisions().getOrDefault(app, 0L);
        String generation = globalRevision + ":" + appRevision + ":" + (selected == null ? "none" : selected.id() + ":" + selected.versionNo());
        return new ResolvedCachePolicy(selected == null ? scenes.defaultPolicy(sceneCode) : selected.policy(), generation);
    }
}
