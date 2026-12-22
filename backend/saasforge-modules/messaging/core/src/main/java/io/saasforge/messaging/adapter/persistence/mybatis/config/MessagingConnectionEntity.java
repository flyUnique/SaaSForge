package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName(value = "messaging_connection", autoResultMap = true)
public class MessagingConnectionEntity extends MessagingConfigurationHeadEntity {
    @TableField(value = "broker_type", updateStrategy = FieldStrategy.ALWAYS)
    private String brokerType;

    public String getBrokerType() { return brokerType; }
    public void setBrokerType(String value) { brokerType = value; }
}
