package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName(value = "messaging_binding", autoResultMap = true)
public class MessagingBindingEntity extends MessagingConfigurationHeadEntity {
    @TableField(value = "channel_code", updateStrategy = FieldStrategy.ALWAYS)
    private String channelCode;
    @TableField(value = "default_target", updateStrategy = FieldStrategy.ALWAYS)
    private boolean defaultTarget;

    public String getChannelCode() { return channelCode; }
    public void setChannelCode(String value) { channelCode = value; }
    public boolean getDefaultTarget() { return defaultTarget; }
    public void setDefaultTarget(boolean value) { defaultTarget = value; }
}
