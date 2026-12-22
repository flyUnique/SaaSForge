package io.saasforge.app.workflow.authority.persistence;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, WorkflowRunExecutionAuthorityMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class WorkflowRunExecutionAuthorityPersistenceConfiguration {

    @Bean
    public static MapperScannerConfigurer workflowRunExecutionAuthorityMapperScannerConfigurer() {
        MapperScannerConfigurer scanner = new MapperScannerConfigurer();
        scanner.setBasePackage(WorkflowRunExecutionAuthorityMapper.class.getPackageName());
        return scanner;
    }

    @Bean
    @ConditionalOnMissingBean
    WorkflowRunExecutionAuthorityEntityConverter workflowRunExecutionAuthorityEntityConverter() {
        return new WorkflowRunExecutionAuthorityEntityConverter();
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowRunExecutionAuthorityRepository.class)
    WorkflowRunExecutionAuthorityRepository workflowRunExecutionAuthorityRepository(
            WorkflowRunExecutionAuthorityMapper mapper,
            WorkflowRunExecutionAuthorityEntityConverter converter
    ) {
        return new MybatisWorkflowRunExecutionAuthorityRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    AgentRunIdentitySnapshotFactory agentRunIdentitySnapshotFactory() {
        return new AgentRunIdentitySnapshotFactory();
    }
}
