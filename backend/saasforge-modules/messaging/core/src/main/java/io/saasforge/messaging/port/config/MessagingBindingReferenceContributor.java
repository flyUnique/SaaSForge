package io.saasforge.messaging.port.config;

import io.saasforge.metadata.MetadataOwner;

/** Application wiring contributes references owned by other capabilities, under the target lock. */
@FunctionalInterface
public interface MessagingBindingReferenceContributor {
    boolean hasPublishedReference(MetadataOwner owner, String code);
}
