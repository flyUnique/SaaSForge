package io.saasforge.cache.application;

import io.saasforge.cache.core.CachePolicyKey;
import io.saasforge.cache.core.CachePolicyRecord;
import io.saasforge.cache.core.CachePolicySnapshot;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.port.CachePolicyRepository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.util.HashMap;

/** The complete bounded PLATFORM catalog proves both presence and absence of APP overrides. */
public class CachePolicySnapshotLoader {
    public static final class RevisionRollbackException extends IllegalStateException {
        public RevisionRollbackException() { super("Cache policy database revision moved backwards"); }
    }
    private final CachePolicyRepository repository;
    private final CacheSceneRegistry scenes;
    private final Clock clock;
    private final boolean redisAvailable;
    private final int maximumScopes;
    private final int maximumPolicies;
    public CachePolicySnapshotLoader(CachePolicyRepository repository, CacheSceneRegistry scenes, Clock clock,
            boolean redisAvailable, int maximumScopes, int maximumPolicies) {
        this.repository = repository; this.scenes = scenes; this.clock = clock; this.redisAvailable = redisAvailable;
        this.maximumScopes = maximumScopes; this.maximumPolicies = maximumPolicies;
    }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ,
            timeoutString = "${saasforge.cache.policy-load-timeout-seconds:5}")
    public CachePolicySnapshot load(CachePolicySnapshot previous) {
        var revisions = repository.scanPlatformRevisions(maximumScopes);
        previous.revisions().forEach((scope, version) -> {
            if (revisions.getOrDefault(scope, -1L) < version) throw new RevisionRollbackException();
        });
        if (previous.initialized() && previous.revisions().equals(revisions)) return new CachePolicySnapshot(revisions, previous.policies(), clock.instant(), true);
        var policies = new HashMap<CachePolicyKey, CachePolicyRecord>();
        for (var row : repository.scanPlatformPolicies(maximumPolicies)) {
            row.policy().validate(scenes.require(row.sceneCode()), redisAvailable);
            if (revisions.getOrDefault(row.scope(), 0L) < 1 || policies.putIfAbsent(new CachePolicyKey(row.scope(), row.sceneCode()), row) != null) {
                throw new IllegalStateException("Incomplete or duplicate policy catalog");
            }
        }
        return new CachePolicySnapshot(revisions, policies, clock.instant(), true);
    }
}
