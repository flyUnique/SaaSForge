package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.capability.BuiltinNormalizeProcessor;
import io.saasforge.fileparsing.adapter.capability.FileParseNormalizationFlows;
import io.saasforge.fileparsing.adapter.toolflow.stage.TransformationStageContract;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionStageOutputs;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort;
import java.util.Optional;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingToolFlowProjectionAutoConfiguration.class,FileParsingRuntimeAutoConfiguration.class},
        before={FileParsingToolFlowContractsAutoConfiguration.class,FileParsingToolFlowHostAutoConfiguration.class})
@ConditionalOnBean({FileParseProductionProjectionTargets.class,FileParseExecutionUnitRepository.class,FileParseProjectionFrames.class,
        FileParseProjectionStageFlowPort.class,FileParseProductionStageAdmission.class,FileParseFlowStageAdmissionPort.class,BuiltinNormalizeProcessor.class})
public class FileParsingToolFlowNormalizationAutoConfiguration {
    @Bean @ConditionalOnMissingBean(FileParseNormalizationFlows.class)
    public FileParseNormalizationFlows fileParseNormalizationFlows(FileParseProductionProjectionTargets targets,FileParseExecutionUnitRepository units,
            FileParseProjectionFrames frames,FileParseProjectionStageFlowPort execution,ObjectMapper json) {
        return new FileParseNormalizationFlows(targets,units,frames,execution,json);
    }
    @Bean("fileParseFlowNormalizeContract") @ConditionalOnMissingBean(name="fileParseFlowNormalizeContract")
    public TransformationStageContract fileParseFlowNormalizeContract(FileParseFlowStageAdmissionPort admission,FileParseProductionStageAdmission groups) {
        return new TransformationStageContract(FileParseStageCode.NORMALIZE,admission,new FileParseProjectionStageOutputs(FileParseStageCode.NORMALIZE,new FileParseFlowStageSchemas()),Optional.of(groups::prepareProjection));
    }
}
