package io.saasforge.app.mcp;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionCode;
import io.saasforge.security.SecurityContext;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.Map;
import java.util.Set;

/** Explicit inbound tool registration. The handler must enforce resource-level access in its owning service. */
public interface McpTool {
    McpSchema.Tool descriptor();

    Access access();

    Map<String, Object> execute(SecurityContext caller, Map<String, Object> arguments);

    record Access(String permissionCode, String resourceCode, DataScopeType requiredScope,
                  Set<AuthenticationMethod> authenticationMethods) {
        public Access {
            PermissionCode permission = PermissionCode.parse(permissionCode);
            if (permission.wildcard() || !permission.resourceCode().equals(resourceCode)) {
                throw new IllegalArgumentException("MCP tools require a concrete IAM action and its resource code");
            }
            authenticationMethods = Set.copyOf(authenticationMethods);
            if (authenticationMethods.isEmpty() || !Set.of(AuthenticationMethod.BEARER, AuthenticationMethod.API_KEY)
                    .containsAll(authenticationMethods)) {
                throw new IllegalArgumentException("MCP tools require an explicit supported authentication method");
            }
        }
    }
}
