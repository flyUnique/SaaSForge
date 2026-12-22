package io.saasforge.app.credential.oauth;

import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OAuthExecutionContextTest {
    @Test void actualOperationRestoresOnlyRegisteredScopeAndItsOwnSystemExecutionAndCurrentConsumer() {
        var scope = new CredentialScope(10L,20L);
        Instant now = Instant.parse("2026-11-06T00:00:00Z");
        var key = new OAuthTokenCacheKey(scope,21L,1,1,OAuthTokenCacheKey.Owner.BINDING,null,null,31L,1L,Set.of("read"),null,null);
        var operation = new OAuthTokenOperation(41L,key,22L,OAuthTokenOperation.Kind.CLIENT_CREDENTIALS,null,null,1,null,
                new CredentialConsumerRef("HTTP_PROFILE",51L),7,"AUTHENTICATION",URI.create("https://resource.example"),101L,"request:41",
                now.plusSeconds(10),OAuthTokenOperation.State.PREPARED,null,null,null,null,null,0,now,now, null, 10, null).startExecution(77L,1,now);
        var oauth = mock(OAuthRepository.class);
        var apps = mock(AppContextResolver.class);
        var tenants = mock(IamTenantService.class);
        when(oauth.operation(scope,41L,false)).thenReturn(Optional.of(operation));
        when(apps.requireAppContext(10L)).thenReturn(new AppContext(10L,"app","App",0L));
        when(tenants.requireActiveTenantContext(20L)).thenReturn(new TenantContext(20L,"tenant","ORGANIZATION","Tenant",20L));
        var jobs = mock(io.saasforge.asynctask.port.AsyncJobRepository.class);
        var job = io.saasforge.asynctask.core.AsyncJob.create(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(
                20L,10L,OAuthNativeJobScheduler.JOB_TYPE,OAuthNativeJobScheduler.BIZ_TYPE,"41",java.util.Map.of("operationId","41"),1,
                "credential-oauth:41",io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD,0,java.time.Duration.ofSeconds(10)),77L,
                io.saasforge.asynctask.core.AsyncJobRequester.system(),"trace",now);
        job.markRunning(now);
        when(jobs.findById(20L,10L,77L)).thenReturn(Optional.of(job));
        when(jobs.findByIdForUpdate(20L,10L,77L)).thenReturn(Optional.of(job));
        when(jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP,20L,10L,"credential-oauth:41")).thenReturn(Optional.of(job));
        var authority = new ManagedOAuthExecution(oauth,apps,tenants,Clock.fixed(now,ZoneOffset.UTC),jobs);
        authority.requireRunningJob(scope,41L,77L,1);
        assertThatThrownBy(() -> authority.requireRunningJob(scope,41L,77L,2)).hasMessageContaining("OAUTH_EXECUTION_DENIED");
        var use = authority.restore(operation);
        assertThat(use.securityContext().actor().actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(use.securityContext().actor().actorId()).isNull();
        assertThat(use.executionReference()).isEqualTo("credential-oauth-operation:41");
        authority.authorize(use);
        var changed = new CredentialUseContext(use.securityContext(),use.consumer(),use.purpose(),use.target(),use.deadline(),use.executionReference(),8);
        assertThatThrownBy(() -> authority.authorize(changed)).hasMessageContaining("OAUTH_EXECUTION_DENIED");
        job.requestCancellation(now.plusMillis(1));
        assertThat(job.status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.RUNNING);
        assertThatThrownBy(() -> authority.requireRunningJob(scope,41L,77L,1)).hasMessageContaining("OAUTH_EXECUTION_DENIED");
        assertThatThrownBy(() -> authority.authorize(use)).hasMessageContaining("OAUTH_EXECUTION_DENIED");
        when(oauth.operation(scope,41L,false)).thenReturn(Optional.of(operation.dispatched(now)));
        assertThatThrownBy(() -> authority.authorize(use)).hasMessageContaining("OAUTH_EXECUTION_DENIED");
    }
}
