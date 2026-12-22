package io.saasforge.metadatachange.port;

import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.security.SecurityContext;

public interface MetadataChangeRecorder {
    MetadataRevision append(SecurityContext context, MetadataChangeCommand command);
}
