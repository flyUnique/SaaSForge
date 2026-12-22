package io.saasforge.agent.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.persistence.mybatis.governance.AgentApprovalDecisionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.governance.AgentApprovalMapper;
import io.saasforge.agent.adapter.persistence.mybatis.governance.AgentBudgetReservationMapper;
import io.saasforge.agent.adapter.persistence.mybatis.governance.AgentGovernanceEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.governance.AgentUsageLedgerMapper;
import io.saasforge.agent.adapter.persistence.mybatis.governance.MybatisAgentApprovalRepository;
import io.saasforge.agent.adapter.persistence.mybatis.governance.MybatisAgentBudgetRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentAliasMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentCapabilityMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentCapabilityVersionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentDefinitionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentDraftCapabilityMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentDraftMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentDraftSkillMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMcpConnectionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMcpDiscoverySnapshotMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMcpEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMetadataEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentPolicyMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentReleaseCapabilityMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentReleaseMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentReleaseSkillMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillDefinitionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillLifecycleMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillReleaseCapabilityMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillReleaseMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillReleaseSkillMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentAliasRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentCapabilityRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentDefinitionRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentDraftRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentMcpConnectionRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentPolicyRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentReleaseRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentSkillDefinitionRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentSkillLifecycleRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentSkillReleaseRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentConversationRunMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentConversationRunReader;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentMessageMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRunEventMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRunMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRunReplayMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRunStepMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRuntimeEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentThreadMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentToolCallMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentMessageRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentRunEventRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentRunReplayRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentRunRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentRunStepRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentThreadRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentToolCallRepository;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentSessionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.MybatisAgentSessionLeaseRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.AgentConversationRunReader;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunReplayRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;
import java.time.Clock;

import javax.sql.DataSource;

@AutoConfiguration(
        after = {
            MybatisPlusAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            AgentPayloadAutoConfiguration.class
        })
@ConditionalOnClass({
    SqlSessionFactory.class,
    AgentDefinitionMapper.class,
    AgentThreadMapper.class,
    AgentApprovalMapper.class,
    AgentBudgetReservationMapper.class,
    AgentMcpConnectionMapper.class,
    AgentSkillDefinitionMapper.class,
    AgentReleaseSkillMapper.class
})
@ConditionalOnBean({DataSource.class, SqlSessionFactory.class, PlatformTransactionManager.class})
public class AgentPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentConversationRunReader agentConversationRunReader(AgentConversationRunMapper mapper) {
        return new MybatisAgentConversationRunReader(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentSessionLeaseRepository agentSessionLeaseRepository(
            AgentSessionMapper mapper,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> ids) {
        return new MybatisAgentSessionLeaseRepository(mapper, transactions, ids);
    }

    @Bean("agentTransactionOperations")
    @ConditionalOnMissingBean(name = "agentTransactionOperations")
    public TransactionOperations agentTransactionOperations(
            PlatformTransactionManager transactionManager) {
        return new TransactionTemplate(transactionManager);
    }

    @Bean
    public static MapperScannerConfigurer agentMapperScannerConfigurer() {
        MapperScannerConfigurer scanner = new MapperScannerConfigurer();
        scanner.setBasePackage("io.saasforge.agent.adapter.persistence.mybatis");
        scanner.setAnnotationClass(Mapper.class);
        return scanner;
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentMetadataEntityConverter agentMetadataEntityConverter() {
        return new AgentMetadataEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentMcpEntityConverter agentMcpEntityConverter() {
        return new AgentMcpEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentSkillEntityConverter agentSkillEntityConverter() {
        return new AgentSkillEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentDefinitionRepository agentDefinitionRepository(
            AgentDefinitionMapper mapper, AgentMetadataEntityConverter converter) {
        return new MybatisAgentDefinitionRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnBean({AgentPayloadCodec.class, ObjectMapper.class})
    @ConditionalOnMissingBean
    public AgentDraftRepository agentDraftRepository(
            AgentDraftMapper draftMapper,
            AgentDraftCapabilityMapper capabilityMapper,
            AgentDraftSkillMapper skillMapper,
            AgentPayloadCodec payloadPayloadCodec,
            ObjectMapper objectMapper) {
        return new MybatisAgentDraftRepository(
                draftMapper,
                capabilityMapper,
                skillMapper,
                payloadPayloadCodec,
                objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentReleaseRepository agentReleaseRepository(
            AgentReleaseMapper releaseMapper,
            AgentReleaseCapabilityMapper releaseCapabilityMapper,
            AgentReleaseSkillMapper releaseSkillMapper,
            AgentMetadataEntityConverter converter,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> cache) {
        return new MybatisAgentReleaseRepository(
                releaseMapper,
                releaseCapabilityMapper,
                releaseSkillMapper,
                converter, cache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentAliasRepository agentAliasRepository(
            AgentAliasMapper mapper, AgentMetadataEntityConverter converter) {
        return new MybatisAgentAliasRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentCapabilityRepository agentCapabilityRepository(
            AgentCapabilityMapper capabilityMapper,
            AgentCapabilityVersionMapper capabilityVersionMapper,
            AgentMetadataEntityConverter converter,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> cache) {
        return new MybatisAgentCapabilityRepository(
                capabilityMapper, capabilityVersionMapper, converter, cache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public io.saasforge.agent.port.metadata.AgentMcpBindingCandidateRepository agentMcpBindingCandidateRepository(
            AgentMcpConnectionMapper mapper) {
        return new io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentMcpBindingCandidateRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentMcpConnectionRepository agentMcpConnectionRepository(
            AgentMcpConnectionMapper connectionMapper,
            AgentMcpDiscoverySnapshotMapper snapshotMapper,
            AgentMcpEntityConverter converter) {
        return new MybatisAgentMcpConnectionRepository(connectionMapper, snapshotMapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentSkillLifecycleRepository agentSkillLifecycleRepository(AgentSkillLifecycleMapper mapper) {
        return new MybatisAgentSkillLifecycleRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentSkillDefinitionRepository agentSkillDefinitionRepository(
            AgentSkillDefinitionMapper mapper, AgentSkillEntityConverter converter) {
        return new MybatisAgentSkillDefinitionRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentSkillReleaseRepository agentSkillReleaseRepository(
            AgentSkillDefinitionMapper definitionMapper,
            AgentSkillReleaseMapper releaseMapper,
            AgentSkillReleaseSkillMapper skillDependencyMapper,
            AgentSkillReleaseCapabilityMapper capabilityDependencyMapper,
            AgentSkillEntityConverter converter,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> cache) {
        return new MybatisAgentSkillReleaseRepository(
                definitionMapper,
                releaseMapper,
                skillDependencyMapper,
                capabilityDependencyMapper,
                converter, cache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentPolicyRepository agentPolicyRepository(
            AgentPolicyMapper mapper, AgentMetadataEntityConverter converter,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> cache) {
        return new MybatisAgentPolicyRepository(mapper, converter, cache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRuntimeEntityConverter agentRuntimeEntityConverter() {
        return new AgentRuntimeEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentThreadRepository agentThreadRepository(
            AgentThreadMapper mapper, AgentRuntimeEntityConverter converter) {
        return new MybatisAgentThreadRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentMessageRepository agentMessageRepository(
            AgentMessageMapper mapper, AgentRuntimeEntityConverter converter) {
        return new MybatisAgentMessageRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunRepository agentRunRepository(
            AgentRunMapper mapper, AgentRuntimeEntityConverter converter) {
        return new MybatisAgentRunRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunReplayRepository agentRunReplayRepository(AgentRunReplayMapper mapper) {
        return new MybatisAgentRunReplayRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunStepRepository agentRunStepRepository(
            AgentRunStepMapper mapper, AgentRuntimeEntityConverter converter) {
        return new MybatisAgentRunStepRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentToolCallRepository agentToolCallRepository(
            AgentToolCallMapper mapper, AgentRuntimeEntityConverter converter) {
        return new MybatisAgentToolCallRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunEventRepository agentRunEventRepository(
            AgentRunEventMapper mapper, AgentRuntimeEntityConverter converter) {
        return new MybatisAgentRunEventRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentGovernanceEntityConverter agentGovernanceEntityConverter() {
        return new AgentGovernanceEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentApprovalRepository agentApprovalRepository(
            AgentApprovalMapper approvalMapper,
            AgentApprovalDecisionMapper decisionMapper,
            AgentGovernanceEntityConverter converter) {
        return new MybatisAgentApprovalRepository(approvalMapper, decisionMapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentBudgetRepository agentBudgetRepository(
            AgentBudgetReservationMapper reservationMapper,
            AgentUsageLedgerMapper usageMapper,
            AgentGovernanceEntityConverter converter) {
        return new MybatisAgentBudgetRepository(reservationMapper, usageMapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class)
    io.saasforge.agent.port.metadata.AgentPublicationSelectionPort agentPublicationSelectionPort(
            io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentPublicationSelectionMapper mapper, Clock clock) {
        return new io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentPublicationSelectionPort(mapper, clock);
    }

}
