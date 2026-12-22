package io.saasforge.audit.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.audit.adapter.persistence.mybatis.AuditLogMapper;
import io.saasforge.audit.port.AuditLogRepository;
import io.saasforge.retention.port.RetentionCleanupContributor;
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
class AuditPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AuditPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, AuditPersistenceAutoConfigurationTest::sqlSessionFactory)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void scansTheAuditMapperAndRegistersTheRepository() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AuditLogMapper.class);
            assertThat(context).hasSingleBean(AuditLogRepository.class);
            assertThat(context.getBeansOfType(RetentionCleanupContributor.class)).hasSize(6);
            assertThat(context.getBeansOfType(RetentionCleanupContributor.class).values())
                    .allSatisfy(contributor -> assertThat(contributor.policy().action().name()).isEqualTo("DELETE"));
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
