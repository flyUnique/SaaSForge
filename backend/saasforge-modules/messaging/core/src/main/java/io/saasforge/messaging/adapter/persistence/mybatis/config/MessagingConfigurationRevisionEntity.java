package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import java.time.Instant;

public abstract class MessagingConfigurationRevisionEntity extends MessagingOwnedEntity {
    @TableField(value = "revision_no", updateStrategy = FieldStrategy.ALWAYS)
    private long revisionNo;
    @TableField(value = "changed_by", updateStrategy = FieldStrategy.ALWAYS)
    private Long changedBy;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant createdAt;

    public long getRevisionNo() { return revisionNo; }
    public void setRevisionNo(long value) { revisionNo = value; }
    public Long getChangedBy() { return changedBy; }
    public void setChangedBy(Long value) { changedBy = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }
}
