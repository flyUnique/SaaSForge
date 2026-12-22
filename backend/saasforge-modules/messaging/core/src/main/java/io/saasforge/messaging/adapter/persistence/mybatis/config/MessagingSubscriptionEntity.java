package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName(value = "messaging_subscription", autoResultMap = true)
public class MessagingSubscriptionEntity extends MessagingConfigurationHeadEntity {
    @TableField(value = "worker_group", updateStrategy = FieldStrategy.ALWAYS)
    private String workerGroup;

    public String getWorkerGroup() { return workerGroup; }
    public void setWorkerGroup(String value) { workerGroup = value; }
}
