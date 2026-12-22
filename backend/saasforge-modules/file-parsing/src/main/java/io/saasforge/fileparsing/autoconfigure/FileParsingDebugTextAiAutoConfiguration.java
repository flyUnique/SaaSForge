package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugTextAiService;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after = {FileParsingDebugSourceAutoConfiguration.class,FileParsingDebugAiAutoConfiguration.class})
@ConditionalOnBean({AiModuleFileParseDebugAiDependencies.class,FileParseDebugSourceService.class,GovernedModelTurnService.class})
public class FileParsingDebugTextAiAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    AiModuleFileParseDebugTextAiService fileParseDebugTextAiService(AiModuleFileParseDebugAiDependencies dependencies,
            FileParseDebugExecutionOwner owners,FileParseDebugSourceService sources,GovernedModelTurnService turns,
            FileParseResourceCalls resources,AiOutputValidator validator,ObjectMapper mapper) {
        return new AiModuleFileParseDebugTextAiService(dependencies,owners,sources,turns,resources,validator,mapper);
    }
}
