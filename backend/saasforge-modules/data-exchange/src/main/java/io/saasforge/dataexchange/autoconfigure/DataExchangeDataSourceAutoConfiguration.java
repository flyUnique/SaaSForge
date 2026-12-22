package io.saasforge.dataexchange.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.adapter.datasource.CurrentApplicationPostgresConnectionProperties;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcConnectionPropertiesResolver;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDataSourceConnectionFactory;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.JdbcManagedCredentialPort;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = DataExchangePersistenceAutoConfiguration.class,
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnClass(HikariDataSource.class)
@EnableConfigurationProperties(DataExchangeProperties.class)
public class DataExchangeDataSourceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    JdbcConnectionPropertiesResolver postgresConnectionPropertiesResolver(
            ObjectMapper objectMapper,
            DataExchangeProperties properties,
            ObjectProvider<CurrentApplicationPostgresConnectionProperties> currentApplicationConnection
    ) {
        return new JdbcConnectionPropertiesResolver(
                objectMapper,
                properties,
                null,
                currentApplicationConnection.getIfAvailable(),
                false
        );
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    @ConditionalOnBean({DataSourceProperties.class, javax.sql.DataSource.class})
    CurrentApplicationPostgresConnectionProperties currentApplicationPostgresConnectionProperties(
            DataSourceProperties dataSourceProperties
    ) {
        String password = dataSourceProperties.determinePassword();
        return new CurrentApplicationPostgresConnectionProperties(
                dataSourceProperties.determineUrl(),
                dataSourceProperties.determineUsername(),
                password == null ? new char[0] : password.toCharArray()
        );
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    @ConditionalOnBean(ExchangeDataSourceRepository.class)
    JdbcDataSourceConnectionFactory postgresDataSourceConnectionFactory(
            ExchangeDataSourceRepository repository,
            ObjectProvider<DataSourceConfigurationRevisionRepository> configurationRevisions,
            JdbcConnectionPropertiesResolver resolver,
            DataExchangeProperties properties,
            ObjectProvider<JdbcManagedCredentialPort> credentials
    ) {
        DataSourceConfigurationRevisionRepository revisions = configurationRevisions.getIfAvailable();
        return new JdbcDataSourceConnectionFactory(repository, revisions, resolver, properties, credentials.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({
            ExchangeDataSourceRepository.class,
            DataSourceConfigurationRevisionRepository.class,
            Clock.class,
            io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class
    })
    DataSourceConfigurationRevisionService dataSourceConfigurationRevisionService(
            ExchangeDataSourceRepository dataSources,
            DataSourceConfigurationRevisionRepository revisions,
            JdbcConnectionPropertiesResolver resolver,
            Clock clock,
            io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort ownership,
            ObjectProvider<JdbcManagedCredentialPort> credentials
    ) {
        return new DataSourceConfigurationRevisionService(dataSources, revisions, resolver, clock, ownership,
                credentials.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeDataSourceConnectionTester.class)
    JdbcDataSourceConnectionTester postgresDataSourceConnectionTester(
            JdbcConnectionPropertiesResolver resolver,
            ObjectProvider<JdbcManagedCredentialPort> credentials
    ) {
        return new JdbcDataSourceConnectionTester(resolver, credentials.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.dataexchange.application.port.PreparationDataSourceConnectionFactory.class)
    io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcPreparationConnectionFactory preparationDataSourceConnectionFactory(
            JdbcConnectionPropertiesResolver resolver, ObjectProvider<JdbcManagedCredentialPort> credentials) {
        return new io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcPreparationConnectionFactory(resolver, credentials.getIfAvailable());
    }

}
