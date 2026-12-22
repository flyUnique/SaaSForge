package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;

/** Exact original-caller source read, independent from ordinary published runtime selection. */
@FunctionalInterface
public interface DocumentInstallationSourcePort {
    byte[] load(SecurityContext original, NativeMetadataOwner owner, DocumentTemplateRevision revision, DocumentTemplateContent content);
}
