package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageInputs;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingToolFlowTargetAutoConfiguration.class,FileParsingToolFlowNativePlanAutoConfiguration.class,
        FileParsingToolFlowPersistenceAutoConfiguration.class,FileParsingPersistenceAutoConfiguration.class,FileParsingToolFlowUnitAdmissionAutoConfiguration.class})
@ConditionalOnBean({FileParseFlowPublicationAdmission.class,FileParseFlowStageSchemas.class,FileParseFlowPlanResolver.class,
        FileParseFlowRunRepository.class,FileParseRequestRepository.class,FileParseProfileRepository.class,
        FileParseStageReceiptRepository.class,AsyncJobRepository.class})
public class FileParsingToolFlowStageAdmissionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseProductionStageInputs.class)
    public FileParseProductionStageInputs fileParseProductionStageInputs(ObjectMapper json,FileParseFlowStageSchemas schemas,
            FileParseStageReceiptRepository receipts) {
        return new FileParseProductionStageInputs(json,schemas,receipts);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseProductionStageAdmission.class)
    public FileParseProductionStageAdmission fileParseProductionStageAdmission(FileParseRequestRepository requests,FileParseProfileRepository profiles,
            FileParseStageReceiptRepository receipts,AsyncJobRepository jobs,FileParseFlowRunRepository runs,
            FileParseFlowPublicationAdmission publication,FileParseFlowPlanResolver plans,FileParseProductionStageInputs inputs,Clock clock,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets> projections) {
        return new FileParseProductionStageAdmission(requests,profiles,receipts,jobs,runs,publication,plans,inputs,clock,java.util.Optional.ofNullable(projections.getIfAvailable()));
    }
    @Bean
    @ConditionalOnMissingBean(FileParseFlowStageAdmissionPort.class)
    public FileParseFlowStageAdmissionPort fileParseFlowStageAdmission(FileParseProductionStageAdmission stage,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission> units) {
        return context->{
            if(context.stageCode()!=io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT)return stage.prepare(context);
            var unit=units.getIfAvailable();if(unit==null)throw new IllegalStateException("FLOW_UNIT_ADMISSION_UNAVAILABLE");
            return unit.prepare(context);
        };
    }
}
