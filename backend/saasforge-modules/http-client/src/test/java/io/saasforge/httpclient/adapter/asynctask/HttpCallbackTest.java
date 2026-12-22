package io.saasforge.httpclient.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpCallbackPayload;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.core.model.HttpCallRequest;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.service.HttpCallbackExecutor;
import io.saasforge.httpclient.core.service.HttpCallbackService;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.HttpCallbackExecutionContextResolver;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HttpCallbackTest {
    private final AsyncJobRepository repository = mock(AsyncJobRepository.class);
    private final HttpEndpointProfileRepository profiles = mock(HttpEndpointProfileRepository.class);
    private final Map<Long, AsyncJob> stored = new HashMap<>();
    private final List<Long> triggered = new java.util.ArrayList<>();
    private final Clock clock = Clock.systemUTC();
    private final SecurityContext user = user(1L, 2L);
    private final HttpCallbackExecutionContextResolver contexts = new HttpCallbackExecutionContextResolver() {
        public SecurityContext authorizeSubmission(SecurityContext context) { return context; }
        public SecurityContext resolve(AsyncJob job) { return user; }
    };

    private static SecurityContext user(Long app, Long tenant) {
        return new SecurityContext(new io.saasforge.security.TenantContext(tenant,"t","ORGANIZATION","T",tenant),
                new io.saasforge.security.AppContext(app,"app","App",0L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER,7L,"User","INTERNAL"),
                Set.of(),Set.of("http-client:profile:write","credential:material:use"),List.of(),"trace").withSessionId(10L);
    }

    private HttpCallbackService service() {
        doAnswer(call -> { AsyncJob job = call.getArgument(0); stored.put(job.jobId(), job); return null; }).when(repository).insert(any());
        when(repository.findById(anyLong(), anyLong(), anyLong())).thenAnswer(call -> Optional.ofNullable(stored.get(call.getArgument(2))));
        when(repository.findByIdempotencyKey(any(), anyLong(), anyLong(), anyString())).thenAnswer(call -> stored.values().stream()
                .filter(job -> job.tenantId().equals(call.getArgument(1)) && job.sourceAppId().equals(call.getArgument(2))
                        && job.idempotencyKey().equals(call.getArgument(3))).findFirst());
        var ids = new AtomicLong(100);
        var trigger = new AsyncJobTrigger() {
            public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }
            public void trigger(AsyncJob job) { triggered.add(job.jobId()); }
        };
        var jobs = new AsyncJobService(repository, ids::incrementAndGet, clock, trigger);
        var profile = HttpEndpointProfile.create(3L, 1L, 2L, "callback", "Callback", URI.create("https://example.com"),
                List.of("/*"), Set.of("POST"), Set.of(), false, HttpAuthType.NONE, null, Duration.ofSeconds(20), Instant.EPOCH, 7L);
        when(profiles.findById(1L, 2L, 3L)).thenReturn(Optional.of(profile));
        return new HttpCallbackService(jobs, profiles, contexts);
    }

    private HttpCallRequest request(String path) { return new HttpCallRequest(3L, path, "POST", Map.of(), new byte[]{1, 2}); }

    @Test void submitsWithoutAnyScheduleAndImmediatelyTriggersOnceForDuplicateKey() {
        var service = service();
        var first = service.submit(user, request("/one"), "callback-request-1");
        var same = service.submit(user, request("/one"), "callback-request-1");
        assertThat(same.jobId()).isEqualTo(first.jobId());
        assertThat(triggered).containsExactly(first.jobId());
        assertThat(first.triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(first.maxAttempts()).isEqualTo(1);
        assertThat(first.sourceAppId()).isEqualTo(1L);
        assertThat(first.tenantId()).isEqualTo(2L);
        assertThat(first.requestedBy().actorId()).isEqualTo(user.actor().actorId());
        assertThat(HttpCallbackPayload.request(first.payload()).body()).containsExactly((byte)1, (byte)2);
        assertThatThrownBy(() -> service.submit(user, request("/changed"), "callback-request-1")).hasMessageContaining("HTTP_CALLBACK_IDEMPOTENCY_CONFLICT");
        assertThat(triggered).hasSize(1);
    }

    @Test void rejectsCrossAppAndTenantBeforeAJobExists() {
        var service = service();
        for (var context : List.of(user(4L,2L),
                user(1L,4L))) {
            assertThatThrownBy(() -> service.submit(context, request("/one"), "callback-request-2")).hasMessageContaining("HTTP_PROFILE_NOT_FOUND");
        }
        assertThat(stored).isEmpty();
    }

    @Test void sameKeyRecoversOriginalJobEvenIfProfileWasRemovedAfterAdmission() {
        var service = service();
        var first = service.submit(user,request("/one"),"callback-recovery-1");
        when(profiles.findById(1L,2L,3L)).thenReturn(Optional.empty());
        assertThat(service.submit(user,request("/one"),"callback-recovery-1").jobId()).isEqualTo(first.jobId());
        assertThat(triggered).containsExactly(first.jobId());
        assertThatThrownBy(()->service.submit(user,request("/changed"),"callback-recovery-1")).hasMessageContaining("HTTP_CALLBACK_IDEMPOTENCY_CONFLICT");
    }

    @Test void staleAttemptCannotInvokeAndUnknownIsPermanentWithoutReplay() {
        var job = service().submit(user, request("/one"), "callback-request-3");
        var invocations = mock(HttpInvocationService.class);
        when(invocations.invoke(any(), any())).thenThrow(new HttpCallException("HTTP_OUTCOME_UNKNOWN", HttpCallException.Outcome.OUTCOME_UNKNOWN, null));
        var handler = new HttpCallbackAsyncJobHandler(repository, new HttpCallbackExecutor(invocations), contexts);
        assertThat(handler.handle(job).errorMessage()).contains("HTTP_CALLBACK_EXECUTION_INVALID");
        org.mockito.Mockito.verifyNoInteractions(invocations);
        var stale = AsyncJob.create(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(job.tenantId(),job.sourceAppId(),
                job.jobType(),job.bizType(),job.bizId(),job.payload(),1),job.jobId(),job.requestedBy(),"trace",Instant.now());
        job.markRunning(Instant.now());
        assertThat(job.status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(handler.handle(stale).errorMessage()).isEqualTo("HTTP_CALLBACK_EXECUTION_INVALID");
        org.mockito.Mockito.verifyNoInteractions(invocations);
        var result = handler.handle(job);
        assertThat(result.errorMessage()).isEqualTo("HTTP_OUTCOME_UNKNOWN");
        assertThat(result.retryable()).isFalse();
    }
}
