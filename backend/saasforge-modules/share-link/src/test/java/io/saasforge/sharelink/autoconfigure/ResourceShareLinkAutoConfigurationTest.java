package io.saasforge.sharelink.autoconfigure;

import io.saasforge.sharelink.adapter.persistence.mybatis.ResourceShareLinkMapper;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import io.saasforge.sharelink.application.ResourceShareLinkRepository;
import io.saasforge.sharelink.application.ResourceShareTokenGenerator;
import io.saasforge.sharelink.application.ResourceShareTokenHasher;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

class ResourceShareLinkAutoConfigurationTest {

    @Test
    void scansMapperAndRegistersRepositoryAndRuntimeService() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ResourceShareLinkAutoConfiguration.class,
                        ResourceShareLinkRuntimeAutoConfiguration.class
                ))
                .withBean(SqlSessionFactory.class, ResourceShareLinkAutoConfigurationTest::sqlSessionFactory)
                .run(context -> {
                    assertThat(context).hasSingleBean(ResourceShareLinkMapper.class);
                    assertThat(context).hasSingleBean(ResourceShareLinkRepository.class);
                    assertThat(context).hasSingleBean(ResourceShareTokenGenerator.class);
                    assertThat(context).hasSingleBean(ResourceShareTokenHasher.class);
                    assertThat(context).hasSingleBean(Clock.class);
                    assertThat(context).hasSingleBean(ResourceShareLinkApplicationService.class);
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
