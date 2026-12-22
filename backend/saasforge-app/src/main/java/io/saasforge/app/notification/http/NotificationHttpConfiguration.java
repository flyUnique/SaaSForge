package io.saasforge.app.notification.http;

import io.saasforge.app.credential.http.HttpExecutionOwnerPolicy;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.notification.application.http.NotificationHttpExecutionService;
import io.saasforge.notification.application.http.NotificationHttpSubmissionService;
import io.saasforge.notification.port.NotificationExecutionContextPort;
import io.saasforge.notification.port.NotificationHttpAccountPolicy;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods=false)
public class NotificationHttpConfiguration {
    @Bean public NotificationExecutionContextPort notificationExecutionContext(AppContextResolver apps,IamTenantService tenants,IamAppRepository grants) {
        return job -> {
            if (job.executionScope()!=ExecutionScope.APP || job.sourceAppId()==null || job.tenantId()==null
                    || grants.findGrantsByTenantId(job.tenantId()).stream().noneMatch(g -> g.appId().equals(job.sourceAppId()) && "ACTIVE".equals(g.status()))) {
                throw new IllegalStateException("NOTIFICATION_EXECUTION_SCOPE_UNAVAILABLE");
            }
            return SecurityContext.systemExecution(tenants.requireActiveTenantContext(job.tenantId()),apps.requireAppContext(job.sourceAppId()),job.traceId(),"async-job:"+job.jobId());
        };
    }
    @Bean public NotificationHttpAccountPolicy notificationHttpAccountPolicy(CurrentCredentialUser users,HttpEndpointProfileRepository profiles) {
        return (context,profileId,path) -> {
            var current=users.require(context,"notification:message:manage","http-client:profile:write","credential:material:use");
            var profile=profiles.findById(current.appId(),current.tenantId(),profileId).orElseThrow(() -> new IllegalArgumentException("HTTP_PROFILE_NOT_FOUND"));
            if (path==null || profile.resolveTargetUri(path).getRawQuery()!=null) throw new IllegalArgumentException("HTTP_CALLBACK_PATH_INVALID");
            profile.validateTarget(path,"POST",NotificationHttpSubmissionService.headers(1L));
        };
    }
    @Bean public HttpExecutionOwnerPolicy notificationHttpCredentialOwner(ObjectProvider<NotificationHttpExecutionService> executions) {
        return new HttpExecutionOwnerPolicy() {
            @Override public String jobType() { return "notification.send-delivery"; }
            @Override public void authorize(CredentialUseContext context,AsyncJob job) {
                executions.getObject().authorizeCredential(context.securityContext(),job,context.consumer().id());
            }
        };
    }
}
