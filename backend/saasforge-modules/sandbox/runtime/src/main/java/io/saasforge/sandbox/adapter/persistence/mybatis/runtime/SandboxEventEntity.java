package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "sandbox_event", autoResultMap = true)
public class SandboxEventEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("sandbox_id")
    Long sandboxId;
    @TableField("sequence_no")
    Long sequenceNo;
    @TableField("provider_event_id")
    String providerEventId;
    @TableField("canonical_event_digest")
    String canonicalEventDigest;
    @TableField("operation_id")
    Long operationId;
    @TableField("operation_type")
    String operationType;
    @TableField("prepared_binding_digest")
    String preparedBindingDigest;
    @TableField("capability_nonce_digest")
    String capabilityNonceDigest;
    @TableField("fencing_token")
    Long fencingToken;
    @TableField(value = "payload_json", typeHandler = JsonbStringTypeHandler.class)
    String payloadJson;
    @TableField("created_at")
    Instant createdAt;
}
