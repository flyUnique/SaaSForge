package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.binding.IamRuleReferenceBindingProvider;
import io.saasforge.app.metadatarelease.adapter.binding.DingTalkRuleReferenceBindingProvider;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.autoconfigure.NotificationProviderBindingAutoConfiguration;
import io.saasforge.iam.port.IamOwnedReferenceRepository;
import io.saasforge.iam.autoconfigure.IamOwnedReferenceAutoConfiguration;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {IamOwnedReferenceAutoConfiguration.class, MetadataReleaseJsonConfiguration.class, NotificationProviderBindingAutoConfiguration.class})
@ConditionalOnBean({IamOwnedReferenceRepository.class, MetadataOwnerAuthorizationPort.class, PortableArtifactJson.class})
public class MessageRuleReferenceBindingConfiguration {
    @Bean @ConditionalOnMissingBean(name = "messageRuleDingTalkGroupBinding")
    @ConditionalOnBean({NotificationRepository.class, NotificationProviderBindingCatalog.class})
    DingTalkRuleReferenceBindingProvider messageRuleDingTalkGroupBinding(NotificationProviderBindingCatalog catalog,
            MetadataOwnerAuthorizationPort owners, PortableArtifactJson json) {
        return new DingTalkRuleReferenceBindingProvider(catalog, owners, json);
    }
    @Bean @ConditionalOnMissingBean(name = "messageRuleUserSelectorBinding")
    IamRuleReferenceBindingProvider messageRuleUserSelectorBinding(IamOwnedReferenceRepository repository, MetadataOwnerAuthorizationPort owners, PortableArtifactJson json) {
        return new IamRuleReferenceBindingProvider(repository, owners, json, IamRuleReferenceBindingProvider.Mode.USER_SELECTOR);
    }
    @Bean @ConditionalOnMissingBean(name = "messageRuleRoleSelectorBinding")
    IamRuleReferenceBindingProvider messageRuleRoleSelectorBinding(IamOwnedReferenceRepository repository, MetadataOwnerAuthorizationPort owners, PortableArtifactJson json) {
        return new IamRuleReferenceBindingProvider(repository, owners, json, IamRuleReferenceBindingProvider.Mode.ROLE_SELECTOR);
    }
    @Bean @ConditionalOnMissingBean(name = "messageRuleOrgSelectorBinding")
    IamRuleReferenceBindingProvider messageRuleOrgSelectorBinding(IamOwnedReferenceRepository repository, MetadataOwnerAuthorizationPort owners, PortableArtifactJson json) {
        return new IamRuleReferenceBindingProvider(repository, owners, json, IamRuleReferenceBindingProvider.Mode.ORG_SELECTOR);
    }
    @Bean @ConditionalOnMissingBean(name = "messageRuleFixedUserBinding")
    IamRuleReferenceBindingProvider messageRuleFixedUserBinding(IamOwnedReferenceRepository repository, MetadataOwnerAuthorizationPort owners, PortableArtifactJson json) {
        return new IamRuleReferenceBindingProvider(repository, owners, json, IamRuleReferenceBindingProvider.Mode.SYS_USER);
    }
}
