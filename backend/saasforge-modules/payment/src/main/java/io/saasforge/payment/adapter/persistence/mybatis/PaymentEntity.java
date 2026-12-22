package io.saasforge.payment.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.math.BigDecimal;
import java.time.Instant;

@TableName("payment")
public class PaymentEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("payment_no")
    String paymentNo;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("biz_type")
    String bizType;
    @TableField("biz_id")
    String bizId;
    @TableField("amount")
    BigDecimal amount;
    @TableField("currency")
    String currency;
    @TableField("status")
    String status;
    @TableField("expires_at")
    Instant expiresAt;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField("succeeded_at")
    Instant succeededAt;
    @Version
    @TableField("version_no")
    Long versionNo;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;

    public Long getId() { return id; }
    public String getPaymentNo() { return paymentNo; }
    public Long getTenantId() { return tenantId; }
    public Long getSourceAppId() { return sourceAppId; }
    public String getBizType() { return bizType; }
    public String getBizId() { return bizId; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public String getStatus() { return status; }
    public Instant getExpiresAt() { return expiresAt; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public Instant getSucceededAt() { return succeededAt; }
    public Long getVersionNo() { return versionNo; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
