package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.adapter.file.FileModuleContractFilePort;
import io.saasforge.contract.adapter.retention.ContractTemplatePreviewFileRetentionContributor;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.TemporaryFileLifecycleApplicationService;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.AuthorizationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractAdapterAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(ContractAdapterAutoConfiguration.class));

    @Test
    void registersTypedFilePortAndRetentionWhenDependenciesExist() {
        withRetentionDependencies(runner).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ContractFilePort.class);
            assertThat(context).hasSingleBean(FileModuleContractFilePort.class);
            assertThat(context).hasSingleBean(ContractTemplatePreviewFileRetentionContributor.class);

            FileModuleContractFilePort port = context.getBean(FileModuleContractFilePort.class);
            assertThat(port.findAvailablePreviewFile(
                    101L, 1L,
                    "ctpa-" + "a".repeat(64),
                    "FILE-1",
                    Instant.EPOCH
            )).isEmpty();
        });
    }

    @Test
    void missingRetentionPrerequisiteKeepsTypedFilePortHealthy() {
        withFileDependencies(runner).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ContractFilePort.class);
            assertThat(context).doesNotHaveBean(ContractTemplatePreviewFileRetentionContributor.class);
        });
    }

    @Test
    void missingTemporaryFileLifecycleKeepsTypedFilePortHealthyWithoutRetentionContributor() {
        withRetentionDependenciesWithoutLifecycle(runner)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ContractFilePort.class);
                    assertThat(context).doesNotHaveBean(ContractTemplatePreviewFileRetentionContributor.class);
                });
    }

    @Test
    void fileApplicationServiceAloneDoesNotRegisterTypedFilePort() {
        FileApplicationService fileService = mock(FileApplicationService.class);

        runner.withBean(FileApplicationService.class, () -> fileService).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ContractFilePort.class);
            assertThat(context).doesNotHaveBean(FileModuleContractFilePort.class);
        });
    }

    @Test
    void customFilePortAndRetentionWin() {
        ContractFilePort customPort = mock(ContractFilePort.class);
        ContractTemplatePreviewFileRetentionContributor customRetention =
                mock(ContractTemplatePreviewFileRetentionContributor.class);
        withRetentionDependencies(runner)
                .withBean(ContractFilePort.class, () -> customPort)
                .withBean(ContractTemplatePreviewFileRetentionContributor.class, () -> customRetention)
                .run(context -> {
                    assertThat(context).hasSingleBean(ContractFilePort.class);
                    assertThat(context.getBean(ContractFilePort.class)).isSameAs(customPort);
                    assertThat(context).doesNotHaveBean(FileModuleContractFilePort.class);
                    assertThat(context).hasSingleBean(ContractTemplatePreviewFileRetentionContributor.class);
                    assertThat(context.getBean(ContractTemplatePreviewFileRetentionContributor.class))
                            .isSameAs(customRetention);
                });
    }

    private static ApplicationContextRunner withRetentionDependencies(ApplicationContextRunner contextRunner) {
        return withRetentionDependenciesWithoutLifecycle(contextRunner)
                .withBean(TemporaryFileLifecycleApplicationService.class,
                        () -> mock(TemporaryFileLifecycleApplicationService.class));
    }

    private static ApplicationContextRunner withRetentionDependenciesWithoutLifecycle(
            ApplicationContextRunner contextRunner
    ) {
        return withFileDependencies(contextRunner)
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(ContractTemplateRepository.class, () -> mock(ContractTemplateRepository.class))
                .withBean(ContractTemplateVersionRepository.class,
                        () -> mock(ContractTemplateVersionRepository.class))
                .withBean(ContractInstanceRepository.class, () -> mock(ContractInstanceRepository.class))
                .withBean(AuthorizationPort.class, () -> mock(AuthorizationPort.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ObjectMapper.class, ObjectMapper::new);
    }

    private static ApplicationContextRunner withFileDependencies(ApplicationContextRunner contextRunner) {
        return contextRunner
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(FileRepository.class, () -> mock(FileRepository.class))
                .withBean(org.springframework.transaction.PlatformTransactionManager.class, () -> mock(org.springframework.transaction.PlatformTransactionManager.class));
    }
}
