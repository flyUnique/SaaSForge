package io.saasforge.security;

public interface AuthorizationPort {

    PermissionDecision authorize(SecurityContext context, AuthorizationRequest request);
}
