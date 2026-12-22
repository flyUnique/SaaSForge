package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseProductionPureReplaySources;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseProjectionFlowReplayer;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplayBudget;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplaySources;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after = {FileParsingToolFlowPersistenceAutoConfiguration.class, FileParsingToolFlowProofAutoConfiguration.class,
        FileParsingToolFlowToolsAutoConfiguration.class, FileParsingToolFlowTargetAutoConfiguration.class, FileParsingExecutionUnitPersistenceAutoConfiguration.class},
        before = FileParsingToolFlowProjectionAutoConfiguration.class)
@ConditionalOnBean({FileParseFlowPureReplayBudget.class, FileParseFlowPublicationAdmission.class, FileParseFlowExpressionAdapter.class,
        FileParseToolRegistry.class, FileParseFlowProofVerifier.class, FileParseArtifactRepository.class, FileParseGroupRepository.class,
        FileParseExecutionUnitRepository.class, FileParseStageReceiptRepository.class, AsyncJobRepository.class})
public class FileParsingToolFlowProjectionQualityAutoConfiguration {
    @Bean @ConditionalOnMissingBean(FileParseFlowPureReplaySources.class)
    public FileParseFlowPureReplaySources fileParseFlowPureReplaySources(FileParseArtifactRepository artifacts, FileParseGroupRepository groups, ObjectMapper json) {
        return new FileParseProductionPureReplaySources(artifacts, groups, json);
    }
    @Bean @ConditionalOnMissingBean(FileParseProjectionFlowReplayer.class)
    public FileParseProjectionFlowReplayer fileParseProjectionFlowReplayer(FileParseToolRegistry tools, FileParseFlowExpressionAdapter expressions,
            FileParseFlowPureReplayBudget budget, FileParseFlowPureReplaySources sources) {
        return new FileParseProjectionFlowReplayer(tools, expressions, budget, sources);
    }
    @Bean @ConditionalOnMissingBean(FileParseQualityFlowProjectionService.class)
    public FileParseQualityFlowProjectionService fileParseQualityFlowProjectionService(ObjectMapper json, FileParseProjectionTransformRegistry transforms,
            FileParseFlowPublicationAdmission publication, FileParseProjectionFlowReplayer replay, FileParseFlowProofVerifier proofs,
            FileParseArtifactRepository artifacts, FileParseExecutionUnitRepository units, FileParseStageReceiptRepository receipts, AsyncJobRepository jobs,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner> planner) {
        return new FileParseQualityFlowProjectionService(json, transforms, publication, replay, proofs, artifacts, units, receipts, jobs, planner.getIfAvailable());
    }
}
