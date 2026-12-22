package io.saasforge.messaging.core;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import io.saasforge.security.ExecutionScope;
/** Real local infrastructure execution reference, independent of message App/tenant or a user principal. */
public record MessagingNodeIdentity(Long tenantId,String nodeRef,String bootRef,String workerGroup) {
    public MessagingNodeIdentity {
        ExecutionScope.PLATFORM.validate(tenantId,null);
        nodeRef=MessagingConfigValues.text(nodeRef,200,"node reference");bootRef=MessagingConfigValues.text(bootRef,100,"boot reference");
        workerGroup=MessagingConfigValues.code(workerGroup);
    }
}
