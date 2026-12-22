package io.saasforge.notification.adapter.metadata;

import java.util.Set;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataAccess;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataOwnedResourceAccessPolicy;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;

public final class MessageEventRuleMetadataAccessPolicy implements MetadataOwnedResourceAccessPolicy {
    private final AuthorizationPort authorization;
    public MessageEventRuleMetadataAccessPolicy(AuthorizationPort authorization) { this.authorization = authorization; }
    @Override public String resourceType() { return "MESSAGE_EVENT_RULE"; }
    @Override public java.util.Set<MetadataScope> ownedScopes() { return java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT); }
    @Override public String ownedReadPermission() { return "notification:message:read"; }
    @Override public String ownedWritePermission() { return "notification:message:manage"; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) { require(context, identity, "notification:message:read"); }
    @Override public void requireWrite(SecurityContext context, MetadataIdentity identity) { require(context, identity, "notification:message:manage"); }
    private void require(SecurityContext context, MetadataIdentity identity, String permission) {
        MetadataAccess.requireContext(context, identity);
        if (!resourceType().equals(identity.resourceType()) || identity.scope() == MetadataScope.GLOBAL) throw new ApplicationException(ErrorType.FORBIDDEN, "NOTIFICATION_RULE_SCOPE_MISMATCH", "Event rule scope mismatch");
        var decision = authorization.authorize(context, new AuthorizationRequest(permission, "notification:message", DataScopeType.ALL, context.tenantId()));
        if (!decision.isAllowed()) throw new ApplicationException(ErrorType.FORBIDDEN, decision.errorCode(), decision.message());
    }
}
