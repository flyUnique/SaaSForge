package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

@TableName(value = "messaging_subscription_revision", autoResultMap = true)
public class MessagingSubscriptionRevisionEntity extends MessagingConfigurationRevisionEntity {
    @TableField(value = "subscription_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long subscriptionId;
    @TableField(value = "binding_revision_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long bindingRevisionId;
    @TableField(value = "connection_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionId;
    @TableField(value = "worker_group", updateStrategy = FieldStrategy.ALWAYS)
    private String workerGroup;
    @TableField(value = "settings_payload", typeHandler = JsonbStringTypeHandler.class)
    private String settingsPayload;
    @TableField(value = "physical_group", updateStrategy = FieldStrategy.ALWAYS)
    private String physicalGroup;
    @TableField(value = "physical_queue", updateStrategy = FieldStrategy.ALWAYS)
    private String physicalQueue;

    public Long getSubscriptionId() { return subscriptionId; }
    public void setSubscriptionId(Long value) { subscriptionId = value; }
    public Long getBindingRevisionId() { return bindingRevisionId; }
    public void setBindingRevisionId(Long value) { bindingRevisionId = value; }
    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long value) { connectionId = value; }
    public String getWorkerGroup() { return workerGroup; }
    public void setWorkerGroup(String value) { workerGroup = value; }
    public String getSettingsPayload() { return settingsPayload; }
    public void setSettingsPayload(String value) { settingsPayload = value; }
    public String getPhysicalGroup() { return physicalGroup; }
    public void setPhysicalGroup(String value) { physicalGroup = value; }
    public String getPhysicalQueue() { return physicalQueue; }
    public void setPhysicalQueue(String value) { physicalQueue = value; }
}
