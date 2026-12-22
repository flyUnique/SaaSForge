package io.saasforge.workflow.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowApprovalDecisionMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowApprovalTaskMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.MybatisWorkflowGraphRunRepository;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowBranchSnapshotMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowJoinArrivalMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowJoinSnapshotMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowNodeAttemptMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowNodeRunMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowRunEventMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowSignalInboxMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowSignalSubscriptionMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowTokenMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.instance.MybatisPlusWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.persistence.mybatis.instance.WorkflowInstanceMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.instance.WorkflowInstanceEntityConverter;
import io.saasforge.workflow.adapter.persistence.mybatis.template.MybatisPlusWorkflowTemplateRepository;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateMapper;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.adapter.transaction.SpringWorkflowTemplateLifecycleTransactionGuard;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({
        SqlSessionFactory.class,
        WorkflowTemplateMapper.class,
        WorkflowInstanceMapper.class,
        WorkflowNodeRunMapper.class,
        WorkflowApprovalTaskMapper.class,
        WorkflowJoinArrivalMapper.class,
        WorkflowJoinSnapshotMapper.class,
        WorkflowBranchSnapshotMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class WorkflowPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "workflowMapperScannerConfigurer")
    public static MapperScannerConfigurer workflowMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(String.join(
                ",",
                WorkflowTemplateMapper.class.getPackageName(),
                WorkflowInstanceMapper.class.getPackageName(),
                WorkflowNodeRunMapper.class.getPackageName()
        ));
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowTemplateRepository.class)
    public WorkflowTemplateRepository workflowTemplateRepository(
            WorkflowTemplateMapper mapper,
            ObjectMapper objectMapper,
            Clock clock,
            ObjectProvider<WorkflowTemplateLifecycleTransactionGuard> lifecycleGuard,
            ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisPlusWorkflowTemplateRepository(mapper, new io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateEntityConverter(objectMapper, clock),
                lifecycleGuard.getIfAvailable(SpringWorkflowTemplateLifecycleTransactionGuard::new), contentCache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowInstanceRepository.class)
    public WorkflowInstanceRepository workflowInstanceRepository(
            WorkflowInstanceMapper instanceMapper
    ) {
        return new MybatisPlusWorkflowInstanceRepository(instanceMapper, new WorkflowInstanceEntityConverter());
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowGraphRunRepository.class)
    public WorkflowGraphRunRepository workflowGraphRunRepository(
            WorkflowNodeRunMapper nodeRunMapper,
            WorkflowNodeAttemptMapper attemptMapper,
            WorkflowTokenMapper tokenMapper,
            WorkflowRunEventMapper eventMapper,
            WorkflowJoinArrivalMapper joinArrivalMapper,
            WorkflowJoinSnapshotMapper joinSnapshotMapper,
            WorkflowSignalInboxMapper signalInboxMapper,
            WorkflowSignalSubscriptionMapper signalSubscriptionMapper,
            WorkflowApprovalTaskMapper approvalTaskMapper,
            WorkflowApprovalDecisionMapper approvalDecisionMapper,
            WorkflowBranchSnapshotMapper branchSnapshotMapper,
            ObjectMapper objectMapper
    ) {
        return new MybatisWorkflowGraphRunRepository(
                nodeRunMapper,
                attemptMapper,
                tokenMapper,
                eventMapper,
                joinArrivalMapper,
                joinSnapshotMapper,
                signalInboxMapper,
                signalSubscriptionMapper,
                approvalTaskMapper,
                approvalDecisionMapper,
                branchSnapshotMapper,
                objectMapper
        );
    }


    @Bean
    @ConditionalOnMissingBean(WorkflowTemplateTransitionValidator.class)
    public WorkflowTemplateTransitionValidator workflowTemplateTransitionValidator(
            WorkflowTemplateRepository templates
    ) {
        return new WorkflowTemplateTransitionValidator(templates);
    }
}
