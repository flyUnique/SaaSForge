package io.saasforge.app.metadatarelease.config;

import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration;
import io.saasforge.workflow.autoconfigure.WorkflowRuntimeAutoConfiguration;
import io.saasforge.workflow.core.graph.WorkflowCompiledPayloadCodec;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService;
import io.saasforge.workflow.core.template.WorkflowTemplateManagementService;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(after = {WorkflowRuntimeAutoConfiguration.class, IamPersistenceAutoConfiguration.class, NativeInstallationJournalAutoConfiguration.class})
@ConditionalOnBean({WorkflowTemplateRepository.class, WorkflowTemplateManagementService.class, MetadataOwnerAuthorizationPort.class,
        NativeInstallationJournal.class, WorkflowCompiledPayloadCodec.class, WorkflowTemplateTransitionValidator.class,
        WorkflowInstanceRepository.class, WorkflowTemplateLifecycleTransactionGuard.class, WorkflowTemplateContentHasher.class,
        Clock.class, PlatformTransactionManager.class})
public class WorkflowReleaseServicesConfiguration {
    @Bean @ConditionalOnMissingBean
    WorkflowTemplateInstallationService workflowTemplateInstallationService(WorkflowTemplateRepository repository,
            WorkflowTemplateManagementService management, MetadataOwnerAuthorizationPort authority, NativeInstallationJournal journal,
            WorkflowCompiledPayloadCodec codec, WorkflowTemplateTransitionValidator recorder, WorkflowInstanceRepository instances,
            WorkflowTemplateLifecycleTransactionGuard lifecycle, WorkflowTemplateContentHasher hasher, Clock clock, PlatformTransactionManager manager) {
        var transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return new WorkflowTemplateInstallationService(repository, management, authority, journal, codec, recorder, instances,
                lifecycle, hasher, clock, transaction);
    }
}
