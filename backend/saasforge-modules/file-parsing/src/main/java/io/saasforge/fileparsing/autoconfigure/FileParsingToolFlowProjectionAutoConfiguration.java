package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.stage.TransformationStageContract;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionFlows;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionStageOutputs;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseStageContractRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort;
import java.time.Clock;
import java.util.Optional;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after = {FileParsingToolFlowStageAdmissionAutoConfiguration.class, FileParsingToolFlowStageExecutionAutoConfiguration.class,
        FileParsingToolFlowProjectionTargetsAutoConfiguration.class, FileParsingToolFlowProofAutoConfiguration.class},
        before = {FileParsingToolFlowContractsAutoConfiguration.class, FileParsingToolFlowHostAutoConfiguration.class})
@ConditionalOnBean({FileParseProductionStageAdmission.class, FileParseFlowStageExecutionPort.class, FileParseFlowProofVerifier.class,
        FileParseProductionProjectionTargets.class, FileParseArtifactRepository.class, FileParseGroupRepository.class,
        io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService.class})
public class FileParsingToolFlowProjectionAutoConfiguration {
    @Bean @ConditionalOnMissingBean(FileParseProjectionFrames.class)
    public FileParseProjectionFrames fileParseProjectionFrames(ObjectMapper json, FileParseArtifactRepository artifacts, FileParseGroupRepository groups) {
        return new FileParseProjectionFrames(json, artifacts, groups);
    }
    @Bean("fileParseFlowCleanContract") @ConditionalOnMissingBean(name = "fileParseFlowCleanContract")
    public TransformationStageContract fileParseFlowCleanContract(FileParseFlowStageAdmissionPort admission, FileParseProductionStageAdmission groups) {
        return contract(FileParseStageCode.CLEAN, admission, groups);
    }
    @Bean("fileParseFlowMapContract") @ConditionalOnMissingBean(name = "fileParseFlowMapContract")
    public TransformationStageContract fileParseFlowMapContract(FileParseFlowStageAdmissionPort admission, FileParseProductionStageAdmission groups) {
        return contract(FileParseStageCode.MAP, admission, groups);
    }
    @Bean("fileParseFlowAggregateContract") @ConditionalOnMissingBean(name = "fileParseFlowAggregateContract")
    public TransformationStageContract fileParseFlowAggregateContract(FileParseFlowStageAdmissionPort admission, FileParseProductionStageAdmission groups) {
        return contract(FileParseStageCode.AGGREGATE, admission, groups);
    }
    @Bean @ConditionalOnMissingBean(FileParseProjectionStageFlowPort.class)
    public FileParseProjectionStageFlowPort fileParseProjectionStageFlowPort(FileParseStageContractRegistry contracts, FileParseProjectionFrames frames,
            FileParseFlowStageExecutionPort execution, FileParseFlowProofVerifier proofs, ObjectMapper json, Clock clock) {
        return new FileParseProductionProjectionFlows(contracts, frames, execution, proofs, json, clock);
    }
    private static TransformationStageContract contract(FileParseStageCode stage, FileParseFlowStageAdmissionPort admission, FileParseProductionStageAdmission groups) {
        return new TransformationStageContract(stage, admission, new FileParseProjectionStageOutputs(stage, new FileParseFlowStageSchemas()), Optional.of(groups::prepareProjection));
    }
}
