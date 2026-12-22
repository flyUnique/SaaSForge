package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

@TableName(value = "messaging_binding_revision", autoResultMap = true)
public class MessagingBindingRevisionEntity extends MessagingConfigurationRevisionEntity {
    @TableField(value = "binding_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long bindingId;
    @TableField(value = "connection_scope", updateStrategy = FieldStrategy.ALWAYS)
    private String connectionScope;
    @TableField(value = "connection_app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionAppId;
    @TableField(value = "connection_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionId;
    @TableField(value = "connection_revision_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionRevisionId;
    @TableField(value = "broker_type", updateStrategy = FieldStrategy.ALWAYS)
    private String brokerType;
    @TableField(value = "destination_payload", typeHandler = JsonbStringTypeHandler.class)
    private String destinationPayload;
    @TableField(value = "publish_mode", updateStrategy = FieldStrategy.ALWAYS)
    private String publishMode;

    public Long getBindingId() { return bindingId; }
    public void setBindingId(Long value) { bindingId = value; }
    public String getConnectionScope() { return connectionScope; }
    public void setConnectionScope(String value) { connectionScope = value; }
    public Long getConnectionAppId() { return connectionAppId; }
    public void setConnectionAppId(Long value) { connectionAppId = value; }
    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long value) { connectionId = value; }
    public Long getConnectionRevisionId() { return connectionRevisionId; }
    public void setConnectionRevisionId(Long value) { connectionRevisionId = value; }
    public String getBrokerType() { return brokerType; }
    public void setBrokerType(String value) { brokerType = value; }
    public String getDestinationPayload() { return destinationPayload; }
    public void setDestinationPayload(String value) { destinationPayload = value; }
    public String getPublishMode() { return publishMode; }
    public void setPublishMode(String value) { publishMode = value; }
}
