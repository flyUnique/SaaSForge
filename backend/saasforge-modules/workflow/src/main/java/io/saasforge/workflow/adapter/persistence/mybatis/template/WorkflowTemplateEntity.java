package io.saasforge.workflow.adapter.persistence.mybatis.template;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "workflow_template", autoResultMap = true)
public class WorkflowTemplateEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("app_id")
    private Long appId;

    @TableField("flow_code")
    private String flowCode;

    @TableField("flow_name")
    private String flowName;

    @TableField("flow_mode")
    private String flowMode;

    @TableField("version")
    private int version;

    @TableField("status")
    private String status;

    @TableField("service_scope")
    private String serviceScope;

    @TableField(value = "nodes_payload", typeHandler = JsonbStringTypeHandler.class)
    private String nodesPayload;

    @TableField(value = "config_payload", typeHandler = JsonbStringTypeHandler.class)
    private String configPayload;

    @TableField(value = "graph_payload", typeHandler = JsonbStringTypeHandler.class)
    private String graphPayload;

    @TableField(value = "compiled_payload", typeHandler = JsonbStringTypeHandler.class)
    private String compiledPayload;

    @TableField(value = "designer_payload", typeHandler = JsonbStringTypeHandler.class)
    private String designerPayload;

    @TableField("content_hash")
    private String contentHash;

    @TableField("description")
    private String description;

    @TableField("published_at")
    private Instant publishedAt;

    @TableField("published_by")
    private String publishedBy;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    @TableField("version_no")
    private long versionNo;

    @TableField("created_by_type")
    private String createdByType;

    @TableField("created_by_id")
    private Long createdById;

    @TableField("created_execution_reference")
    private String createdExecutionReference;


    @TableField("updated_by_type")
    private String updatedByType;

    @TableField("updated_by_id")
    private Long updatedById;

    @TableField("updated_execution_reference")
    private String updatedExecutionReference;


    public String getCreatedByType() { return createdByType; }
    public void setCreatedByType(String value) { this.createdByType = value; }

    public Long getCreatedById() { return createdById; }
    public void setCreatedById(Long value) { this.createdById = value; }

    public String getCreatedExecutionReference() { return createdExecutionReference; }
    public void setCreatedExecutionReference(String value) { this.createdExecutionReference = value; }


    public String getUpdatedByType() { return updatedByType; }
    public void setUpdatedByType(String value) { this.updatedByType = value; }

    public Long getUpdatedById() { return updatedById; }
    public void setUpdatedById(Long value) { this.updatedById = value; }

    public String getUpdatedExecutionReference() { return updatedExecutionReference; }
    public void setUpdatedExecutionReference(String value) { this.updatedExecutionReference = value; }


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

    public Long getAppId() {
        return appId;
    }

    public void setAppId(Long appId) {
        this.appId = appId;
    }

    public String getFlowCode() {
        return flowCode;
    }

    public void setFlowCode(String flowCode) {
        this.flowCode = flowCode;
    }

    public String getFlowName() {
        return flowName;
    }

    public void setFlowName(String flowName) {
        this.flowName = flowName;
    }

    public String getFlowMode() {
        return flowMode;
    }

    public void setFlowMode(String flowMode) {
        this.flowMode = flowMode;
    }

    public int getVersion() {
        return version;
    }

    public void setVersion(int version) {
        this.version = version;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getServiceScope() {
        return serviceScope;
    }

    public void setServiceScope(String serviceScope) {
        this.serviceScope = serviceScope;
    }

    public String getNodesPayload() {
        return nodesPayload;
    }

    public void setNodesPayload(String nodesPayload) {
        this.nodesPayload = nodesPayload;
    }

    public String getConfigPayload() {
        return configPayload;
    }

    public void setConfigPayload(String configPayload) {
        this.configPayload = configPayload;
    }

    public String getGraphPayload() {
        return graphPayload;
    }

    public void setGraphPayload(String graphPayload) {
        this.graphPayload = graphPayload;
    }

    public String getCompiledPayload() {
        return compiledPayload;
    }

    public void setCompiledPayload(String compiledPayload) {
        this.compiledPayload = compiledPayload;
    }

    public String getDesignerPayload() {
        return designerPayload;
    }

    public void setDesignerPayload(String designerPayload) {
        this.designerPayload = designerPayload;
    }

    public String getContentHash() {
        return contentHash;
    }

    public void setContentHash(String contentHash) {
        this.contentHash = contentHash;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
    }

    public String getPublishedBy() {
        return publishedBy;
    }

    public void setPublishedBy(String publishedBy) {
        this.publishedBy = publishedBy;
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

    public long getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(long versionNo) {
        this.versionNo = versionNo;
    }
}
