package io.saasforge.payment.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;

@TableName("payment_callback_record")
public class PaymentCallbackRecordEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("payment_id")
    Long paymentId;
    @TableField("attempt_id")
    Long attemptId;
    @TableField("channel")
    String channel;
    @TableField("provider_event_id")
    String providerEventId;
    @TableField("payload_fingerprint_sha256")
    String payloadFingerprintSha256;
    @TableField("processing_result")
    String processingResult;
    @Version
    @TableField("version_no")
    Long versionNo;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;

    public Long getId() { return id; }
    public Long getTenantId() { return tenantId; }
    public Long getPaymentId() { return paymentId; }
    public Long getAttemptId() { return attemptId; }
    public String getChannel() { return channel; }
    public String getProviderEventId() { return providerEventId; }
    public String getPayloadFingerprintSha256() { return payloadFingerprintSha256; }
    public String getProcessingResult() { return processingResult; }
    public Long getVersionNo() { return versionNo; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
