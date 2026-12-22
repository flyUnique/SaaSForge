package io.saasforge.sandbox.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.sandbox.application.DefaultSandboxAsyncJobSubmitter;
import io.saasforge.sandbox.application.DefaultSandboxGateway;
import io.saasforge.sandbox.port.SandboxInlineInputAdmission;
import io.saasforge.sandbox.application.DefaultSandboxPortLeaseAuthority;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmitter;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxOperationAcceptanceService;
import io.saasforge.sandbox.application.SandboxOperationFactory;
import io.saasforge.sandbox.application.SandboxOperationResultCodec;
import io.saasforge.sandbox.application.SandboxProviderBindingPreparationService;
import io.saasforge.sandbox.application.SandboxProviderEventApplicationService;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.application.SandboxQueryService;
import io.saasforge.sandbox.application.SandboxRouteResolver;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.application.management.SandboxManagementQueryService;
import io.saasforge.sandbox.application.reconcile.SandboxExpiryReconciler;
import io.saasforge.sandbox.application.reconcile.SandboxOperationReconciler;
import io.saasforge.sandbox.adapter.metrics.MicrometerSandboxMetrics;
import io.saasforge.sandbox.adapter.metrics.NoopSandboxMetrics;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxMetrics;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxPortLeaseAuthority;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository;
import io.saasforge.sandbox.port.SandboxPortTargetCodec;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.port.SandboxProfileRepository;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.port.SandboxProviderEventIngress;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.port.SandboxTemplateRepository;
import io.saasforge.usage.port.UsageRecorder;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import io.micrometer.core.instrument.MeterRegistry;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

@AutoConfiguration(after = SandboxPersistenceAutoConfiguration.class)
@ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SandboxRuntimeProperties.class)
public class SandboxRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "sandboxIdSupplier")
    public Supplier<Long> sandboxIdSupplier() {
        return MybatisPlusIdGenerator::nextId;
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxRouteResolver sandboxRouteResolver(
            SandboxTemplateRepository templates,
            SandboxProfileRepository profiles,
            SandboxProviderRouteRepository routes
    ) {
        return new SandboxRouteResolver(templates, profiles, routes);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProviderRequestCodec sandboxProviderRequestCodec(ObjectMapper objectMapper) {
        return new SandboxProviderRequestCodec(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxOperationResultCodec sandboxOperationResultCodec(ObjectMapper objectMapper) {
        return new SandboxOperationResultCodec(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProviderRegistry sandboxProviderRegistry(
            ObjectProvider<SandboxProviderBinding> providerBindings
    ) {
        List<SandboxProviderBinding> bindings = providerBindings.orderedStream().toList();
        return SandboxProviderRegistry.from(bindings);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxMetrics sandboxMetrics(ObjectProvider<MeterRegistry> meterRegistry) {
        MeterRegistry registry = meterRegistry.getIfAvailable();
        return registry == null ? new NoopSandboxMetrics() : new MicrometerSandboxMetrics(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxOperationFactory sandboxOperationFactory(
            @Qualifier("sandboxIdSupplier") Supplier<Long> idSupplier,
            SandboxProviderRequestCodec requestCodec,
            Clock clock
    ) {
        return new SandboxOperationFactory(idSupplier, requestCodec, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxQueryService sandboxQueryService(
            SandboxInstanceRepository instances,
            SandboxOperationResultRepository operationResults,
            SandboxOperationResultCodec resultCodec
    ) {
        return new SandboxQueryService(instances, operationResults, resultCodec);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxAsyncJobSubmitter sandboxAsyncJobSubmitter(AsyncJobService asyncJobService) {
        return new DefaultSandboxAsyncJobSubmitter(asyncJobService,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProviderBindingPreparationService sandboxProviderBindingPreparationService(
            SandboxInstanceRepository instances,
            SandboxOperationRepository operations,
            SandboxProviderRegistry providerRegistry,
            SandboxProviderBindingProtector bindingProtector,
            Clock clock
    ) {
        return new SandboxProviderBindingPreparationService(
                instances,
                operations,
                providerRegistry,
                bindingProtector,
                clock
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxOperationAcceptanceService sandboxOperationAcceptanceService(
            SandboxInstanceRepository instances,
            SandboxProcessRepository processes,
            SandboxOperationRepository operations,
            SandboxOperationResultRepository operationResults,
            SandboxEventRepository events,
            SandboxPortLeaseRepository portLeases,
            SandboxProviderSessionProtector sessionProtector,
            SandboxOperationResultCodec resultCodec,
            @Qualifier("sandboxIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            SandboxMetrics metrics,
            UsageRecorder usage
    ) {
        return new SandboxOperationAcceptanceService(
                instances,
                processes,
                operations,
                operationResults,
                events,
                portLeases,
                sessionProtector,
                resultCodec,
                idSupplier,
                clock,
                metrics,
                usage
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxProviderEventIngress sandboxProviderEventApplicationService(
            SandboxOperationAcceptanceService acceptanceService
    ) {
        return new SandboxProviderEventApplicationService(acceptanceService);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxPortLeaseAuthority sandboxPortLeaseAuthority(
            SandboxInstanceRepository instances,
            SandboxPortLeaseRepository portLeases,
            @Qualifier("sandboxIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            SandboxPortTargetCodec targetCodec
    ) {
        return new DefaultSandboxPortLeaseAuthority(
                instances,
                portLeases,
                idSupplier,
                Duration.ofMinutes(10),
                clock,
                targetCodec
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxExpiryReconciler sandboxExpiryReconciler(
            SandboxInstanceRepository instances,
            SandboxGateway gateway,
            Clock clock
    ) {
        return new SandboxExpiryReconciler(instances, gateway, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxOperationReconciler sandboxOperationReconciler(
            SandboxOperationRepository operations,
            SandboxGateway gateway
    ) {
        return new SandboxOperationReconciler(operations, gateway);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxManagementQueryService sandboxManagementQueryService(
            SandboxInstanceRepository instances,
            SandboxProcessRepository processes,
            SandboxEventRepository events,
            SandboxOperationRepository operations,
            SandboxGateway gateway
    ) {
        return new SandboxManagementQueryService(instances, processes, events, operations, gateway);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.saasforge.sandbox.application.management.SandboxInteractionService sandboxInteractionService(
            SandboxInstanceRepository instances, SandboxProcessRepository processes, SandboxOperationRepository operations,
            SandboxGateway gateway, SandboxProviderRequestCodec requestCodec) {
        return new io.saasforge.sandbox.application.management.SandboxInteractionService(
                instances, processes, operations, gateway, requestCodec);
    }

    @Bean
    @ConditionalOnMissingBean
    public SandboxConfigurationService sandboxConfigurationService(
            SandboxConfigurationRepository repository,
            @Qualifier("sandboxIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            SandboxProviderRegistry providers,
            org.springframework.transaction.PlatformTransactionManager transactions,
            ObjectProvider<io.saasforge.sandbox.application.config.SandboxRouteCredentialMaintenance> routeCredentials
    ) {
        return new SandboxConfigurationService(repository, idSupplier, clock, providers,
                new org.springframework.transaction.support.TransactionTemplate(transactions),
                routeCredentials.getIfAvailable(() -> io.saasforge.sandbox.application.config.SandboxRouteCredentialMaintenance.NONE));
    }

    @Bean
    @ConditionalOnMissingBean(SandboxGateway.class)
    public DefaultSandboxGateway sandboxGateway(
            SandboxRouteResolver routeResolver,
            SandboxOperationFactory operationFactory,
            SandboxInstanceRepository instances,
            SandboxProcessRepository processes,
            SandboxOperationRepository operations,
            SandboxEventRepository events,
            SandboxQueryService queryService,
            SandboxAsyncJobSubmitter asyncJobSubmitter,
            Clock clock,
            ObjectProvider<SandboxInlineInputAdmission> inlineInputs
    ) {
        return new DefaultSandboxGateway(
                routeResolver,
                operationFactory,
                instances,
                processes,
                operations,
                events,
                queryService,
                asyncJobSubmitter,
                clock,
                inlineInputs.getIfAvailable()
        );
    }
}
