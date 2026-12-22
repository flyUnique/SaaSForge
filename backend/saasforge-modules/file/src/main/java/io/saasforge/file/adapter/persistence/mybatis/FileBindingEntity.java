package io.saasforge.file.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("file_binding")
public class FileBindingEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("source_app_id")
    private Long sourceAppId;

    @TableField("file_id")
    private Long fileId;

    @TableField("biz_type")
    private String bizType;

    @TableField("biz_id")
    private String bizId;

    @TableField("biz_role")
    private String bizRole;

    @TableField("visibility")
    private String visibility;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField("bound_by_type")
    private String boundByType;

    @TableField("bound_by_id")
    private Long boundById;

    @TableField("bound_at")
    private Instant boundAt;

    @TableField("unbound_at")
    private Instant unboundAt;

    @TableField("bound_execution_reference")
    private String boundExecutionReference;
    @TableField("unbound_by_type")
    private String unboundByType;
    @TableField("unbound_by_id")
    private Long unboundById;
    @TableField("unbound_execution_reference")
    private String unboundExecutionReference;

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

    public Long getSourceAppId() { return sourceAppId; }

    public void setSourceAppId(Long sourceAppId) { this.sourceAppId = sourceAppId; }

    public Long getFileId() {
        return fileId;
    }

    public void setFileId(Long fileId) {
        this.fileId = fileId;
    }

    public String getBizType() {
        return bizType;
    }

    public void setBizType(String bizType) {
        this.bizType = bizType;
    }

    public String getBizId() {
        return bizId;
    }

    public void setBizId(String bizId) {
        this.bizId = bizId;
    }

    public String getBizRole() {
        return bizRole;
    }

    public void setBizRole(String bizRole) {
        this.bizRole = bizRole;
    }

    public String getVisibility() {
        return visibility;
    }

    public void setVisibility(String visibility) {
        this.visibility = visibility;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public String getBoundByType() {
        return boundByType;
    }

    public void setBoundByType(String boundByType) {
        this.boundByType = boundByType;
    }

    public Long getBoundById() {
        return boundById;
    }

    public void setBoundById(Long boundById) {
        this.boundById = boundById;
    }

    public Instant getBoundAt() {
        return boundAt;
    }

    public void setBoundAt(Instant boundAt) {
        this.boundAt = boundAt;
    }

    public Instant getUnboundAt() {
        return unboundAt;
    }

    public void setUnboundAt(Instant unboundAt) {
        this.unboundAt = unboundAt;
    }
    public String getBoundExecutionReference() { return boundExecutionReference; }
    public void setBoundExecutionReference(String value) { boundExecutionReference = value; }
    public String getUnboundByType() { return unboundByType; }
    public void setUnboundByType(String value) { unboundByType = value; }
    public Long getUnboundById() { return unboundById; }
    public void setUnboundById(Long value) { unboundById = value; }
    public String getUnboundExecutionReference() { return unboundExecutionReference; }
    public void setUnboundExecutionReference(String value) { unboundExecutionReference = value; }
}
