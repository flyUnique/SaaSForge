package io.saasforge.dataexchange.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.adapter.datasource.CurrentApplicationPostgresConnectionProperties;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcConnectionPropertiesResolver;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDataSourceConnectionFactory;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceConfigurationRevisionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.ExchangeInstallationCandidateMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.ExportAcceptanceMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceTenantGrantMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceVersionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionBindingMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateVersionMapper;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeSecretCipher;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.query.ExchangeQueryPreviewService;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.event.publisher.EventPublisher;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

class DataExchangeDataSourceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(DataExchangeDataSourceAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void defaultFoundationSupportsEmptySecretsAndRequiresRepositoryForConnections() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(DataExchangeProperties.class);
            assertThat(context).doesNotHaveBean(ExchangeSecretCipher.class);
            assertThat(context).doesNotHaveBean(JdbcDataSourceConnectionFactory.class);
            assertThat(context).hasSingleBean(ExchangeDataSourceConnectionTester.class);
        });
    }

    @Test
    void createsRuntimeWithRepositoryWithoutASeparateKeyring() {
        contextRunner
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withPropertyValues(
                        "saasforge.data-exchange.sources.reporting-hk.host=localhost",
                        "saasforge.data-exchange.sources.reporting-hk.port=5432",
                        "saasforge.data-exchange.sources.reporting-hk.database=reporting",
                        "saasforge.data-exchange.sources.reporting-hk.ssl-mode=DISABLE",
                        "saasforge.data-exchange.sources.reporting-hk.username=test-user",
                        "saasforge.data-exchange.sources.reporting-hk.password=test-password"
                )
                .run(context -> {
                    assertThat(context).doesNotHaveBean(ExchangeSecretCipher.class);
                    assertThat(context).hasSingleBean(JdbcConnectionPropertiesResolver.class);
                    assertThat(context).hasSingleBean(JdbcDataSourceConnectionFactory.class);
                    assertThat(context).hasSingleBean(ExchangeDataSourceConnectionTester.class);
                    String rendered = context.getBean(DataExchangeProperties.class).toString();
                    assertFalse(rendered.contains("test-user"));
                    assertFalse(rendered.contains("test-password"));
                });
    }

    @Test
    void configuredExternalPasswordCannotBeReadByTheRuntimeResolver() {
        contextRunner.withPropertyValues(
                "saasforge.data-exchange.sources.reporting.host=localhost",
                "saasforge.data-exchange.sources.reporting.port=5432",
                "saasforge.data-exchange.sources.reporting.database=reporting",
                "saasforge.data-exchange.sources.reporting.ssl-mode=DISABLE",
                "saasforge.data-exchange.sources.reporting.username=old-reader",
                "saasforge.data-exchange.sources.reporting.password=old-test-password"
        ).run(context -> {
            var version = io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion.draft(
                    3L, 2L, 1, io.saasforge.dataexchange.domain.common.ExchangeConfigSource.ONLINE,
                    "POSTGRESQL", io.saasforge.dataexchange.domain.datasource.CredentialMode.CONFIG_REF,
                    "saasforge.data-exchange.sources.reporting", "{}", "{}",
                    io.saasforge.dataexchange.domain.datasource.TenantIsolationMode.DATABASE_POLICY,
                    4L, java.time.Instant.EPOCH);
            var secretContext = new io.saasforge.dataexchange.application.port.SecretContext(2L, 3L,
                    io.saasforge.metadata.MetadataOwner.tenant(1L, 5L));
            var resolver = context.getBean(JdbcConnectionPropertiesResolver.class);
            assertThatThrownBy(() -> resolver.resolve(version, secretContext))
                    .hasMessage("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
        });
    }

    @Test
    void createsCurrentApplicationDataSourceFallbackFromSpringDataSourceProperties() {
        contextRunner
                .withBean(DataSource.class, () -> mock(DataSource.class))
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withBean(DataSourceProperties.class, () -> {
                    DataSourceProperties dataSource = new DataSourceProperties();
                    dataSource.setUrl("jdbc:postgresql://localhost:5432/saasforge");
                    dataSource.setUsername("service-user");
                    dataSource.setPassword("service-password");
                    return dataSource;
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(CurrentApplicationPostgresConnectionProperties.class);
                    assertThat(context).hasSingleBean(JdbcConnectionPropertiesResolver.class);
                    assertThat(context).hasSingleBean(JdbcDataSourceConnectionFactory.class);
                    assertThat(context).hasSingleBean(ExchangeDataSourceConnectionTester.class);
                });
    }

    @Test
    void dataSourcePropertiesAloneDoNotCreateAConnectionAdapter() {
        contextRunner.withBean(DataSourceProperties.class, DataSourceProperties::new)
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(CurrentApplicationPostgresConnectionProperties.class));
    }

    @Test
    void dataSourceConnectionFactoryCanSeeRepositoryFromPersistenceAutoConfiguration() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        DataExchangeDataSourceAutoConfiguration.class,
                        DataExchangePersistenceAutoConfiguration.class
                ))
                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(DataSourceMapper.class, () -> mock(DataSourceMapper.class))
                .withBean(ExchangeInstallationCandidateMapper.class, () -> mock(ExchangeInstallationCandidateMapper.class))
                .withBean(ExportAcceptanceMapper.class, () -> mock(ExportAcceptanceMapper.class))
                .withBean(DataSourceVersionMapper.class, () -> mock(DataSourceVersionMapper.class))
                .withBean(DataSourceTenantGrantMapper.class,
                        () -> mock(DataSourceTenantGrantMapper.class))
                .withBean(DataSourceConfigurationRevisionMapper.class,
                        () -> mock(DataSourceConfigurationRevisionMapper.class))
                .withBean(QueryMapper.class, () -> mock(QueryMapper.class))
                .withBean(QueryVersionMapper.class, () -> mock(QueryVersionMapper.class))
                .withBean(QueryVersionBindingMapper.class, () -> mock(QueryVersionBindingMapper.class))
                .withBean(TemplateMapper.class, () -> mock(TemplateMapper.class))
                .withBean(TemplateVersionMapper.class, () -> mock(TemplateVersionMapper.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ExchangeDataSourceRepository.class);
                    assertThat(context).hasSingleBean(DataSourceConfigurationRevisionRepository.class);
                    assertThat(context).hasSingleBean(DataSourceConfigurationRevisionService.class);
                    assertThat(context).hasSingleBean(JdbcDataSourceConnectionFactory.class);
                });
    }

    @Test
    void retiredKeyringPropertiesDoNotConfigureAnEncryptionBean() {
        contextRunner
                .withPropertyValues("saasforge.data-exchange.crypto.active-key-version=retired",
                        "saasforge.data-exchange.crypto.keys.retired=not-a-key")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExchangeSecretCipher.class));
    }

    @Test
    void persistenceAndRuntimeAutoConfigurationRegistersRepositoriesAndApplicationServices() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        DataExchangePersistenceAutoConfiguration.class,
                        DataExchangeRuntimeAutoConfiguration.class, io.saasforge.dataexchange.autoconfigure.DataExchangeApplicationAutoConfiguration.class
                ))

                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(SqlQueryExecutor.class, () -> mock(SqlQueryExecutor.class))
                .withBean(SqlSafetyValidator.class, () -> mock(SqlSafetyValidator.class))
                .withBean(DataSourceMapper.class, () -> mock(DataSourceMapper.class))
                .withBean(ExchangeInstallationCandidateMapper.class, () -> mock(ExchangeInstallationCandidateMapper.class))
                .withBean(ExportAcceptanceMapper.class, () -> mock(ExportAcceptanceMapper.class))
                .withBean(DataSourceVersionMapper.class, () -> mock(DataSourceVersionMapper.class))
                .withBean(DataSourceTenantGrantMapper.class, () -> mock(DataSourceTenantGrantMapper.class))
                .withBean(DataSourceConfigurationRevisionMapper.class,
                        () -> mock(DataSourceConfigurationRevisionMapper.class))
                .withBean(QueryMapper.class, () -> mock(QueryMapper.class))
                .withBean(QueryVersionMapper.class, () -> mock(QueryVersionMapper.class))
                .withBean(QueryVersionBindingMapper.class, () -> mock(QueryVersionBindingMapper.class))
                .withBean(TemplateMapper.class, () -> mock(TemplateMapper.class))
                .withBean(TemplateVersionMapper.class, () -> mock(TemplateVersionMapper.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(ExchangeDataSourceRepository.class);
                    assertThat(context).hasSingleBean(DataSourceConfigurationRevisionRepository.class);
                    assertThat(context).hasSingleBean(ExchangeQueryRepository.class);
                    assertThat(context).hasSingleBean(ExchangeTemplateRepository.class);
                    assertThat(context).hasSingleBean(ExportAcceptanceRepository.class);
                    assertThat(context).hasSingleBean(DataSourceApplicationService.class);
                    assertThat(context).hasSingleBean(ExchangeQueryApplicationService.class);
                    assertThat(context).hasSingleBean(ExchangeQueryPreviewService.class);
                    assertThat(context).hasSingleBean(ExchangeTemplateApplicationService.class);
                    assertThat(context).hasSingleBean(ExchangeApprovalService.class);
                });
    }
}
