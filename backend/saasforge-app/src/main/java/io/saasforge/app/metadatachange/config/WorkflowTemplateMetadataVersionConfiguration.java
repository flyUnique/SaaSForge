package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.workflow.WorkflowTemplateMetadataVersionProvider;
import io.saasforge.workflow.autoconfigure.WorkflowPersistenceAutoConfiguration;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {WorkflowPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({WorkflowTemplateRepository.class, MetadataRevisionRepository.class})
public class WorkflowTemplateMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(WorkflowTemplateMetadataVersionProvider.class)
    WorkflowTemplateMetadataVersionProvider workflowTemplateMetadataVersionProvider(WorkflowTemplateRepository p0, MetadataSnapshotCodec codec) {
        return new WorkflowTemplateMetadataVersionProvider(p0, codec);
    }
}
