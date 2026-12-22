package io.saasforge.managedfunction.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.adapter.binding.DefaultManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.adapter.binding.DefaultManagedFunctionRouteBindingService;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.adapter.remote.AliyunFcRemoteFunctionInvoker;
import io.saasforge.managedfunction.adapter.remote.DirectHttpRemoteFunctionInvoker;
import io.saasforge.managedfunction.adapter.remote.HuaweiFunctionGraphRemoteFunctionInvoker;
import io.saasforge.managedfunction.adapter.remote.TencentScfRemoteFunctionInvoker;
import io.saasforge.managedfunction.application.FunctionDefinitionRegistry;
import io.saasforge.managedfunction.application.ConfiguredManagedFunctionControlPlaneProfileResolver;
import io.saasforge.managedfunction.application.RepositoryManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionGlobalRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBindingService;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBootstrap;
import io.saasforge.managedfunction.application.ManagedFunctionRoutePublisher;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSelector;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionRouteValidator;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.application.ManagedFunctionSessionControllerRegistry;
import io.saasforge.managedfunction.port.FunctionDefinitionProvider;
import io.saasforge.managedfunction.port.LocalFunctionExecutor;
import io.saasforge.managedfunction.port.ManagedFunctionOwnedAsyncAuthority;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneProfileResolver;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;
import io.saasforge.managedfunction.port.ManagedFunctionSessionController;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.net.http.HttpClient;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

@AutoConfiguration
@EnableConfigurationProperties({ManagedFunctionProperties.class, ManagedFunctionWritebackProperties.class})
public class ManagedFunctionAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ObjectMapper managedFunctionObjectMapper() {
        return new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    }

    @Bean
    @ConditionalOnMissingBean
    public ManagedFunctionEnvelopeCodec managedFunctionEnvelopeCodec(ObjectMapper objectMapper) {
        return new ManagedFunctionEnvelopeCodec(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public FunctionDefinitionRegistry functionDefinitionRegistry(
            List<FunctionDefinitionProvider> providers
    ) {
        return new FunctionDefinitionRegistry(providers);
    }

    @Bean
    @ConditionalOnMissingBean
    public ManagedFunctionRouteSelector managedFunctionRouteSelector() {
        return new ManagedFunctionRouteSelector();
    }

    @Bean
    @ConditionalOnMissingBean
    public ManagedFunctionSessionControllerRegistry managedFunctionSessionControllerRegistry(
            List<ManagedFunctionSessionController> controllers
    ) {
        return new ManagedFunctionSessionControllerRegistry(controllers);
    }

    @Bean
    @ConditionalOnMissingBean
    public ManagedFunctionControlPlaneProfileResolver managedFunctionControlPlaneProfileResolver(
            ManagedFunctionProperties properties
    ) {
        return new ConfiguredManagedFunctionControlPlaneProfileResolver(properties.controlPlaneProfiles());
    }

    @Bean
    @ConditionalOnMissingBean
    public ManagedFunctionRouteValidator managedFunctionRouteValidator(
            ManagedFunctionProperties properties
    ) {
        return new ManagedFunctionRouteValidator(properties.endpointValidator());
    }

    @Bean
    @ConditionalOnMissingBean
    public ManagedFunctionRouteSource managedFunctionRouteSource(
            ManagedFunctionRouteRepository repository
    ) {
        return new RepositoryManagedFunctionRouteSource(repository);
    }

    @Bean
    @ConditionalOnMissingBean
    public ManagedFunctionRouteBindingService managedFunctionRouteBindingService(
            ManagedFunctionRouteSource routeSource,
            ManagedFunctionRouteSelector routeSelector,
            ObjectProvider<ManagedFunctionGlobalRouteSource> globalRouteSourceProvider
    ) {
        return new DefaultManagedFunctionRouteBindingService(
                routeSource,
                routeSelector,
                Optional.ofNullable(globalRouteSourceProvider.getIfAvailable())
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public ManagedFunctionRoutePublisher managedFunctionRoutePublisher(
            ManagedFunctionRouteRepository repository,
            ManagedFunctionRouteValidator validator,
            ObjectProvider<Clock> clockProvider
    ) {
        return new ManagedFunctionRoutePublisher(
                repository,
                validator,
                clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }

    @Bean
    @ConditionalOnProperty(
            prefix = "saasforge.managed-function",
            name = "bootstrap-from-config",
            havingValue = "true",
            matchIfMissing = true
    )
    @ConditionalOnMissingBean
    public ManagedFunctionRouteBootstrap managedFunctionRouteBootstrap(
            ManagedFunctionProperties properties,
            ManagedFunctionRouteRepository repository,
            ManagedFunctionRouteValidator validator,
            ObjectProvider<Clock> clockProvider
    ) {
        return new ManagedFunctionRouteBootstrap(
                properties,
                repository,
                validator,
                clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public DirectHttpRemoteFunctionInvoker directHttpRemoteFunctionInvoker(
            ManagedFunctionEnvelopeCodec envelopeCodec,
            ManagedFunctionProperties properties
    ) {
        return new DirectHttpRemoteFunctionInvoker(
                HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
                envelopeCodec,
                properties.endpointValidator()
        );
    }

    @Bean
    @ConditionalOnBean(com.aliyun.fc20230330.Client.class)
    @ConditionalOnMissingBean
    public AliyunFcRemoteFunctionInvoker aliyunFcRemoteFunctionInvoker(
            com.aliyun.fc20230330.Client client,
            ManagedFunctionEnvelopeCodec envelopeCodec
    ) {
        return new AliyunFcRemoteFunctionInvoker(client, envelopeCodec);
    }

    @Bean
    @ConditionalOnBean(com.tencentcloudapi.scf.v20180416.ScfClient.class)
    @ConditionalOnMissingBean
    public TencentScfRemoteFunctionInvoker tencentScfRemoteFunctionInvoker(
            com.tencentcloudapi.scf.v20180416.ScfClient client,
            ManagedFunctionEnvelopeCodec envelopeCodec
    ) {
        return new TencentScfRemoteFunctionInvoker(client, envelopeCodec);
    }

    @Bean
    @ConditionalOnBean(com.huaweicloud.sdk.functiongraph.v2.FunctionGraphClient.class)
    @ConditionalOnMissingBean
    public HuaweiFunctionGraphRemoteFunctionInvoker huaweiFunctionGraphRemoteFunctionInvoker(
            com.huaweicloud.sdk.functiongraph.v2.FunctionGraphClient client,
            ManagedFunctionEnvelopeCodec envelopeCodec,
            ObjectMapper objectMapper
    ) {
        return new HuaweiFunctionGraphRemoteFunctionInvoker(client, envelopeCodec, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public ManagedFunctionService managedFunctionService(
            FunctionDefinitionRegistry registry,
            ManagedFunctionRouteSelector routeSelector,
            ManagedFunctionRouteSource routeSource,
            List<LocalFunctionExecutor> localExecutors,
            List<RemoteFunctionInvoker> remoteInvokers,
            ManagedFunctionEnvelopeCodec envelopeCodec,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<ManagedFunctionService.AsyncInvocationSupport> asyncSupportProvider,
            ManagedFunctionRouteBindingService bindingService,
            ManagedFunctionBoundInvocationService boundInvocation,
            ObjectProvider<ManagedFunctionOwnedAsyncAuthority> ownedAsyncAuthorities
    ) {
        return new ManagedFunctionService(
                registry,
                routeSelector,
                routeSource,
                localExecutors,
                remoteInvokers,
                envelopeCodec,
                clockProvider.getIfAvailable(Clock::systemUTC),
                asyncSupportProvider.getIfAvailable(), bindingService, boundInvocation, ownedAsyncAuthorities.orderedStream().toList()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public ManagedFunctionBoundInvocationService managedFunctionBoundInvocationService(
            FunctionDefinitionRegistry registry,
            List<LocalFunctionExecutor> localExecutors,
            List<RemoteFunctionInvoker> remoteInvokers,
            ManagedFunctionEnvelopeCodec envelopeCodec,
            ObjectProvider<Clock> clockProvider
    ) {
        return new DefaultManagedFunctionBoundInvocationService(
                registry,
                localExecutors,
                remoteInvokers,
                envelopeCodec,
                clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }

}
