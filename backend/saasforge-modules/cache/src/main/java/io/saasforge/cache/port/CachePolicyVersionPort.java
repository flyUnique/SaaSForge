package io.saasforge.cache.port;

import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.security.SecurityContext;

public interface CachePolicyVersionPort {
    java.util.Optional<io.saasforge.metadatachange.core.MetadataRevision> latest(io.saasforge.security.SecurityContext context,
            io.saasforge.cache.core.CachePolicyScope scope, String scene);
    MetadataRevision append(SecurityContext context, CachePolicyScope scope, String scene, MetadataOperation operation, CachePolicy policy, Long restoreSource);
    CachePolicy restoreSource(SecurityContext context, CachePolicyScope scope, String scene, Long revisionId);
    MetadataRevision get(SecurityContext context, CachePolicyScope scope, String scene, Long revisionId);
}
