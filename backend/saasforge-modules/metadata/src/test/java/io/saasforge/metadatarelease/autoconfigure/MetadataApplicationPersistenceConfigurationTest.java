package io.saasforge.metadatarelease.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MetadataApplicationMapper;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisMetadataApplicationRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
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

class MetadataApplicationPersistenceConfigurationTest {
    @Test
    void discoversMapperAndRegistersApplicationRepositoryWithManagedDependencies() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withConfiguration(AutoConfigurations.of(MetadataReleasePersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, () -> new SqlSessionFactoryBuilder().build(new Configuration(
                        new Environment("test", new JdbcTransactionFactory(), new UnpooledDataSource()))))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                        () -> org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(MetadataApplicationMapper.class)
                            .hasSingleBean(MetadataApplicationRepository.class);
                    assertThat(context.getBean(MetadataApplicationRepository.class)).isInstanceOf(MybatisMetadataApplicationRepository.class);
                });
    }
}
