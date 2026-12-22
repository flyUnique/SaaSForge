package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobDeletionListener;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.adapter.retention.DataExchangeExportAcceptanceRetention;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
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
import static org.mockito.Mockito.mock;

class DataExchangePersistenceAutoConfigurationTest {

    @Test
    void registersRepositoriesFromItsMapperScanner() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(DataExchangePersistenceAutoConfiguration.class,
                        DataExchangeExportAutoConfiguration.class, DataExchangeRetentionAutoConfiguration.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(AsyncJobControlService.class, () -> mock(AsyncJobControlService.class))
                .withBean(ExchangeFilePort.class, () -> mock(ExchangeFilePort.class))
                .withBean(PublishedExchangeQueryReadService.class, () -> mock(PublishedExchangeQueryReadService.class))
                .withBean(SqlSessionFactory.class, DataExchangePersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(ExchangeTemplateRepository.class, () -> mock(ExchangeTemplateRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(ExchangeDataSourceRepository.class);
                    assertThat(context).hasSingleBean(DataSourceConfigurationRevisionRepository.class);
                    assertThat(context).hasSingleBean(io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository.class);
                    assertThat(context).hasSingleBean(ExchangeQueryRepository.class);
                    assertThat(context).hasSingleBean(QueryVersionBindingRepository.class);
                    assertThat(context).hasSingleBean(io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository.class);
                    assertThat(context).hasSingleBean(ExchangeTemplateRepository.class);
                    assertThat(context).hasSingleBean(ExportAcceptanceRepository.class)
                            .hasSingleBean(DataExchangeExportApplicationService.class)
                            .hasSingleBean(DataExchangeExportAcceptanceRetention.class)
                            .hasSingleBean(AsyncJobDeletionListener.class);
                });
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
}
