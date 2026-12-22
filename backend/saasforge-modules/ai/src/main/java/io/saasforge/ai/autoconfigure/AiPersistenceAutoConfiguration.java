package io.saasforge.ai.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.config.CatalogAiModelProfileRegistry;
import io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisAiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.application.AiModelCatalogApplicationService;
import io.saasforge.ai.application.AiGatewayModelSyncService;
import io.saasforge.ai.application.AiModelCatalogException;
import io.saasforge.ai.port.AiGatewayModelSource;
import io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec;
import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationEntityConverter;
import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationAttemptMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationDebugSnapshotMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiPromptTemplateMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiUseCaseMapper;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisPlusAiInvocationRepository;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisPlusAiInvocationDebugRepository;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisPlusAiPromptTemplateRepository;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisPlusAiUseCaseRepository;
import io.saasforge.ai.adapter.retention.AiAsyncJobRetentionGuard;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.application.AiInvocationDebugSnapshotFactory;
import io.saasforge.ai.application.AiInvocationQueryService;
import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;

@AutoConfiguration(after = EventRuntimeAutoConfiguration.class)
@EnableConfigurationProperties(AiProperties.class)
@ConditionalOnClass({
        SqlSessionFactory.class,
        AiUseCaseMapper.class,
        AiPromptTemplateMapper.class,
        AiInvocationMapper.class,
        AiInvocationAttemptMapper.class,
        AiInvocationDebugSnapshotMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class AiPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean({
            AiUseCaseMapper.class,
            AiPromptTemplateMapper.class,
            AiInvocationMapper.class,
            AiInvocationAttemptMapper.class,
            AiInvocationDebugSnapshotMapper.class
    })
    public static MapperScannerConfigurer aiMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(AiUseCaseMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.ai", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean
    AiInvocationRetentionPolicy aiInvocationRetentionPolicy(AiProperties properties) {
        properties.validate();
        return new AiInvocationRetentionPolicy(properties.getGovernedResponseRetention());
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.ai", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean
    AiInvocationPayloadCodec aiInvocationPayloadCodec(
            AiProperties properties,
            ObjectMapper objectMapper
    ) {
        properties.validate();
        return new JsonAiInvocationPayloadCodec(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    AiUseCaseRepository aiUseCaseRepository(AiUseCaseMapper mapper) {
        return new MybatisPlusAiUseCaseRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    AiPromptTemplateRepository aiPromptTemplateRepository(AiPromptTemplateMapper mapper,
            ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> cache) {
        return new MybatisPlusAiPromptTemplateRepository(mapper, new io.saasforge.ai.adapter.persistence.mybatis.AiPromptTemplateEntityConverter(), cache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    AiModelProfileRegistry aiModelProfileRegistry(AiProperties properties, AiModelProfileCatalogRepository repository) {
        return new CatalogAiModelProfileRegistry(repository, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    AiModelProfileCatalogRepository aiModelProfileCatalogRepository(AiModelProfileMapper mapper) {
        return new MybatisAiModelProfileCatalogRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    AiModelCatalogApplicationService aiModelCatalogApplicationService(AiModelProfileCatalogRepository repository,
            AiProperties properties, ObjectProvider<Clock> clock) {
        return new AiModelCatalogApplicationService(repository, properties, clock.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean
    AiGatewayModelSyncService aiGatewayModelSyncService(AiModelCatalogApplicationService catalog,
            ObjectProvider<AiGatewayModelSource> gateway) {
        return new AiGatewayModelSyncService(catalog, context -> {
            var source = gateway.getIfAvailable();
            if (source == null) throw AiModelCatalogException.gatewayUnavailable();
            return source.readCatalog(context);
        });
    }

    @Bean
    @ConditionalOnMissingBean
    AiUseCaseManagementApplicationService aiUseCaseManagementApplicationService(
            AiUseCaseRepository useCases,
            AiPromptTemplateRepository templates,
            AiModelProfileRegistry modelProfiles,
            ObjectProvider<ObjectMapper> objectMapper
    ) {
        return new AiUseCaseManagementApplicationService(
                useCases,
                templates,
                modelProfiles,
                objectMapper.getIfAvailable(),
                Clock.systemUTC()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    AiInvocationRepository aiInvocationRepository(
            AiInvocationMapper invocationMapper,
            ObjectMapper objectMapper
    ) {
        return new MybatisPlusAiInvocationRepository(
                invocationMapper,
                new AiInvocationEntityConverter(objectMapper)
        );
    }

    @Bean
    @ConditionalOnMissingBean
    AiInvocationDebugRepository aiInvocationDebugRepository(
            AiInvocationDebugSnapshotMapper snapshotMapper,
            AiInvocationAttemptMapper attemptMapper
    ) {
        return new MybatisPlusAiInvocationDebugRepository(snapshotMapper, attemptMapper);
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.ai", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean
    AiInvocationLifecycleService aiInvocationLifecycleService(
            AiInvocationRepository invocations,
            AiInvocationDebugRepository debugRepository,
            AiInvocationPayloadCodec payloadCodec,
            AiInvocationRetentionPolicy retentionPolicy,
            ObjectMapper objectMapper
    ) {
        return new AiInvocationLifecycleService(
                invocations,
                payloadCodec,
                retentionPolicy,
                Clock.systemUTC(),
                debugRepository,
                new AiInvocationDebugSnapshotFactory(objectMapper, payloadCodec)
        );
    }

    @Bean
    @ConditionalOnBean(ObjectMapper.class)
    @ConditionalOnMissingBean
    AiInvocationQueryService aiInvocationQueryService(
            AiInvocationRepository repository,
            AiInvocationDebugRepository debugRepository,
            ObjectProvider<AiInvocationPayloadCodec> payloadCodec,
            ObjectMapper objectMapper
    ) {
        return new AiInvocationQueryService(
                repository,
                payloadCodec.getIfAvailable(),
                objectMapper,
                Clock.systemUTC(),
                debugRepository
        );
    }

    @Bean
    @ConditionalOnMissingBean
    AiAsyncJobRetentionGuard aiAsyncJobRetentionGuard(AiInvocationMapper mapper) {
        return new AiAsyncJobRetentionGuard(mapper);
    }
}
