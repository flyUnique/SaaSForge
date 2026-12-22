package io.saasforge.verification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("verification_challenge")
public class VerificationChallengeEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("grant_id")
    Long grantId;
    @TableField("channel")
    String channel;
    @TableField("purpose")
    String purpose;
    @TableField("subject_type")
    String subjectType;
    @TableField("subject_id")
    String subjectId;
    @TableField("biz_type")
    String bizType;
    @TableField("biz_id")
    String bizId;
    @TableField("recipient_address")
    String recipientAddress;
    @TableField("recipient_normalized")
    String recipientNormalized;
    @TableField("recipient_hash")
    String recipientHash;
    @TableField("client_ip_hash")
    String clientIpHash;
    @TableField("device_hash")
    String deviceHash;
    @TableField("recipient_mask")
    String recipientMask;
    @TableField("code_hash")
    String codeHash;
    @TableField("status")
    String status;
    @TableField("expires_at")
    Instant expiresAt;
    @TableField("verified_at")
    Instant verifiedAt;
    @TableField("consumed_at")
    Instant consumedAt;
    @TableField("locked_at")
    Instant lockedAt;
    @TableField("send_count")
    Integer sendCount;
    @TableField("attempt_count")
    Integer attemptCount;
    @TableField("last_sent_at")
    Instant lastSentAt;
    @TableField("trace_id")
    String traceId;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
