package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionExtractionOutputs;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowUnitAdmissionAutoConfiguration.class,FileParsingToolFlowProofAutoConfiguration.class},
        before=FileParsingToolFlowContractsAutoConfiguration.class)
@ConditionalOnBean({FileParseProductionUnitFlowAdmission.class,FileParseExecutionUnitRepository.class,FileParseFlowRunRepository.class,
        FileParseFlowProofVerifier.class,FileParseFlowStageSchemas.class,FileParseToolRegistry.class})
public class FileParsingToolFlowExtractionOutputsAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseProductionExtractionOutputs.class)
    public FileParseProductionExtractionOutputs fileParseProductionExtractionOutputs(FileParseExecutionUnitRepository units,FileParseFlowRunRepository runs,
            FileParseFlowProofVerifier proofs,FileParseToolRegistry tools,FileParseFlowStageSchemas schemas) {
        return new FileParseProductionExtractionOutputs(units,runs,proofs,tools,schemas);
    }
}
