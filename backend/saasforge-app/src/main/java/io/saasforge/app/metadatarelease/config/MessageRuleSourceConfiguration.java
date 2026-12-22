package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.MessageRulePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.MessageTemplatePortableArtifactExporter;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.action.ActionCatalog;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.application.release.MessageRulePortableContent;
import io.saasforge.notification.application.release.MessageRuleCapabilityCatalog;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyCatalog;
import io.saasforge.notification.application.context.NotificationContextEnricherCatalog;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupCatalog;
import io.saasforge.notification.port.MessageRulePortableExtensionPort;
import io.saasforge.notification.autoconfigure.NotificationInstallationAutoConfiguration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {MessageTemplateSourceConfiguration.class, NotificationInstallationAutoConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({MessageEventRuleInstallationService.class, MessageTemplateInstallationService.class, MessageTemplatePortableArtifactExporter.class,
        IamAuthenticationService.class, EventCatalog.class, ActionCatalog.class, MessageRecipientStrategyCatalog.class,
        MessageTemplateRouteStrategyCatalog.class, NotificationContextEnricherCatalog.class, BizReferenceRecipientLookupCatalog.class, PortableArtifactJson.class})
public class MessageRuleSourceConfiguration {
    @Bean @ConditionalOnMissingBean
    MessageRulePortableContent messageRulePortableContent(ObjectProvider<MessageRulePortableExtensionPort> extensions) {
        return new MessageRulePortableContent(extensions.orderedStream().toList());
    }
    @Bean @ConditionalOnMissingBean
    MessageRuleCapabilityCatalog messageRuleCapabilityCatalog(EventCatalog events, ActionCatalog actions, MessageRecipientStrategyCatalog recipients,
            MessageTemplateRouteStrategyCatalog routes, NotificationContextEnricherCatalog enrichers, BizReferenceRecipientLookupCatalog lookups,
            ObjectProvider<MessageRulePortableExtensionPort> extensions) {
        return new MessageRuleCapabilityCatalog(events, actions, recipients, routes, enrichers, lookups, extensions.orderedStream().toList());
    }
    @Bean @ConditionalOnMissingBean
    MessageRulePortableArtifactExporter messageRulePortableArtifactExporter(MessageEventRuleInstallationService rules, MessageTemplateInstallationService templates,
            MessageTemplatePortableArtifactExporter templateExporter, IamAuthenticationService authentication, MessageRulePortableContent content,
            MessageRuleCapabilityCatalog capabilities, PortableArtifactJson json) {
        return new MessageRulePortableArtifactExporter(rules, templates, templateExporter, authentication, content, capabilities, json);
    }
}
