package io.saasforge.managedfunction.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskProperties;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.managedfunction.adapter.async.LocalAsyncInvocationSupport;
import io.saasforge.managedfunction.adapter.async.TaskScopedManagedFunctionAsyncInvocationSupport;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Primary;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.time.Clock;

@AutoConfiguration(after = ManagedFunctionAsyncAutoConfiguration.class)
@ConditionalOnBean({AsyncJobWritebackTokenService.class, AsyncTaskProperties.class, LocalAsyncInvocationSupport.class})
@Conditional(ManagedFunctionWritebackAutoConfiguration.WritebackConfiguredCondition.class)
public class ManagedFunctionWritebackAutoConfiguration {

    @Bean
    @Primary
    @ConditionalOnMissingBean(value = ManagedFunctionService.AsyncInvocationSupport.class, ignored = LocalAsyncInvocationSupport.class)
    public TaskScopedManagedFunctionAsyncInvocationSupport taskScopedManagedFunctionAsyncInvocationSupport(
            AsyncJobRepository repository, AsyncJobWritebackTokenService tokens,
            ManagedFunctionWritebackProperties properties, AsyncTaskProperties asyncProperties,
            LocalAsyncInvocationSupport local, ObjectProvider<Clock> clocks) {
        return new TaskScopedManagedFunctionAsyncInvocationSupport(repository, tokens, properties.requireBaseUri(),
                asyncProperties.writebackToken().activeKeyId(), clocks.getIfAvailable(Clock::systemUTC), local);
    }

    static final class WritebackConfiguredCondition implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            String baseUrl = context.getEnvironment().getProperty("saasforge.managed-function.writeback.base-url");
            return baseUrl != null && !baseUrl.isBlank();
        }
    }
}
