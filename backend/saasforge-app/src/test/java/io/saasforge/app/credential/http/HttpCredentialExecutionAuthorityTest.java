package io.saasforge.app.credential.http;

import io.saasforge.app.credential.security.CurrentCredentialUser;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.scheduledtask.adapter.http.ScheduledHttpCallbackAsyncJobHandler;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HttpCredentialExecutionAuthorityTest {
    @Test
    void systemExecutionMustMatchTheActualRunningJobTriggerScopeAndProfile() {
        var jobs = mock(AsyncJobRepository.class);
        var triggers = mock(ScheduledTaskTriggerRecordRepository.class);
        var authority = new HttpCredentialExecutionAuthority(jobs,triggers,mock(CurrentCredentialUser.class),
                mock(AppContextResolver.class),mock(IamTenantService.class));
        var system = SecurityContext.systemExecution(new TenantContext(20L,"t","ORGANIZATION","T",20L),
                new AppContext(10L,"app","App",0L),"trace","async-job:37");
        var use = new CredentialUseContext(system,new CredentialConsumerRef(HttpProfileCredentialService.CONSUMER_TYPE,3L),
                HttpProfileCredentialService.AUTH_PURPOSE,URI.create("https://example.com"),Instant.now().plusSeconds(30),"async-job:37",0);
        var job = mock(AsyncJob.class);
        when(job.jobId()).thenReturn(37L);
        when(job.executionScope()).thenReturn(ExecutionScope.APP);
        when(job.tenantId()).thenReturn(20L);
        when(job.sourceAppId()).thenReturn(10L);
        when(job.status()).thenReturn(AsyncJobStatus.RUNNING);
        when(job.jobType()).thenReturn(ScheduledHttpCallbackAsyncJobHandler.JOB_TYPE);
        when(job.bizType()).thenReturn("scheduled_task");
        when(job.bizId()).thenReturn("55");
        when(job.payload()).thenReturn(Map.of("profileId","3"));
        when(jobs.findById(20L,10L,37L)).thenReturn(Optional.of(job));
        var trigger = mock(ScheduledTaskTriggerRecord.class);
        when(trigger.executionScope()).thenReturn(ExecutionScope.APP);
        when(trigger.tenantId()).thenReturn(20L);
        when(trigger.sourceAppId()).thenReturn(10L);
        when(trigger.asyncJobId()).thenReturn(37L);
        when(trigger.scheduleId()).thenReturn(55L);
        when(trigger.status()).thenReturn(ScheduledTaskTriggerStatus.RUNNING);
        when(triggers.findRunningByAsyncJobId(20L,10L,37L)).thenReturn(List.of(trigger));
        authority.authorize(use);
        when(job.payload()).thenReturn(Map.of("profileId","4"));
        assertThatThrownBy(() -> authority.authorize(use)).hasMessageContaining("CREDENTIAL_EXECUTION_DENIED");
        when(job.payload()).thenReturn(Map.of("profileId","3"));
        when(job.sourceAppId()).thenReturn(11L);
        assertThatThrownBy(() -> authority.authorize(use)).hasMessageContaining("CREDENTIAL_EXECUTION_DENIED");
    }
    @Test
    void independentCallbackNeedsNoScheduledTriggerRecord() {
        var jobs = mock(AsyncJobRepository.class);
        var triggers = mock(ScheduledTaskTriggerRecordRepository.class);
        var users = mock(CurrentCredentialUser.class);
        var apps = mock(AppContextResolver.class);
        var tenants = mock(IamTenantService.class);
        var authority = new HttpCredentialExecutionAuthority(jobs,triggers,users,apps,tenants);
        var system = SecurityContext.systemExecution(new TenantContext(20L,"t","ORGANIZATION","T",20L),
                new AppContext(10L,"app","App",0L),"trace","async-job:37");
        var use = new CredentialUseContext(system,new CredentialConsumerRef(HttpProfileCredentialService.CONSUMER_TYPE,3L),
                HttpProfileCredentialService.AUTH_PURPOSE,URI.create("https://example.com"),Instant.now().plusSeconds(30),"async-job:37",0);
        var job = mock(AsyncJob.class);
        when(job.jobId()).thenReturn(37L);
        when(job.executionScope()).thenReturn(ExecutionScope.APP);
        when(job.tenantId()).thenReturn(20L);
        when(job.sourceAppId()).thenReturn(10L);
        when(job.status()).thenReturn(AsyncJobStatus.RUNNING);
        when(job.jobType()).thenReturn("http-callback");
        when(job.bizType()).thenReturn("http_endpoint_profile");
        when(job.bizId()).thenReturn("3");
        when(job.requestedBy()).thenReturn(new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,7L));
        when(job.payload()).thenReturn(Map.of("profileId","3","requesterSessionId","11"));
        when(jobs.findById(20L,10L,37L)).thenReturn(Optional.of(job));
        when(users.restore(anyScope(), org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.eq(11L), org.mockito.ArgumentMatchers.<String[]>any())).thenReturn(system);
        authority.authorize(use);
        org.mockito.Mockito.verifyNoInteractions(triggers);
    }

    @Test void registeredNotificationOwnerAuthorizesDeliveryPayloadWithoutRestoringTheSubmitterSession() {
        var jobs=mock(AsyncJobRepository.class);var triggers=mock(ScheduledTaskTriggerRecordRepository.class);
        var users=mock(CurrentCredentialUser.class);var authorized=new java.util.concurrent.atomic.AtomicInteger();
        var owner=new HttpExecutionOwnerPolicy() {
            public String jobType() { return "notification.send-delivery"; }
            public void authorize(CredentialUseContext use,AsyncJob job) {
                org.assertj.core.api.Assertions.assertThat(use.consumer().id()).isEqualTo(3L);
                authorized.incrementAndGet();
            }
        };
        var authority=new HttpCredentialExecutionAuthority(jobs,triggers,users,mock(AppContextResolver.class),mock(IamTenantService.class),null,List.of(owner));
        var system=SecurityContext.systemExecution(new TenantContext(20L,"tenant","BUSINESS","Tenant",1L),
                new AppContext(10L,"app","App",1L),"trace","async-job:37");
        var use=new CredentialUseContext(system,new CredentialConsumerRef(HttpProfileCredentialService.CONSUMER_TYPE,3L),
                HttpProfileCredentialService.AUTH_PURPOSE,URI.create("https://example.com"),Instant.now().plusSeconds(30),"async-job:37",0);
        var job=mock(AsyncJob.class);
        when(job.jobId()).thenReturn(37L);when(job.executionScope()).thenReturn(ExecutionScope.APP);
        when(job.tenantId()).thenReturn(20L);when(job.sourceAppId()).thenReturn(10L);when(job.status()).thenReturn(AsyncJobStatus.RUNNING);
        when(job.jobType()).thenReturn("notification.send-delivery");when(job.payload()).thenReturn(Map.of("deliveryId","41"));
        when(jobs.findById(20L,10L,37L)).thenReturn(Optional.of(job));
        authority.authorize(use);
        org.assertj.core.api.Assertions.assertThat(authorized.get()).isEqualTo(1);
        org.mockito.Mockito.verifyNoInteractions(users,triggers);
        when(job.status()).thenReturn(AsyncJobStatus.PENDING);
        assertThatThrownBy(() -> authority.authorize(use)).hasMessageContaining("CREDENTIAL_EXECUTION_DENIED");
        org.assertj.core.api.Assertions.assertThat(authorized.get()).isEqualTo(1);
    }

    private io.saasforge.credential.core.model.CredentialScope anyScope() {
        return org.mockito.ArgumentMatchers.any(io.saasforge.credential.core.model.CredentialScope.class);
    }

}
