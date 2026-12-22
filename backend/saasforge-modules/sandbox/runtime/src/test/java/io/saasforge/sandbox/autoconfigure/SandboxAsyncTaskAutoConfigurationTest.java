package io.saasforge.sandbox.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.sandbox.adapter.asynctask.SandboxOperationAsyncJobHandler;
import io.saasforge.sandbox.adapter.file.FileSandboxArtifactAdapter;
import io.saasforge.sandbox.adapter.file.SandboxInternalArtifactBindingPolicy;
import io.saasforge.sandbox.application.SandboxOperationAcceptanceService;
import io.saasforge.sandbox.application.SandboxProviderBindingPreparationService;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.execution.DefaultSandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxSystemActorPolicy;
import io.saasforge.sandbox.application.file.DefaultSandboxFileTransferFacade;
import io.saasforge.sandbox.application.file.SandboxFileTransferFacade;
import io.saasforge.sandbox.application.lifecycle.DefaultSandboxLifecycleFacade;
import io.saasforge.sandbox.application.lifecycle.SandboxLifecycleFacade;
import io.saasforge.sandbox.port.SandboxArtifactPort;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SandboxAsyncTaskAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SandboxAsyncTaskAutoConfiguration.class, SandboxExecutionAutoConfiguration.class))
            .withPropertyValues("saasforge.sandbox.enabled=true")
            .withBean(SandboxOperationRepository.class, () -> mock(SandboxOperationRepository.class))
            .withBean(SandboxInstanceRepository.class, () -> mock(SandboxInstanceRepository.class))
            .withBean(SandboxProcessRepository.class, () -> mock(SandboxProcessRepository.class))
            .withBean(SandboxGateway.class, () -> mock(SandboxGateway.class))
            .withBean(SandboxProviderRegistry.class, () -> mock(SandboxProviderRegistry.class))
            .withBean(SandboxProviderBindingPreparationService.class, () -> mock(SandboxProviderBindingPreparationService.class))
            .withBean(SandboxOperationAcceptanceService.class, () -> mock(SandboxOperationAcceptanceService.class))
            .withBean(SandboxProviderRequestCodec.class, () -> new SandboxProviderRequestCodec(new tools.jackson.databind.json.JsonMapper()))
            .withBean(SandboxProviderBindingProtector.class, () -> mock(SandboxProviderBindingProtector.class))
            .withBean(SandboxProviderSessionProtector.class, () -> mock(SandboxProviderSessionProtector.class))
            .withBean(InternalArtifactApplicationService.class, () -> mock(InternalArtifactApplicationService.class))
            .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
            .withBean(SandboxWorkspaceArtifactRepository.class, () -> mock(SandboxWorkspaceArtifactRepository.class))
            .withBean(io.saasforge.security.AppContextResolver.class, () -> appId -> new io.saasforge.security.AppContext(appId, "test", "Test", 1))
            .withBean(Clock.class, () -> Clock.fixed(Instant.parse("2026-08-25T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void usesApplicationSuppliedFileTransferFacade() {
        SandboxFileTransferFacade transfers = mock(SandboxFileTransferFacade.class);
        runner.withBean(SandboxFileTransferFacade.class, () -> transfers).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(SandboxFileTransferFacade.class)
                    .hasSingleBean(SandboxExecutionFacade.class).doesNotHaveBean(DefaultSandboxFileTransferFacade.class);
            assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                    context.getBean(DefaultSandboxExecutionFacade.class), "fileTransfers")).isSameAs(transfers);
        });
    }

    @Test
    void registersSandboxAsyncHandlerArtifactPortAndArtifactPolicyWhenEnabled() {
        runner.run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(SandboxOperationAsyncJobHandler.class)
                .hasSingleBean(FileSandboxArtifactAdapter.class)
                .hasSingleBean(SandboxArtifactPort.class)
                .hasSingleBean(SandboxInternalArtifactBindingPolicy.class)
                .hasSingleBean(SandboxSystemActorPolicy.class)
                .hasSingleBean(DefaultSandboxExecutionFacade.class)
                .hasSingleBean(SandboxExecutionFacade.class)
                .hasSingleBean(DefaultSandboxFileTransferFacade.class)
                .hasSingleBean(SandboxFileTransferFacade.class)
                .hasSingleBean(DefaultSandboxLifecycleFacade.class)
                .hasSingleBean(SandboxLifecycleFacade.class));
    }

    @Test
    void staysDisabledUnlessSandboxIsEnabled() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SandboxAsyncTaskAutoConfiguration.class, SandboxExecutionAutoConfiguration.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(SandboxOperationAsyncJobHandler.class)
                        .doesNotHaveBean(SandboxArtifactPort.class)
                        .doesNotHaveBean(SandboxExecutionFacade.class)
                        .doesNotHaveBean(SandboxFileTransferFacade.class)
                        .doesNotHaveBean(SandboxLifecycleFacade.class));
    }
}
