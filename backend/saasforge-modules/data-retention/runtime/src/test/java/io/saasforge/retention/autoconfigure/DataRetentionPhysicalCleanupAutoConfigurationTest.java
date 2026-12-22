package io.saasforge.retention.autoconfigure;

import io.saasforge.retention.application.RetentionExecutionLock;
import io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DataRetentionPhysicalCleanupAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataRetentionCoreAutoConfiguration.class,
                    DataRetentionPersistenceAutoConfiguration.class,
                    DataRetentionPhysicalCleanupAutoConfiguration.class));

    @Test
    void assemblesGuardFromActualPersistenceAutoConfiguration() {
        runner.withBean(SqlSessionFactory.class, DataRetentionPhysicalCleanupAutoConfigurationTest::sqlSessionFactory)
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(RetentionExecutionLock.class)
                            .hasSingleBean(RetentionHoldLookup.class).hasSingleBean(RetentionPhysicalCleanupGuard.class);
                    assertThat(context.getBean(RetentionPhysicalCleanupGuard.class))
                            .isInstanceOf(TransactionalRetentionPhysicalCleanupGuard.class);
                });
    }

    @Test
    void requiresBothPersistenceAndTransactionManager() {
        runner.withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(RetentionPhysicalCleanupGuard.class));
        runner.withBean(SqlSessionFactory.class, DataRetentionPhysicalCleanupAutoConfigurationTest::sqlSessionFactory)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(RetentionPhysicalCleanupGuard.class));
    }

    @Test
    void retainsExplicitCustomGuard() {
        RetentionPhysicalCleanupGuard custom = mock(RetentionPhysicalCleanupGuard.class);
        runner.withBean(SqlSessionFactory.class, DataRetentionPhysicalCleanupAutoConfigurationTest::sqlSessionFactory)
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(RetentionPhysicalCleanupGuard.class, () -> custom)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(RetentionPhysicalCleanupGuard.class)
                        .getBean(RetentionPhysicalCleanupGuard.class).isSameAs(custom));
    }

    private static SqlSessionFactory sqlSessionFactory() {
        return new SqlSessionFactoryBuilder().build(new Configuration(new Environment(
                "test", new JdbcTransactionFactory(), new UnpooledDataSource())));
    }
}
