package io.saasforge.agent.core.run;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.util.Objects;

public record AgentRunIdentitySnapshot(
        Long sourceAppId,
        String appCode,
        String appName,
        long appVersion,
        Long tenantId,
        PrincipalType principalType,
        Long principalId,
        AuthenticationMethod authenticationMethod,
        Long sessionId,
        String traceId,
        String roleDigest,
        String permissionDigest,
        String dataScopeDigest,
        String orgContextDigest
) {
    public AgentRunIdentitySnapshot {
        sourceAppId = AgentContracts.requirePositiveId(sourceAppId, "sourceAppId");
        appCode = AgentContracts.requireNonBlank(appCode, "appCode");
        appName = AgentContracts.requireNonBlank(appName, "appName");
        appVersion = AgentContracts.requireNonNegative(appVersion, "appVersion");
        tenantId = AgentContracts.requirePositiveId(tenantId, "tenantId");
        Objects.requireNonNull(principalType, "principalType must not be null");
        principalId = AgentContracts.requirePositiveId(principalId, "principalId");
        Objects.requireNonNull(authenticationMethod, "authenticationMethod must not be null");
        sessionId = AgentContracts.requirePositiveId(sessionId, "sessionId");
        traceId = AgentContracts.requireNonBlank(traceId, "traceId");
        roleDigest = AgentContracts.requireLowercaseHex64(roleDigest, "roleDigest");
        permissionDigest = AgentContracts.requireLowercaseHex64(permissionDigest, "permissionDigest");
        dataScopeDigest = AgentContracts.requireLowercaseHex64(dataScopeDigest, "dataScopeDigest");
        orgContextDigest = AgentContracts.requireLowercaseHex64(orgContextDigest, "orgContextDigest");
    }

    public void validateScope(AgentRuntimeScope scope) {
        Objects.requireNonNull(scope, "scope must not be null");
        if (!tenantId.equals(scope.tenantId()) || !sourceAppId.equals(scope.sourceAppId())) {
            throw new IllegalArgumentException("identity snapshot scope must match run scope");
        }
    }
}
