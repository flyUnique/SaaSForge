package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;

public abstract class MessagingOwnedEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField(value = "scope", updateStrategy = FieldStrategy.ALWAYS)
    private String scope;
    @TableField(value = "app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long appId;

    public Long getId() { return id; }
    public void setId(Long value) { id = value; }
    public String getScope() { return scope; }
    public void setScope(String value) { scope = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { appId = value; }
}
