package io.saasforge.ai.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationAttemptMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationDebugSnapshotMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationMapper;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisPlusAiInvocationDebugRepository;
import io.saasforge.ai.adapter.persistence.mybatis.AiPromptTemplateMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiUseCaseMapper;
import io.saasforge.ai.adapter.retention.AiAsyncJobRetentionGuard;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.application.AiInvocationQueryService;
import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiPersistenceAutoConfigurationTest {

    private static final String[] VALID_AI_PROPERTIES = {
            "saasforge.ai.enabled=true",
            "saasforge.ai.provider=test-ai",
            "saasforge.ai.protocol=openai-compatible",
            "saasforge.ai.openai-compatible.base-url=https://ai.test/v1",
            "saasforge.ai.openai-compatible.provider-id=1",
            "saasforge.ai.model-profiles.structured-default.model=qwen",
            "saasforge.ai.model-profiles.structured-default.max-input-tokens=16000",
            "saasforge.ai.model-profiles.structured-default.max-output-tokens=2000"
    };

    @Test void nativeRuntimeRepositoryUsesTheRegisteredSharedCacheGateway() {
        var policyChecks = new java.util.concurrent.atomic.AtomicInteger();
        persistenceContext()
                .withConfiguration(AutoConfigurations.of(io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration.class, AiCacheAutoConfiguration.class))
                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .withBean(io.saasforge.cache.core.CachePolicyResolver.class, () -> (code, scope) -> {
                    policyChecks.incrementAndGet();
                    return new io.saasforge.cache.core.ResolvedCachePolicy(io.saasforge.cache.core.CachePolicy.off(), "test");
                })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(io.saasforge.cache.core.CacheSceneRegistry.class).require("ai-prompt-content").defaultPolicy().mode())
                            .isEqualTo(io.saasforge.cache.core.CacheMode.LOCAL);
                    assertThat(context.getBean(io.saasforge.ai.port.AiPromptTemplateRepository.class).findEffectiveActive(1L, 2L, "generic", 1)).isEmpty();
                    assertThat(policyChecks).hasValue(1);
                });
    }

    @Test
    void assemblesWithoutCentralAuditWriter() {
        persistenceContextWithoutAudit().run(context -> assertThat(context).hasNotFailed().hasSingleBean(AiInvocationRepository.class));
    }

    @Test
    void registersUseCaseRepositoryFromItsMapperScanner() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(AiPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, AiPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(AiUseCaseRepository.class, () -> mock(AiUseCaseRepository.class))
                .withBean(AiPromptTemplateRepository.class, () -> mock(AiPromptTemplateRepository.class))
                .withBean(AiInvocationRepository.class, () -> mock(AiInvocationRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(MapperScannerConfigurer.class);
                });
    }

    @Test
    void registersUseCaseManagementWithoutEnablingAiRuntime() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(AiPersistenceAutoConfiguration.class))
                .withPropertyValues(
                        "saasforge.ai.enabled=false",
                        "saasforge.ai.model-profiles.structured-default.max-input-tokens=16000",
                        "saasforge.ai.model-profiles.structured-default.max-output-tokens=2000"
                )
                .withBean(SqlSessionFactory.class, AiPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper.class, () -> mock(io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper.class))
                .withBean(AiUseCaseMapper.class, () -> mock(AiUseCaseMapper.class))
                .withBean(AiPromptTemplateMapper.class, () -> mock(AiPromptTemplateMapper.class))
                .withBean(AiInvocationMapper.class, () -> mock(AiInvocationMapper.class))
                .withBean(AiInvocationDebugSnapshotMapper.class, () -> mock(AiInvocationDebugSnapshotMapper.class))
                .withBean(AiInvocationAttemptMapper.class, () -> mock(AiInvocationAttemptMapper.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))

                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AiUseCaseManagementApplicationService.class);
                    assertThat(context).hasSingleBean(AiModelProfileRegistry.class);
                    assertThat(context).hasSingleBean(io.saasforge.ai.application.AiGatewayModelSyncService.class);
                    assertThat(context).hasSingleBean(AiInvocationQueryService.class);
                    assertThat(context).doesNotHaveBean(AiInvocationLifecycleService.class);
                    assertThat(context).doesNotHaveBean(AiInvocationPayloadCodec.class);
                    assertThat(context.getBean(AiModelProfileRegistry.class).listAvailable(1L)).isEmpty();
                });
    }

    @Test
    void registersCodecRetentionLifecycleAndQueryWhenAiEnabled() {
        persistenceContext()
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AiInvocationPayloadCodec.class);
                    assertThat(context).hasSingleBean(AiInvocationRetentionPolicy.class);
                    assertThat(context.getBean(AiInvocationRetentionPolicy.class).governedResponseRetention())
                            .isEqualTo(Duration.ofDays(30));
                    assertThat(context).hasSingleBean(AiInvocationLifecycleService.class);
                    assertThat(context).hasSingleBean(AiInvocationQueryService.class);
                });
    }

    @Test
    void registersPersistentDebugRepositoryWhenBothDebugMappersExist() {
        persistenceContext()
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AiInvocationDebugRepository.class);
                    assertThat(context.getBean(AiInvocationDebugRepository.class))
                            .isInstanceOf(MybatisPlusAiInvocationDebugRepository.class);
                    assertThat(ReflectionTestUtils.getField(
                            context.getBean(AiInvocationLifecycleService.class), "debugRepository"))
                            .isSameAs(context.getBean(AiInvocationDebugRepository.class));
                    assertThat(ReflectionTestUtils.getField(
                            context.getBean(AiInvocationQueryService.class), "debugRepository"))
                            .isSameAs(context.getBean(AiInvocationDebugRepository.class));
                });
    }

    @Test
    void missingSnapshotMapperRejectsPersistenceAssembly() {
        persistenceContextWithoutDebugMappers()
                .withBean(AiInvocationAttemptMapper.class, () -> mock(AiInvocationAttemptMapper.class))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("AiInvocationDebugSnapshotMapper");
                });
    }

    @Test
    void missingAttemptMapperRejectsPersistenceAssembly() {
        persistenceContextWithoutDebugMappers()
                .withBean(AiInvocationDebugSnapshotMapper.class, () -> mock(AiInvocationDebugSnapshotMapper.class))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("AiInvocationAttemptMapper");
                });
    }

    @Test
    void invalidGovernedResponseRetentionFailsClosedWhenAiEnabled() {
        persistenceContext()
                .withPropertyValues("saasforge.ai.governed-response-retention=0s")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasMessageContaining("AI governedResponseRetention must be positive"));
    }

    @Test
    void customPayloadCodecOverrideIsInjectedIntoLifecycleService() {
        AiInvocationPayloadCodec customCodec = mock(AiInvocationPayloadCodec.class);

        persistenceContext()
                .withBean(AiInvocationPayloadCodec.class, () -> customCodec)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(AiInvocationPayloadCodec.class)).isSameAs(customCodec);
                    assertThat(ReflectionTestUtils.getField(
                            context.getBean(AiInvocationLifecycleService.class),
                            "payloadCodec"
                    )).isSameAs(customCodec);
                });
    }

    @Test
    void registersInvocationRepositoryWithCentralAuditWriter() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(AiPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, AiPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))

                .withBean(AppContextResolver.class, AiPersistenceAutoConfigurationTest::appContextResolver)
                .withBean(io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper.class, () -> mock(io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper.class))
                .withBean(AiUseCaseMapper.class, () -> mock(AiUseCaseMapper.class))
                .withBean(AiPromptTemplateMapper.class, () -> mock(AiPromptTemplateMapper.class))
                .withBean(AiInvocationMapper.class, () -> mock(AiInvocationMapper.class))
                .withBean(AiInvocationDebugSnapshotMapper.class, () -> mock(AiInvocationDebugSnapshotMapper.class))
                .withBean(AiInvocationAttemptMapper.class, () -> mock(AiInvocationAttemptMapper.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(AiInvocationRepository.class);
                    assertThat(context).doesNotHaveBean(RetentionCleanupContributor.class);
                    assertThat(context).hasSingleBean(AiAsyncJobRetentionGuard.class);
                });
    }

    @Test
    void assemblesInvocationRepositoryWithEventRuntimeAndCentralAuditWriter() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(
                        EventRuntimeAutoConfiguration.class,
                        AiPersistenceAutoConfiguration.class
                ))

                .withBean(SqlSessionFactory.class, AiPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(AppContextResolver.class, AiPersistenceAutoConfigurationTest::appContextResolver)
                .withBean(io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper.class, () -> mock(io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper.class))
                .withBean(AiUseCaseMapper.class, () -> mock(AiUseCaseMapper.class))
                .withBean(AiPromptTemplateMapper.class, () -> mock(AiPromptTemplateMapper.class))
                .withBean(AiInvocationMapper.class, () -> mock(AiInvocationMapper.class))
                .withBean(AiInvocationDebugSnapshotMapper.class, () -> mock(AiInvocationDebugSnapshotMapper.class))
                .withBean(AiInvocationAttemptMapper.class, () -> mock(AiInvocationAttemptMapper.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(EventPublisher.class);
                    assertThat(context).hasSingleBean(AiInvocationRepository.class);
                });
    }

    private static ApplicationContextRunner persistenceContextWithoutAudit() {
        return persistenceContextWithoutDebugMappersWithoutAudit()
                .withBean(AiInvocationDebugSnapshotMapper.class, () -> mock(AiInvocationDebugSnapshotMapper.class))
                .withBean(AiInvocationAttemptMapper.class, () -> mock(AiInvocationAttemptMapper.class));
    }

    private static ApplicationContextRunner persistenceContext() {
        return persistenceContextWithoutAudit().withBean(EventPublisher.class, () -> mock(EventPublisher.class));
    }

    private static ApplicationContextRunner persistenceContextWithoutDebugMappers() {
        return persistenceContextWithoutDebugMappersWithoutAudit()
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class));
    }

    private static ApplicationContextRunner persistenceContextWithoutDebugMappersWithoutAudit() {
        return new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(AiPersistenceAutoConfiguration.class))
                .withPropertyValues(VALID_AI_PROPERTIES)
                .withBean(SqlSessionFactory.class, AiPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper.class, () -> mock(io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper.class))
                .withBean(AiUseCaseMapper.class, () -> mock(AiUseCaseMapper.class))
                .withBean(AiPromptTemplateMapper.class, () -> mock(AiPromptTemplateMapper.class))
                .withBean(AiInvocationMapper.class, () -> mock(AiInvocationMapper.class))
                .withBean(ObjectMapper.class, ObjectMapper::new);
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment(
                "test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource("org.postgresql.Driver", "jdbc:postgresql://localhost/not-used", "test", "test")
        ));
        return new SqlSessionFactoryBuilder().build(configuration);
    }

    private static AppContextResolver appContextResolver() {
        return appId -> new AppContext(appId, "app-" + appId, "App " + appId, 0L);
    }
}
