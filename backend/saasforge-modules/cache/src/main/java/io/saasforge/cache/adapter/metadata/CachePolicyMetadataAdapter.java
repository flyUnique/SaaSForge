package io.saasforge.cache.adapter.metadata;

import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.port.CachePolicyVersionPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.port.MetadataChangeRecorder;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.security.SecurityContext;

public final class CachePolicyMetadataAdapter implements CachePolicyVersionPort {
    private final MetadataChangeRecorder recorder;
    private final MetadataRevisionReader reader;
    private final MetadataRevisionRepository repository;
    private final CachePolicyMetadataSchema schema;
    public CachePolicyMetadataAdapter(MetadataChangeRecorder recorder, MetadataRevisionReader reader, MetadataRevisionRepository repository, CachePolicyMetadataSchema schema) {
        this.recorder = recorder; this.reader = reader; this.repository = repository; this.schema = schema;
    }
    @Override public java.util.Optional<MetadataRevision> latest(SecurityContext context, CachePolicyScope scope, String scene) {
        return reader.list(context, scope.identity(scene), 1, 1).items().stream().findFirst();
    }
    @Override public MetadataRevision append(SecurityContext context, CachePolicyScope scope, String scene, MetadataOperation operation, CachePolicy policy, Long restoreSource) {
        long version = switch (scope.scope()) {
            case APP -> repository.currentAppVersion(scope.appId(), "CACHE_POLICY", scene);
            case GLOBAL -> repository.currentGlobalVersion("CACHE_POLICY", scene);
            case TENANT -> throw new IllegalArgumentException("Cache policies do not support TENANT scope");
        };
        return recorder.append(context, new MetadataChangeCommand(scope.identity(scene), version, operation, policy == null ? null : schema.snapshot(policy), restoreSource));
    }
    @Override public CachePolicy restoreSource(SecurityContext context, CachePolicyScope scope, String scene, Long revisionId) {
        var revision = reader.get(context, scope.identity(scene), revisionId);
        if (revision.snapshot() == null || !schema.canRestore(revision.snapshot().schemaVersion())) throw new ApplicationException(ErrorType.CONFLICT, "CACHE_POLICY_NOT_RESTORABLE", "Policy version cannot be restored");
        return schema.policy(revision.snapshot());
    }
    @Override public MetadataRevision get(SecurityContext context, CachePolicyScope scope, String scene, Long revisionId) {
        return reader.get(context, scope.identity(scene), revisionId);
    }
}
