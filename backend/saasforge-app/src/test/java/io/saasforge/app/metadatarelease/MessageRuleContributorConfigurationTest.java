package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.MessageRuleMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.MessageRulePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.MessageTemplateMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.MessageTemplatePortableArtifactExporter;
import io.saasforge.app.metadatarelease.config.MessageRuleSourceConfiguration;
import io.saasforge.app.metadatarelease.config.MessageRuleContributorConfiguration;
import io.saasforge.app.metadatarelease.config.MessageRuleReferenceBindingConfiguration;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.action.ActionCatalog;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamOwnedReferenceRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.NativeBusinessReferenceBindingProvider;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyCatalog;
import io.saasforge.notification.application.context.NotificationContextEnricherCatalog;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupCatalog;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class MessageRuleContributorConfigurationTest {
    private final MessageEventRuleInstallationService service = mock(MessageEventRuleInstallationService.class);
    private final IamOwnedReferenceRepository identities = mock(IamOwnedReferenceRepository.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessageRuleSourceConfiguration.class, MessageRuleContributorConfiguration.class, MessageRuleReferenceBindingConfiguration.class))
            .withBean(MessageEventRuleInstallationService.class, () -> service)
            .withBean(MessageEventRuleMetadataSchema.class, () -> mock(MessageEventRuleMetadataSchema.class))
            .withBean(MessageTemplateInstallationService.class, () -> mock(MessageTemplateInstallationService.class))
            .withBean(MessageTemplatePortableArtifactExporter.class, () -> mock(MessageTemplatePortableArtifactExporter.class))
            .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
            .withBean(IamOwnedReferenceRepository.class, () -> identities)
            .withBean(EventCatalog.class, () -> mock(EventCatalog.class)).withBean(ActionCatalog.class, () -> mock(ActionCatalog.class))
            .withBean(MessageRecipientStrategyCatalog.class, () -> mock(MessageRecipientStrategyCatalog.class))
            .withBean(MessageTemplateRouteStrategyCatalog.class, () -> mock(MessageTemplateRouteStrategyCatalog.class))
            .withBean(NotificationContextEnricherCatalog.class, () -> mock(NotificationContextEnricherCatalog.class))
            .withBean(BizReferenceRecipientLookupCatalog.class, () -> mock(BizReferenceRecipientLookupCatalog.class))
            .withBean(InstallationMaterialRepository.class, () -> mock(InstallationMaterialRepository.class))
            .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
            .withBean(PortableArtifactJson.class, PortableArtifactJson::new).withBean(ObjectMapper.class, ObjectMapper::new).withBean(Clock.class, Clock::systemUTC);

    @Test void completeSourceBothProtocolsAndFourNativeIdentityBindingsAssembleWithoutIo() {
        runner.withBean(MessageTemplateMetadataContributor.class, () -> mock(MessageTemplateMetadataContributor.class)).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(MessageRuleMetadataContributor.class).hasSingleBean(MessageRulePortableArtifactExporter.class);
            assertThat(context.getBeansOfType(MetadataContributor.class).get("messageRuleMetadataContributor"))
                    .isSameAs(context.getBeansOfType(MetadataApplicationContributor.class).get("messageRuleMetadataContributor"));
            assertThat(context.getBeansOfType(NativeBusinessReferenceBindingProvider.class)).hasSize(4);
            verifyNoInteractions(service, identities);
        });
    }
    @Test void missingTemplateContributorDoesNotAdvertiseIncompleteRulePublication() {
        runner.run(context -> assertThat(context).hasNotFailed().hasSingleBean(MessageRulePortableArtifactExporter.class).doesNotHaveBean(MessageRuleMetadataContributor.class));
    }
}
