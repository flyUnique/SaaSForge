package io.saasforge.app.metadatapublication.config;

import io.saasforge.app.metadatapublication.adapter.platform.CachePolicyPublicationProvider;
import io.saasforge.app.metadatapublication.adapter.platform.ContractTemplatePublicationProvider;
import io.saasforge.app.metadatapublication.adapter.platform.FileParseProfilePublicationProvider;
import io.saasforge.app.metadatapublication.adapter.platform.IamInitializationTemplatePublicationProvider;
import io.saasforge.app.metadatapublication.adapter.platform.MessageTemplatePublicationProvider;
import io.saasforge.app.metadatapublication.adapter.platform.MessageEventRulePublicationProvider;
import io.saasforge.app.metadatapublication.adapter.platform.WorkflowTemplatePublicationProvider;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataAccessPolicy;
import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

@AutoConfiguration(afterName = {
        "io.saasforge.cache.autoconfigure.CacheRuntimeAutoConfiguration",
        "io.saasforge.notification.autoconfigure.NotificationRuntimeAutoConfiguration",
        "io.saasforge.workflow.autoconfigure.WorkflowRuntimeAutoConfiguration",
        "io.saasforge.fileparsing.autoconfigure.FileParsingRuntimeAutoConfiguration",
        "io.saasforge.contract.autoconfigure.ContractManagementAutoConfiguration",
        "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration"
}, beforeName = "io.saasforge.app.metadatapublication.config.MetadataPublicationConfiguration")
public class PlatformMetadataPublicationConfiguration {
    @Bean @ConditionalOnBean({CachePolicyManagementService.class, CachePolicyMetadataAccessPolicy.class})
    @ConditionalOnMissingBean(CachePolicyPublicationProvider.class)
    CachePolicyPublicationProvider cachePolicyPublicationProvider(CachePolicyManagementService service, CachePolicyMetadataAccessPolicy access) {
        return new CachePolicyPublicationProvider(service, access);
    }
    @Bean @ConditionalOnBean(NotificationApplicationService.class) @ConditionalOnMissingBean(MessageTemplatePublicationProvider.class)
    MessageTemplatePublicationProvider messageTemplatePublicationProvider(NotificationApplicationService service) {
        return new MessageTemplatePublicationProvider(service);
    }
    @Bean @ConditionalOnBean(NotificationApplicationService.class) @ConditionalOnMissingBean(MessageEventRulePublicationProvider.class)
    MessageEventRulePublicationProvider messageEventRulePublicationProvider(NotificationApplicationService service) {
        return new MessageEventRulePublicationProvider(service);
    }
    @Bean @ConditionalOnBean(FileParseProfileManagementApplicationService.class) @ConditionalOnMissingBean(FileParseProfilePublicationProvider.class)
    FileParseProfilePublicationProvider fileParseProfilePublicationProvider(FileParseProfileManagementApplicationService service) {
        return new FileParseProfilePublicationProvider(service);
    }
    @Bean @ConditionalOnBean(ContractTemplateApplicationService.class) @ConditionalOnMissingBean(ContractTemplatePublicationProvider.class)
    ContractTemplatePublicationProvider contractTemplatePublicationProvider(ContractTemplateApplicationService service) {
        return new ContractTemplatePublicationProvider(service);
    }
    @Bean @ConditionalOnBean(IamTenantAppInitializationService.class) @ConditionalOnMissingBean(IamInitializationTemplatePublicationProvider.class)
    IamInitializationTemplatePublicationProvider iamInitializationTemplatePublicationProvider(IamTenantAppInitializationService service) {
        return new IamInitializationTemplatePublicationProvider(service);
    }
    @Bean @ConditionalOnBean({WorkflowTemplateManagementUseCase.class, WorkflowTemplateRepository.class, WorkflowTemplateReleaseFinalizer.class, PlatformTransactionManager.class})
    @ConditionalOnMissingBean(WorkflowTemplatePublicationProvider.class)
    WorkflowTemplatePublicationProvider workflowTemplatePublicationProvider(WorkflowTemplateRepository repository, WorkflowTemplateManagementUseCase service,
            WorkflowTemplateReleaseFinalizer finalizer, PlatformTransactionManager transactions) {
        return new WorkflowTemplatePublicationProvider(repository, service, finalizer, transactions);
    }
}
