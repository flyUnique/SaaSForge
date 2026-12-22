package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionExtractionInputs;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingToolFlowTargetAutoConfiguration.class,FileParsingToolFlowNativePlanAutoConfiguration.class,
        FileParsingToolFlowPersistenceAutoConfiguration.class,FileParsingPersistenceAutoConfiguration.class,FileParsingExecutionUnitPersistenceAutoConfiguration.class},
        before=FileParsingToolFlowStageAdmissionAutoConfiguration.class)
@ConditionalOnBean({FileParseFlowPublicationAdmission.class,FileParseFlowStageSchemas.class,FileParseFlowPlanResolver.class,FileParseFlowRunRepository.class,
        FileParseExecutionUnitRepository.class,FileParseRequestRepository.class,FileParseProfileRepository.class,FileParseStageReceiptRepository.class,AsyncJobRepository.class})
public class FileParsingToolFlowUnitAdmissionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseProductionUnitFlowAdmission.Inputs.class)
    public FileParseProductionExtractionInputs fileParseProductionExtractionInputs(FileParseStageReceiptRepository receipts,FileParseFlowStageSchemas schemas,ObjectMapper json) {
        return new FileParseProductionExtractionInputs(receipts,schemas,json);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseProductionUnitFlowAdmission.class)
    public FileParseProductionUnitFlowAdmission fileParseProductionUnitFlowAdmission(FileParseRequestRepository requests,FileParseExecutionUnitRepository units,
            FileParseProfileRepository profiles,FileParseStageReceiptRepository receipts,AsyncJobRepository jobs,FileParseFlowRunRepository runs,
            FileParseFlowPublicationAdmission publication,FileParseFlowPlanResolver plans,FileParseProductionUnitFlowAdmission.Inputs inputs,ObjectMapper json,Clock clock) {
        return new FileParseProductionUnitFlowAdmission(requests,units,profiles,receipts,jobs,runs,publication,plans,inputs,json,clock);
    }
}
