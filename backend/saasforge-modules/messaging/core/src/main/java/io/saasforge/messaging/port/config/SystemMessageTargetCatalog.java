package io.saasforge.messaging.port.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.service.MessagingConfigurationErrors;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;

@FunctionalInterface
public interface SystemMessageTargetCatalog {
    void requireGlobalConnectionUse(SecurityContext context, MetadataOwner bindingOwner, String channelCode, MessagingConnection connection);
    default void requireGlobalConnectionExecution(ExecutionScope scope, Long tenantId, Long sourceAppId, String channel, MessagingConnection connection) {
        throw MessagingConfigurationErrors.forbidden();
    }
    default void requireGlobalBindingExecution(Long tenantId, Long sourceAppId, MessagingBinding binding) {
        throw MessagingConfigurationErrors.forbidden();
    }
    default void requireGlobalConnectionSubscription(io.saasforge.messaging.core.MessagingNodeIdentity node,MetadataOwner owner,String channel,MessagingConnection connection) {
        throw MessagingConfigurationErrors.forbidden();
    }

}
