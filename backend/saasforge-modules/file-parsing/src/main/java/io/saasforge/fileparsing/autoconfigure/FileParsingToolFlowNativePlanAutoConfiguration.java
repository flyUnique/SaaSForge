package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativePlanResolver;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingPersistenceAutoConfiguration.class,FileParsingDebugPersistenceAutoConfiguration.class})
@ConditionalOnBean({FileParseProfileRepository.class,FileParseDebugRepository.class})
public class FileParsingToolFlowNativePlanAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowPlanResolver.class)
    public FileParseFlowPlanResolver fileParseFlowPlanResolver(FileParseProfileRepository profiles,FileParseDebugRepository debug) {
        return new FileParseFlowNativePlanResolver(profiles,debug);
    }
}
