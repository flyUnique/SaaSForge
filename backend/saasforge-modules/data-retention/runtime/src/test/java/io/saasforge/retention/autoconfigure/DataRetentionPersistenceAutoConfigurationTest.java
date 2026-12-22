package io.saasforge.retention.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper;
import io.saasforge.retention.application.RetentionHoldRepository;
import io.saasforge.retention.port.RetentionHoldLookup;

import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DataRetentionPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataRetentionPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, DataRetentionPersistenceAutoConfigurationTest::sqlSessionFactory);

    @Test
    void scansMapperAndRegistersRepositoryAndLookup() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(DataRetentionHoldMapper.class);
            assertThat(context).hasSingleBean(RetentionHoldRepository.class);
            assertThat(context).hasSingleBean(RetentionHoldLookup.class);
            assertThat(context).hasSingleBean(io.saasforge.retention.application.RetentionExecutionLock.class);
            assertThat(context).hasSingleBean(io.saasforge.retention.port.RetentionResourceLock.class);
            assertThat(context.getBean(io.saasforge.retention.port.RetentionResourceLock.class))
                    .isSameAs(context.getBean(io.saasforge.retention.application.RetentionExecutionLock.class));
        });
    }

    @Test
    void backsOffWithoutSqlSessionFactory() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataRetentionPersistenceAutoConfiguration.class))
                .run(context -> assertThat(context).doesNotHaveBean(RetentionHoldRepository.class));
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
