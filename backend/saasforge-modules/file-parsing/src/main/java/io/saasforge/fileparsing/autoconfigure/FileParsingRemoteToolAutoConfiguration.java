package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolSources;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionNativeInspection;
import io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionToolSource;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionNativeAutoConfiguration;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@AutoConfiguration(after={ManagedFunctionNativeAutoConfiguration.class,FileParsingSchedulingAutoConfiguration.class})
public class FileParsingRemoteToolAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseToolEnvelopeCodec.class)
    public FileParseToolEnvelopeCodec fileParseToolEnvelopeCodec() {return new FileParseToolEnvelopeCodec(JsonContractSupport.strictMapper());}
    @Bean
    @ConditionalOnMissingBean(ManagedFunctionToolSource.class)
    @ConditionalOnBean(ManagedFunctionNativeInvocationRepository.class)
    public ManagedFunctionToolSource managedFunctionToolSource(ManagedFunctionNativeInvocationRepository repository,FileParseToolEnvelopeCodec codec) {
        return new ManagedFunctionToolSource(repository,codec);
    }
    @Bean
    @Primary
    @ConditionalOnMissingBean(FileParseRemoteToolSources.class)
    public FileParseRemoteToolSources fileParseRemoteToolSources(List<FileParseRemoteToolSourcePort.ProducerSource> sources) {return new FileParseRemoteToolSources(sources);}
    @Bean
    @ConditionalOnMissingBean(FileParseRemoteToolCompletionService.class)
    public FileParseRemoteToolCompletionService fileParseRemoteToolCompletionService(FileParseRemoteToolSources sources) {return new FileParseRemoteToolCompletionService(sources);}
    @Bean
    @ConditionalOnMissingBean(ManagedFunctionNativeInspection.class)
    @ConditionalOnBean({ManagedFunctionNativeInvocationRepository.class,FileParseResourceAdmission.class})
    public ManagedFunctionNativeInspection managedFunctionNativeInspection(ManagedFunctionNativeInvocationRepository repository,FileParseToolEnvelopeCodec codec,FileParseResourceAdmission resources) {
        return new ManagedFunctionNativeInspection(repository,codec,resources);
    }
}
