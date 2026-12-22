package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiNativeModelTargetResolver;
import io.saasforge.fileparsing.adapter.ai.FileParseAiNativeModelTargets;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParsingAiNativeTargetAutoConfigurationTest {
    @Test void actualCatalogAndProviderDirectoryInstallMetadataWithoutResolvingOrCallingATarget() {
        var catalog = mock(AiModelProfileCatalogRepository.class); var capabilities = mock(AiModelProfileCapabilityResolver.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingAiNativeTargetAutoConfiguration.class))
                .withBean(AiModelProfileCatalogRepository.class, () -> catalog).withBean(AiModelProfileCapabilityResolver.class, () -> capabilities)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AiNativeModelTargetResolver.class);
                    assertThat(context.getBean(AiNativeModelTargetResolver.class)).isInstanceOf(FileParseAiNativeModelTargets.class);
                    verifyNoInteractions(catalog, capabilities);
                });
    }
    @Test void missingActualCatalogCannotPromoteAnUnversionedProviderProfile() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingAiNativeTargetAutoConfiguration.class))
                .withBean(AiModelProfileCapabilityResolver.class, () -> mock(AiModelProfileCapabilityResolver.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AiNativeModelTargetResolver.class));
    }
    @Test void explicitNativeTargetOwnerOverrideIsPreserved() {
        var custom = mock(AiNativeModelTargetResolver.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingAiNativeTargetAutoConfiguration.class))
                .withBean(AiModelProfileCatalogRepository.class, () -> mock(AiModelProfileCatalogRepository.class))
                .withBean(AiModelProfileCapabilityResolver.class, () -> mock(AiModelProfileCapabilityResolver.class))
                .withBean(AiNativeModelTargetResolver.class, () -> custom)
                .run(context -> assertThat(context.getBean(AiNativeModelTargetResolver.class)).isSameAs(custom));
    }
}
