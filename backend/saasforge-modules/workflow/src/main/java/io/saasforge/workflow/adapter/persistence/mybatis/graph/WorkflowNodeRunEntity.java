package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "workflow_node_run", autoResultMap = true)
public class WorkflowNodeRunEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("workflow_instance_id")
    private Long workflowInstanceId;

    @TableField("node_key")
    private String nodeKey;

    @TableField("node_type")
    private String nodeType;

    @TableField("activation_key")
    private String activationKey;

    @TableField("iteration_no")
    private int iterationNo;

    @TableField("iteration_path")
    private String iterationPath;

    @TableField("branch_group_key")
    private String branchGroupKey;

    @TableField("join_epoch")
    private Integer joinEpoch;

    @TableField("status")
    private String status;

    @TableField(value = "input_refs_payload", typeHandler = JsonbStringTypeHandler.class)
    private String inputRefsPayload;

    @TableField(value = "output_refs_payload", typeHandler = JsonbStringTypeHandler.class)
    private String outputRefsPayload;

    @TableField(value = "selected_ports_payload", typeHandler = JsonbStringTypeHandler.class)
    private String selectedPortsPayload;

    @TableField(value = "error_payload", typeHandler = JsonbStringTypeHandler.class)
    private String errorPayload;

    @TableField(value = "draft_payload", typeHandler = JsonbStringTypeHandler.class)
    private String draftPayload;

    @TableField("draft_client_revision")
    private String draftClientRevision;

    @TableField("draft_saved_by_type")
    private String draftSavedByType;

    @TableField("draft_saved_by_id")
    private String draftSavedById;

    @TableField("draft_saved_at")
    private Instant draftSavedAt;

    @TableField("deadline_at")
    private Instant deadlineAt;

    @TableField("ready_at")
    private Instant readyAt;

    @TableField("started_at")
    private Instant startedAt;

    @TableField("completed_at")
    private Instant completedAt;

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

    public String getNodeKey() {
        return nodeKey;
    }

    public void setNodeKey(String nodeKey) {
        this.nodeKey = nodeKey;
    }

    public String getNodeType() {
        return nodeType;
    }

    public void setNodeType(String nodeType) {
        this.nodeType = nodeType;
    }

    public String getActivationKey() {
        return activationKey;
    }

    public void setActivationKey(String activationKey) {
        this.activationKey = activationKey;
    }

    public int getIterationNo() {
        return iterationNo;
    }

    public void setIterationNo(int iterationNo) {
        this.iterationNo = iterationNo;
    }

    public String getIterationPath() {
        return iterationPath;
    }

    public void setIterationPath(String iterationPath) {
        this.iterationPath = iterationPath;
    }

    public String getBranchGroupKey() {
        return branchGroupKey;
    }

    public void setBranchGroupKey(String branchGroupKey) {
        this.branchGroupKey = branchGroupKey;
    }

    public Integer getJoinEpoch() {
        return joinEpoch;
    }

    public void setJoinEpoch(Integer joinEpoch) {
        this.joinEpoch = joinEpoch;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getInputRefsPayload() {
        return inputRefsPayload;
    }

    public void setInputRefsPayload(String inputRefsPayload) {
        this.inputRefsPayload = inputRefsPayload;
    }

    public String getOutputRefsPayload() {
        return outputRefsPayload;
    }

    public void setOutputRefsPayload(String outputRefsPayload) {
        this.outputRefsPayload = outputRefsPayload;
    }

    public String getSelectedPortsPayload() {
        return selectedPortsPayload;
    }

    public void setSelectedPortsPayload(String selectedPortsPayload) {
        this.selectedPortsPayload = selectedPortsPayload;
    }

    public String getErrorPayload() {
        return errorPayload;
    }

    public void setErrorPayload(String errorPayload) {
        this.errorPayload = errorPayload;
    }

    public String getDraftPayload() {
        return draftPayload;
    }

    public void setDraftPayload(String draftPayload) {
        this.draftPayload = draftPayload;
    }

    public String getDraftClientRevision() {
        return draftClientRevision;
    }

    public void setDraftClientRevision(String draftClientRevision) {
        this.draftClientRevision = draftClientRevision;
    }

    public String getDraftSavedByType() {
        return draftSavedByType;
    }

    public void setDraftSavedByType(String draftSavedByType) {
        this.draftSavedByType = draftSavedByType;
    }

    public String getDraftSavedById() {
        return draftSavedById;
    }

    public void setDraftSavedById(String draftSavedById) {
        this.draftSavedById = draftSavedById;
    }

    public Instant getDraftSavedAt() {
        return draftSavedAt;
    }

    public void setDraftSavedAt(Instant draftSavedAt) {
        this.draftSavedAt = draftSavedAt;
    }

    public Instant getDeadlineAt() {
        return deadlineAt;
    }

    public void setDeadlineAt(Instant deadlineAt) {
        this.deadlineAt = deadlineAt;
    }

    public Instant getReadyAt() {
        return readyAt;
    }

    public void setReadyAt(Instant readyAt) {
        this.readyAt = readyAt;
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
