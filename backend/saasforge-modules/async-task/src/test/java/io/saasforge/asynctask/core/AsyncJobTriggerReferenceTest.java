package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AsyncJobTriggerReferenceTest {
    private final Clock clock=Clock.fixed(Instant.EPOCH,ZoneOffset.UTC);
    private SubmitAsyncJobCommand command(AsyncJobTriggerMode mode) {
        return new SubmitAsyncJobCommand(1L,11L,"fixture-job","fixture","object",Map.of(),3,"key",mode,0,null);
    }
    @Test void preservesTheLogicalTriggerReferenceInTheTaskWithoutAnyBrokerTypes() {
        var command=command(AsyncJobTriggerMode.MQ).withTriggerReference("cluster-a");
        var job=AsyncJob.create(command,100L,AsyncJobRequester.system(),"trace",Instant.EPOCH);
        assertThat(job.triggerReference()).isEqualTo("cluster-a");
        assertThatThrownBy(() -> command(AsyncJobTriggerMode.THREAD).withTriggerReference("cluster-a")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> command.withTriggerReference("../cluster")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void createsAnAdmissionCapabilityBeforeTriggeringAndForwardsOnlyTheTrustedContext() {
        var prepared=new ArrayList<AsyncJobAdmission>();var triggered=new ArrayList<AsyncJob>();
        AsyncJobTrigger trigger=new AsyncJobTrigger() {
            @Override public boolean supports(AsyncJobTriggerMode mode) { return true; }
            @Override public void prepare(AsyncJobAdmission admission) { prepared.add(admission); }
            @Override public void trigger(AsyncJob job) { assertThat(prepared).hasSize(1);triggered.add(job); }
        };
        var context=context();var service=new AsyncJobService(mock(AsyncJobRepository.class),() -> 100L,clock,trigger);
        var job=service.submit(command(AsyncJobTriggerMode.MQ).withTriggerReference("cluster-a"),AsyncJobRequester.fromSecurityContext(context),context);
        assertThat(prepared).singleElement().satisfies(admission -> {
            assertThat(admission.job()).isSameAs(job);assertThat(admission.authorization()).isSameAs(context);
        });
        assertThat(triggered).containsExactly(job);
    }
    @Test void refusesAContextThatDisagreesWithTheRecordedRequesterBeforeInsertingTheTask() {
        var repository=mock(AsyncJobRepository.class);var service=new AsyncJobService(repository,() -> 100L,clock,AsyncJobTrigger.scheduled());
        assertThatThrownBy(() -> service.submit(command(AsyncJobTriggerMode.SCHEDULED),AsyncJobRequester.system(),context()))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository);
    }
    @Test void explicitPlatformAdmissionUsesTheTrustedAdminTenantTypeRatherThanTheExecutionScopeName() {
        var repository=mock(AsyncJobRepository.class);
        var trigger=new AsyncJobTrigger() {
            @Override public boolean supports(AsyncJobTriggerMode mode) { return true; }
            @Override public void trigger(AsyncJob job) { }
        };
        var service=new AsyncJobService(repository,() -> 101L,clock,trigger);
        var command=new SubmitAsyncJobCommand(1L,null,"fixture-job","fixture","object",Map.of(),3,null,AsyncJobTriggerMode.MQ,0,null,null,false,
                io.saasforge.security.ExecutionScope.PLATFORM);
        var trusted=context();
        var wrong=new SecurityContext(new TenantContext(1L,"business","PLATFORM","Business platform",1L),trusted.appContext(),trusted.actor(),Set.of(),Set.of(),List.of(),"wrong-plane");
        assertThatThrownBy(() -> service.submit(command,AsyncJobRequester.fromSecurityContext(wrong),wrong)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository);
        assertThat(service.submit(command,AsyncJobRequester.fromSecurityContext(trusted),trusted).executionScope()).isEqualTo(io.saasforge.security.ExecutionScope.PLATFORM);
    }
    private SecurityContext context() {
        return new SecurityContext(new TenantContext(1L,"admin","ADMIN","Admin",1L),new AppContext(11L,"app-11","App",1L),
                new SecurityActor(PrincipalType.SYS_USER,9001L,"Maintainer","INTERNAL"),Set.of(),Set.of(),List.of(),"admission-test");
    }
}
