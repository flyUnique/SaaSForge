package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.fileparsing.adapter.asynctask.FileParseDebugAsyncJobHandler;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugCompareService;
import io.saasforge.fileparsing.application.debug.FileParseDebugEvaluation;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugOutputService;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService;
import io.saasforge.fileparsing.application.debug.FileParseDebugReuseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunExecutor;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.debug.FileParseRuleReplayService;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;

@AutoConfiguration(after={FileParsingDebugTechnicalAutoConfiguration.class,FileParsingDebugCaseAutoConfiguration.class,io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration.class})
@ConditionalOnBean({FileParseDebugPlanFactory.class,AsyncJobService.class,AsyncJobControlService.class})
public class FileParsingDebugRunAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    FileParseDebugRunService fileParseDebugRunService(FileParseDebugRepository repository,FileParseDebugCaseService cases,
            FileParseDebugPlanFactory plans,FileParseDebugSourceService sources,FileParseDebugReferenceService references,
            FileParseDebugReuseService reuse,FileParseDebugOutputService outputs,AsyncJobService jobs,AsyncJobControlService controls,
            PlatformTransactionManager transactions,ObjectMapper json,Clock clock) {
        return new FileParseDebugRunService(repository,cases,plans,sources,references,reuse,outputs,jobs,controls,
                new TransactionTemplate(transactions),json,clock,MybatisPlusIdGenerator::nextId);
    }
    @Bean @ConditionalOnMissingBean
    FileParseDebugEvaluation fileParseDebugEvaluation(FileParseGoldenComparator comparator,ObjectMapper json) { return new FileParseDebugEvaluation(comparator,json); }
    @Bean @ConditionalOnMissingBean
    FileParseDebugRunExecutor fileParseDebugRunExecutor(FileParseDebugRepository repository,AsyncJobRepository jobs,
            FileParseDebugExecutionOwner owners,FileParseRuleReplayService replay,FileParseDebugCompareService compare,
            FileParseDebugOutputService outputs,FileParseDebugEvaluation evaluation,
            PlatformTransactionManager transactions,ObjectMapper json,Clock clock,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.debug.FileParseDebugFlowCoordinator> coordinator,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.debug.FileParseDebugFlowCaseProgram> program) {
        return new FileParseDebugRunExecutor(repository,jobs,owners,replay,compare,outputs,evaluation,new TransactionTemplate(transactions),json,clock)
                .withFlowExecutionSupplier(()->{
                    var nativeCoordinator=coordinator.getIfAvailable();var nativeProgram=program.getIfAvailable();
                    if(nativeCoordinator==null || nativeProgram==null)return null;
                    return new FileParseDebugRunExecutor.FlowExecution(nativeCoordinator,nativeProgram,nativeProgram);
                });
    }
    @Bean @ConditionalOnMissingBean
    FileParseDebugAsyncJobHandler fileParseDebugAsyncJobHandler(FileParseDebugRunExecutor executor) { return new FileParseDebugAsyncJobHandler(executor); }
}
