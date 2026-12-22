package io.saasforge.fileparsing.application.delivery;

import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import io.saasforge.security.SecurityContext;

/** Resource-specific permissions and the owning association to the application vault. */
public interface FileParseDeliveryManagementAccess {
    String RESOURCE = "file-parsing:delivery-subscription";
    String READ = RESOURCE + ":read";
    String WRITE = RESOURCE + ":write";

    SecurityContext require(SecurityContext context, String permission);
    void requireTargetAllowed(FileParseDeliverySubscription subscription);
    Long visibleCredential(SecurityContext context, FileParseDeliverySubscription subscription);
    boolean matchesCredential(FileParseDeliverySubscription subscription, Long credentialId);
    void unbind(SecurityContext context, FileParseDeliverySubscription subscription, Long replacementCredentialId);
    Long bind(SecurityContext context, FileParseDeliverySubscription subscription, Long credentialId);
}
