package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionArtifacts;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionInvocation;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseProductionExtractionBindings;
import io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingToolFlowCpuPolicyAutoConfiguration.class,FileParsingToolFlowTargetAutoConfiguration.class,
        FileParsingToolFlowPreprocessAutoConfiguration.class,FileParsingToolFlowNativeExecutionAutoConfiguration.class,
        FileParsingExecutionUnitPersistenceAutoConfiguration.class,FileParsingResourceAutoConfiguration.class},
        afterName={"io.saasforge.ocr.autoconfigure.OcrNativeAutoConfiguration","io.saasforge.ai.autoconfigure.AiNativeAutoConfiguration"},
        before=FileParsingToolFlowInvocationAutoConfiguration.class)
@EnableConfigurationProperties(FileParsingProperties.class)
@ConditionalOnBean(value={FileParseRequestRepository.class,FileParseProfileRepository.class,FileParseExecutionUnitRepository.class,FileParseStageReceiptRepository.class,
        FileParseArtifactRepository.class,FileParseFlowRunRepository.class,FileParseFlowPlanResolver.class,FileParseFlowTargetBindingPort.class,FileParseFlowArtifactAuthorityPort.class,
        FileParseFlowPreprocessRepository.class,FileParseArtifactPort.class,ProductionFlowArtifactAdapter.class,FileParseFlowNativeCallService.class,
        OcrNativeRecognitionRepository.class,AiNativeModelRepository.class,FileParseResourceAdmission.class,FileParseResourceCalls.class,FileParseToolRegistry.class},name="fileParseFlowCpuPolicy")
public class FileParsingToolFlowProductionExtractionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseProductionUnitFlowOwners.class)
    public FileParseProductionUnitFlowOwners fileParseProductionUnitFlowOwners(FileParseRequestRepository requests,FileParseStageReceiptRepository receipts,
            FileParseExecutionUnitRepository units,FileParseProfileRepository profiles,ObjectMapper json) {
        return new FileParseProductionUnitFlowOwners(requests,receipts,units,profiles,json);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseExtractionInvocation.BindingResolver.class)
    public FileParseExtractionInvocation.BindingResolver fileParseProductionExtractionBindings(FileParseRequestRepository requests,FileParseProfileRepository profiles,
            FileParseExecutionUnitRepository units,FileParseArtifactRepository artifacts,FileParseFlowPreprocessRepository nativeSources,FileParseFlowRunRepository runs,FileParseFlowPlanResolver plans,
            FileParseFlowTargetBindingPort targets,FileParseProductionUnitFlowOwners owners,FileParsingProperties properties,ObjectProvider<FileParseOcrNativeTargets> ocrTargets,
            ObjectProvider<io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets> aiTargets,
            ObjectProvider<io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests> aiRequests) {
        return new FileParseProductionExtractionBindings(requests,profiles,units,artifacts,nativeSources,runs,plans,targets,owners,properties,Optional.ofNullable(ocrTargets.getIfAvailable()),Optional.ofNullable(aiTargets.getIfAvailable()),Optional.ofNullable(aiRequests.getIfAvailable()));
    }
    @Bean
    @ConditionalOnMissingBean(FileParseExtractionArtifacts.class)
    public FileParseExtractionArtifacts fileParseExtractionArtifacts(FileParseFlowNativeCallService calls,FileParseFlowPreprocessRepository results,
            FileParseFlowArtifactAuthorityPort authority,FileParseArtifactPort files,ProductionFlowArtifactAdapter publication,FileParseResourceCalls runner) {
        return new FileParseExtractionArtifacts(calls,results,authority,files,publication,runner);
    }
    @Bean("fileParseProductionExtractionInvocationFactory")
    @ConditionalOnMissingBean(name="fileParseProductionExtractionInvocationFactory")
    public FileParseFlowInvocationFactory fileParseProductionExtractionInvocationFactory(FileParseExtractionInvocation.BindingResolver bindings,FileParseFlowNativeCallService calls,
            OcrNativeRecognitionRepository ocrFacts,ObjectProvider<NativeOcrRecognitionService> ocr,AiNativeModelRepository aiFacts,ObjectProvider<NativeAiModelTurnService> ai,
            FileParseFlowArtifactAuthorityPort authority,FileParseArtifactPort files,FileParseExtractionArtifacts artifacts,FileParseResourceAdmission resources,
            @Qualifier("fileParseFlowCpuPolicy") FileParseResourcePolicy cpu,FileParseResourceCalls runner,ObjectProvider<FileParseOcrNativeTargets> ocrTargets,
            ObjectProvider<io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets> aiTargets,
            ObjectProvider<io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests> aiRequests) {
        var nativeOcr=Optional.ofNullable(ocr.getIfAvailable());
        boolean ocrAvailable=nativeOcr.isPresent() && ocrTargets.getIfAvailable()!=null;
        boolean aiAvailable=ai.getIfAvailable()!=null && aiTargets.getIfAvailable()!=null && aiRequests.getIfAvailable()!=null;
        var invocation=new FileParseExtractionInvocation(bindings,calls,ocrFacts,nativeOcr,aiFacts,Optional.ofNullable(ai.getIfAvailable()),authority,files,artifacts,resources,cpu,runner);
        return tools->{
            var supported=tools.list().stream().filter(tool->FileParseProductionExtractionBindings.supports(tool,ocrAvailable,aiAvailable)).map(tool->new ToolRef(tool.descriptor().code(),tool.descriptor().version())).collect(Collectors.toSet());
            return supported.isEmpty()?List.of():List.of(new FileParseFlowInvocationFactory.Registration("production.extraction",Set.of(FileParseFlowOwner.Kind.PRODUCTION_UNIT),supported,invocation));
        };
    }
}
