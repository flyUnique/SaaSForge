package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "ai_invocation_attempt", autoResultMap = true)
public class AiInvocationAttemptEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID) Long id;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("tenant_id") Long tenantId;
    @TableField("invocation_id") Long invocationId;
    @TableField("attempt_no") Integer attemptNo;
    @TableField("status") String status;
    @TableField("provider_request_id") String providerRequestId;
    @TableField("safe_error_code") String safeErrorCode;
    @TableField(value = "summary_payload", typeHandler = JsonbStringTypeHandler.class) String summaryPayload;
    @TableField("started_at") Instant startedAt;
    @TableField("finished_at") Instant finishedAt;
    @TableField("duration_millis") Long durationMillis;
}
