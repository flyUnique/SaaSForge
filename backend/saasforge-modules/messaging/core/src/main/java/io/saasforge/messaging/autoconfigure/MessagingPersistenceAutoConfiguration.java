package io.saasforge.messaging.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.messaging.adapter.persistence.mybatis.consume.MessageConsumeLogMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.consume.MybatisPlusMessageConsumeLogRepository;
import io.saasforge.messaging.adapter.persistence.mybatis.outbox.MessageOutboxMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.outbox.MybatisPlusMessageOutboxRepository;
import io.saasforge.messaging.adapter.retention.MessagingConsumeRetentionContributor;
import io.saasforge.messaging.adapter.retention.MessagingOutboxRetentionContributor;
import io.saasforge.messaging.port.MessageConsumeLogRepository;
import io.saasforge.messaging.port.MessageOutboxRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, MessageOutboxMapper.class, MessageConsumeLogMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
@EnableConfigurationProperties(MessagingProperties.class)
public class MessagingPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(MessageOutboxMapper.class)
    public static MapperScannerConfigurer messageOutboxMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(MessageOutboxMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(MessageConsumeLogMapper.class)
    public static MapperScannerConfigurer messageConsumeLogMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(MessageConsumeLogMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock messagingPersistenceClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(MessageOutboxRepository.class)
    public MessageOutboxRepository messageOutboxRepository(MessageOutboxMapper mapper, Clock clock) {
        return new MybatisPlusMessageOutboxRepository(mapper, clock);
    }

    @Bean
    @ConditionalOnMissingBean(MessageConsumeLogRepository.class)
    public MessageConsumeLogRepository messageConsumeLogRepository(
            MessageConsumeLogMapper mapper,
            Clock clock,
            MessagingProperties properties
    ) {
        return new MybatisPlusMessageConsumeLogRepository(mapper, clock, properties.consumer().processingLease());
    }

    @Bean
    @ConditionalOnMissingBean(name = "messagingOutboxRetentionContributor")
    public MessagingOutboxRetentionContributor messagingOutboxRetentionContributor(MessageOutboxMapper mapper) {
        return new MessagingOutboxRetentionContributor(mapper, false, io.saasforge.security.ExecutionScope.APP);
    }

    @Bean
    @ConditionalOnMissingBean(name = "messagingOutboxFailedRetentionContributor")
    public MessagingOutboxRetentionContributor messagingOutboxFailedRetentionContributor(MessageOutboxMapper mapper) {
        return new MessagingOutboxRetentionContributor(mapper, true, io.saasforge.security.ExecutionScope.APP);
    }

    @Bean
    @ConditionalOnMissingBean(name = "messagingConsumeRetentionContributor")
    public MessagingConsumeRetentionContributor messagingConsumeRetentionContributor(MessageConsumeLogMapper mapper) {
        return new MessagingConsumeRetentionContributor(mapper, false, io.saasforge.security.ExecutionScope.APP);
    }

    @Bean
    @ConditionalOnMissingBean(name = "messagingConsumeFailedRetentionContributor")
    public MessagingConsumeRetentionContributor messagingConsumeFailedRetentionContributor(MessageConsumeLogMapper mapper) {
        return new MessagingConsumeRetentionContributor(mapper, true, io.saasforge.security.ExecutionScope.APP);
    }
    @Bean
    @ConditionalOnMissingBean(name = "messagingOutboxPlatformRetentionContributor")
    public MessagingOutboxRetentionContributor messagingOutboxPlatformRetentionContributor(MessageOutboxMapper mapper) {
        return new MessagingOutboxRetentionContributor(mapper, false, io.saasforge.security.ExecutionScope.PLATFORM);
    }

    @Bean
    @ConditionalOnMissingBean(name = "messagingOutboxFailedPlatformRetentionContributor")
    public MessagingOutboxRetentionContributor messagingOutboxFailedPlatformRetentionContributor(MessageOutboxMapper mapper) {
        return new MessagingOutboxRetentionContributor(mapper, true, io.saasforge.security.ExecutionScope.PLATFORM);
    }

    @Bean
    @ConditionalOnMissingBean(name = "messagingConsumePlatformRetentionContributor")
    public MessagingConsumeRetentionContributor messagingConsumePlatformRetentionContributor(MessageConsumeLogMapper mapper) {
        return new MessagingConsumeRetentionContributor(mapper, false, io.saasforge.security.ExecutionScope.PLATFORM);
    }

    @Bean
    @ConditionalOnMissingBean(name = "messagingConsumeFailedPlatformRetentionContributor")
    public MessagingConsumeRetentionContributor messagingConsumeFailedPlatformRetentionContributor(MessageConsumeLogMapper mapper) {
        return new MessagingConsumeRetentionContributor(mapper, true, io.saasforge.security.ExecutionScope.PLATFORM);
    }

}
