package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "sandbox_operation_result", autoResultMap = true)
public class SandboxOperationResultEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("sandbox_id")
    Long sandboxId;
    @TableField("operation_id")
    Long operationId;
    @TableField("process_id")
    Long processId;
    @TableField("operation_type")
    String operationType;
    @TableField("payload_kind")
    String payloadKind;
    @TableField("payload_digest")
    String payloadDigest;
    @TableField(value = "payload_json", typeHandler = JsonbStringTypeHandler.class)
    String payloadJson;
    @TableField("created_at")
    Instant createdAt;
}
