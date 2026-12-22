package io.saasforge.cache.application;

import io.saasforge.cache.adapter.metadata.CachePolicyMetadataAccessPolicy;
import io.saasforge.cache.core.CachePolicyMutation;
import io.saasforge.cache.core.CachePolicyPublication;
import io.saasforge.cache.core.CachePolicyRecord;
import io.saasforge.cache.core.CachePolicySaveResult;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.cache.port.CachePolicyVersionPort;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Transactional
public class CachePolicyManagementService {
    private final CachePolicyRepository repository;
    private final CachePolicyVersionPort versions;
    private final CacheSceneRegistry scenes;
    private final CachePolicyMetadataAccessPolicy access;
    private final Clock clock;
    private final boolean redisAvailable;
    private final CachePolicyChangeNotifier changes;

    public CachePolicyManagementService(CachePolicyRepository repository, CachePolicyVersionPort versions, CacheSceneRegistry scenes,
            CachePolicyMetadataAccessPolicy access, Clock clock, boolean redisAvailable, CachePolicyChangeNotifier changes) {
        this.repository = repository; this.versions = versions; this.scenes = scenes; this.access = access;
        this.clock = clock; this.redisAvailable = redisAvailable; this.changes = changes;
    }

    public CachePolicySaveResult save(SecurityContext context, CachePolicyMutation mutation) {
        return save(context, mutation, null);
    }

    private CachePolicySaveResult save(SecurityContext context, CachePolicyMutation mutation, Long restoreSource) {
        MetadataWriteTransaction.requireWriteTransaction();
        var scope = CachePolicyScope.from(context, mutation.scope());
        access.requireWrite(context, scope.identity(mutation.sceneCode()));
        mutation.policy().validate(scenes.require(mutation.sceneCode()), redisAvailable);
        long runtimeRevision = repository.lockScope(scope);
        var current = repository.findPublication(scope, mutation.sceneCode()).orElse(null);
        long actualVersion = current == null ? 0 : current.versionNo();
        checkVersion(actualVersion, mutation.expectedVersion());
        boolean contentExists = versions.latest(context, scope, mutation.sceneCode())
                .map(revision -> revision.operation() != MetadataOperation.DELETE).orElse(false);
        var revision = versions.append(context, scope, mutation.sceneCode(), restoreSource != null ? MetadataOperation.RESTORE
                : contentExists ? MetadataOperation.UPDATE : MetadataOperation.CREATE, mutation.policy(), restoreSource);
        var staged = new CachePolicyPublication(current == null ? MybatisPlusIdGenerator.nextId() : current.id(), scope,
                mutation.sceneCode(), revision.id(), current == null ? null : current.publishedRevisionId(), Math.addExact(actualVersion, 1));
        repository.stage(staged, actualVersion);
        return new CachePolicySaveResult(scope, mutation.sceneCode(), staged.id(), staged.versionNo(), runtimeRevision, revision.id());
    }

    public CachePolicySaveResult removeOverride(SecurityContext context, String scene, long expectedVersion) {
        MetadataWriteTransaction.requireWriteTransaction();
        var scope = CachePolicyScope.app(context.appId());
        access.requireWrite(context, scope.identity(scene));
        long runtimeRevision = repository.lockScope(scope);
        var current = repository.findPublication(scope, scene).orElseThrow(CachePolicyManagementService::notFound);
        checkVersion(current.versionNo(), expectedVersion);
        var revision = versions.append(context, scope, scene, MetadataOperation.DELETE, null, null);
        var staged = new CachePolicyPublication(current.id(), scope, scene, revision.id(), current.publishedRevisionId(), current.versionNo() + 1);
        repository.stage(staged, current.versionNo());
        return new CachePolicySaveResult(scope, scene, staged.id(), staged.versionNo(), runtimeRevision, revision.id());
    }

    public CachePolicySaveResult publish(SecurityContext context, MetadataScope metadataScope, String scene, Long revisionId, String expectedContentRevision) {
        MetadataWriteTransaction.requireWriteTransaction();
        var scope = CachePolicyScope.from(context, metadataScope);
        access.requireWrite(context, scope.identity(scene));
        long runtimeRevision = repository.lockScope(scope);
        var current = repository.findPublication(scope, scene).orElseThrow(CachePolicyManagementService::notFound);
        if (!Objects.equals(current.draftRevisionId(), revisionId)) throw conflict();
        var revision = versions.get(context, scope, scene, revisionId);
        if (!Objects.equals(revision.contentRevision(), expectedContentRevision)) throw conflict();
        var runtime = find(scope, scene).orElse(null);
        var now = clock.instant();
        var actor = context.actor().actorId();
        if (revision.operation() == MetadataOperation.DELETE) {
            if (scope.scope() != MetadataScope.APP) throw new IllegalArgumentException("Only APP overrides may be removed");
            if (runtime != null) repository.delete(runtime);
        } else {
            var policy = versions.restoreSource(context, scope, scene, revisionId);
            policy.validate(scenes.require(scene), redisAvailable);
            var activated = new CachePolicyRecord(runtime == null ? current.id() : runtime.id(), scope, scene, policy,
                    Math.addExact(runtimeRevision, 1), runtime == null ? actor : runtime.createdBy(), runtime == null ? now : runtime.createdAt(), actor, now);
            repository.save(activated, runtime == null ? 0 : runtime.versionNo());
        }
        var published = new CachePolicyPublication(current.id(), scope, scene, null, revision.id(), Math.addExact(current.versionNo(), 1));
        repository.publish(published, revision.id(), current.versionNo(), actor, now);
        repository.advance(scope, runtimeRevision, revision.id(), now);
        changes.afterCommit();
        return new CachePolicySaveResult(scope, scene, current.id(), published.versionNo(), Math.addExact(runtimeRevision, 1), revision.id());
    }

    public CachePolicySaveResult restore(SecurityContext context, MetadataScope scope, String scene, Long revisionId, long expectedVersion) {
        var target = CachePolicyScope.from(context, scope);
        access.requireRestore(context, target.identity(scene));
        return save(context, new CachePolicyMutation(scope, scene, versions.restoreSource(context, target, scene, revisionId), expectedVersion), revisionId);
    }

    @Transactional(readOnly = true)
    public List<CachePolicyRecord> list(SecurityContext context, MetadataScope scope) {
        var target = CachePolicyScope.from(context, scope);
        access.requireRead(context, target.identity("catalog"));
        var result = new ArrayList<CachePolicyRecord>();
        for (var publication : repository.listPublications(target, sceneCodes())) {
            if (publication.latestRevisionId() == null) continue;
            var revision = versions.get(context, target, publication.sceneCode(), publication.latestRevisionId());
            var runtime = find(target, publication.sceneCode()).orElse(null);
            if (revision.snapshot() == null && runtime == null) continue;
            var policy = revision.snapshot() == null ? runtime.policy() : versions.restoreSource(context, target, publication.sceneCode(), revision.id());
            result.add(new CachePolicyRecord(publication.id(), target, publication.sceneCode(), policy, publication.versionNo(),
                    runtime == null ? revision.changedBy() : runtime.createdBy(), runtime == null ? revision.changedAt() : runtime.createdAt(),
                    revision.changedBy(), revision.changedAt()));
        }
        return List.copyOf(result);
    }

    @Transactional(readOnly = true)
    public List<CachePolicyPublication> publications(SecurityContext context, MetadataScope scope) {
        var target = CachePolicyScope.from(context, scope);
        access.requireRead(context, target.identity("catalog"));
        return repository.listPublications(target, sceneCodes());
    }

    private List<String> sceneCodes() {
        return scenes.scenes().stream().map(scene -> scene.code()).toList();
    }

    private Optional<CachePolicyRecord> find(CachePolicyScope scope, String scene) {
        return switch (scope.scope()) {
            case APP -> repository.findApp(scope.appId(), scene);
            case GLOBAL -> repository.findGlobal(scene);
            case TENANT -> throw new IllegalArgumentException("Cache policies do not support TENANT scope");
        };
    }
    private static void checkVersion(long actual, long expected) { if (actual != expected || expected < 0) throw conflict(); }
    private static ApplicationException conflict() { return new ApplicationException(ErrorType.CONFLICT, "CACHE_POLICY_VERSION_CONFLICT", "Cache policy changed; reload before publishing or saving"); }
    private static ApplicationException notFound() { return new ApplicationException(ErrorType.NOT_FOUND, "CACHE_POLICY_NOT_FOUND", "Cache policy not found"); }
}
