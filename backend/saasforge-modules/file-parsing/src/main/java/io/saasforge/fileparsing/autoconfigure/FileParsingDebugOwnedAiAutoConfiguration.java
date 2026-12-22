package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalFiles;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after = {FileParsingDebugTechnicalAutoConfiguration.class,FileParsingDebugTextAiAutoConfiguration.class})
@ConditionalOnBean({AiModuleFileParseDebugAiDependencies.class,FileParseDebugSourceService.class,
        GovernedModelTurnService.class,FileParseDebugPlanFactory.class,FileParseDebugTechnicalFiles.class})
public class FileParsingDebugOwnedAiAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService fileParseDebugOwnedAiService(
            AiModuleFileParseDebugAiDependencies dependencies,FileParseDebugExecutionOwner owners,FileParseDebugSourceService sources,
            io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory plans,
            io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalFiles files,
            io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry recipes,
            GovernedModelTurnService turns,FileParseResourceCalls resources,
            io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization authorization,
            io.saasforge.ai.port.AiInvocationRepository invocations,AiOutputValidator validator,ObjectMapper mapper) {
        return new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService(dependencies,owners,sources,plans,files,recipes,
                turns,resources,authorization,invocations,validator,mapper);
    }
}
