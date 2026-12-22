package io.saasforge.asynctask.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.retention.port.RetentionCleanupContributor;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AsyncTaskPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AsyncTaskPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
            .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                    () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(AsyncJobMapper.class, () -> mock(AsyncJobMapper.class));

    @Test
    void registersAsyncJobRepositoryWhenMybatisMapperExists() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AsyncJobRepository.class);
            assertThat(context).getBeans(RetentionCleanupContributor.class).hasSize(4);
            assertThat(context.getBeansOfType(RetentionCleanupContributor.class).values())
                    .allSatisfy(contributor -> assertThat(contributor.policy().action().name()).isEqualTo("DELETE"));
        });
    }

    @Test
    void backsOffWhenAsyncJobRepositoryAlreadyExists() {
        AsyncJobRepository customRepository = mock(AsyncJobRepository.class);

        contextRunner
                .withBean(AsyncJobRepository.class, () -> customRepository)
                .run(context -> assertThat(context).getBean(AsyncJobRepository.class).isSameAs(customRepository));
    }

    @Test
    void doesNotRegisterRepositoryWithoutSqlSessionFactory() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AsyncTaskPersistenceAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(AsyncJobMapper.class, () -> mock(AsyncJobMapper.class))
                .run(context -> assertThat(context).doesNotHaveBean(AsyncJobRepository.class));
    }
}
