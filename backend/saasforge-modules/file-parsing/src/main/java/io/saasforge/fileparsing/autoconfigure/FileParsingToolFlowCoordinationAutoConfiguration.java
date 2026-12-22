package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeJobSubmission;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRuntimeRepository;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowManifestPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeSchedulingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowManifestAutoConfiguration.class,FileParsingToolFlowNativeExecutionAutoConfiguration.class,FileParsingToolFlowRuntimeAutoConfiguration.class},
        afterName="io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration")
@ConditionalOnBean({FileParseFlowPersistenceSupport.class,AsyncJobService.class,FileParseFlowRunRepository.class,FileParseFlowPlanResolver.class,
        FileParseFlowManifestPort.class,FileParseFlowQualityEvidencePort.class,FileParseFlowExpressionAdapter.class,FileParseFlowReducer.class,FileParseFlowRecoveryPort.class})
public class FileParsingToolFlowCoordinationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowNodeSchedulingPort.class)
    public FileParseFlowNodeSchedulingPort fileParseFlowNodeScheduling(AsyncJobService jobs,Clock clock) {
        return new FileParseFlowNodeJobSubmission(jobs,clock);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseFlowRuntimeRepository.class)
    public FileParseFlowRuntimeRepository fileParseFlowRuntimeRepository(FileParseFlowPersistenceSupport persistence,FileParseFlowNodeSchedulingPort scheduling,
            FileParseFlowManifestPort manifests,FileParseFlowQualityEvidencePort quality) {
        return new MybatisFileParseFlowRuntimeRepository(persistence,scheduling,manifests,quality);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseFlowExecutionService.class)
    public FileParseFlowExecutionService fileParseFlowExecutionService(FileParseFlowRunRepository runs,FileParseFlowRuntimeRepository runtime,FileParseFlowPlanResolver plans,
            FileParseFlowExpressionAdapter expressions,FileParseFlowReducer reducer,Clock clock,FileParseFlowRecoveryPort recovery) {
        return new FileParseFlowExecutionService(runs,runtime,plans,expressions,reducer,clock,recovery);
    }
}
