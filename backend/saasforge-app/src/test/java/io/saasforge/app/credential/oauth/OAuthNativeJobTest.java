package io.saasforge.app.credential.oauth;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OAuthNativeJobTest {
    private final Instant now = Instant.parse("2026-11-06T00:00:00Z");
    private final Clock clock = Clock.fixed(now,ZoneOffset.UTC);
    private final CredentialScope scope = new CredentialScope(10L,20L);

    @Test void submitsAnImmediateThreadJobWithTheExactNativeOwnerDeadline() {
        var jobs = mock(AsyncJobService.class);
        var operation = operation();
        new OAuthNativeJobScheduler(jobs).schedule(operation);
        var command = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(jobs).submitOrGetWithDeadline(command.capture(), any(), org.mockito.ArgumentMatchers.eq(operation.deadline()));
        assertThat(command.getValue().triggerMode()).isEqualTo(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD);
        assertThat(command.getValue().timeout()).isNull();
        assertThat(command.getValue().retryOnTimeout()).isFalse();
    }

    @Test void schedulingContainsOnlyTheOperationIdAndTheWorkerChecksTheActualPrivateAssociation() {
        var jobs = mock(AsyncJobService.class);
        var jobRepository = mock(AsyncJobRepository.class);
        var oauth = mock(OAuthRepository.class);
        var tokens = mock(OAuthTokenService.class);
        var operation = operation();
        when(jobs.submitOrGetWithDeadline(any(),any(),any())).thenAnswer(invocation -> AsyncJob.create(invocation.getArgument(0),77L,invocation.getArgument(1),"trace",now));
        new OAuthNativeJobScheduler(jobs).schedule(operation);
        var command = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        var requester = ArgumentCaptor.forClass(AsyncJobRequester.class);
        verify(jobs).submitOrGetWithDeadline(command.capture(),requester.capture(),org.mockito.ArgumentMatchers.eq(operation.deadline()));
        assertThat(command.getValue().payload()).containsExactlyEntriesOf(Map.of("operationId","41"));
        assertThat(command.getValue().maxAttempts()).isEqualTo(1);
        assertThat(command.getValue().retryOnTimeout()).isFalse();
        assertThat(command.getValue().timeout()).isNull();
        assertThat(requester.getValue().actorId()).isEqualTo(101L);
        AsyncJob job = AsyncJob.create(command.getValue(),77L,requester.getValue(),"trace",now);
        job.markRunning(now);
        when(jobRepository.findById(20L,10L,77L)).thenReturn(Optional.of(job));
        when(jobRepository.findByIdempotencyKey(ExecutionScope.APP,20L,10L,"credential-oauth:41")).thenReturn(Optional.of(job));
        when(oauth.operation(scope,41L,false)).thenReturn(Optional.of(operation),Optional.of(operation.terminal(OAuthTokenOperation.State.PUBLISHED,null,now)));
        assertThat(new OAuthNativeJobHandler(jobRepository,oauth,tokens,clock).handle(job).succeeded()).isTrue();
        verify(tokens).dispatchAndRecord(scope,41L,77L,1); verify(tokens).publish(scope,41L);
    }

    @Test void unknownAndExpiredDispatchedOperationsAreRecoveredWithoutAnotherSendAndForgedJobsAreRejected() {
        var jobs = mock(AsyncJobRepository.class);
        var oauth = mock(OAuthRepository.class);
        var tokens = mock(OAuthTokenService.class);
        var command = new SubmitAsyncJobCommand(20L,10L,"credential-oauth-operation","credential_oauth_operation","41",Map.of("operationId","41"),1,
                "credential-oauth:41",io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,null);
        var job = AsyncJob.create(command,77L,AsyncJobRequester.system(),"trace",now); job.markRunning(now);
        var handler = new OAuthNativeJobHandler(jobs,oauth,tokens,clock);
        assertThat(handler.handle(job).retryable()).isFalse();
        verify(tokens,never()).dispatchAndRecord(any(),any(),any(),org.mockito.ArgumentMatchers.anyInt());
        when(jobs.findById(20L,10L,77L)).thenReturn(Optional.of(job));
        when(jobs.findByIdempotencyKey(ExecutionScope.APP,20L,10L,"credential-oauth:41")).thenReturn(Optional.of(job));
        var unknown = operation().terminal(OAuthTokenOperation.State.UNKNOWN,"OAUTH_RESULT_UNKNOWN",now);
        when(oauth.operation(scope,41L,false)).thenReturn(Optional.of(unknown));
        assertThat(handler.handle(job).retryable()).isFalse();
        verify(tokens,never()).dispatchAndRecord(any(),any(),any(),org.mockito.ArgumentMatchers.anyInt());
    }
    private OAuthTokenOperation operation() {
        var key = new OAuthTokenCacheKey(scope,21L,1,1,OAuthTokenCacheKey.Owner.BINDING,null,null,31L,1L,Set.of("read"),null,null);
        return new OAuthTokenOperation(41L,key,22L,OAuthTokenOperation.Kind.CLIENT_CREDENTIALS,null,null,1,null,
                new CredentialConsumerRef("HTTP_PROFILE",51L),0,"AUTHENTICATION",URI.create("https://resource.example"),101L,"request:41",
                now.plusSeconds(10),OAuthTokenOperation.State.PREPARED,null,null,null,null,null,0,now,now, null, 10, null);
    }
}
