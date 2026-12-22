package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageExports;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowNativePlanAutoConfiguration.class,FileParsingToolFlowPersistenceAutoConfiguration.class},
        before=FileParsingToolFlowContractsAutoConfiguration.class)
@ConditionalOnBean({FileParseFlowRunRepository.class,FileParseFlowPlanResolver.class})
public class FileParsingToolFlowStageExportsAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowStageExports.class)
    public FileParseFlowStageExports fileParseFlowStageExports(FileParseFlowRunRepository runs,FileParseFlowPlanResolver plans) {
        return new FileParseFlowStageExports(runs,plans);
    }
}
