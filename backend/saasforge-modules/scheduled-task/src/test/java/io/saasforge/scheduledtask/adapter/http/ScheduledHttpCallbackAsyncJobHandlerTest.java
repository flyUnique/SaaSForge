package io.saasforge.scheduledtask.adapter.http;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.core.model.HttpCallResponse;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
class ScheduledHttpCallbackAsyncJobHandlerTest {
    private final HttpInvocationService invocations=mock(HttpInvocationService.class);
    private final io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository triggers=mock(io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository.class);
    private boolean bind=true;
    private final ScheduledHttpCallbackAsyncJobHandler handler=new ScheduledHttpCallbackAsyncJobHandler(invocations,new tools.jackson.databind.json.JsonMapper(),triggers,Clock.fixed(Instant.EPOCH,ZoneOffset.UTC), job -> io.saasforge.security.SecurityContext.systemExecution(new io.saasforge.security.TenantContext(job.tenantId(),"tenant","ORGANIZATION","Tenant",job.tenantId()),new io.saasforge.security.AppContext(job.sourceAppId(),"test-app","Test App",0L),"trace","async-job:"+job.jobId()));
    private AsyncJob job(Object profile) { var job=AsyncJob.create(2L,1L,901L,ScheduledHttpCallbackAsyncJobHandler.JOB_TYPE,"scheduled_task","101",Map.of("profileId",profile,"path","/run","method","POST","body",Map.of("ok",true)),3,null,AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10),"trace-1",Instant.EPOCH);
        if(bind) {
            var binding=mock(io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord.class);
            when(binding.executionScope()).thenReturn(io.saasforge.security.ExecutionScope.APP);
            when(binding.status()).thenReturn(io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus.RUNNING);
            when(binding.tenantId()).thenReturn(job.tenantId());when(binding.sourceAppId()).thenReturn(job.sourceAppId());
            when(binding.asyncJobId()).thenReturn(job.jobId());when(binding.scheduleId()).thenReturn(101L);
            when(triggers.findRunningByAsyncJobId(job.tenantId(),job.sourceAppId(),job.jobId())).thenReturn(java.util.List.of(binding));
        }
        return job;
    }
    @Test void fabricatedScheduleReferenceNeverDispatches() {
        bind=false;
        handler.handle(job("301"));
        verifyNoInteractions(invocations);
    }
    @Test void waitsForProducerBindingWithoutSendingOrConsumingRetryBudget() {
        var job=job("301");
        var binding=triggers.findRunningByAsyncJobId(job.tenantId(),job.sourceAppId(),job.jobId()).getFirst();
        when(triggers.findRunningByAsyncJobId(job.tenantId(),job.sourceAppId(),job.jobId()))
                .thenReturn(java.util.List.of()).thenReturn(java.util.List.of(binding));
        var pending=handler.handle(job);
        assertThat(pending.outcome()).isEqualTo(AsyncJobResultOutcome.RESCHEDULE);
        assertThat(pending.preserveRetryBudget()).isTrue();
        assertThat(pending.nextRunAt()).isEqualTo(Instant.EPOCH.plusSeconds(1));
        verifyNoInteractions(invocations);
        when(invocations.invoke(any(),any())).thenReturn(new HttpCallResponse(204,Map.of(),new byte[0],1));
        assertThat(handler.handle(job).outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        org.mockito.Mockito.verify(invocations,org.mockito.Mockito.times(1)).invoke(any(),any());
    }
    @Test void borrowedBindingCannotDispatch() {
        var job=job("301");
        var binding=triggers.findRunningByAsyncJobId(job.tenantId(),job.sourceAppId(),job.jobId()).getFirst();
        when(binding.scheduleId()).thenReturn(999L);
        handler.handle(job);
        verifyNoInteractions(invocations);
    }
    @Test void knownRejectedResponseRetainsStatusInJobSummary() {
        when(invocations.invoke(any(),any())).thenThrow(new HttpCallException("HTTP_RESPONSE_TOO_LARGE",HttpCallException.Outcome.RESPONSE_RECEIVED,503));
        assertThat(handler.handle(job("301")).resultPayload()).containsEntry("statusCode",503);
    }
    @Test void rejectsNonCanonicalProfileIdBeforeInvocation() {
        for(var id:new Object[]{301L,301.9,"0301","+301","0","-1","9223372036854775808"}) {
            var result=handler.handle(job(id));assertThat(result.retryable()).isFalse();assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        }verifyNoInteractions(invocations);
    }
    @Test void storesDigestWithoutResponseBody() {
        when(invocations.invoke(any(),any())).thenAnswer(call->{
            io.saasforge.httpclient.core.model.HttpCallContext context=call.getArgument(0);
            io.saasforge.httpclient.core.model.HttpCallRequest request=call.getArgument(1);
            assertThat(context.appId()).isEqualTo(1L);assertThat(context.tenantId()).isEqualTo(2L);assertThat(request.profileId()).isEqualTo(301L);
            return new HttpCallResponse(204,Map.of(),"private-response".getBytes(),7);
        });
        var result=handler.handle(job("301"));assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        assertThat(result.resultPayload().toString()).doesNotContain("private-response").contains("responseDigest");
    }
    @Test void unknownOutcomeDoesNotRetry() {
        when(invocations.invoke(any(),any())).thenThrow(new HttpCallException("HTTP_OUTCOME_UNKNOWN",HttpCallException.Outcome.OUTCOME_UNKNOWN,null));
        var result=handler.handle(job("301"));assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);assertThat(result.retryable()).isFalse();
    }
    @Test void knownNonSuccessResponseRetainsTaskRetryPolicy() {
        when(invocations.invoke(any(),any())).thenReturn(new HttpCallResponse(503,Map.of(),new byte[0],1));
        assertThat(handler.handle(job("301")).retryable()).isTrue();
    }
}
