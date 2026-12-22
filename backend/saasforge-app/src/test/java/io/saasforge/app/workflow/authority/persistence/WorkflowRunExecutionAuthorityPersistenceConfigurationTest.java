package io.saasforge.app.workflow.authority.persistence;

import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.autoconfigure.AutoConfigurations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WorkflowRunExecutionAuthorityPersistenceConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WorkflowRunExecutionAuthorityPersistenceConfiguration.class))
            .withBean(SqlSessionFactory.class, WorkflowRunExecutionAuthorityPersistenceConfigurationTest::sqlSessionFactory);

    @Test
    void registersMapperRepositoryConverterAndSnapshotFactory() {
        contextRunner.run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(MapperScannerConfigurer.class)
                .hasSingleBean(WorkflowRunExecutionAuthorityMapper.class)
                .hasSingleBean(WorkflowRunExecutionAuthorityEntityConverter.class)
                .hasSingleBean(WorkflowRunExecutionAuthorityRepository.class)
                .hasSingleBean(AgentRunIdentitySnapshotFactory.class));
    }

    @Test
    void keepsCustomAuthorityRepositoryAndSnapshotFactory() {
        WorkflowRunExecutionAuthorityRepository repository = mock(WorkflowRunExecutionAuthorityRepository.class);
        AgentRunIdentitySnapshotFactory snapshotFactory = new AgentRunIdentitySnapshotFactory();

        contextRunner
                .withBean(WorkflowRunExecutionAuthorityRepository.class, () -> repository)
                .withBean(AgentRunIdentitySnapshotFactory.class, () -> snapshotFactory)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(WorkflowRunExecutionAuthorityRepository.class)).isSameAs(repository);
                    assertThat(context.getBean(AgentRunIdentitySnapshotFactory.class)).isSameAs(snapshotFactory);
                });
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment(
                "test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource(
                        "org.postgresql.Driver",
                        "jdbc:postgresql://localhost/not-used",
                        "test",
                        "test"
                )
        ));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
