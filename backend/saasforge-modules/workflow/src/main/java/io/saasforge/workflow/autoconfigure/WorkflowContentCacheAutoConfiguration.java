package io.saasforge.workflow.autoconfigure;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateContent;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateEntity;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = WorkflowPersistenceAutoConfiguration.class)
public class WorkflowContentCacheAutoConfiguration {
    @Bean
    NativeMetadataContentDefinition<WorkflowTemplateEntity> workflowTemplateContentDefinition() { return WorkflowTemplateContent.DEFINITION; }
}
