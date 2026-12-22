package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.debug.FileParseDebugTargetService;
import io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalPlanner;
import io.saasforge.fileparsing.application.debug.FileParseRuleReplayEngine;
import io.saasforge.fileparsing.application.debug.FileParseRuleReplayService;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after = {FileParsingDebugSourceAutoConfiguration.class, FileParsingDebugAiAutoConfiguration.class,
        FileParsingProjectionTransformAutoConfiguration.class, FileParsingRuntimeAutoConfiguration.class, FileParsingDebugCaseAutoConfiguration.class})
@ConditionalOnBean({FileParseDebugSourceService.class, FileParseDebugExecutionOwner.class})
public class FileParsingDebugTechnicalAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    FileParseDebugTechnicalPlanner fileParseDebugTechnicalPlanner(FileParseProjectionTransformRegistry transforms,
            FileParsePreprocessRegistry recipes, org.springframework.beans.factory.ObjectProvider<OcrExecutionProfileRegistry> ocr, ObjectMapper json,
            io.saasforge.fileparsing.config.FileParsingProperties properties,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.ocr.application.OcrProviderRegistry> providers,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission> admission) {
        return new FileParseDebugTechnicalPlanner(transforms,recipes,ocr.getIfAvailable(OcrExecutionProfileRegistry::empty),providers.getIfAvailable(),json,properties.getMaxInputBytes())
                .withFlowAdmissionSupplier(admission::getIfAvailable);
    }
    @Bean @ConditionalOnMissingBean
    FileParseDebugPlanFactory fileParseDebugPlanFactory(FileParseDebugSourceService sources, FileParseDebugTargetService targets,
            org.springframework.beans.factory.ObjectProvider<AiModuleFileParseDebugAiDependencies> ai, FileParseDebugTechnicalPlanner planner, ObjectMapper json,
            io.saasforge.fileparsing.application.debug.FileParseDebugCaseService cases,
            io.saasforge.fileparsing.config.FileParsingProperties properties) {
        return new FileParseDebugPlanFactory(sources,targets,ai.getIfAvailable(() -> AiModuleFileParseDebugAiDependencies.providerFree(properties.getAi())),planner,json,cases);
    }
    @Bean @ConditionalOnMissingBean
    FileParseRuleReplayEngine fileParseRuleReplayEngine(FileParseProjectionTransformRegistry transforms, ObjectMapper json) {
        return new FileParseRuleReplayEngine(transforms,json);
    }
    @Bean @ConditionalOnMissingBean
    FileParseRuleReplayService fileParseRuleReplayService(FileParseDebugExecutionOwner owners, FileParseDebugSourceService sources,
            FileParseDebugPlanFactory plans, FileParseRuleReplayEngine engine) {
        return new FileParseRuleReplayService(owners,sources,plans,engine);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugCompareService fileParseDebugCompareService(
            FileParseDebugExecutionOwner owners,FileParseDebugSourceService sources,FileParseDebugPlanFactory plans,FileParseRuleReplayEngine projection,
            io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalFiles files,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.ocr.application.SynchronousOcrRecognitionService> ocr,
            org.springframework.beans.factory.ObjectProvider<OcrExecutionProfileRegistry> profiles,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls> resources,
            FileParsePreprocessRegistry recipes,ObjectMapper json,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService> ai,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement> publishedOcr) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugCompareService(owners,sources,plans,projection,files,
                ocr.getIfAvailable(),profiles.getIfAvailable(OcrExecutionProfileRegistry::empty),resources.getIfAvailable(),recipes,json).withAi(ai.getIfAvailable())
                .withPublishedOcrSettlement(publishedOcr.getIfAvailable(io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement::none));
    }
}
