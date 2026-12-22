package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.PreparedDocumentTemplatePublication;
import io.saasforge.security.SecurityContext;

public interface DocumentTemplatePublicationFinalizer {
    DocumentTemplateRevision publish(SecurityContext context, PreparedDocumentTemplatePublication prepared);
}
