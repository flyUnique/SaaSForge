package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("workflow_signal_subscription")
public class WorkflowSignalSubscriptionEntity {

    @TableId(value = "id", type = IdType.INPUT)
    private Long id;

    @TableField("source_app_id")
    private Long sourceAppId;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("workflow_instance_id")
    private Long workflowInstanceId;

    @TableField("node_run_id")
    private Long nodeRunId;

    @TableField("signal_type")
    private String signalType;

    @TableField("correlation_key")
    private String correlationKey;

    @TableField("success_port")
    private String successPort;

    @TableField("status")
    private String status;

    @TableField("consumed_message_id")
    private String consumedMessageId;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("consumed_at")
    private Instant consumedAt;

    @TableField("updated_at")
    private Instant updatedAt;

    @TableField("version_no")
    private int versionNo;

    @TableField("owned")
    private boolean owned;

    public boolean isOwned() { return owned; }

    public void setOwned(boolean owned) { this.owned = owned; }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getSourceAppId() {
        return sourceAppId;
    }

    public void setSourceAppId(Long sourceAppId) {
        this.sourceAppId = sourceAppId;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getWorkflowInstanceId() {
        return workflowInstanceId;
    }

    public void setWorkflowInstanceId(Long workflowInstanceId) {
        this.workflowInstanceId = workflowInstanceId;
    }

    public Long getNodeRunId() {
        return nodeRunId;
    }

    public void setNodeRunId(Long nodeRunId) {
        this.nodeRunId = nodeRunId;
    }

    public String getSignalType() {
        return signalType;
    }

    public void setSignalType(String signalType) {
        this.signalType = signalType;
    }

    public String getCorrelationKey() {
        return correlationKey;
    }

    public void setCorrelationKey(String correlationKey) {
        this.correlationKey = correlationKey;
    }

    public String getSuccessPort() {
        return successPort;
    }

    public void setSuccessPort(String successPort) {
        this.successPort = successPort;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getConsumedMessageId() {
        return consumedMessageId;
    }

    public void setConsumedMessageId(String consumedMessageId) {
        this.consumedMessageId = consumedMessageId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getConsumedAt() {
        return consumedAt;
    }

    public void setConsumedAt(Instant consumedAt) {
        this.consumedAt = consumedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(int versionNo) {
        this.versionNo = versionNo;
    }
}
