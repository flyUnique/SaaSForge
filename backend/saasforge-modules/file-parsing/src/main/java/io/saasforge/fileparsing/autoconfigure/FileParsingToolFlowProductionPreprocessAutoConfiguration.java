package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessInvocation;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParseProductionPreprocessBindings;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowInvocationRouter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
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
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowCpuPolicyAutoConfiguration.class,FileParsingToolFlowTargetAutoConfiguration.class,
        FileParsingToolFlowPreprocessAutoConfiguration.class,FileParsingToolFlowNativeExecutionAutoConfiguration.class,FileParsingResourceAutoConfiguration.class},
        before=FileParsingToolFlowInvocationAutoConfiguration.class)
@EnableConfigurationProperties(FileParsingProperties.class)
@ConditionalOnBean(value={FileParseRequestRepository.class,FileParseProfileRepository.class,FileParseArtifactRepository.class,FileParseFlowPlanResolver.class,
        FileParseFlowTargetBindingPort.class,FileParseFlowArtifactAuthorityPort.class,FileParseFlowPreprocessRepository.class,FileParseArtifactPort.class,
        ProductionFlowArtifactAdapter.class,FileParsePreprocessRegistry.class,FileParseFlowNativeCallService.class,FileParseResourceAdmission.class,FileParseResourceCalls.class,FileParseToolRegistry.class},
        name="fileParseFlowCpuPolicy")
public class FileParsingToolFlowProductionPreprocessAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParsePreprocessInvocation.BindingResolver.class)
    public FileParsePreprocessInvocation.BindingResolver fileParseProductionPreprocessBindings(FileParseRequestRepository requests,FileParseProfileRepository profiles,
            FileParseArtifactRepository artifacts,FileParseFlowPlanResolver plans,FileParseFlowTargetBindingPort targets,FileParsingProperties properties,
            ObjectProvider<io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners> unitOwners) {
        return new FileParseProductionPreprocessBindings(requests,profiles,artifacts,plans,targets,properties,unitOwners::getObject);
    }
    @Bean("fileParseProductionPreprocessInvocationFactory")
    @ConditionalOnMissingBean(name="fileParseProductionPreprocessInvocationFactory")
    public FileParseFlowInvocationFactory fileParseProductionPreprocessInvocationFactory(FileParsePreprocessInvocation.BindingResolver bindings,FileParseFlowNativeCallService calls,
            FileParseFlowPreprocessRepository nativeResults,FileParseFlowArtifactAuthorityPort authority,FileParseArtifactPort files,ProductionFlowArtifactAdapter publication,
            FileParsePreprocessRegistry operations,FileParseResourceAdmission resources,@Qualifier("fileParseFlowCpuPolicy") FileParseResourcePolicy cpu,FileParseResourceCalls runner,
            ObjectProvider<io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners> unitOwners) {
        var executor=new FileParsePreprocessInvocation(bindings,calls,nativeResults,authority,files,publication,operations,resources,cpu,runner);
        return tools->{
            var supported=tools.list().stream().filter(FileParseProductionPreprocessBindings::supports)
                    .map(tool->new ToolRef(tool.descriptor().code(),tool.descriptor().version())).collect(Collectors.toSet());
            var result=new java.util.ArrayList<FileParseFlowInvocationFactory.Registration>();
            if(!supported.isEmpty())result.add(new FileParseFlowInvocationFactory.Registration("production.preprocess",Set.of(FileParseFlowOwner.Kind.PRODUCTION_STAGE),supported,executor));
            var unitTools=tools.list().stream().filter(FileParseProductionPreprocessBindings::supports)
                    .filter(tool->tool.descriptor().allowedStages().contains(io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT))
                    .map(tool->new ToolRef(tool.descriptor().code(),tool.descriptor().version())).collect(Collectors.toSet());
            if(unitOwners.getIfAvailable()!=null && !unitTools.isEmpty())result.add(new FileParseFlowInvocationFactory.Registration("production.preprocess.unit",Set.of(FileParseFlowOwner.Kind.PRODUCTION_UNIT),unitTools,executor));
            return List.copyOf(result);
        };
    }
}
