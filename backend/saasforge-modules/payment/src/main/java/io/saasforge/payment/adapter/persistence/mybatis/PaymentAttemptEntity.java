package io.saasforge.payment.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;

@TableName("payment_attempt")
public class PaymentAttemptEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("payment_id")
    Long paymentId;
    @TableField("channel")
    String channel;
    @TableField("merchant_profile_code")
    String merchantProfileCode;
    @TableField("merchant_trade_no")
    String merchantTradeNo;
    @TableField("provider_transaction_id")
    String providerTransactionId;
    @TableField("status")
    String status;
    @TableField(value = "failure_code", updateStrategy = FieldStrategy.ALWAYS)
    String failureCode;
    @TableField("succeeded_at")
    Instant succeededAt;
    @TableField("closed_at")
    Instant closedAt;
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
    public String getChannel() { return channel; }
    public String getMerchantProfileCode() { return merchantProfileCode; }
    public String getMerchantTradeNo() { return merchantTradeNo; }
    public String getProviderTransactionId() { return providerTransactionId; }
    public String getStatus() { return status; }
    public String getFailureCode() { return failureCode; }
    public Instant getSucceededAt() { return succeededAt; }
    public Instant getClosedAt() { return closedAt; }
    public Long getVersionNo() { return versionNo; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
