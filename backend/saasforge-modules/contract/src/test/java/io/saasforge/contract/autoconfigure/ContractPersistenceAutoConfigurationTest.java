package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractSealProfileMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractInstanceMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractSignerProfileMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractSigningAuthorizationMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractSigningEntityMapper;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class ContractPersistenceAutoConfigurationTest {

    @Test void nativeRuntimeRepositoryUsesTheRegisteredSharedCacheGateway() {
        var policyChecks = new java.util.concurrent.atomic.AtomicInteger();
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractPersistenceAutoConfiguration.class))
                .withBean(io.saasforge.security.AppContextResolver.class, () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withBean(SqlSessionFactory.class, ContractPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withConfiguration(AutoConfigurations.of(io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration.class, ContractContentCacheAutoConfiguration.class))
                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .withBean(io.saasforge.contract.adapter.persistence.mybatis.ContractTemplateVersionMapper.class, () -> org.mockito.Mockito.mock(io.saasforge.contract.adapter.persistence.mybatis.ContractTemplateVersionMapper.class))
                .withBean(io.saasforge.cache.core.CachePolicyResolver.class, () -> (code, scope) -> {
                    policyChecks.incrementAndGet();
                    return new io.saasforge.cache.core.ResolvedCachePolicy(io.saasforge.cache.core.CachePolicy.off(), "test");
                })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(io.saasforge.cache.core.CacheSceneRegistry.class).require("metadata-contract-template-content").defaultPolicy().mode())
                            .isEqualTo(io.saasforge.cache.core.CacheMode.LOCAL);
                    assertThat(context.getBean(io.saasforge.contract.port.ContractTemplateVersionRepository.class).findById(1L, 3L)).isEmpty();
                    assertThat(policyChecks).hasValue(1);
                });
    }

    @Test
    void scansOnlyContractMappersAndRegistersAllIdentityRepositories() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(ContractPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, ContractPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(ContractSigningEntityMapper.class);
                    assertThat(context).hasSingleBean(ContractSignerProfileMapper.class);
                    assertThat(context).hasSingleBean(ContractSigningAuthorizationMapper.class);
                    assertThat(context).hasSingleBean(ContractSealProfileMapper.class);
                    assertThat(context).hasSingleBean(ContractInstanceMapper.class);
                    assertThat(context).hasSingleBean(ContractSigningEntityRepository.class);
                    assertThat(context).hasSingleBean(ContractSignerProfileRepository.class);
                    assertThat(context).hasSingleBean(ContractSigningAuthorizationRepository.class);
                    assertThat(context).hasSingleBean(ContractSealProfileRepository.class);
                    assertThat(context).hasSingleBean(ContractTemplateRepository.class);
                    assertThat(context).hasSingleBean(ContractTemplateVersionRepository.class);
                    assertThat(context).hasSingleBean(ContractTemplateOptionRepository.class);
                    assertThat(context).hasSingleBean(ContractInstanceRepository.class);
                });
    }

    @Test
    void doesNotRegisterPersistenceBeansWithoutSqlSessionFactory() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(ContractPersistenceAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).doesNotHaveBean(ContractSigningEntityMapper.class);
                    assertThat(context).doesNotHaveBean(ContractSigningEntityRepository.class);
                });
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration(new Environment(
                "test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource()
        ));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
