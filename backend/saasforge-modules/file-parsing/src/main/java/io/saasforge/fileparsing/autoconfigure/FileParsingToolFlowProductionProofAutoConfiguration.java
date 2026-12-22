package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.fileparsing.adapter.toolflow.proof.ProductionFlowProofMetadata;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionFlowOwners;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.Set;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingToolFlowNativeInspectionAutoConfiguration.class, FileParsingToolFlowPreprocessAutoConfiguration.class,
        FileParsingPersistenceAutoConfiguration.class, FileParsingExecutionUnitPersistenceAutoConfiguration.class,FileParsingToolFlowProjectionTargetsAutoConfiguration.class}, afterName={"io.saasforge.ocr.autoconfigure.OcrNativeAutoConfiguration",
        "io.saasforge.ai.autoconfigure.AiNativeAutoConfiguration"}, before=FileParsingToolFlowProofAutoConfiguration.class)
@ConditionalOnBean({FileParseRequestRepository.class, FileParseStageReceiptRepository.class, FileParseArtifactRepository.class,
        FileParseFlowPreprocessRepository.class, OcrNativeRecognitionRepository.class, AiNativeModelRepository.class,
        FileParseFlowNativeInspectionRegistry.class, FileParseToolRegistry.class})
public class FileParsingToolFlowProductionProofAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseProductionFlowOwners.class)
    public FileParseProductionFlowOwners fileParseProductionFlowOwners(FileParseRequestRepository requests, FileParseStageReceiptRepository receipts,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets> projections) {
        return new FileParseProductionFlowOwners(requests, receipts,java.util.Optional.ofNullable(projections.getIfAvailable()));
    }
    @Bean("fileParseProductionProofMetadata")
    @ConditionalOnMissingBean(name="fileParseProductionProofMetadata")
    public FileParseFlowProofMetadataPort.Registration fileParseProductionProofMetadata(ObjectMapper json, FileParseArtifactRepository artifacts,
            FileParseFlowPreprocessRepository preprocess, OcrNativeRecognitionRepository ocr, AiNativeModelRepository ai,
            FileParseFlowNativeInspectionRegistry inspection, FileParseToolRegistry tools, FileParseProductionFlowOwners owners) {
        var source = new ProductionFlowProofMetadata(json, artifacts, preprocess, ocr, ai, inspection, tools, owners::verify,
                FileParsingToolFlowProductionProofAutoConfiguration::verifyTargets);
        return new FileParseFlowProofMetadataPort.Registration(Set.of(FileParseFlowOwner.Kind.PRODUCTION_STAGE), source);
    }
    @Bean("fileParseProductionUnitProofMetadata")
    @ConditionalOnBean({FileParseExecutionUnitRepository.class,FileParseProfileRepository.class})
    @ConditionalOnMissingBean(name="fileParseProductionUnitProofMetadata")
    public FileParseFlowProofMetadataPort.Registration fileParseProductionUnitProofMetadata(ObjectMapper json,FileParseArtifactRepository artifacts,
            FileParseFlowPreprocessRepository preprocess,OcrNativeRecognitionRepository ocr,AiNativeModelRepository ai,
            FileParseFlowNativeInspectionRegistry inspection,FileParseToolRegistry tools,FileParseRequestRepository requests,
            FileParseStageReceiptRepository receipts,FileParseExecutionUnitRepository units,FileParseProfileRepository profiles) {
        var owners=new FileParseProductionUnitFlowOwners(requests,receipts,units,profiles,json);
        var source=new ProductionFlowProofMetadata(json,artifacts,preprocess,ocr,ai,inspection,tools,owners::verify,
                FileParsingToolFlowProductionProofAutoConfiguration::verifyTargets);
        return new FileParseFlowProofMetadataPort.Registration(Set.of(FileParseFlowOwner.Kind.PRODUCTION_UNIT),source);
    }
    private static void verifyTargets(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot run,
            io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan plan) {
        if(!run.planDigest().equals(plan.digest()) || run.owner().toolStage()!=plan.stageCode()
                || plan.targetBindings().values().stream().anyMatch(pin->!run.owner().scope().sourceAppId().equals(pin.consumerAppId())))
            throw new IllegalArgumentException("FLOW_PRODUCTION_TARGET_PROOF_INVALID");
    }
}
