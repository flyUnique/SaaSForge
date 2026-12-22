package io.saasforge.reporting.adapter.persistence.mybatis.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("report_definition")
public class ReportDefinitionEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID) private Long id;
    @TableField("app_id") private Long appId;
    private String code;
    private String name;
    private String description;
    private boolean enabled;
    @TableField("current_draft_version_id") private Long currentDraftVersionId;
    @TableField("current_published_version_id") private Long currentPublishedVersionId;
    @TableField("created_by") private Long createdBy;
    @TableField("updated_by") private Long updatedBy;
    @TableField("version_no") private long versionNo;
    @TableField("created_at") private Instant createdAt;
    @TableField("updated_at") private Instant updatedAt;
    @TableField("archived_at") private Instant archivedAt;
    public Long getId() { return id; } public void setId(Long value) { id = value; }
    public Long getAppId() { return appId; } public void setAppId(Long value) { appId = value; }
    public String getCode() { return code; } public void setCode(String value) { code = value; }
    public String getName() { return name; } public void setName(String value) { name = value; }
    public String getDescription() { return description; } public void setDescription(String value) { description = value; }
    public boolean isEnabled() { return enabled; } public void setEnabled(boolean value) { enabled = value; }
    public Long getCurrentDraftVersionId() { return currentDraftVersionId; } public void setCurrentDraftVersionId(Long value) { currentDraftVersionId = value; }
    public Long getCurrentPublishedVersionId() { return currentPublishedVersionId; } public void setCurrentPublishedVersionId(Long value) { currentPublishedVersionId = value; }
    public Long getCreatedBy() { return createdBy; } public void setCreatedBy(Long value) { createdBy = value; }
    public Long getUpdatedBy() { return updatedBy; } public void setUpdatedBy(Long value) { updatedBy = value; }
    public long getVersionNo() { return versionNo; } public void setVersionNo(long value) { versionNo = value; }
    public Instant getCreatedAt() { return createdAt; } public void setCreatedAt(Instant value) { createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; } public void setUpdatedAt(Instant value) { updatedAt = value; }
    public Instant getArchivedAt() { return archivedAt; } public void setArchivedAt(Instant value) { archivedAt = value; }
}
