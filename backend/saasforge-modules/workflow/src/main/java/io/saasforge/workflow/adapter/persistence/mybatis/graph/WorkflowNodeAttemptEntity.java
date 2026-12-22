package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "workflow_node_attempt", autoResultMap = true)
public class WorkflowNodeAttemptEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("workflow_instance_id")
    private Long workflowInstanceId;

    @TableField("node_run_id")
    private Long nodeRunId;

    @TableField("attempt_no")
    private int attemptNo;

    @TableField("status")
    private String status;

    @TableField("executor_type")
    private String executorType;

    @TableField("executor_ref")
    private String executorRef;

    @TableField("input_digest")
    private String inputDigest;

    @TableField("idempotency_key")
    private String idempotencyKey;

    @TableField("delivery_key")
    private String deliveryKey;

    @TableField("async_job_id")
    private Long asyncJobId;

    @TableField("fencing_token")
    private Long fencingToken;

    @TableField("lease_until")
    private Instant leaseUntil;

    @TableField("started_at")
    private Instant startedAt;

    @TableField("completed_at")
    private Instant completedAt;

    @TableField(value = "receipt_payload", typeHandler = JsonbStringTypeHandler.class)
    private String receiptPayload;

    @TableField(value = "result_payload", typeHandler = JsonbStringTypeHandler.class)
    private String resultPayload;

    @TableField(value = "usage_payload", typeHandler = JsonbStringTypeHandler.class)
    private String usagePayload;

    @TableField(value = "error_payload", typeHandler = JsonbStringTypeHandler.class)
    private String errorPayload;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    @TableField("version_no")
    private int versionNo;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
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

    public int getAttemptNo() {
        return attemptNo;
    }

    public void setAttemptNo(int attemptNo) {
        this.attemptNo = attemptNo;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getExecutorType() {
        return executorType;
    }

    public void setExecutorType(String executorType) {
        this.executorType = executorType;
    }

    public String getExecutorRef() {
        return executorRef;
    }

    public void setExecutorRef(String executorRef) {
        this.executorRef = executorRef;
    }

    public String getInputDigest() {
        return inputDigest;
    }

    public void setInputDigest(String inputDigest) {
        this.inputDigest = inputDigest;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getDeliveryKey() {
        return deliveryKey;
    }

    public void setDeliveryKey(String deliveryKey) {
        this.deliveryKey = deliveryKey;
    }

    public Long getAsyncJobId() {
        return asyncJobId;
    }

    public void setAsyncJobId(Long asyncJobId) {
        this.asyncJobId = asyncJobId;
    }

    public Long getFencingToken() {
        return fencingToken;
    }

    public void setFencingToken(Long fencingToken) {
        this.fencingToken = fencingToken;
    }

    public Instant getLeaseUntil() {
        return leaseUntil;
    }

    public void setLeaseUntil(Instant leaseUntil) {
        this.leaseUntil = leaseUntil;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }

    public String getReceiptPayload() {
        return receiptPayload;
    }

    public void setReceiptPayload(String receiptPayload) {
        this.receiptPayload = receiptPayload;
    }

    public String getResultPayload() {
        return resultPayload;
    }

    public void setResultPayload(String resultPayload) {
        this.resultPayload = resultPayload;
    }

    public String getUsagePayload() {
        return usagePayload;
    }

    public void setUsagePayload(String usagePayload) {
        this.usagePayload = usagePayload;
    }

    public String getErrorPayload() {
        return errorPayload;
    }

    public void setErrorPayload(String errorPayload) {
        this.errorPayload = errorPayload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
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
