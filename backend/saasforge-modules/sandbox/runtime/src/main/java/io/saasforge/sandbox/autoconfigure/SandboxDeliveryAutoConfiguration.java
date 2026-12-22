package io.saasforge.sandbox.autoconfigure;

import io.saasforge.asynctask.adapter.trigger.AsyncJobExecutionRouter;
import io.saasforge.asynctask.adapter.trigger.ExecutorAsyncJobExecutionLane;
import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.sandbox.application.DefaultSandboxAsyncJobSubmitter;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmission;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmitter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@AutoConfiguration(before = SandboxRuntimeAutoConfiguration.class, after = AsyncTaskRuntimeAutoConfiguration.class)
@ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
@ConditionalOnBean({AsyncJobService.class, AsyncJobWorker.class, AsyncJobExecutionRouter.class})
public class SandboxDeliveryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(name = "sandboxDeliveryExecutor")
    public ThreadPoolTaskExecutor sandboxDeliveryExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(256);
        executor.setThreadNamePrefix("sandbox-delivery-");
        return executor;
    }

    @Bean
    @ConditionalOnMissingBean(name = "sandboxAsyncJobExecutionLane")
    public AsyncJobExecutionLane sandboxAsyncJobExecutionLane(
            @Qualifier("sandboxDeliveryExecutor") ThreadPoolTaskExecutor executor) {
        return new ExecutorAsyncJobExecutionLane(executor, job -> SandboxAsyncJobSubmission.JOB_TYPE.equals(job.jobType()));
    }

    @Bean
    @ConditionalOnMissingBean(SandboxAsyncJobSubmitter.class)
    public SandboxAsyncJobSubmitter sandboxImmediateAsyncJobSubmitter(AsyncJobService jobs, AsyncJobWorker worker,
            AsyncJobExecutionRouter executionRouter) {
        return new DefaultSandboxAsyncJobSubmitter(jobs, new SpringTransactionAwareAsyncJobTrigger(new AsyncJobTrigger() {
            @Override
            public boolean supports(AsyncJobTriggerMode mode) {
                return mode == AsyncJobTriggerMode.SCHEDULED;
            }

            @Override
            public void trigger(AsyncJob job) {
                requireSupported(job.triggerMode());
                executionRouter.tryExecute(job, () -> worker.runById(job.jobId()));
            }
        }));
    }
}
