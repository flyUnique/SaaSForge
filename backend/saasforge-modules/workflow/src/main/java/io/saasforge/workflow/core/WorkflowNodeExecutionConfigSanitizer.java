package io.saasforge.workflow.core;

import io.saasforge.common.json.JsonValues;

import io.saasforge.workflow.core.graph.WorkflowNodeType;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class WorkflowNodeExecutionConfigSanitizer {

    private static final Set<String> TRUSTED_EXECUTION_FIELDS = Set.of(
            "appId", "app_id",
            "sourceAppId", "source_app_id",
            "sourceAppCode", "source_app_code",
            "sourceAppName", "source_app_name",
            "sourceAppVersion", "source_app_version",
            "appCode", "app_code",
            "appName", "app_name",
            "appVersion", "app_version",
            "tenantId", "tenant_id",
            "tenantIds", "tenant_ids",
            "tenantCode", "tenant_code",
            "tenantType", "tenant_type",
            "tenantName", "tenant_name",
            "tenantVersion", "tenant_version",
            "principalType", "principal_type",
            "principalId", "principal_id",
            "principalDisplayName", "principal_display_name",
            "authenticationMethod", "authentication_method",
            "sessionId", "session_id",
            "roleCodes", "role_codes",
            "permissionCodes", "permission_codes",
            "dataScopes", "data_scopes",
            "roleDigest", "role_digest",
            "permissionDigest", "permission_digest",
            "dataScopeDigest", "data_scope_digest",
            "orgContextDigest", "org_context_digest",
            "primaryOrgId", "primary_org_id",
            "orgIds", "org_ids",
            "positionIds", "position_ids",
            "traceId", "trace_id"
    );

    private WorkflowNodeExecutionConfigSanitizer() {
    }

    public static Map<String, Object> sanitize(
            WorkflowNodeType nodeType,
            Map<String, Object> config
    ) {
        Objects.requireNonNull(nodeType, "nodeType must not be null");
        Map<String, Object> requiredConfig = Objects.requireNonNull(config, "config must not be null");
        if (nodeType != WorkflowNodeType.AGENT && nodeType != WorkflowNodeType.TOOL) {
            return requiredConfig;
        }
        Map<String, Object> sanitized = new LinkedHashMap<>();
        requiredConfig.forEach((key, value) -> {
            if (!TRUSTED_EXECUTION_FIELDS.contains(key)) {
                sanitized.put(key, value);
            }
        });
        return JsonValues.immutableMap(sanitized, "config");
    }
}
