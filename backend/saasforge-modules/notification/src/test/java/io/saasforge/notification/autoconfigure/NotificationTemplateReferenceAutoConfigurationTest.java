package io.saasforge.notification.autoconfigure;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationTemplateReferenceCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class NotificationTemplateReferenceAutoConfigurationTest {
    @Test void currentNativeAuthorityAndProviderCatalogAreMandatoryWithoutIoAtAssembly() {
        var providers = mock(NotificationProviderBindingCatalog.class); var owners = mock(MetadataOwnerAuthorizationPort.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(NotificationTemplateReferenceAutoConfiguration.class))
                .withBean(NotificationProviderBindingCatalog.class, () -> providers).withBean(MetadataOwnerAuthorizationPort.class, () -> owners)
                .withPropertyValues("saasforge.notification.template-references.entries[0].type=PROVIDER_TEMPLATE",
                        "saasforge.notification.template-references.entries[0].value=target-42",
                        "saasforge.notification.template-references.entries[0].schema-digest=" + "a".repeat(64),
                        "saasforge.notification.template-references.entries[0].provider-code=sms",
                        "saasforge.notification.template-references.entries[0].provider-version=1")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(NotificationTemplateReferenceCatalog.class);
                    assertThat(context.getBean(io.saasforge.notification.adapter.binding.NotificationTemplateReferenceProperties.class).getEntries()).hasSize(1);
                    verifyNoInteractions(providers, owners);
                });
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(NotificationTemplateReferenceAutoConfiguration.class))
                .withBean(NotificationProviderBindingCatalog.class, () -> providers)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(NotificationTemplateReferenceCatalog.class));
    }
}
