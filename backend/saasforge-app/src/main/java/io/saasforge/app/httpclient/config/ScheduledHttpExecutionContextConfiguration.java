package io.saasforge.app.httpclient.config;

import io.saasforge.iam.application.IamTenantService;
import io.saasforge.scheduledtask.port.ScheduledHttpExecutionContextResolver;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ScheduledHttpExecutionContextConfiguration {
    @Bean
    public ScheduledHttpExecutionContextResolver iamScheduledHttpExecutionContextResolver(AppContextResolver apps,
            IamTenantService tenants) {
        return job -> {
            if (job.executionScope() != ExecutionScope.APP || job.sourceAppId() == null || job.tenantId() == null) {
                throw new IllegalArgumentException("HTTP_CALLBACK_SCOPE_INVALID");
            }
            return SecurityContext.systemExecution(tenants.requireActiveTenantContext(job.tenantId()),
                    apps.requireAppContext(job.sourceAppId()), "async-job:" + job.jobId(), "async-job:" + job.jobId());
        };
    }
}
