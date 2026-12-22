package io.saasforge.sandbox.autoconfigure;

import io.saasforge.sandbox.port.SandboxInlineInputAdmission;
import org.springframework.beans.factory.ObjectProvider;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.sandbox.adapter.asynctask.SandboxOperationAsyncJobHandler;
import io.saasforge.sandbox.adapter.asynctask.SandboxOperationDeliveryCoordinator;
import io.saasforge.sandbox.adapter.file.FileSandboxArtifactAdapter;
import io.saasforge.sandbox.adapter.file.SandboxInternalArtifactBindingPolicy;
import io.saasforge.sandbox.application.SandboxOperationAcceptanceService;
import io.saasforge.sandbox.application.SandboxProviderBindingPreparationService;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.execution.ConfiguredSandboxSystemActorPolicy;
import io.saasforge.sandbox.application.execution.DefaultSandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxSystemActorPolicy;
import io.saasforge.sandbox.application.file.DefaultSandboxFileTransferFacade;
import io.saasforge.sandbox.application.file.SandboxFileTransferFacade;
import io.saasforge.sandbox.application.lifecycle.DefaultSandboxLifecycleFacade;
import io.saasforge.sandbox.application.lifecycle.SandboxLifecycleFacade;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.port.SandboxArtifactPort;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {SandboxRuntimeAutoConfiguration.class,SandboxNativePersistenceAutoConfiguration.class})
@ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SandboxRuntimeProperties.class)
public class SandboxAsyncTaskAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "sandboxIdSupplier")
    public Supplier<Long> sandboxIdSupplier() {
        return MybatisPlusIdGenerator::nextId;
    }

    @Bean
    @ConditionalOnMissingBean(name = "sandboxInternalArtifactBindingPolicy")
    public SandboxInternalArtifactBindingPolicy sandboxInternalArtifactBindingPolicy() {
        return new SandboxInternalArtifactBindingPolicy();
    }

    @Bean
    @ConditionalOnBean({
            SandboxOperationRepository.class,
            SandboxInstanceRepository.class,
            SandboxProviderRegistry.class,
            SandboxProviderBindingPreparationService.class,
            SandboxOperationAcceptanceService.class,
            SandboxProviderRequestCodec.class,
            SandboxProviderBindingProtector.class,
            SandboxProviderSessionProtector.class
    })
    @ConditionalOnMissingBean(name = "sandboxOperationAsyncJobHandler")
    public SandboxOperationAsyncJobHandler sandboxOperationAsyncJobHandler(
            SandboxOperationDeliveryCoordinator deliveryCoordinator,
            SandboxOperationRepository operations,
            SandboxProviderRegistry providerRegistry,
            SandboxProviderBindingPreparationService bindingPreparationService,
            SandboxOperationAcceptanceService acceptanceService,
            SandboxProviderRequestCodec requestCodec,
            SandboxProviderBindingProtector bindingProtector,
            SandboxProviderSessionProtector sessionProtector,
            Clock clock,
            ObjectProvider<io.saasforge.sandbox.port.SandboxNativeDispatchGuard> nativeGuards,
            ObjectProvider<SandboxInlineInputAdmission> inlineInputs
    ) {
        return new SandboxOperationAsyncJobHandler(
                deliveryCoordinator,
                operations,
                providerRegistry,
                bindingPreparationService,
                acceptanceService,
                requestCodec,
                bindingProtector,
                sessionProtector,
                clock,
                nativeGuards.getIfAvailable(),
                inlineInputs.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnBean({
            SandboxOperationRepository.class,
            SandboxInstanceRepository.class
    })
    @ConditionalOnMissingBean
    public SandboxOperationDeliveryCoordinator sandboxOperationDeliveryCoordinator(
            SandboxOperationRepository operations,
            SandboxInstanceRepository instances,
            Clock clock
    ) {
        return new SandboxOperationDeliveryCoordinator(operations, instances, clock);
    }

    @Bean
    @ConditionalOnBean({
            InternalArtifactApplicationService.class,
            FileApplicationService.class,
            SandboxWorkspaceArtifactRepository.class,
            io.saasforge.security.AppContextResolver.class
    })
    @ConditionalOnMissingBean(SandboxArtifactPort.class)
    public FileSandboxArtifactAdapter fileSandboxArtifactAdapter(
            InternalArtifactApplicationService internalArtifacts,
            FileApplicationService files,
            SandboxWorkspaceArtifactRepository artifacts,
            @Qualifier("sandboxIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            io.saasforge.security.AppContextResolver appContextResolver
    ) {
        return new FileSandboxArtifactAdapter(
                internalArtifacts,
                files,
                artifacts,
                idSupplier,
                clock,
                appContextResolver
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxSystemActorPolicy sandboxSystemActorPolicy(SandboxRuntimeProperties properties) {
        return new ConfiguredSandboxSystemActorPolicy(properties);
    }

    @Bean
    @ConditionalOnBean({
            SandboxGateway.class,
            SandboxInstanceRepository.class,
            SandboxOperationRepository.class
    })
    @ConditionalOnMissingBean(SandboxFileTransferFacade.class)
    public DefaultSandboxFileTransferFacade sandboxFileTransferFacade(
            SandboxGateway gateway,
            SandboxInstanceRepository instances,
            SandboxOperationRepository operations,
            SandboxRuntimeProperties properties,
            Clock clock
    ) {
        return new DefaultSandboxFileTransferFacade(
                gateway,
                instances,
                operations,
                properties,
                clock
        );
    }

    @Bean
    @ConditionalOnBean({
            SandboxGateway.class,
            SandboxOperationRepository.class
    })
    @ConditionalOnMissingBean(SandboxLifecycleFacade.class)
    public DefaultSandboxLifecycleFacade sandboxLifecycleFacade(
            SandboxGateway gateway,
            SandboxOperationRepository operations,
            SandboxRuntimeProperties properties,
            Clock clock
    ) {
        return new DefaultSandboxLifecycleFacade(
                gateway,
                operations,
                properties,
                clock
        );
    }
}
