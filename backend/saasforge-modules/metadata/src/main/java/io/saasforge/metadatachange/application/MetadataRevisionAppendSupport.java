package io.saasforge.metadatachange.application;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.security.SecurityContext;
import java.time.Clock;

/** One append engine after the caller has applied its explicit authorization contract. */
final class MetadataRevisionAppendSupport {
    private MetadataRevisionAppendSupport() { }
    static MetadataRevision append(SecurityContext context, MetadataChangeCommand command,
            MetadataRevisionRepository repository, MetadataResourceRegistry registry, Clock clock) {
        var identity = command.identity();
        var schema = registry.schema(identity.resourceType());
        var snapshot = command.snapshot();
        if (snapshot != null) {
            MetadataSnapshotCodec.requireSize(snapshot.canonicalJson(), MetadataSnapshotCodec.DEFAULT_MAXIMUM_BYTES);
        }
        if (snapshot != null && !snapshot.equals(schema.encode(snapshot.schemaVersion(), snapshot.canonicalJson()))) {
            throw new IllegalArgumentException("Snapshot does not match its schema and digest");
        }
        if (command.operation() == MetadataOperation.RESTORE) {
            var source = (switch (identity.scope()) {
                case APP -> repository.findApp(identity.appId(), identity.resourceType(), identity.resourceKey(), command.restoredFromRevisionId());
                case TENANT -> repository.findTenant(identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey(), command.restoredFromRevisionId());
                case GLOBAL -> repository.findGlobal(identity.resourceType(), identity.resourceKey(), command.restoredFromRevisionId());
            })
                    .orElseThrow(() -> new ApplicationException(ErrorType.NOT_FOUND, "METADATA_REVISION_NOT_FOUND", "Metadata revision not found"));
            if (source.versionNo() >= command.expectedVersion()) {
                throw new ApplicationException(ErrorType.CONFLICT, "METADATA_CURRENT_REVISION_NOT_RESTORABLE", "Current version does not need restoring; select a historical version");
            }
            if (source.snapshot() == null || !schema.canRestore(source.snapshot().schemaVersion())
                    || !source.snapshot().equals(snapshot)) {
                throw new ApplicationException(ErrorType.CONFLICT, "METADATA_REVISION_NOT_RESTORABLE", "Metadata revision cannot be restored");
            }
        }
        long revisionId = MybatisPlusIdGenerator.nextId();
        return repository.appendInCurrentTransaction(new MetadataRevision(revisionId, identity, Math.addExact(command.expectedVersion(), 1), null, command.operation(), snapshot, command.restoredFromRevisionId(), context.actor().actorId(), context.appId(), context.tenantId(), clock.instant(), null, null, String.valueOf(revisionId), null), command.expectedVersion());
    }
}
