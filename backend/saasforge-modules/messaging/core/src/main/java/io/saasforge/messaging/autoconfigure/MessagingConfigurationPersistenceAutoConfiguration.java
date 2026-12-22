package io.saasforge.messaging.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingConnectionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingConnectionRevisionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingBindingMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingBindingRevisionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingSubscriptionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingSubscriptionRevisionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingConfigurationActionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingConnectionRepository;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingBindingRepository;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingSubscriptionRepository;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingConfigurationActionWriter;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.messaging.port.config.MessagingConfigurationActionWriter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnBean(SqlSessionFactory.class)
public class MessagingConfigurationPersistenceAutoConfiguration {
    @Bean
    public static MapperScannerConfigurer messagingConfigurationMapperScannerConfigurer() {
        var scanner = new MapperScannerConfigurer();
        scanner.setBasePackage(MessagingConnectionMapper.class.getPackageName());
        scanner.setAnnotationClass(Mapper.class);
        return scanner;
    }
    @Bean
    @ConditionalOnMissingBean(MessagingConnectionRepository.class)
    public MessagingConnectionRepository messagingConnectionRepository(MessagingConnectionMapper heads, MessagingConnectionRevisionMapper revisions, MessagingConfigurationActionMapper actions) {
        return new MybatisPlusMessagingConnectionRepository(heads,revisions,actions);
    }
    @Bean
    @ConditionalOnMissingBean(MessagingBindingRepository.class)
    public MessagingBindingRepository messagingBindingRepository(MessagingBindingMapper heads, MessagingBindingRevisionMapper revisions, MessagingConfigurationActionMapper actions) {
        return new MybatisPlusMessagingBindingRepository(heads,revisions,actions);
    }
    @Bean
    @ConditionalOnMissingBean(MessagingSubscriptionRepository.class)
    public MessagingSubscriptionRepository messagingSubscriptionRepository(MessagingSubscriptionMapper heads, MessagingSubscriptionRevisionMapper revisions) {
        return new MybatisPlusMessagingSubscriptionRepository(heads,revisions);
    }
    @Bean
    @ConditionalOnMissingBean(MessagingConfigurationActionWriter.class)
    public MessagingConfigurationActionWriter messagingConfigurationActionWriter(MessagingConfigurationActionMapper mapper) {
        return new MybatisPlusMessagingConfigurationActionWriter(mapper);
    }
    @Bean
    @ConditionalOnMissingBean(io.saasforge.messaging.port.config.MessagingSubscriptionRuntimeRepository.class)
    public io.saasforge.messaging.port.config.MessagingSubscriptionRuntimeRepository messagingSubscriptionRuntimeRepository(
            MessagingSubscriptionMapper mapper,MessagingSubscriptionRepository subscriptions) {
        return new io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingSubscriptionRuntimeRepository(mapper,subscriptions);
    }
    @Bean
    @ConditionalOnMissingBean(io.saasforge.messaging.port.config.MessagingSubscriptionObservationRepository.class)
    public io.saasforge.messaging.port.config.MessagingSubscriptionObservationRepository messagingSubscriptionObservationRepository(
            io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingSubscriptionObservationMapper mapper,MessagingSubscriptionRepository subscriptions) {
        return new io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingSubscriptionObservationRepository(mapper,subscriptions);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.messaging.port.config.MessagingConfigurationReadRepository.class)
    public io.saasforge.messaging.port.config.MessagingConfigurationReadRepository messagingConfigurationReadRepository(
            MessagingConfigurationActionMapper actions,io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingSubscriptionObservationMapper observations,
            io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingConfigurationReferenceMapper references) {
        return new io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingConfigurationReadRepository(actions,observations,references);
    }
    @Bean
    @ConditionalOnMissingBean(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.class)
    public io.saasforge.messaging.port.config.MessagingBindingUseCatalog messagingBindingUseCatalog(
            io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingBindingUseMapper mapper, MessagingBindingRepository bindings) {
        return new io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingBindingUseCatalog(mapper, bindings);
    }

}
