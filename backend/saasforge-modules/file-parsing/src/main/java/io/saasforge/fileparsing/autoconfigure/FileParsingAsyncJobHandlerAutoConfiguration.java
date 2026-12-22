package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.fileparsing.adapter.asynctask.FileParseAsyncJobHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseAsyncJobLifecycleHook;
import io.saasforge.fileparsing.adapter.asynctask.FileParseRemoteStageDispatchAsyncJobHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseRemoteStageDispatchJobSubmitter;
import io.saasforge.fileparsing.application.operation.FileParseLifecycleService;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineOrchestrator;
import io.saasforge.fileparsing.application.pipeline.FileParseStageDispatcher;
import io.saasforge.fileparsing.config.FileParsingProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileParsingRuntimeAutoConfiguration.class, AsyncTaskRuntimeAutoConfiguration.class})
@ConditionalOnClass({FileParseAsyncJobHandler.class, AsyncJobHandler.class})
public class FileParsingAsyncJobHandlerAutoConfiguration {

    @Bean
    @ConditionalOnBean(FileParsePipelineOrchestrator.class)
    @ConditionalOnMissingBean
    FileParseAsyncJobHandler fileParseAsyncJobHandler(FileParsePipelineOrchestrator orchestrator) {
        return new FileParseAsyncJobHandler(orchestrator);
    }

    @Bean
    @ConditionalOnBean(FileParseStageDispatcher.class)
    @ConditionalOnMissingBean
    FileParseRemoteStageDispatchAsyncJobHandler fileParseRemoteStageDispatchAsyncJobHandler(
            FileParseStageDispatcher dispatcher
    ) {
        return new FileParseRemoteStageDispatchAsyncJobHandler(dispatcher);
    }

    @Bean
    @ConditionalOnBean(AsyncJobService.class)
    @ConditionalOnMissingBean
    FileParseRemoteStageDispatchJobSubmitter fileParseRemoteStageDispatchJobSubmitter(
            AsyncJobService asyncJobService,
            FileParsingProperties properties
    ) {
        return new FileParseRemoteStageDispatchJobSubmitter(asyncJobService, properties);
    }

    @Bean
    @ConditionalOnBean(FileParseLifecycleService.class)
    @ConditionalOnMissingBean(FileParseAsyncJobLifecycleHook.class)
    AsyncJobHook fileParseAsyncJobLifecycleHook(FileParseLifecycleService lifecycleService) {
        return new FileParseAsyncJobLifecycleHook(lifecycleService);
    }
}
