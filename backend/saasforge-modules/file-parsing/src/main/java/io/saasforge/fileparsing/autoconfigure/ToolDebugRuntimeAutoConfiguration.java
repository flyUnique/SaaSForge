package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.adapter.asynctask.ToolDebugAsyncJobHandler;
import io.saasforge.fileparsing.adapter.file.ToolDebugFileAdapter;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugService;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugFilePort;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperationRegistry;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRequesterResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;

@AutoConfiguration(after={ToolDebugPersistenceAutoConfiguration.class,AsyncTaskRuntimeAutoConfiguration.class,io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration.class},afterName="io.saasforge.fileparsing.autoconfigure.FileParsingToolDebugOperationsAutoConfiguration")
@ConditionalOnBean({ToolDebugRepository.class,ToolDebugOperationRegistry.class,ToolDebugRequesterResolver.class,FileApplicationService.class,AsyncJobService.class})
public class ToolDebugRuntimeAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ToolDebugFilePort.class)
    ToolDebugFilePort toolDebugFiles(ToolDebugRepository repository,FileApplicationService files,PlatformTransactionManager transactions,Clock clock){return new ToolDebugFileAdapter(repository,files,new TransactionTemplate(transactions),clock,MybatisPlusIdGenerator::nextId);}
    @Bean @ConditionalOnMissingBean
    ToolDebugService toolDebugService(ToolDebugRepository repository,ToolDebugOperationRegistry operations,ToolDebugFilePort files,
            AsyncJobService submission,AsyncJobRepository jobs,ToolDebugRequesterResolver requesters,PlatformTransactionManager transactions,ObjectMapper json,Clock clock){return new ToolDebugService(repository,operations,files,submission,jobs,requesters,new TransactionTemplate(transactions),json,clock,MybatisPlusIdGenerator::nextId);}
    @Bean @ConditionalOnMissingBean
    ToolDebugAsyncJobHandler toolDebugAsyncJobHandler(ToolDebugService service){return new ToolDebugAsyncJobHandler(service);}
}
