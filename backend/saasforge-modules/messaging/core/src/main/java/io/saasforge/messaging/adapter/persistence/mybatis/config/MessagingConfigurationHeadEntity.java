package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import java.time.Instant;

public abstract class MessagingConfigurationHeadEntity extends MessagingOwnedEntity {
    @TableField(value = "code", updateStrategy = FieldStrategy.ALWAYS)
    private String code;
    @TableField(value = "name", updateStrategy = FieldStrategy.ALWAYS)
    private String name;
    @TableField(value = "status", updateStrategy = FieldStrategy.ALWAYS)
    private String status;
    @TableField(value = "active_revision_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long activeRevisionId;
    @TableField(value = "latest_revision_no", updateStrategy = FieldStrategy.ALWAYS)
    private long latestRevisionNo;
    @TableField(value = "version_no", updateStrategy = FieldStrategy.ALWAYS)
    private long versionNo;
    @TableField(value = "created_by", updateStrategy = FieldStrategy.ALWAYS)
    private Long createdBy;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant createdAt;
    @TableField(value = "updated_by", updateStrategy = FieldStrategy.ALWAYS)
    private Long updatedBy;
    @TableField(value = "updated_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant updatedAt;

    public String getCode() { return code; }
    public void setCode(String value) { code = value; }
    public String getName() { return name; }
    public void setName(String value) { name = value; }
    public String getStatus() { return status; }
    public void setStatus(String value) { status = value; }
    public Long getActiveRevisionId() { return activeRevisionId; }
    public void setActiveRevisionId(Long value) { activeRevisionId = value; }
    public long getLatestRevisionNo() { return latestRevisionNo; }
    public void setLatestRevisionNo(long value) { latestRevisionNo = value; }
    public long getVersionNo() { return versionNo; }
    public void setVersionNo(long value) { versionNo = value; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long value) { createdBy = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long value) { updatedBy = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }
}
