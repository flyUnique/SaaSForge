package io.saasforge.metadatachange.application;

import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.metadatachange.core.MetadataAccess;
import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.port.MetadataChangeRecorder;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.security.SecurityContext;
import java.time.Clock;

public final class MetadataChangeService implements MetadataChangeRecorder {
    private final MetadataRevisionRepository repository;
    private final MetadataResourceRegistry registry;
    private final Clock clock;
    public MetadataChangeService(MetadataRevisionRepository repository, MetadataResourceRegistry registry, Clock clock) {
        this.repository = repository; this.registry = registry; this.clock = clock;
    }
    @Override public MetadataRevision append(SecurityContext context, MetadataChangeCommand command) {
        MetadataWriteTransaction.requireWriteTransaction();
        var identity = command.identity();
        MetadataAccess.requireContext(context, identity);
        registry.requireStored(identity.resourceType());
        registry.policy(identity.resourceType()).requireWrite(context, identity);
        if (command.operation() == MetadataOperation.RESTORE) {
            registry.policy(identity.resourceType()).requireRead(context, identity);
        }
        return MetadataRevisionAppendSupport.append(context, command, repository, registry, clock);
    }
}
