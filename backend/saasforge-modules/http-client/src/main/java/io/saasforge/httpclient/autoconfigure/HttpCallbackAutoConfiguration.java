package io.saasforge.httpclient.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.httpclient.adapter.asynctask.HttpCallbackAsyncJobHandler;
import io.saasforge.httpclient.core.service.HttpCallbackExecutor;
import io.saasforge.httpclient.core.service.HttpCallbackService;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.HttpCallbackExecutionContextResolver;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {HttpClientRuntimeAutoConfiguration.class, AsyncTaskRuntimeAutoConfiguration.class})
@ConditionalOnBean({HttpInvocationService.class, AsyncJobService.class, AsyncJobRepository.class})
public class HttpCallbackAutoConfiguration {
    @Bean @ConditionalOnMissingBean(HttpCallbackExecutionContextResolver.class)
    public HttpCallbackExecutionContextResolver httpCallbackExecutionContextResolver() {
        return new HttpCallbackExecutionContextResolver() {
            public SecurityContext authorizeSubmission(SecurityContext context) { throw new IllegalStateException("HTTP_CALLBACK_AUTHORITY_UNAVAILABLE"); }
            public SecurityContext resolve(AsyncJob job) { throw new IllegalStateException("HTTP_CALLBACK_AUTHORITY_UNAVAILABLE"); }
        };
    }
    @Bean @ConditionalOnMissingBean(HttpCallbackExecutor.class)
    public HttpCallbackExecutor httpCallbackExecutor(HttpInvocationService invocations) { return new HttpCallbackExecutor(invocations); }
    @Bean @ConditionalOnMissingBean(HttpCallbackService.class)
    public HttpCallbackService httpCallbackService(AsyncJobService jobs, HttpEndpointProfileRepository profiles, HttpCallbackExecutionContextResolver contexts) {
        return new HttpCallbackService(jobs, profiles, contexts);
    }
    @Bean @ConditionalOnMissingBean(HttpCallbackAsyncJobHandler.class)
    public HttpCallbackAsyncJobHandler httpCallbackAsyncJobHandler(AsyncJobRepository jobs, HttpCallbackExecutor executor, HttpCallbackExecutionContextResolver contexts) {
        return new HttpCallbackAsyncJobHandler(jobs, executor, contexts);
    }
}
