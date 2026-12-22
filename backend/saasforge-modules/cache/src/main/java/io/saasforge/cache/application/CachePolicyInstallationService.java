package io.saasforge.cache.application;

import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyRecord;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.port.CachePolicyGlobalDefaultPort;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.cache.port.CachePolicyVersionPort;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.Objects;

/** Owned portable-material publication. Preparation never advances author history or runtime generations. */
public final class CachePolicyInstallationService {
    public record Prepared(NativeMetadataOwner owner, NativeInstallationReference reference, String sceneCode,
            CachePolicy policy, Long entryAppId, Long operationTenantId) {
        public Prepared {
            Objects.requireNonNull(owner); Objects.requireNonNull(reference); Objects.requireNonNull(policy);
            var scope = new CachePolicyScope(owner.scope(), owner.appId());
            scope.identity(sceneCode);
            if (owner.tenantId() != null || entryAppId == null || entryAppId <= 0 || operationTenantId == null || operationTenantId <= 0
                    || owner.appId() != null && !entryAppId.equals(owner.appId())) throw new IllegalArgumentException("CACHE_INSTALLATION_OWNER_INVALID");
        }
        public CachePolicyScope scope() { return new CachePolicyScope(owner.scope(), owner.appId()); }
    }
    /** Selection content is distinct from its actual concurrency/audit facts. Creation provenance is retained on restoration. */
    public record RuntimeProvenance(Long id, CachePolicyScope scope, String sceneCode, CachePolicy policy,
            Long createdBy, java.time.Instant createdAt) {
        public static RuntimeProvenance of(CachePolicyRecord value) {
            return value == null ? null : new RuntimeProvenance(value.id(), value.scope(), value.sceneCode(), value.policy(), value.createdBy(), value.createdAt());
        }
    }
    public record Projection(Long headId, Long authoredDraftRevisionId, Long selectedRevisionId, RuntimeProvenance runtime) { }
    public record State(MetadataPublicationHead publication, CachePolicyRecord runtime) {
        public Projection projection() {
            return new Projection(publication == null ? null : publication.id(), publication == null ? null : publication.draftRevisionId(),
                    publication == null ? null : publication.publishedRevisionId(), RuntimeProvenance.of(runtime));
        }
    }
    public record Applied(Prepared preparation, State before, State after, Long revisionId) {
        public Applied {
            Objects.requireNonNull(preparation); Objects.requireNonNull(before); Objects.requireNonNull(after);
            if (revisionId == null || revisionId <= 0 || after.publication() == null
                    || !revisionId.equals(after.publication().publishedRevisionId())) throw new IllegalArgumentException("CACHE_INSTALLATION_RESULT_INVALID");
        }
    }
    private final CachePolicyRepository repository;
    private final CachePolicyVersionPort versions;
    private final MetadataPublicationHeadRepository heads;
    private final MetadataOwnerAuthorizationPort ownership;
    private final CacheSceneRegistry scenes;
    private final CachePolicyGlobalDefaultPort globalDefault;
    private final Clock clock;
    private final boolean redisAvailable;
    private final CachePolicyChangeNotifier changes;

    public CachePolicyInstallationService(CachePolicyRepository repository, CachePolicyVersionPort versions,
            MetadataPublicationHeadRepository heads, MetadataOwnerAuthorizationPort ownership, CacheSceneRegistry scenes,
            CachePolicyGlobalDefaultPort globalDefault, Clock clock, boolean redisAvailable,
            CachePolicyChangeNotifier changes) {
        this.repository = Objects.requireNonNull(repository); this.versions = Objects.requireNonNull(versions);
        this.heads = Objects.requireNonNull(heads); this.ownership = Objects.requireNonNull(ownership);
        this.scenes = Objects.requireNonNull(scenes); this.globalDefault = Objects.requireNonNull(globalDefault);
        this.clock = Objects.requireNonNull(clock);
        this.redisAvailable = redisAvailable; this.changes = Objects.requireNonNull(changes);
    }

    public Prepared prepare(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            String scene, CachePolicy policy) {
        ownership.requireAllowed(original, owner, "cache:policy:write");
        var prepared = new Prepared(owner, reference, scene, policy, original.appId(), original.tenantId());
        validate(original, prepared, "cache:policy:write");
        if (owner.scope().equals(MetadataScope.GLOBAL) && heads.find(prepared.scope().identity(scene)).map(MetadataPublicationHead::publishedRevisionId).isEmpty()) {
            globalDefault.requireLegalDefault(original, scene);
        }
        return prepared;
    }

    public void validate(SecurityContext original, Prepared prepared, String permission) {
        if (original.actor().actorType() != PrincipalType.SYS_USER
                || !Objects.equals(original.appId(), prepared.entryAppId()) || !Objects.equals(original.tenantId(), prepared.operationTenantId())) {
            throw new IllegalArgumentException("CACHE_INSTALLATION_CONTEXT_MISMATCH");
        }
        ownership.requireAllowed(original, prepared.owner(), permission);
        prepared.policy().validate(scenes.require(prepared.sceneCode()), redisAvailable);
    }

    public CachePolicy export(SecurityContext original, NativeMetadataOwner owner, String scene, Long revisionId) {
        ownership.requireAllowed(original, owner, "cache:policy:read");
        var scope = new CachePolicyScope(owner.scope(), owner.appId());
        if (!heads.wasPublished(scope.identity(scene), revisionId)) {
            throw new ApplicationException(ErrorType.CONFLICT, "CACHE_POLICY_NOT_PUBLISHED", "CACHE_POLICY_NOT_PUBLISHED");
        }
        var policy = versions.restoreSource(original, scope, scene, revisionId);
        policy.validate(scenes.require(scene), redisAvailable);
        return policy;
    }

    public io.saasforge.metadatachange.core.MetadataRevision exportRevision(SecurityContext original, NativeMetadataOwner owner,
            String scene, Long revisionId) {
        export(original, owner, scene, revisionId);
        return versions.get(original, new CachePolicyScope(owner.scope(), owner.appId()), scene, revisionId);
    }

    public java.util.Map<String, Object> sceneContract(String sceneCode) {
        var scene = scenes.require(sceneCode);
        return java.util.Map.ofEntries(java.util.Map.entry("code", scene.code()),
                java.util.Map.entry("modes", scene.allowedModes().stream().map(Enum::name).sorted().toList()),
                java.util.Map.entry("codecVersion", scene.codecVersion()), java.util.Map.entry("allowNegative", scene.allowNegative()),
                java.util.Map.entry("maximumTtlMs", scene.maximumTtl().toMillis()), java.util.Map.entry("maximumEntries", scene.maximumEntries()),
                java.util.Map.entry("maximumWeightBytes", scene.maximumWeightBytes()), java.util.Map.entry("maximumEntryBytes", scene.maximumEntryBytes()),
                java.util.Map.entry("defaultPolicy", scene.defaultPolicy()), java.util.Map.entry("exactReadOnlyContent", scene.exactReadOnlyContent()));
    }

    public State inspect(SecurityContext original, Prepared prepared) {
        validate(original, prepared, "cache:policy:read");
        var state = new State(heads.find(prepared.scope().identity(prepared.sceneCode())).orElse(null), runtime(prepared));
        requireConsistent(original, prepared, state);
        return state;
    }

    public State lock(SecurityContext original, Prepared prepared) {
        MetadataWriteTransaction.requireWriteTransaction();
        validate(original, prepared, "cache:policy:write");
        if (prepared.owner().scope().equals(MetadataScope.APP)) repository.lockScope(CachePolicyScope.global());
        repository.lockScope(prepared.scope());
        var state = new State(heads.lock(prepared.scope().identity(prepared.sceneCode())).orElse(null), runtime(prepared));
        requireConsistent(original, prepared, state);
        return state;
    }

    public Applied publish(SecurityContext original, Prepared prepared, State expected) {
        MetadataWriteTransaction.requireWriteTransaction();
        var current = lock(original, prepared);
        requireSame(expected, current);
        long generation = repository.lockScope(prepared.scope());
        if (prepared.owner().scope().equals(MetadataScope.GLOBAL) && (current.publication() == null || current.publication().publishedRevisionId() == null)) {
            globalDefault.requireLegalDefault(original, prepared.sceneCode());
        }
        boolean contentExists = versions.latest(original, prepared.scope(), prepared.sceneCode())
                .map(value -> value.operation() != MetadataOperation.DELETE).orElse(false);
        var revision = versions.append(original, prepared.scope(), prepared.sceneCode(),
                contentExists ? MetadataOperation.UPDATE : MetadataOperation.CREATE, prepared.policy(), null);
        var selection = new MetadataInstallationSelection(prepared.reference(), prepared.scope().identity(prepared.sceneCode()),
                current.publication() == null ? MybatisPlusIdGenerator.nextId() : current.publication().id(), current.publication(),
                revision.id(), MetadataInstallationSelection.Kind.INSTALL, original.actor().actorId(), original.appId(), original.tenantId(), clock.instant());
        var selectedRuntime = record(original, prepared, selection.after().id(), current.runtime(), current.runtime(), prepared.policy(), generation);
        repository.save(selectedRuntime, current.runtime() == null ? 0 : current.runtime().versionNo());
        heads.selectInstallation(selection);
        repository.advance(prepared.scope(), generation, revision.id(), selection.at());
        changes.afterCommit();
        return new Applied(prepared, current, inspect(original, prepared), revision.id());
    }

    public State restore(SecurityContext original, Applied applied, State expected) {
        MetadataWriteTransaction.requireWriteTransaction();
        var prepared = applied.preparation();
        requireSame(applied.after(), expected);
        return restore(original, prepared, expected, applied.before().projection());
    }

    /** The immutable coordinator receipt supplies the prior projection; the owned selection action qualifies its revision. */
    public State restore(SecurityContext original, Prepared prepared, State expected, Projection previous) {
        MetadataWriteTransaction.requireWriteTransaction();
        validate(original, prepared, "cache:policy:restore");
        var current = lock(original, prepared);
        requireSame(expected, current);
        if (current.publication() == null || previous == null
                || previous.headId() != null && !previous.headId().equals(current.publication().id())
                || !Objects.equals(previous.authoredDraftRevisionId(), current.publication().draftRevisionId())) throw changed();
        var priorId = previous.selectedRevisionId();
        var priorPolicy = selectedPolicy(original, prepared, priorId);
        if (!Objects.equals(priorPolicy, previous.runtime() == null ? null : previous.runtime().policy())
                || previous.runtime() != null && (!previous.runtime().scope().equals(prepared.scope())
                    || !previous.runtime().sceneCode().equals(prepared.sceneCode())
                    || current.runtime() == null || !previous.runtime().id().equals(current.runtime().id()))) throw changed();
        if (priorPolicy != null) priorPolicy.validate(scenes.require(prepared.sceneCode()), redisAvailable);
        if (prepared.owner().scope().equals(MetadataScope.GLOBAL) && priorPolicy == null) globalDefault.requireLegalDefault(original, prepared.sceneCode());
        long generation = repository.lockScope(prepared.scope());
        var selection = new MetadataInstallationSelection(prepared.reference(), prepared.scope().identity(prepared.sceneCode()),
                current.publication().id(), current.publication(), priorId, MetadataInstallationSelection.Kind.RESTORE,
                original.actor().actorId(), original.appId(), original.tenantId(), clock.instant());
        heads.selectInstallation(selection);
        CachePolicyRecord restored = null;
        if (priorPolicy != null) {
            var provenance = previous.runtime();
            var now = clock.instant();
            restored = new CachePolicyRecord(current.runtime().id(), prepared.scope(), prepared.sceneCode(), priorPolicy,
                    Math.addExact(generation, 1), provenance.createdBy(), provenance.createdAt(), original.actor().actorId(), now);
            repository.save(restored, current.runtime() == null ? 0 : current.runtime().versionNo());
        } else if (prepared.owner().scope().equals(MetadataScope.GLOBAL)) {
            globalDefault.restoreDefault(original, prepared.sceneCode(), current.runtime());
        } else if (current.runtime() != null) repository.delete(current.runtime());
        repository.advance(prepared.scope(), generation, priorId, selection.at());
        changes.afterCommit();
        return inspect(original, prepared);
    }

    public void validateRestoration(SecurityContext original, Prepared prepared, Projection previous) {
        validate(original, prepared, "cache:policy:restore");
        var policy = selectedPolicy(original, prepared, previous.selectedRevisionId());
        if (!Objects.equals(policy, previous.runtime() == null ? null : previous.runtime().policy())) throw changed();
        if (policy != null) policy.validate(scenes.require(prepared.sceneCode()), redisAvailable);
        else if (prepared.owner().scope().equals(MetadataScope.GLOBAL)) globalDefault.requireLegalDefault(original, prepared.sceneCode());
    }

    private CachePolicyRecord record(SecurityContext original, Prepared prepared, Long headId, CachePolicyRecord current,
            CachePolicyRecord provenance, CachePolicy policy, long generation) {
        var now = clock.instant();
        return new CachePolicyRecord(current == null ? headId : current.id(), prepared.scope(), prepared.sceneCode(), policy,
                Math.addExact(generation, 1), provenance == null ? original.actor().actorId() : provenance.createdBy(),
                provenance == null ? now : provenance.createdAt(), original.actor().actorId(), now);
    }
    private CachePolicyRecord runtime(Prepared prepared) {
        return (prepared.owner().scope().equals(MetadataScope.GLOBAL) ? repository.findGlobal(prepared.sceneCode())
                : repository.findApp(prepared.owner().appId(), prepared.sceneCode())).orElse(null);
    }
    private CachePolicy selectedPolicy(SecurityContext original, Prepared prepared, Long revisionId) {
        if (revisionId == null) return null;
        var revision = versions.get(original, prepared.scope(), prepared.sceneCode(), revisionId);
        return revision.operation() == MetadataOperation.DELETE ? null : versions.restoreSource(original, prepared.scope(), prepared.sceneCode(), revisionId);
    }
    private void requireConsistent(SecurityContext original, Prepared prepared, State state) {
        var policy = selectedPolicy(original, prepared, state.publication() == null ? null : state.publication().publishedRevisionId());
        if (!Objects.equals(policy, state.runtime() == null ? null : state.runtime().policy())
                || state.publication() != null && !state.publication().identity().equals(prepared.scope().identity(prepared.sceneCode()))
                || state.runtime() != null && (!state.runtime().scope().equals(prepared.scope()) || !state.runtime().sceneCode().equals(prepared.sceneCode()))) throw changed();
    }
    private static void requireSame(State expected, State current) { if (!Objects.equals(expected, current)) throw changed(); }
    private static ApplicationException changed() { return new ApplicationException(ErrorType.CONFLICT, "CACHE_POLICY_INSTALLATION_CHANGED", "Exact cache installation state changed"); }
}
