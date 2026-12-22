package io.saasforge.managedfunction.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobLocalExecutionUseCase;
import io.saasforge.managedfunction.adapter.async.LocalAsyncInvocationSupport;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import org.springframework.beans.factory.annotation.Qualifier;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.concurrent.Executor;

@AutoConfiguration(after = {AsyncTaskRuntimeAutoConfiguration.class, ManagedFunctionAutoConfiguration.class})
@ConditionalOnBean(AsyncJobLocalExecutionUseCase.class)
public class ManagedFunctionAsyncAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ManagedFunctionService.AsyncInvocationSupport.class)
    public LocalAsyncInvocationSupport localAsyncInvocationSupport(AsyncJobLocalExecutionUseCase completion,
            ManagedFunctionEnvelopeCodec codec,
            @Qualifier("asyncJobTriggerExecutor") Executor executor) {
        return new LocalAsyncInvocationSupport(completion, codec.payloadValidator(), executor);
    }
}
