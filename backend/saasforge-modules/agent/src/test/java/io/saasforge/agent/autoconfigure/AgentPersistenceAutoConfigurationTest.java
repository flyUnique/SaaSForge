package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMcpEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMetadataEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillEntityConverter;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRuntimeEntityConverter;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository;
import io.saasforge.agent.port.runtime.AgentConversationRunReader;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunReplayRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

class AgentPersistenceAutoConfigurationTest {

    @Test
    void registersRuntimeRepositoriesWithoutPayloadRetentionWhenPersistenceIsAvailable() {
        persistenceContext()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(MapperScannerConfigurer.class)
                                        .hasSingleBean(AgentMetadataEntityConverter.class)
                                        .hasSingleBean(AgentMcpEntityConverter.class)
                                        .hasSingleBean(AgentSkillEntityConverter.class)
                                        .hasSingleBean(AgentRuntimeEntityConverter.class)
                                        .hasSingleBean(AgentDefinitionRepository.class)
                                        .hasSingleBean(AgentSessionLeaseRepository.class)
                                        .doesNotHaveBean(RetentionCleanupContributor.class)
                                        .hasSingleBean(AgentDraftRepository.class)
                                        .hasSingleBean(AgentReleaseRepository.class)
                                        .hasSingleBean(AgentAliasRepository.class)
                                        .hasSingleBean(AgentCapabilityRepository.class)
                                        .hasSingleBean(AgentPublicationSelectionPort.class)
                                        .hasSingleBean(AgentMcpConnectionRepository.class)
                                        .hasSingleBean(AgentSkillDefinitionRepository.class)
                                        .hasSingleBean(AgentSkillReleaseRepository.class)
                                        .hasSingleBean(AgentSkillLifecycleRepository.class)
                                        .hasSingleBean(AgentPolicyRepository.class)
                                        .hasSingleBean(AgentThreadRepository.class)
                                        .hasSingleBean(AgentConversationRunReader.class)
                                        .hasSingleBean(AgentMessageRepository.class)
                                        .hasSingleBean(AgentRunRepository.class)
                                        .hasSingleBean(AgentRunReplayRepository.class)
                                        .hasSingleBean(AgentRunStepRepository.class)
                                        .hasSingleBean(AgentToolCallRepository.class)
                                        .hasSingleBean(AgentRunEventRepository.class)
                                        .hasSingleBean(AgentApprovalRepository.class)
                                        .hasSingleBean(AgentBudgetRepository.class)
                                        .doesNotHaveBean("agentSensitivePayloadRetentionPort")
                                        .hasBean("agentTransactionOperations"));
    }

    @Test
    void backsOffWithoutSqlSessionFactory() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentPersistenceAutoConfiguration.class,
                                AgentRuntimeAutoConfiguration.class))
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(AgentDefinitionRepository.class)
                                        .doesNotHaveBean(AgentPublicationSelectionPort.class)
                                        .doesNotHaveBean(AgentMcpConnectionRepository.class)
                                        .doesNotHaveBean(AgentSkillDefinitionRepository.class)
                                        .doesNotHaveBean(AgentSkillReleaseRepository.class)
                                        .doesNotHaveBean(AgentSkillLifecycleRepository.class)
                                        .doesNotHaveBean(AgentRunRepository.class)
                                        .doesNotHaveBean(AgentRunReplayRepository.class)
                                        .doesNotHaveBean(AgentApprovalRepository.class)
                                        .doesNotHaveBean(AgentBudgetRepository.class)
                                        .doesNotHaveBean("agentSensitivePayloadRetentionPort"));
    }

    private static ApplicationContextRunner persistenceContext() {
        return new ApplicationContextRunner()
                .withConfiguration(
                        AutoConfigurations.of(
                                AgentFoundationAutoConfiguration.class,
                                AgentPersistenceAutoConfiguration.class,
                                AgentRuntimeAutoConfiguration.class))
                .withBean(ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .withBean(
                        AgentPayloadCodec.class,
                        () -> mock(AgentPayloadCodec.class))
                .withBean(DataSource.class, AgentPersistenceAutoConfigurationTest::dataSource)
                .withBean(
                        SqlSessionFactory.class,
                        AgentPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(
                        PlatformTransactionManager.class,
                        () -> new DataSourceTransactionManager(dataSource()));
    }

    private static DataSource dataSource() {
        return new UnpooledDataSource();
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration();
        configuration.setEnvironment(
                new Environment("test", new JdbcTransactionFactory(), dataSource()));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
