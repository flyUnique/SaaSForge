package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.application.debug.FileParseDebugCompareService;
import io.saasforge.fileparsing.application.debug.FileParseDebugEvaluation;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowCaseProgram;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowCoordinator;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowFinalizer;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowPipeline;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowStarter;
import io.saasforge.fileparsing.application.debug.FileParseDebugOutputService;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.debug.FileParseRuleReplayEngine;
import io.saasforge.fileparsing.application.debug.FileParseRuleReplayService;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingDebugRunAutoConfiguration.class,FileParsingToolFlowCoordinationAutoConfiguration.class,
        FileParsingToolFlowProofAutoConfiguration.class,FileParsingToolFlowDebugAdaptersAutoConfiguration.class},
        afterName="io.saasforge.fileparsing.autoconfigure.FileParsingToolFlowDebugMetadataAutoConfiguration")
@ConditionalOnBean(value={FileParseDebugExecutionOwner.class,FileParseDebugRepository.class,DebugFlowSourceAccess.class,FileParseDebugPlanFactory.class,
        FileParseDebugCompareService.class,FileParseRuleReplayService.class,FileParseRuleReplayEngine.class,FileParseFlowProofVerifier.class,
        FileParseFlowRunRepository.class,FileParseDebugOutputService.class,FileParseDebugSourceService.class,FileParseFlowPublicationAdmission.class,
        PlatformTransactionManager.class,Clock.class,ObjectMapper.class,FileParseFlowExecutionService.class,FileParseDebugEvaluation.class,io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.class},name="fileParseDebugProofMetadata")
public class FileParsingToolFlowDebugCaseAutoConfiguration {
    @Bean @ConditionalOnMissingBean(FileParseDebugFlowPipeline.class)
    public FileParseDebugFlowPipeline fileParseDebugFlowPipeline(FileParseDebugExecutionOwner owners,FileParseDebugRepository repository,DebugFlowSourceAccess sources,
            FileParseDebugPlanFactory plans,FileParseDebugCompareService compare,FileParseRuleReplayService replay,FileParseRuleReplayEngine pure,FileParseFlowProofVerifier proofs,io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof retained) {
        return new FileParseDebugFlowPipeline(owners,repository,sources,plans,compare,replay,pure,proofs,retained);
    }
    @Bean @ConditionalOnMissingBean(FileParseDebugFlowCaseProgram.Inputs.class)
    public FileParseDebugFlowCaseProgram.Inputs fileParseDebugFlowInputs(FileParseDebugFlowPipeline pipeline) {return pipeline::prepare;}
    @Bean @ConditionalOnMissingBean(FileParseDebugFlowFinalizer.Outcomes.class)
    public FileParseDebugFlowFinalizer.Outcomes fileParseDebugFlowOutcomes(FileParseDebugFlowPipeline pipeline) {return pipeline::resolve;}
    @Bean @ConditionalOnMissingBean(FileParseDebugFlowCoordinator.class)
    public FileParseDebugFlowCoordinator fileParseDebugFlowCoordinator(FileParseDebugRepository repository,FileParseDebugExecutionOwner owners,
            FileParseFlowRunRepository flows,FileParseFlowExecutionService engine,Clock clock) {return new FileParseDebugFlowCoordinator(repository,owners,flows,engine,clock);}
    @Bean @ConditionalOnMissingBean(FileParseDebugFlowStarter.class)
    public FileParseDebugFlowStarter fileParseDebugFlowStarter(FileParseDebugRepository repository,FileParseDebugExecutionOwner owners,FileParseDebugOutputService outputs,
            FileParseDebugSourceService sources,FileParseFlowRunRepository flows,FileParseFlowPublicationAdmission admission,PlatformTransactionManager transactions,Clock clock) {
        return new FileParseDebugFlowStarter(repository,owners,outputs,sources,flows,admission,new TransactionTemplate(transactions),clock);
    }
    @Bean @ConditionalOnMissingBean(FileParseDebugFlowFinalizer.class)
    public FileParseDebugFlowFinalizer fileParseDebugFlowFinalizer(FileParseDebugRepository repository,FileParseDebugExecutionOwner owners,FileParseFlowRunRepository flows,
            FileParseFlowProofVerifier proofs,FileParseDebugOutputService outputs,FileParseDebugEvaluation evaluation,FileParseDebugFlowFinalizer.Outcomes outcomes,ObjectMapper json,Clock clock) {
        return new FileParseDebugFlowFinalizer(repository,owners,flows,proofs,outputs,evaluation,outcomes,json,clock);
    }
    @Bean @ConditionalOnMissingBean(FileParseDebugFlowCaseProgram.class)
    public FileParseDebugFlowCaseProgram fileParseDebugFlowCaseProgram(FileParseDebugRepository repository,FileParseDebugExecutionOwner owners,FileParseFlowRunRepository flows,
            FileParseFlowProofVerifier proofs,FileParseDebugFlowStarter starter,FileParseDebugFlowFinalizer finalizer,FileParseDebugFlowCaseProgram.Inputs inputs) {
        return new FileParseDebugFlowCaseProgram(repository,owners,flows,proofs,starter,finalizer,inputs);
    }
}
