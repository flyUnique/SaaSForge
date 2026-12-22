package io.saasforge.notification.port;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.security.SecurityContext;

/** Frozen target-file validation and atomic binding to the actual native publication. */
public interface MessageTemplateInstallationFilePort {
    void validate(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, MessageTemplateDefinition definition);
    void bindPublished(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, MessageTemplate published);
}
