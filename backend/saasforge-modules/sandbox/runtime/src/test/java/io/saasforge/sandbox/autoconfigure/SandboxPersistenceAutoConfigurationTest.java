package io.saasforge.sandbox.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProviderRouteMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxTemplateMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxEventMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxInstanceMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxOperationMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxOperationResultMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxPortLeaseMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxProcessMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxProviderInboxMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxRetentionStore;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxSnapshotMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxWorkspaceArtifactMapper;
import io.saasforge.sandbox.adapter.retention.SandboxRetentionContributor;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProfileRepository;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.port.SandboxPortTargetCodec;
import io.saasforge.sandbox.port.SandboxTemplateRepository;
import io.saasforge.sandbox.provider.SandboxProviderCredentialDeriver;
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
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class SandboxPersistenceAutoConfigurationTest {

    @Test
    void productionSessionProtectionEncryptsCredentialsAndBindsTheRuntimeIdentity() {
        persistenceContext().withPropertyValues("saasforge.sandbox.enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            var protector = context.getBean(SandboxProviderSessionProtector.class);
            var scope = new SandboxRuntimeScope(11L, 21L);
            String digest = "sha256:" + "a".repeat(64);
            byte[] secret = "{\"instanceId\":\"ordinary-instance\",\"token\":\"provider-session-secret\"}".getBytes(StandardCharsets.UTF_8);
            try (var material = new SandboxProviderSessionMaterial("session-v1", secret, io.saasforge.sandbox.provider.SandboxContentDigests.sha256(secret), java.util.Set.of("token"))) {
                var protectedSession = protector.protect(scope, 31L, digest, 7, material);
                assertThat(protectedSession.payload()).doesNotContain("provider-session-secret")
                        .doesNotContain(Base64.getEncoder().encodeToString(secret)).contains("ordinary-instance");
                protector.use(scope, 31L, digest, 7, protectedSession,
                        decrypted -> {
                            String plaintext = decrypted.use(bytes -> new String(bytes, StandardCharsets.UTF_8));
                            assertThat(plaintext).isEqualTo(new String(secret, StandardCharsets.UTF_8));
                        });
                assertThatThrownBy(() -> protector.use(new SandboxRuntimeScope(12L, 21L), 31L,
                        digest, 7, protectedSession, ignored -> { })).isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> protector.use(new SandboxRuntimeScope(11L, 22L), 31L,
                        digest, 7, protectedSession, ignored -> { })).isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> protector.use(scope, 32L, digest, 7, protectedSession,
                        ignored -> { })).isInstanceOf(IllegalArgumentException.class);
            }
        });
    }

    @Test
    void registersMapperScannerAndProtectorBeansWhenPersistenceIsAvailable() {
        persistenceContext()
                .withPropertyValues("saasforge.sandbox.enabled=true")
                .withBean(SandboxTemplateRepository.class, () -> mock(SandboxTemplateRepository.class))
                .withBean(SandboxProfileRepository.class, () -> mock(SandboxProfileRepository.class))
                .withBean(SandboxProviderRouteRepository.class, () -> mock(SandboxProviderRouteRepository.class))
                .withBean(SandboxInstanceRepository.class, () -> mock(SandboxInstanceRepository.class))
                .withBean(SandboxOperationRepository.class, () -> mock(SandboxOperationRepository.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(MapperScannerConfigurer.class)
                        .hasSingleBean(SandboxProviderBindingProtector.class)
                        .hasSingleBean(SandboxProviderCredentialDeriver.class)
                        .hasSingleBean(SandboxProviderSessionProtector.class)
                        .hasSingleBean(SandboxPortTargetCodec.class));
    }

    @Test
    void doesNotRequireCredentialKeysWhenSandboxIsDisabled() {
        persistenceContextWithoutSandboxKeys()
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(MapperScannerConfigurer.class)
                        .doesNotHaveBean(SandboxProviderBindingProtector.class)
                        .doesNotHaveBean(SandboxProviderCredentialDeriver.class)
                        .doesNotHaveBean(SandboxProviderSessionProtector.class)
                        .doesNotHaveBean(SandboxPortTargetCodec.class));
    }

    @Test
    void registersCoreRepositoriesWhenMappersAreProvided() {
        persistenceContext()
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(SandboxTemplateRepository.class)
                        .hasSingleBean(SandboxProfileRepository.class)
                        .hasSingleBean(SandboxProviderRouteRepository.class)
                        .hasSingleBean(SandboxConfigurationRepository.class)
                        .hasSingleBean(SandboxInstanceRepository.class)
                        .hasSingleBean(SandboxOperationRepository.class)
                        .hasSingleBean(MybatisSandboxRetentionStore.class)
                        .hasSingleBean(SandboxRetentionContributor.class));
    }

    private static ApplicationContextRunner persistenceContext() {
        return persistenceContextWithoutSandboxKeys()
                .withPropertyValues(
                        "saasforge.sandbox.credentials.active-key-version=v1",
                        "saasforge.sandbox.credentials.keys-by-version.v1=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
                );
    }

    private static ApplicationContextRunner persistenceContextWithoutSandboxKeys() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SandboxPersistenceAutoConfiguration.class, io.saasforge.usage.autoconfigure.UsageAutoConfiguration.class))
                .withBean(DataSource.class, SandboxPersistenceAutoConfigurationTest::dataSource)
                .withBean(SqlSessionFactory.class, SandboxPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(PlatformTransactionManager.class,
                        () -> new DataSourceTransactionManager(dataSource()))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(SandboxTemplateMapper.class, () -> mock(SandboxTemplateMapper.class))
                .withBean(SandboxProfileMapper.class, () -> mock(SandboxProfileMapper.class))
                .withBean(SandboxProviderRouteMapper.class, () -> mock(SandboxProviderRouteMapper.class))
                .withBean(SandboxInstanceMapper.class, () -> mock(SandboxInstanceMapper.class))
                .withBean(SandboxProcessMapper.class, () -> mock(SandboxProcessMapper.class))
                .withBean(SandboxOperationMapper.class, () -> mock(SandboxOperationMapper.class))
                .withBean(SandboxOperationResultMapper.class, () -> mock(SandboxOperationResultMapper.class))
                .withBean(SandboxEventMapper.class, () -> mock(SandboxEventMapper.class))
                .withBean(SandboxProviderInboxMapper.class, () -> mock(SandboxProviderInboxMapper.class))
                .withBean(SandboxWorkspaceArtifactMapper.class, () -> mock(SandboxWorkspaceArtifactMapper.class))
                .withBean(SandboxPortLeaseMapper.class, () -> mock(SandboxPortLeaseMapper.class))
                .withBean(SandboxSnapshotMapper.class, () -> mock(SandboxSnapshotMapper.class))
                .withBean(org.springframework.jdbc.core.JdbcTemplate.class, () -> new org.springframework.jdbc.core.JdbcTemplate(dataSource()));
    }

    private static DataSource dataSource() {
        return new UnpooledDataSource("org.postgresql.Driver", "jdbc:postgresql://localhost/not-used", "test", "test");
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment(
                "test",
                new JdbcTransactionFactory(),
                dataSource()
        ));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
