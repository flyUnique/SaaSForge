package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskProperties;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseManagedFunctionToolExecution;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseManagedFunctionToolTargets;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.port.toolflow.FileParseToolFunctionDefinitionProvider;
import io.saasforge.managedfunction.application.FunctionDefinitionRegistry;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionAutoConfiguration;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionNativeAutoConfiguration;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionWritebackProperties;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={ManagedFunctionAutoConfiguration.class,ManagedFunctionNativeAutoConfiguration.class,FileParsingRemoteToolAutoConfiguration.class},
        before=FileParsingToolFlowTargetAutoConfiguration.class)
@ConditionalOnBean({FunctionDefinitionRegistry.class,ManagedFunctionRouteSource.class,FileParseToolEnvelopeCodec.class})
@EnableConfigurationProperties(FileParsingProperties.class)
public class FileParsingManagedToolTargetsAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseManagedFunctionToolTargets.class)
    public FileParseManagedFunctionToolTargets fileParseManagedFunctionToolTargets(FunctionDefinitionRegistry registry,List<FileParseToolFunctionDefinitionProvider> definitions,
            ManagedFunctionRouteSource routes,List<RemoteFunctionInvoker> invokers,List<FileParseResourceRegistration> resources,FileParsingProperties properties,
            ObjectProvider<ManagedFunctionWritebackProperties> callbacks,ObjectProvider<AsyncJobWritebackTokenService> tokens,ObjectProvider<AsyncTaskProperties> async) {
        Optional<URI> base=Optional.empty();var callback=callbacks.getIfAvailable();var settings=async.getIfAvailable();
        if(callback!=null && callback.isConfigured() && tokens.getIfAvailable()!=null && settings!=null && settings.writebackToken().activeKeyId()!=null)
            base=Optional.of(callback.requireBaseUri());
        return new FileParseManagedFunctionToolTargets(registry,definitions,routes,invokers,resources,properties,base);
    }
    @Bean
    @ConditionalOnBean({ManagedFunctionNativeInvocationRepository.class,ManagedFunctionNativeInvocationService.class})
    @ConditionalOnMissingBean(FileParseManagedFunctionToolExecution.class)
    public FileParseManagedFunctionToolExecution fileParseManagedFunctionToolExecution(FileParseManagedFunctionToolTargets targets,
            ManagedFunctionNativeInvocationRepository repository,ManagedFunctionNativeInvocationService service,FileParseToolEnvelopeCodec codec) {
        return new FileParseManagedFunctionToolExecution(targets,repository,service,codec);
    }
}
