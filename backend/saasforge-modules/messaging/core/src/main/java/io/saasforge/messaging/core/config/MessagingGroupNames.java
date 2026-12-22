package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import java.nio.charset.StandardCharsets;

public final class MessagingGroupNames {
    private MessagingGroupNames() { }
    public static String qualify(MetadataOwner owner, Long subscriptionId, String requested) {
        if (requested == null) return null;
        MessagingConfigValues.owner(owner);
        MessagingConfigValues.id(subscriptionId);
        String value = MessagingConfigValues.text(requested, 128, "consumer identity");
        String qualified = owner.scope() == MetadataScope.APP ? "app-" + owner.appId() + "-sub-" + subscriptionId + "-" + value : value;
        if (qualified.getBytes(StandardCharsets.UTF_8).length > 240) throw new IllegalArgumentException("physical consumer identity is too long");
        return qualified;
    }
}
