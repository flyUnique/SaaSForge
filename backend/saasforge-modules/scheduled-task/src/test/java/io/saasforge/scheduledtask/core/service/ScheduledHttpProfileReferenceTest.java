package io.saasforge.scheduledtask.core.service;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.security.ExecutionScope;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
class ScheduledHttpProfileReferenceTest {
    @Test void scopedLookupAndActiveStateAreRequiredForNewBindings() {
        var schedules=mock(ScheduledTaskScheduleRepository.class);
        var definitions=mock(ScheduledTaskDefinitionRepository.class);
        var profiles=mock(io.saasforge.httpclient.port.HttpEndpointProfileRepository.class);
        var definition=mock(ScheduledTaskDefinition.class);
        when(definition.taskSource()).thenReturn(ScheduledTaskSource.HTTP_ENDPOINT);
        when(definition.status()).thenReturn(ScheduledTaskDefinitionStatus.ACTIVE);
        when(definition.allowTenantSchedule()).thenReturn(true);
        when(definitions.findVisibleById(any(),org.mockito.ArgumentMatchers.eq(201L))).thenReturn(Optional.of(definition));
        var service=new ScheduledTaskScheduleService(schedules,definitions,()->101L,Clock.systemUTC(),null,ScheduledTaskDefaults.standard(),profiles);
        for(var scope:java.util.List.of(new Long[]{1L,2L},new Long[]{2L,2L},new Long[]{1L,3L})) {
            var command=new CreateScheduledTaskScheduleCommand(scope[1],scope[0],201L,"http","HTTP",ScheduledTaskSchedulerType.SPRING,ScheduledTaskExecutionMode.ASYNC_JOB,ScheduledTaskScheduleType.CRON,"0 0 3 * * *",null,"UTC",Map.of("profileId","301"),ScheduledTaskClusterPolicy.SINGLETON,ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,ScheduledTaskMisfirePolicy.FIRE_ONCE,3,Duration.ofMinutes(10),ExecutionScope.APP);
            assertThatThrownBy(()->service.createSchedule(command)).isInstanceOf(ScheduledTaskConflictException.class);
            verify(profiles).findById(scope[0],scope[1],301L);
        }
        verifyNoInteractions(schedules);
        var profile=io.saasforge.httpclient.core.model.HttpEndpointProfile.create(301L,1L,2L,"a","A",java.net.URI.create("https://example.com"),java.util.List.of("/*"),java.util.Set.of("POST"),java.util.Set.of(),false,io.saasforge.httpclient.core.model.HttpAuthType.NONE,null,Duration.ofSeconds(10),java.time.Instant.EPOCH,7L);
        when(profiles.findById(1L,2L,301L)).thenReturn(Optional.of(profile));
        var command=new CreateScheduledTaskScheduleCommand(2L,1L,201L,"http","HTTP",ScheduledTaskSchedulerType.SPRING,ScheduledTaskExecutionMode.ASYNC_JOB,ScheduledTaskScheduleType.CRON,"0 0 3 * * *",null,"UTC",Map.of("profileId","301"),ScheduledTaskClusterPolicy.SINGLETON,ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,ScheduledTaskMisfirePolicy.FIRE_ONCE,3,Duration.ofMinutes(10),ExecutionScope.APP);
        profile.disable(java.time.Instant.EPOCH,7L);
        assertThatThrownBy(()->service.createSchedule(command)).isInstanceOf(ScheduledTaskConflictException.class);
        profile.activate(java.time.Instant.EPOCH,7L);
        var schedule=service.createSchedule(command);
        when(schedules.findById(2L,101L)).thenReturn(Optional.of(schedule));
        when(schedules.updateIfVersionMatches(any(),anyLong())).thenReturn(true);
        profile.disable(java.time.Instant.EPOCH,7L);
        service.updateSchedule(new UpdateScheduledTaskScheduleCommand(2L,101L,"Renamed",ScheduledTaskSchedulerType.SPRING,ScheduledTaskExecutionMode.ASYNC_JOB,ScheduledTaskScheduleType.CRON,"0 0 3 * * *",null,"UTC",Map.of("profileId","301"),ScheduledTaskClusterPolicy.SINGLETON,ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,ScheduledTaskMisfirePolicy.FIRE_ONCE,3,Duration.ofMinutes(10)));
        verify(schedules).insert(schedule);
    }
    @Test void missingOrForeignProfileNeverCreatesSchedule() {
        var schedules=mock(ScheduledTaskScheduleRepository.class);
        var definitions=mock(ScheduledTaskDefinitionRepository.class);
        var definition=mock(ScheduledTaskDefinition.class);
        when(definition.taskSource()).thenReturn(ScheduledTaskSource.HTTP_ENDPOINT);
        when(definition.status()).thenReturn(ScheduledTaskDefinitionStatus.ACTIVE);
        when(definition.allowTenantSchedule()).thenReturn(true);
        when(definitions.findVisibleById(1L,201L)).thenReturn(Optional.of(definition));
        var service=new ScheduledTaskScheduleService(schedules,definitions,()->101L,Clock.systemUTC());
        var command=new CreateScheduledTaskScheduleCommand(2L,1L,201L,"http","HTTP",ScheduledTaskSchedulerType.SPRING,ScheduledTaskExecutionMode.ASYNC_JOB,ScheduledTaskScheduleType.CRON,"0 0 3 * * *",null,"UTC",Map.of("profileId","301"),ScheduledTaskClusterPolicy.SINGLETON,ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,ScheduledTaskMisfirePolicy.FIRE_ONCE,3,Duration.ofMinutes(10),ExecutionScope.APP);
        assertThatThrownBy(()->service.createSchedule(command)).isInstanceOf(ScheduledTaskConflictException.class);
        verifyNoInteractions(schedules);
    }
}
