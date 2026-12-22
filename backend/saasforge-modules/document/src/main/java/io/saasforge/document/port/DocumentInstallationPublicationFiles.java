package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;

/** Short, authorized native file fences and role binding; implementations must perform no storage IO. */
public interface DocumentInstallationPublicationFiles {
    void requireAvailable(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            DocumentTemplateRevision revision, DocumentTemplateContent content);
    void bindPublished(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            DocumentTemplateRevision revision, DocumentTemplateContent content);
}
