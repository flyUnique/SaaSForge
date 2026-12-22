package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageExecution;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowProofAutoConfiguration.class, FileParsingToolFlowCoordinationAutoConfiguration.class})
@ConditionalOnBean({FileParseFlowProofVerifier.class, FileParseFlowExecutionService.class, FileParseFlowRunRepository.class, AsyncJobRepository.class})
public class FileParsingToolFlowStageExecutionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowStageExecutionPort.class)
    public FileParseFlowStageExecutionPort fileParseFlowStageExecution(FileParseFlowExecutionService execution, FileParseFlowRunRepository runs,
            AsyncJobRepository jobs, FileParseFlowProofVerifier proofs, Clock clock) {
        return new FileParseFlowStageExecution(execution, runs, jobs, proofs, clock);
    }
}
