package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportScheduleRepository;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.config.ReportingProperties;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import io.saasforge.reporting.adapter.persistence.mybatis.ReportManagementQueryMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.ReportOperationsQueryMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportingPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(ReportingPersistenceAutoConfiguration.class))

            .withBean(DataSource.class, () -> mock(DataSource.class))
            .withBean(SqlSessionFactory.class, ReportingPersistenceAutoConfigurationTest::sqlSessionFactory);

    @Test
    void enabledReportingWithDataSourceRegistersPersistencePorts() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ReportingProperties.class);
            assertThat(context).hasSingleBean(ReportCanonicalJson.class);
            assertThat(context).hasSingleBean(ReportDefinitionRepository.class);
            assertThat(context).hasSingleBean(ReportVersionRepository.class);
            assertThat(context).hasSingleBean(ReportVersionDependencyRepository.class);
            assertThat(context).hasSingleBean(ReportExecutionRepository.class);
            assertThat(context).hasSingleBean(ReportResultSnapshotRepository.class);
            assertThat(context).hasSingleBean(ReportScheduleRepository.class);
        });
    }

    @Test
    void mapperScannerCoversTheReportingPersistencePackage() {
        contextRunner.run(context -> assertThat(context)
                .hasSingleBean(ReportManagementQueryMapper.class)
                .hasSingleBean(ReportOperationsQueryMapper.class));
    }

    @Test
    void enabledReportingWithoutDataSourceDoesNotRegisterPersistencePorts() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(ReportingPersistenceAutoConfiguration.class))

                .withBean(SqlSessionFactory.class, ReportingPersistenceAutoConfigurationTest::sqlSessionFactory)
                .run(ReportingPersistenceAutoConfigurationTest::assertNoPersistencePorts);
    }

    @Test
    void transactionOperationsIsRegisteredOnlyWhenATransactionManagerExists() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(TransactionOperations.class));

        contextRunner.withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> assertThat(context).hasSingleBean(TransactionOperations.class));
    }

    private static void assertNoPersistencePorts(AssertableApplicationContext context) {
        assertThat(context).hasNotFailed();
        assertThat(context).doesNotHaveBean(ReportDefinitionRepository.class);
        assertThat(context).doesNotHaveBean(ReportVersionRepository.class);
        assertThat(context).doesNotHaveBean(ReportVersionDependencyRepository.class);
        assertThat(context).doesNotHaveBean(ReportExecutionRepository.class);
        assertThat(context).doesNotHaveBean(ReportResultSnapshotRepository.class);
        assertThat(context).doesNotHaveBean(ReportScheduleRepository.class);
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment("test", new JdbcTransactionFactory(),
                new UnpooledDataSource("org.postgresql.Driver", "jdbc:postgresql://localhost/not-used", "test", "test")));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
