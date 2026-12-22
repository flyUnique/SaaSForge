package io.saasforge.metadatachange.port;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.security.SecurityContext;
import java.util.List;

/** Projects lifecycle facts onto stored history without becoming another authoritative content source. */
public interface MetadataRevisionLifecycleProvider {
    String resourceType();
    List<MetadataRevision> decorate(SecurityContext context, MetadataIdentity identity, List<MetadataRevision> revisions);
}
