package io.saasforge.app.httpclient.config;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.httpclient.port.HttpCallbackExecutionContextResolver;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class HttpCallbackConfiguration {
    @Bean
    public HttpCallbackExecutionContextResolver managedHttpCallbackExecutionContextResolver(CurrentCredentialUser users,
            AppContextResolver apps, IamTenantService tenants) {
        return new HttpCallbackExecutionContextResolver() {
            @Override public SecurityContext authorizeSubmission(SecurityContext context) {
                return users.require(context, "http-client:profile:write", "credential:material:use");
            }
            @Override public SecurityContext resolve(AsyncJob job) {
                HttpCallbackUserAuthority.restore(users, job);
                String reference = "async-job:" + job.jobId();
                return SecurityContext.systemExecution(tenants.requireActiveTenantContext(job.tenantId()),
                        apps.requireAppContext(job.sourceAppId()), job.traceId(), reference);
            }
        };
    }
}
