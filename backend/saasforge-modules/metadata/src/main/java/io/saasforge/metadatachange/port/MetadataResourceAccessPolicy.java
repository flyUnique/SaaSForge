package io.saasforge.metadatachange.port;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.security.SecurityContext;

public interface MetadataResourceAccessPolicy {
    String resourceType();
    void requireRead(SecurityContext context, MetadataIdentity identity);
    void requireWrite(SecurityContext context, MetadataIdentity identity);
}
