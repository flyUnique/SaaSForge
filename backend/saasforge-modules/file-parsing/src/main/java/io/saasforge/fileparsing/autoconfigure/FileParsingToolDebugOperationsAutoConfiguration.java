package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.fileparsing.adapter.ai.ToolDebugAiRequests;
import io.saasforge.fileparsing.adapter.tooldebug.BuiltinToolDebugOperations;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperationRegistry;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingRuntimeAutoConfiguration.class,FileParsingResourceAutoConfiguration.class,FileParsingToolFlowExtractionTargetsAutoConfiguration.class},afterName={"io.saasforge.ocr.autoconfigure.OcrNativeIdentityAutoConfiguration","io.saasforge.ai.autoconfigure.AiNativeIdentityAutoConfiguration"})
@org.springframework.boot.context.properties.EnableConfigurationProperties(io.saasforge.fileparsing.config.FileParsingProperties.class)
@ConditionalOnBean({FileParseProjectionTransformRegistry.class,ObjectMapper.class,io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry.class})
public class FileParsingToolDebugOperationsAutoConfiguration {
    @Bean @ConditionalOnBean(io.saasforge.ai.port.AiOutputValidator.class) @ConditionalOnMissingBean(ToolDebugAiRequests.class)
    public ToolDebugAiRequests toolDebugAiRequests(io.saasforge.ai.port.AiOutputValidator validator,ObjectMapper json,io.saasforge.fileparsing.config.FileParsingProperties properties) {
        return new ToolDebugAiRequests(validator,json,properties.getAi());
    }
    @Bean @ConditionalOnMissingBean(ToolDebugOperationRegistry.class)
    public ToolDebugOperationRegistry toolDebugOperationRegistry(FileParseProjectionTransformRegistry transforms,ObjectMapper json,
            io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry catalog,
            ObjectProvider<FileParsePreprocessRegistry> preprocess,ObjectProvider<FileParseResourceAdmission> resources,
            @Qualifier("fileParseFlowCpuPolicy") ObjectProvider<FileParseResourcePolicy> cpu,ObjectProvider<FileParseResourceCalls> calls,
            ObjectProvider<FileParseOcrNativeTargets> ocrTargets,ObjectProvider<io.saasforge.ocr.port.OcrExecutionProfileCatalog> ocrProfiles,ObjectProvider<OcrNativeRecognitionRepository> ocrFacts,ObjectProvider<NativeOcrRecognitionService> ocr,
            ObjectProvider<FileParseAiNativeTargets> aiTargets,ObjectProvider<AiUseCaseRepository> useCases,ObjectProvider<ToolDebugAiRequests> requests,ObjectProvider<AiNativeModelRepository> aiFacts,ObjectProvider<NativeAiModelTurnService> ai,
            ObjectProvider<ExpressionCompiler> compiler,ObjectProvider<ExpressionEvaluator> evaluator,ObjectProvider<ExpressionProviderDescriptorResolver> expressionProviders,ObjectProvider<io.saasforge.ocr.port.OcrNativeIdentityLookup> ocrIdentityLookup,ObjectProvider<io.saasforge.ai.port.AiNativeIdentityLookup> aiIdentityLookup,io.saasforge.fileparsing.config.FileParsingProperties properties,ObjectProvider<io.saasforge.ai.port.AiNativeModelTargetResolver> aiModels,ObjectProvider<io.saasforge.ocr.application.SynchronousOcrRecognitionService> synchronous,ObjectProvider<java.time.Clock> clocks,List<ToolDebugOperation> extensions) {
        var dependencies=new BuiltinToolDebugOperations.Dependencies(preprocess.getIfAvailable(),transforms,
                resources.getIfAvailable(),cpu.getIfAvailable(),calls.getIfAvailable(),ocrTargets.getIfAvailable(),ocrProfiles.getIfAvailable(),ocrFacts.getIfAvailable(),ocr.getIfAvailable(),
                aiTargets.getIfAvailable(),useCases.getIfAvailable(),requests.getIfAvailable(),aiFacts.getIfAvailable(),ai.getIfAvailable(),compiler.getIfAvailable(),evaluator.getIfAvailable(),expressionProviders.getIfAvailable(),ocrIdentityLookup.getIfAvailable(),aiIdentityLookup.getIfAvailable(),json,new BuiltinToolDebugOperations.ExecutionPolicy(properties,aiModels.getIfAvailable(),synchronous.getIfAvailable(),clocks.getIfAvailable(java.time.Clock::systemUTC)));
        var all=new ArrayList<>(BuiltinToolDebugOperations.create(catalog,dependencies));
        all.addAll(extensions);return new ToolDebugOperationRegistry(all,catalog,context->BuiltinToolDebugOperations.reconcileNative(dependencies,context));
    }
}
