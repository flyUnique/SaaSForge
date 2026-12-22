package io.saasforge.metadatachange.port;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.security.SecurityContext;

/** A resource's sole native history source. Methods must authorize and use the full identity.
 * Lists are ordered by latest editing/business revision first, independently of publication.
 * Native restoration remains owned by the resource's application service, never this reader.
 */
public interface MetadataVersionProvider {
    String resourceType();
    io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport();
    void requireRead(SecurityContext context, MetadataIdentity identity);
    MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId);
    MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize);
    /**
     * Trusted resource-owned UTF-8 budget for the display projection and comparison, never a request parameter.
     * Defaults to the stored history limit; must not exceed MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES.
     * An adapter with expanding projections must independently enforce its original resource content limit.
     * Stored history always retains its own default limit regardless of native provider declarations.
     */
    default int maximumSnapshotBytes() { return MetadataSnapshotCodec.DEFAULT_MAXIMUM_BYTES; }
    default boolean canRestore(MetadataRevision revision) { return false; }
}
