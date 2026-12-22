package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("sandbox_provider_inbox")
public class SandboxProviderInboxEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("provider_code")
    String providerCode;
    @TableField("provider_binding_digest")
    String providerBindingDigest;
    @TableField("sandbox_id")
    Long sandboxId;
    @TableField("capability_nonce_digest")
    String capabilityNonceDigest;
    @TableField("sequence_no")
    Long sequenceNo;
    @TableField("provider_event_id")
    String providerEventId;
    @TableField("canonical_event_digest")
    String canonicalEventDigest;
    @TableField("operation_id")
    Long operationId;
    @TableField("fencing_token")
    Long fencingToken;
    @TableField("acceptance_status")
    String acceptanceStatus;
    @TableField("accepted_at")
    Instant acceptedAt;
    @TableField("created_at")
    Instant createdAt;
}
