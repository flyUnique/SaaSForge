package io.saasforge.ai.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiPromptInstallationRepository;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiPromptProductionDiscoveryAutoConfigurationTest {
    @Test
    void moduleDiscoveryIncludesBothNativeInstallationConfigurations() {
        assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()))
                .contains(AiPromptInstallationPersistenceAutoConfiguration.class.getName(),
                        AiPromptInstallationAutoConfiguration.class.getName());
    }

    @Test
    void nativeInstallationAssemblesAfterTheActualRuntimeModelRegistry() {
        runner().withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AiModelProfileRegistry.class);
                    assertThat(context.getBean(AiModelProfileRegistry.class).resolve(1L, "structured-default").modelName())
                            .isEqualTo("native-assembly-model");
                    assertThat(context).hasSingleBean(AiPromptInstallationService.class);
                });
    }

    @Test
    void disabledRuntimeDoesNotAdvertiseNativeInstallation() {
        runner().withPropertyValues("saasforge.ai.enabled=false")
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(AiModelProfileRegistry.class).doesNotHaveBean(AiPromptInstallationService.class));
    }

    @Test
    void missingOwnerAuthorityDoesNotAdvertiseNativeInstallation() {
        runner().run(context -> assertThat(context).hasNotFailed().hasSingleBean(AiModelProfileRegistry.class)
                .doesNotHaveBean(AiPromptInstallationService.class));
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(AiRuntimeAutoConfiguration.class,
                        AiPromptInstallationAutoConfiguration.class))
                .withPropertyValues("saasforge.ai.enabled=true", "saasforge.ai.provider=native-assembly-provider",
                        "saasforge.ai.protocol=openai-compatible", "saasforge.ai.openai-compatible.base-url=https://ai.test/v1",
                        "saasforge.ai.openai-compatible.provider-id=1",
                        "saasforge.ai.model-profiles.structured-default.model=native-assembly-model",
                        "saasforge.ai.model-profiles.structured-default.max-input-tokens=16000",
                        "saasforge.ai.model-profiles.structured-default.max-output-tokens=2000")
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(AiUseCaseRepository.class, () -> mock(AiUseCaseRepository.class))
                .withBean(AiPromptTemplateRepository.class, () -> mock(AiPromptTemplateRepository.class))
                .withBean(AiPromptInstallationRepository.class, () -> mock(AiPromptInstallationRepository.class))
                .withBean(NativeInstallationJournal.class, () -> mock(NativeInstallationJournal.class))
                .withBean(Clock.class, Clock::systemUTC);
    }
}
