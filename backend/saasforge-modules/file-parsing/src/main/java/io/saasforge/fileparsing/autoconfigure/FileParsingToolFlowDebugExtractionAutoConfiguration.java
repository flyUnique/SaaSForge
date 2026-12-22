package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowExtractionBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowExtractionInvocation;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowInvocationBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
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

@AutoConfiguration(after={FileParsingToolFlowDebugFilesAutoConfiguration.class,FileParsingToolFlowCpuPolicyAutoConfiguration.class,
        FileParsingToolFlowExtractionTargetsAutoConfiguration.class,FileParsingAiNativeTargetAutoConfiguration.class,FileParsingResourceAutoConfiguration.class},
        afterName={"io.saasforge.ocr.autoconfigure.OcrNativeAutoConfiguration","io.saasforge.ai.autoconfigure.AiNativeAutoConfiguration"},
        before=FileParsingToolFlowInvocationAutoConfiguration.class)
@EnableConfigurationProperties(FileParsingProperties.class)
@ConditionalOnBean(value={DebugFlowInvocationBindings.class,DebugFlowToolSources.class,DebugFlowOwnerAdapter.class,DebugFlowSourceAccess.class,
        DebugFlowToolReader.class,DebugFlowFileWriter.class,DebugFlowRetainedFileProof.class,FileParseFlowPlanResolver.class,FileParseFlowNativeCallService.class,
        FileParseResourceAdmission.class,FileParseResourceCalls.class,FileParseToolRegistry.class},name="fileParseFlowCpuPolicy")
public class FileParsingToolFlowDebugExtractionAutoConfiguration {
    @Bean @ConditionalOnMissingBean(DebugFlowExtractionInvocation.BindingResolver.class)
    public DebugFlowExtractionInvocation.BindingResolver debugFlowExtractionBindings(DebugFlowInvocationBindings bindings,DebugFlowToolSources sources,DebugFlowRetainedFileProof retained,FileParsingProperties properties,
            ObjectProvider<FileParseOcrNativeTargets> ocr,ObjectProvider<FileParseAiNativeTargets> ai,ObjectProvider<FileParseAiNativeRequests> requests) {
        return new DebugFlowExtractionBindings(bindings,sources,retained,properties,Optional.ofNullable(ocr.getIfAvailable()),Optional.ofNullable(ai.getIfAvailable()),Optional.ofNullable(requests.getIfAvailable()));
    }
    @Bean("fileParseDebugExtractionInvocationFactory") @ConditionalOnMissingBean(name="fileParseDebugExtractionInvocationFactory")
    public FileParseFlowInvocationFactory fileParseDebugExtractionInvocationFactory(DebugFlowExtractionInvocation.BindingResolver bindings,DebugFlowOwnerAdapter owners,
            DebugFlowSourceAccess access,DebugFlowToolSources sources,DebugFlowToolReader reader,DebugFlowFileWriter writer,FileParseFlowNativeCallService calls,
            ObjectProvider<NativeOcrRecognitionService> ocrService,ObjectProvider<OcrNativeRecognitionRepository> ocrFacts,ObjectProvider<FileParseOcrNativeTargets> ocrTargets,
            ObjectProvider<NativeAiModelTurnService> aiService,ObjectProvider<AiNativeModelRepository> aiFacts,ObjectProvider<FileParseAiNativeTargets> aiTargets,ObjectProvider<FileParseAiNativeRequests> requests,
            FileParseResourceAdmission resources,@Qualifier("fileParseFlowCpuPolicy") FileParseResourcePolicy cpu,FileParseResourceCalls runner,
            DebugFlowRetainedFileProof retained,FileParseFlowPlanResolver plans) {
        var ocr=ocrService.getIfAvailable()!=null && ocrFacts.getIfAvailable()!=null?Optional.of(new DebugFlowExtractionInvocation.OcrPorts(ocrFacts.getObject(),ocrService.getObject())):Optional.<DebugFlowExtractionInvocation.OcrPorts>empty();
        var ai=aiService.getIfAvailable()!=null && aiFacts.getIfAvailable()!=null?Optional.of(new DebugFlowExtractionInvocation.AiPorts(aiFacts.getObject(),aiService.getObject())):Optional.<DebugFlowExtractionInvocation.AiPorts>empty();
        boolean hasOcr=ocr.isPresent() && ocrTargets.getIfAvailable()!=null;
        boolean hasAi=ai.isPresent() && aiTargets.getIfAvailable()!=null && requests.getIfAvailable()!=null;
        var executor=new DebugFlowExtractionInvocation(bindings,owners,access,sources,reader,writer,calls,ocr,ai,resources,cpu,runner,retained,plans);
        return tools->{
            var supported=tools.list().stream().filter(tool->DebugFlowExtractionBindings.supports(tool,hasOcr,hasAi))
                    .map(tool->new ToolRef(tool.descriptor().code(),tool.descriptor().version())).collect(Collectors.toSet());
            return supported.isEmpty()?List.of():List.of(new FileParseFlowInvocationFactory.Registration("debug.extraction",Set.of(FileParseFlowOwner.Kind.DEBUG_CASE),supported,executor));
        };
    }
}
