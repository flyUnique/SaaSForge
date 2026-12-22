package io.saasforge.messaging.adapter.persistence.mybatis.config;

import io.saasforge.messaging.core.config.MessagingConfigurationAction;
import io.saasforge.messaging.port.config.MessagingConfigurationActionWriter;

public final class MybatisPlusMessagingConfigurationActionWriter implements MessagingConfigurationActionWriter {
    private final MessagingConfigurationActionMapper mapper;
    public MybatisPlusMessagingConfigurationActionWriter(MessagingConfigurationActionMapper mapper) { this.mapper=mapper; }
    @Override public void append(MessagingConfigurationAction action) { mapper.insert(MessagingConfigurationCodec.entity(action)); }
}
