package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseProductionRemoteBindings;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteArtifacts;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolFiles;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolInvocation;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionFlowOwners;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolExecutionProvider;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingManagedToolTargetsAutoConfiguration.class,FileParsingToolFlowProductionExtractionAutoConfiguration.class,
        FileParsingToolFlowProductionProofAutoConfiguration.class},before=FileParsingToolFlowInvocationAutoConfiguration.class)
@ConditionalOnBean(value={InternalArtifactApplicationService.class,FileParseArtifactPort.class,FileParseArtifactRepository.class,FileParseFlowPreprocessRepository.class,
        FileParseFlowArtifactAuthorityPort.class,io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository.class,ProductionFlowArtifactAdapter.class,FileParseFlowNativeCallService.class,FileParseRemoteToolCompletionService.class,
        FileParseRequestRepository.class,FileParseProfileRepository.class,FileParseFlowPlanResolver.class,FileParseFlowTargetBindingPort.class,
        FileParseProductionFlowOwners.class,FileParseProductionUnitFlowOwners.class,FileParseResourceAdmission.class,FileParseResourceCalls.class},name="fileParseFlowCpuPolicy")
public class FileParsingToolFlowProductionRemoteAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseRemoteToolFiles.class)
    public FileParseRemoteToolFiles fileParseRemoteToolFiles(InternalArtifactApplicationService files,FileParseFlowArtifactAuthorityPort authority,ObjectProvider<Clock> clock,io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository originals) {
        return new FileParseRemoteToolFiles(files,authority,clock.getIfAvailable(Clock::systemUTC),originals);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseRemoteArtifacts.class)
    public FileParseRemoteArtifacts fileParseRemoteArtifacts(FileParseFlowNativeCallService calls,FileParseFlowPreprocessRepository nativeFiles,
            FileParseFlowArtifactAuthorityPort authority,FileParseArtifactPort files,ProductionFlowArtifactAdapter publication,FileParseResourceCalls runner) {
        return new FileParseRemoteArtifacts(calls,nativeFiles,authority,files,publication,runner);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseProductionRemoteBindings.class)
    public FileParseProductionRemoteBindings fileParseProductionRemoteBindings(FileParseRequestRepository requests,FileParseProfileRepository profiles,
            FileParseArtifactRepository artifacts,FileParseFlowPlanResolver plans,FileParseFlowTargetBindingPort targets,FileParseProductionFlowOwners stages,
            FileParseProductionUnitFlowOwners units,List<FileParseRemoteToolExecutionProvider> producers,FileParseFlowArtifactAuthorityPort authority,
            FileParseRemoteToolFiles uploads,FileParseArtifactPort files,FileParseRemoteArtifacts publication,FileParsingProperties properties,ObjectProvider<Clock> clock) {
        return new FileParseProductionRemoteBindings(requests,profiles,artifacts,plans,targets,stages,units,producers,authority,uploads,files,publication,properties,clock.getIfAvailable(Clock::systemUTC));
    }
    @Bean("fileParseProductionRemoteInvocationFactory")
    @ConditionalOnMissingBean(name="fileParseProductionRemoteInvocationFactory")
    public FileParseFlowInvocationFactory fileParseProductionRemoteInvocationFactory(FileParseProductionRemoteBindings bindings,FileParseFlowPlanResolver plans,
            FileParseFlowNativeCallService calls,FileParseRemoteToolCompletionService completions,FileParseResourceAdmission resources,
            @Qualifier("fileParseFlowCpuPolicy") FileParseResourcePolicy cpu,FileParseResourceCalls runner,List<FileParseRemoteToolExecutionProvider> producers) {
        var invocation=new FileParseRemoteToolInvocation(bindings,plans,calls,completions,resources,cpu,runner);
        return tools->{
            var supported=tools.list().stream().filter(value->value instanceof FileParseRemoteTool remote
                && producers.stream().filter(producer->producer.producer()==remote.producer()).count()==1)
                .map(value->new ToolRef(value.descriptor().code(),value.descriptor().version())).collect(Collectors.toSet());
            return supported.isEmpty()?List.of():List.of(new FileParseFlowInvocationFactory.Registration("production.remote",Set.of(FileParseFlowOwner.Kind.PRODUCTION_STAGE,FileParseFlowOwner.Kind.PRODUCTION_UNIT),supported,invocation));
        };
    }
}
