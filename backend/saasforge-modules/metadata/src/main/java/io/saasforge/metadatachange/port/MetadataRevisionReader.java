package io.saasforge.metadatachange.port;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionDetail;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadatachange.core.MetadataComparison;
import io.saasforge.security.SecurityContext;

public interface MetadataRevisionReader {
    MetadataRevisionDetail getDetail(SecurityContext context, MetadataIdentity identity, Long revisionId);
    MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId);
    MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize);
    MetadataComparison compare(SecurityContext context, MetadataIdentity identity, Long leftId, Long rightId);
}
