package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "agent_capability_version", autoResultMap = true)
public class AgentCapabilityVersionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("capability_id")
    Long capabilityId;
    @TableField("capability_version")
    Integer capabilityVersion;
    @TableField("capability_kind")
    String capabilityKind;
    @TableField("execution_target")
    String executionTarget;
    @TableField("status")
    String status;
    @TableField(value = "input_schema", typeHandler = JsonbStringTypeHandler.class)
    String inputSchema;
    @TableField(value = "output_schema", typeHandler = JsonbStringTypeHandler.class)
    String outputSchema;
    @TableField("data_classification")
    String dataClassification;
    @TableField(value = "required_permissions", typeHandler = JsonbStringTypeHandler.class)
    String requiredPermissions;
    @TableField(value = "allowed_principal_types", typeHandler = JsonbStringTypeHandler.class)
    String allowedPrincipalTypes;
    @TableField(value = "allowed_authentication_methods", typeHandler = JsonbStringTypeHandler.class)
    String allowedAuthenticationMethods;
    @TableField(value = "audiences", typeHandler = JsonbStringTypeHandler.class)
    String audiences;
    @TableField("risk_level")
    String riskLevel;
    @TableField("minimum_approval_mode")
    String minimumApprovalMode;
    @TableField("idempotency_mode")
    String idempotencyMode;
    @TableField(value = "retry_policy_payload", typeHandler = JsonbStringTypeHandler.class)
    String retryPolicyPayload;
    @TableField(value = "cost_model_payload", typeHandler = JsonbStringTypeHandler.class)
    String costModelPayload;
    @TableField("timeout_millis")
    Long timeoutMillis;
    @TableField("max_input_bytes")
    Long maxInputBytes;
    @TableField("max_output_bytes")
    Long maxOutputBytes;
    @TableField("compensation_capability_version_id")
    Long compensationCapabilityVersionId;
    @TableField("content_hash")
    String contentHash;
    @TableField("created_by")
    Long createdBy;
    @TableField("published_at")
    Instant publishedAt;
    @TableField("retired_by")
    Long retiredBy;
    @TableField("retired_at")
    Instant retiredAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
    @TableField(exist = false)
    String capabilityCode;
}
