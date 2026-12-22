package io.saasforge.sandbox.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.sandbox.application.DefaultSandboxGateway;
import io.saasforge.sandbox.application.DefaultSandboxPortLeaseAuthority;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmitter;
import io.saasforge.sandbox.application.SandboxOperationAcceptanceService;
import io.saasforge.sandbox.application.SandboxOperationFactory;
import io.saasforge.sandbox.application.SandboxOperationResultCodec;
import io.saasforge.sandbox.application.SandboxProviderBindingPreparationService;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.application.SandboxQueryService;
import io.saasforge.sandbox.application.SandboxRouteResolver;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.application.management.SandboxManagementQueryService;
import io.saasforge.sandbox.application.reconcile.SandboxExpiryReconciler;
import io.saasforge.sandbox.application.reconcile.SandboxOperationReconciler;
import io.saasforge.sandbox.adapter.metrics.MicrometerSandboxMetrics;
import io.saasforge.sandbox.adapter.metrics.NoopSandboxMetrics;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxMetrics;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository;
import io.saasforge.sandbox.port.SandboxPortLeaseAuthority;
import io.saasforge.sandbox.port.SandboxPortTargetCodec;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.port.SandboxProfileRepository;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.port.SandboxProviderInboxRepository;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.port.SandboxTemplateRepository;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SandboxRuntimeAutoConfigurationTest {

    @Test
    void registersRuntimeApplicationBeansWithoutAnAuditPublisher() {
        runtimeContext()
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(DefaultSandboxGateway.class)
                        .hasSingleBean(SandboxRouteResolver.class)
                        .hasSingleBean(SandboxProviderRequestCodec.class)
                        .hasSingleBean(SandboxOperationResultCodec.class)
                        .hasSingleBean(SandboxOperationFactory.class)
                        .hasSingleBean(SandboxProviderBindingPreparationService.class)
                        .hasSingleBean(SandboxOperationAcceptanceService.class)
                        .hasSingleBean(DefaultSandboxPortLeaseAuthority.class)
                        .hasSingleBean(SandboxExpiryReconciler.class)
                        .hasSingleBean(SandboxOperationReconciler.class)
                        .hasSingleBean(SandboxManagementQueryService.class)
                        .hasSingleBean(io.saasforge.sandbox.application.management.SandboxInteractionService.class)
                        .hasSingleBean(SandboxConfigurationService.class)
                        .hasSingleBean(SandboxProviderRegistry.class)
                        .hasSingleBean(SandboxMetrics.class)
                        .hasSingleBean(SandboxQueryService.class)
                        .hasSingleBean(SandboxAsyncJobSubmitter.class));
    }

    @Test
    void registersNoopMetricsWhenMeterRegistryIsAbsent() {
        runtimeContext()
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(NoopSandboxMetrics.class));
    }

    @Test
    void registersMicrometerMetricsWhenMeterRegistryExists() {
        runtimeContext()
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(MicrometerSandboxMetrics.class)
                        .hasSingleBean(SandboxMetrics.class));
    }

    @Test
    void honorsCustomGatewayOverride() {
        runtimeContext()
                .withBean(io.saasforge.sandbox.application.SandboxGateway.class, () -> mock(io.saasforge.sandbox.application.SandboxGateway.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(DefaultSandboxGateway.class));
    }

    @Test
    void staysDisabledUnlessSandboxIsExplicitlyEnabled() {
        runtimeContextWithoutProperty()
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(DefaultSandboxGateway.class)
                        .doesNotHaveBean(DefaultSandboxPortLeaseAuthority.class));
    }

    @Test
    void startsWithAnEmptyProviderRegistryWhenNoProviderIsEnabled() {
        runtimeContextWithoutProperty()
                .withPropertyValues("saasforge.sandbox.enabled=true")
                .withBean(SandboxTemplateRepository.class, () -> mock(SandboxTemplateRepository.class))
                .withBean(SandboxProfileRepository.class, () -> mock(SandboxProfileRepository.class))
                .withBean(SandboxProviderRouteRepository.class, () -> mock(SandboxProviderRouteRepository.class))
                .withBean(SandboxInstanceRepository.class, () -> mock(SandboxInstanceRepository.class))
                .withBean(SandboxProcessRepository.class, () -> mock(SandboxProcessRepository.class))
                .withBean(SandboxOperationRepository.class, () -> mock(SandboxOperationRepository.class))
                .withBean(SandboxOperationResultRepository.class, () -> mock(SandboxOperationResultRepository.class))
                .withBean(SandboxEventRepository.class, () -> mock(SandboxEventRepository.class))
                .withBean(SandboxProviderInboxRepository.class, () -> mock(SandboxProviderInboxRepository.class))
                .withBean(SandboxPortLeaseRepository.class, () -> mock(SandboxPortLeaseRepository.class))
                .withBean(SandboxProviderBindingProtector.class, () -> mock(SandboxProviderBindingProtector.class))
                .withBean(SandboxProviderSessionProtector.class, () -> mock(SandboxProviderSessionProtector.class))
                .withBean(SandboxPortTargetCodec.class, () -> mock(SandboxPortTargetCodec.class))
                .withBean(SandboxConfigurationRepository.class, () -> mock(SandboxConfigurationRepository.class))
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                        () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .run(context -> {
                    assertThat(context)
                            .hasNotFailed()
                            .hasSingleBean(SandboxProviderRegistry.class)
                            .hasSingleBean(SandboxConfigurationService.class)
                            .hasSingleBean(DefaultSandboxGateway.class);
                    assertThat(context.getBean(SandboxProviderRegistry.class).listRegistered()).isEmpty();
                });
    }

    @Test
    void failsClosedWhenSessionProtectorIsMissing() {
        runtimeContextWithoutProperty()
                .withPropertyValues("saasforge.sandbox.enabled=true")
                .withBean(SandboxTemplateRepository.class, () -> mock(SandboxTemplateRepository.class))
                .withBean(SandboxProfileRepository.class, () -> mock(SandboxProfileRepository.class))
                .withBean(SandboxProviderRouteRepository.class, () -> mock(SandboxProviderRouteRepository.class))
                .withBean(SandboxInstanceRepository.class, () -> mock(SandboxInstanceRepository.class))
                .withBean(SandboxProcessRepository.class, () -> mock(SandboxProcessRepository.class))
                .withBean(SandboxOperationRepository.class, () -> mock(SandboxOperationRepository.class))
                .withBean(SandboxOperationResultRepository.class, () -> mock(SandboxOperationResultRepository.class))
                .withBean(SandboxEventRepository.class, () -> mock(SandboxEventRepository.class))
                .withBean(SandboxProviderInboxRepository.class, () -> mock(SandboxProviderInboxRepository.class))
                .withBean(SandboxPortLeaseRepository.class, () -> mock(SandboxPortLeaseRepository.class))
                .withBean(SandboxProviderBindingProtector.class, () -> mock(SandboxProviderBindingProtector.class))
                .withBean(SandboxConfigurationRepository.class, () -> mock(SandboxConfigurationRepository.class))
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                        () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
                .withBean(SandboxProviderRegistry.class, () -> SandboxProviderRegistry.from(List.of(mockProviderBinding())))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .run(context -> assertThat(context).hasFailed());
    }

    private static ApplicationContextRunner runtimeContext() {
        return runtimeContextWithoutPortTargetProtector()
                .withBean(SandboxPortTargetCodec.class, () -> mock(SandboxPortTargetCodec.class));
    }

    @Test
    void failsClosedWhenPortTargetProtectorIsMissing() {
        runtimeContextWithoutPortTargetProtector().run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("SandboxPortTargetCodec");
        });
    }

    private static ApplicationContextRunner runtimeContextWithoutPortTargetProtector() {
        return runtimeContextWithoutProperty()
                .withPropertyValues("saasforge.sandbox.enabled=true")
                .withBean(SandboxTemplateRepository.class, () -> mock(SandboxTemplateRepository.class))
                .withBean(SandboxProfileRepository.class, () -> mock(SandboxProfileRepository.class))
                .withBean(SandboxProviderRouteRepository.class, () -> mock(SandboxProviderRouteRepository.class))
                .withBean(SandboxInstanceRepository.class, () -> mock(SandboxInstanceRepository.class))
                .withBean(SandboxProcessRepository.class, () -> mock(SandboxProcessRepository.class))
                .withBean(SandboxOperationRepository.class, () -> mock(SandboxOperationRepository.class))
                .withBean(SandboxOperationResultRepository.class, () -> mock(SandboxOperationResultRepository.class))
                .withBean(SandboxEventRepository.class, () -> mock(SandboxEventRepository.class))
                .withBean(SandboxProviderInboxRepository.class, () -> mock(SandboxProviderInboxRepository.class))
                .withBean(SandboxPortLeaseRepository.class, () -> mock(SandboxPortLeaseRepository.class))
                .withBean(SandboxProviderBindingProtector.class, () -> mock(SandboxProviderBindingProtector.class))
                .withBean(SandboxProviderSessionProtector.class, () -> mock(SandboxProviderSessionProtector.class))
                .withBean(SandboxConfigurationRepository.class, () -> mock(SandboxConfigurationRepository.class))
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                        () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
                .withBean(SandboxProviderBinding.class, SandboxRuntimeAutoConfigurationTest::mockProviderBinding)
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class));
    }

    private static ApplicationContextRunner runtimeContextWithoutProperty() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SandboxRuntimeAutoConfiguration.class))
                .withBean(io.saasforge.usage.port.UsageRecorder.class,
                        () -> mock(io.saasforge.usage.port.UsageRecorder.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, () -> Clock.fixed(Instant.parse("2026-08-25T10:00:00Z"), ZoneOffset.UTC));
    }

    private static SandboxProviderBinding mockProviderBinding() {
        io.saasforge.sandbox.provider.SandboxProvider provider = mock(io.saasforge.sandbox.provider.SandboxProvider.class);
        io.saasforge.sandbox.provider.SandboxLifecycleProvider lifecycle = mock(io.saasforge.sandbox.provider.SandboxLifecycleProvider.class);
        io.saasforge.sandbox.provider.SandboxProcessProvider process = mock(io.saasforge.sandbox.provider.SandboxProcessProvider.class);
        io.saasforge.sandbox.provider.SandboxFilesystemProvider filesystem = mock(io.saasforge.sandbox.provider.SandboxFilesystemProvider.class);
        io.saasforge.sandbox.provider.SandboxNetworkProvider network = mock(io.saasforge.sandbox.provider.SandboxNetworkProvider.class);
        io.saasforge.sandbox.provider.SandboxSnapshotProvider snapshot = mock(io.saasforge.sandbox.provider.SandboxSnapshotProvider.class);
        org.mockito.Mockito.when(provider.providerCode()).thenReturn("fake-sandbox");
        org.mockito.Mockito.when(provider.protocolVersion()).thenReturn("v1");
        org.mockito.Mockito.when(provider.conformanceDeclaration())
                .thenReturn(io.saasforge.sandbox.provider.SandboxProviderConformanceDeclaration.completeBaseline());
        return new SandboxProviderBinding("fake-sandbox", "v1", provider, lifecycle, process, filesystem, network, snapshot);
    }
}
