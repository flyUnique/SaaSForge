package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class AgentNativeMetadataDefinitions {
    private AgentNativeMetadataDefinitions() { }
    static CacheDataScope scope(MetadataOwner scope) {
        return scope.tenantId() == null ? CacheDataScope.app(scope.appId()) : CacheDataScope.tenant(scope.appId(), scope.tenantId());
    }
    static CacheDataScope scope(io.saasforge.agent.core.scope.AgentMetadataLookup lookup) {
        return lookup.tenantId() == null ? CacheDataScope.app(lookup.appId()) : CacheDataScope.tenant(lookup.appId(), lookup.tenantId());
    }
    public static final NativeMetadataContentDefinition<AgentCapabilityVersionEntity> CAPABILITY = NativeMetadataContentDefinition.create(
            "AGENT_CAPABILITY", "能力版本正文", List.of(
                new MetadataBodyField<>("capability_kind", r -> r.capabilityKind, (r, v) -> r.capabilityKind = v),
                new MetadataBodyField<>("execution_target", r -> r.executionTarget, (r, v) -> r.executionTarget = v),
                new MetadataBodyField<>("input_schema", r -> r.inputSchema, (r, v) -> r.inputSchema = v),
                new MetadataBodyField<>("output_schema", r -> r.outputSchema, (r, v) -> r.outputSchema = v),
                new MetadataBodyField<>("data_classification", r -> r.dataClassification, (r, v) -> r.dataClassification = v),
                new MetadataBodyField<>("required_permissions", r -> r.requiredPermissions, (r, v) -> r.requiredPermissions = v),
                new MetadataBodyField<>("allowed_principal_types", r -> r.allowedPrincipalTypes, (r, v) -> r.allowedPrincipalTypes = v),
                new MetadataBodyField<>("allowed_authentication_methods", r -> r.allowedAuthenticationMethods, (r, v) -> r.allowedAuthenticationMethods = v),
                new MetadataBodyField<>("audiences", r -> r.audiences, (r, v) -> r.audiences = v),
                new MetadataBodyField<>("risk_level", r -> r.riskLevel, (r, v) -> r.riskLevel = v),
                new MetadataBodyField<>("minimum_approval_mode", r -> r.minimumApprovalMode, (r, v) -> r.minimumApprovalMode = v),
                new MetadataBodyField<>("idempotency_mode", r -> r.idempotencyMode, (r, v) -> r.idempotencyMode = v),
                new MetadataBodyField<>("retry_policy_payload", r -> r.retryPolicyPayload, (r, v) -> r.retryPolicyPayload = v),
                new MetadataBodyField<>("cost_model_payload", r -> r.costModelPayload, (r, v) -> r.costModelPayload = v),
                new MetadataBodyField<>("timeout_millis", r -> r.timeoutMillis == null ? null : r.timeoutMillis.toString(), (r, v) -> r.timeoutMillis = v == null ? null : Long.valueOf(v)),
                new MetadataBodyField<>("max_input_bytes", r -> r.maxInputBytes == null ? null : r.maxInputBytes.toString(), (r, v) -> r.maxInputBytes = v == null ? null : Long.valueOf(v)),
                new MetadataBodyField<>("max_output_bytes", r -> r.maxOutputBytes == null ? null : r.maxOutputBytes.toString(), (r, v) -> r.maxOutputBytes = v == null ? null : Long.valueOf(v)),
                new MetadataBodyField<>("compensation_capability_version_id", r -> r.compensationCapabilityVersionId == null ? null : r.compensationCapabilityVersionId.toString(), (r, v) -> r.compensationCapabilityVersionId = v == null ? null : Long.valueOf(v))), r -> {
                if (r.id == null || r.appId == null || r.versionNo == null || r.contentHash == null || r.capabilityCode == null) return null;
                return new MetadataContentReference(new MetadataIdentity(r.tenantId == null ? MetadataScope.APP : MetadataScope.TENANT,
                        r.appId, r.tenantId, "AGENT_CAPABILITY", r.capabilityCode), r.id, r.versionNo.toString(), 1, r.contentHash, null);
            });
    public static final NativeMetadataContentDefinition<AgentReleaseEntity> RELEASE = NativeMetadataContentDefinition.create(
            "AGENT_RELEASE", "Agent 发布正文", List.of(
                new MetadataBodyField<>("content_payload", r -> r.contentPayload, (r, v) -> r.contentPayload = v),
                new MetadataBodyField<>("capability_bindings_json", r -> r.capabilityBindingsJson, (r, v) -> r.capabilityBindingsJson = v),
                new MetadataBodyField<>("skill_bindings_json", r -> r.skillBindingsJson, (r, v) -> r.skillBindingsJson = v)), r -> {
                if (r.id == null || r.appId == null || r.versionNo == null || r.contentHash == null || r.definitionId == null || r.dependencyDigest == null) return null;
                return new MetadataContentReference(new MetadataIdentity(r.tenantId == null ? MetadataScope.APP : MetadataScope.TENANT,
                        r.appId, r.tenantId, "AGENT_RELEASE", r.definitionId.toString()), r.id, r.versionNo.toString(), 1, r.contentHash, r.dependencyDigest);
            });
    public static final NativeMetadataContentDefinition<AgentSkillReleaseEntity> SKILL_RELEASE = NativeMetadataContentDefinition.create(
            "AGENT_SKILL_RELEASE", "Skill 发布正文", List.of(
                new MetadataBodyField<>("content_payload", r -> r.contentPayload, (r, v) -> r.contentPayload = v),
                new MetadataBodyField<>("capability_bindings_json", r -> r.capabilityBindingsJson, (r, v) -> r.capabilityBindingsJson = v),
                new MetadataBodyField<>("skill_bindings_json", r -> r.skillBindingsJson, (r, v) -> r.skillBindingsJson = v)), r -> {
                if (r.id == null || r.appId == null || r.versionNo == null || r.contentHash == null || r.definitionId == null || r.dependencyDigest == null) return null;
                return new MetadataContentReference(new MetadataIdentity(r.tenantId == null ? MetadataScope.APP : MetadataScope.TENANT,
                        r.appId, r.tenantId, "AGENT_SKILL_RELEASE", r.definitionId.toString()), r.id, r.versionNo.toString(), 1, r.contentHash, r.dependencyDigest);
            });
    public static final NativeMetadataContentDefinition<AgentPolicyEntity> POLICY = NativeMetadataContentDefinition.create(
            "AGENT_POLICY", "Agent 策略正文", List.of(
                new MetadataBodyField<>("execution_enabled", r -> r.executionEnabled == null ? null : r.executionEnabled.toString(), (r, v) -> r.executionEnabled = v == null ? null : Boolean.valueOf(v)),
                new MetadataBodyField<>("minimum_risk_level", r -> r.minimumRiskLevel, (r, v) -> r.minimumRiskLevel = v),
                new MetadataBodyField<>("minimum_approval_mode", r -> r.minimumApprovalMode, (r, v) -> r.minimumApprovalMode = v),
                new MetadataBodyField<>("max_model_turns", r -> r.maxModelTurns == null ? null : r.maxModelTurns.toString(), (r, v) -> r.maxModelTurns = v == null ? null : Integer.valueOf(v)),
                new MetadataBodyField<>("max_tool_calls", r -> r.maxToolCalls == null ? null : r.maxToolCalls.toString(), (r, v) -> r.maxToolCalls = v == null ? null : Integer.valueOf(v)),
                new MetadataBodyField<>("max_write_actions", r -> r.maxWriteActions == null ? null : r.maxWriteActions.toString(), (r, v) -> r.maxWriteActions = v == null ? null : Integer.valueOf(v)),
                new MetadataBodyField<>("max_wall_clock_millis", r -> r.maxWallClockMillis == null ? null : r.maxWallClockMillis.toString(), (r, v) -> r.maxWallClockMillis = v == null ? null : Long.valueOf(v)),
                new MetadataBodyField<>("max_input_tokens", r -> r.maxInputTokens == null ? null : r.maxInputTokens.toString(), (r, v) -> r.maxInputTokens = v == null ? null : Long.valueOf(v)),
                new MetadataBodyField<>("max_output_tokens", r -> r.maxOutputTokens == null ? null : r.maxOutputTokens.toString(), (r, v) -> r.maxOutputTokens = v == null ? null : Long.valueOf(v)),
                new MetadataBodyField<>("max_output_bytes", r -> r.maxOutputBytes == null ? null : r.maxOutputBytes.toString(), (r, v) -> r.maxOutputBytes = v == null ? null : Long.valueOf(v))), r -> {
                if (r.id == null || r.appId == null || r.versionNo == null || r.contentHash == null || r.policyCode == null) return null;
                return new MetadataContentReference(new MetadataIdentity(r.tenantId == null ? MetadataScope.APP : MetadataScope.TENANT,
                        r.appId, r.tenantId, "AGENT_POLICY", r.policyCode.toString()), r.id, r.versionNo.toString(), 1, r.contentHash, null);
            });
}
