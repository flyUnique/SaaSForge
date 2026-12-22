package io.saasforge.app.scheduledtask.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecordPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.core.service.CreateScheduledTaskScheduleCommand;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerResult;
import io.saasforge.scheduledtask.core.service.TriggerScheduledTaskCommand;
import io.saasforge.scheduledtask.port.ScheduledTaskSchedulerAdapter;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ScheduledTaskController.class)
class ScheduledTaskWebMvcTest extends AbstractWebMvcSliceTest {

    private static final Instant NOW = Instant.parse("2026-07-22T05:00:00Z");

    @MockitoBean
    private ScheduledTaskDefinitionService definitions;

    @MockitoBean
    private ScheduledTaskScheduleService schedules;

    @MockitoBean
    private ScheduledTaskTriggerOrchestrator triggerOrchestrator;

    @MockitoBean
    private ScheduledTaskTriggerRecordRepository triggerRecords;


    @MockitoBean
    private ScheduledTaskSchedulerAdapter schedulerAdapter;

    @MockitoBean
    private io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity nodeIdentity;

    @MockitoBean
    private Clock clock;

    @BeforeEach
    void setUpClock() {
        when(clock.instant()).thenReturn(NOW);
        when(nodeIdentity.nodeId()).thenReturn("scheduled-web-test-node");
        when(definitions.get(1L, 201L)).thenReturn(definition());
        when(definitions.executionScope(any())).thenReturn(ExecutionScope.APP);
    }

    @Test
    void listsDefinitionsUsingCurrentAppContext() throws Exception {
        when(definitions.listActive(1L)).thenReturn(List.of(definition()));

        mockMvc.perform(get("/api/v1/scheduled-tasks/definitions")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("201"))
                .andExpect(jsonPath("$.data[0].definitionCode").value("cleanup"))
                .andExpect(jsonPath("$.data[0].taskKind").value("CODE"))
                .andExpect(jsonPath("$.data[0].defaultExecutionMode").value("ASYNC_JOB"))
                .andExpect(jsonPath("$.data[0].allowTenantSchedule").value(true))
                .andExpect(jsonPath("$.data[0].enabled").value(true));

        verify(definitions).listActive(1L);
        verify(authorizationPort).authorize(any(), argThat(request ->
                request.permissionCode().equals("scheduled-task:definition:read")));
    }

    @Test
    void rejectsMixedCurrentAndLegacyDefinitionScopeBeforeMutation() throws Exception {
        for (String field : List.of("scope", "resourceScope")) {
            mockMvc.perform(put("/api/v1/scheduled-tasks/definitions/201/scope")
                            .header("Authorization", bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"metadataScope\":\"APP\",\"versionNo\":\"0\",\"" + field + "\":\"GLOBAL\"}"))
                    .andExpect(status().isBadRequest());
        }
        org.mockito.Mockito.verify(definitions, org.mockito.Mockito.never())
                .changeScope(any(), any(), any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void scopeChangeUsesTrustedAppAndActor() throws Exception {
        when(definitions.changeScope(any(SecurityContext.class), org.mockito.ArgumentMatchers.eq(201L),
                org.mockito.ArgumentMatchers.eq(MetadataScope.APP), org.mockito.ArgumentMatchers.eq(0L)))
                .thenReturn(definition());

        mockMvc.perform(put("/api/v1/scheduled-tasks/definitions/201/scope")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"metadataScope":"APP","versionNo":"0"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadataScope").value("APP"))
                .andExpect(jsonPath("$.data.appId").value("1"));

        verify(definitions).changeScope(argThat(context -> context.appId().equals(1L)
                        && context.actor().actorId().equals(1001L)),
                org.mockito.ArgumentMatchers.eq(201L), org.mockito.ArgumentMatchers.eq(MetadataScope.APP),
                org.mockito.ArgumentMatchers.eq(0L));
        verify(authorizationPort).authorize(any(), argThat(request ->
                request.permissionCode().equals("scheduled-task:definition:write")));
    }

    @Test
    void createsScheduleWithinCurrentTenantAndRefreshesScheduler() throws Exception {
        ScheduledTaskSchedule schedule = schedule();
        when(schedules.createSchedule(any(CreateScheduledTaskScheduleCommand.class))).thenReturn(schedule);
        when(schedulerAdapter.schedulerType()).thenReturn(ScheduledTaskSchedulerType.SPRING);
        ArgumentCaptor<CreateScheduledTaskScheduleCommand> captor =
                ArgumentCaptor.forClass(CreateScheduledTaskScheduleCommand.class);

        mockMvc.perform(post("/api/v1/scheduled-tasks/schedules")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "999",
                                  "sourceAppId": "999",
                                  "definitionId": "201",
                                  "scheduleCode": "cleanup",
                                  "scheduleName": "Cleanup",
                                  "executionMode": "ASYNC_JOB",
                                  "triggerType": "FIXED_DELAY",
                                  "fixedDelaySeconds": 900,
                                  "timezone": "UTC",
                                  "parameters": {
                                    "retentionDays": 30
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("101"))
                .andExpect(jsonPath("$.data.definitionId").value("201"))
                .andExpect(jsonPath("$.data.executionScope").value("APP"))
                .andExpect(jsonPath("$.data.sourceAppId").value("1"))
                .andExpect(jsonPath("$.data.clusterPolicy").value("SINGLETON"))
                .andExpect(jsonPath("$.data.parameters.retentionDays").value(30));

        verify(schedules).createSchedule(captor.capture());
        assertThat(captor.getValue().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().sourceAppId()).isEqualTo(1L);
        assertThat(captor.getValue().definitionId()).isEqualTo(201L);
        assertThat(captor.getValue().clusterPolicy()).isEqualTo(ScheduledTaskClusterPolicy.SINGLETON);
        assertThat(captor.getValue().payload()).containsEntry("retentionDays", 30);
        verify(schedulerAdapter).refresh(schedule);
    }

    @Test
    void unchangedHttpReferenceCanBeEditedWithoutReadButNewBindingCannot() throws Exception {
        var httpDefinition=ScheduledTaskDefinition.create(201L,1L,new ScheduledTaskDefinitionDescriptor("http","HTTP",ScheduledTaskSource.HTTP_ENDPOINT,"scheduled-http-callback",ScheduledTaskExecutionMode.ASYNC_JOB,ScheduledTaskScheduleType.FIXED_DELAY,null,Duration.ofHours(1),"UTC",Map.of(),Map.of(),true),NOW);
        when(definitions.get(1L,201L)).thenReturn(httpDefinition);
        var current=schedule();
        current.updateDetails(current.scheduleName(),current.schedulerType(),current.executionMode(),current.scheduleType(),current.cronExpression(),current.fixedDelay(),current.timezone(),Map.of("profileId","301"),current.clusterPolicy(),current.concurrencyPolicy(),current.misfirePolicy(),current.maxAttempts(),current.timeout(),NOW);
        when(schedules.getVisible(1L,1L,101L)).thenReturn(current);
        when(schedules.updateSchedule(any())).thenReturn(current);
        var admin=adminContext();
        var writer=new io.saasforge.security.SecurityContext(admin.tenantContext(),admin.appContext(),admin.actor(),Set.of(),Set.of("scheduled-task:schedule:write"),List.of(),"http-write-test");
        String body="{\"definitionId\":\"201\",\"scheduleCode\":\"http\",\"scheduleName\":\"HTTP\",\"triggerType\":\"FIXED_DELAY\",\"fixedDelaySeconds\":900,\"httpEndpointProfileId\":\"301\",\"parameters\":{\"profileId\":\"999\"}}";
        mockMvc.perform(post("/api/v1/scheduled-tasks/schedules").header("Authorization",bearer(writer)).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/v1/scheduled-tasks/schedules/101").header("Authorization",bearer(writer)).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        verify(schedules).updateSchedule(argThat(command->command.payload().get("profileId").equals("301")));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/v1/scheduled-tasks/schedules/101").header("Authorization",bearer(writer)).contentType(MediaType.APPLICATION_JSON).content(body.replace("\"301\"","\"302\""))).andExpect(status().isForbidden());
    }

    @Test
    void createsPlatformPlanUsingServerDeclaredScopeAndIgnoresClientScopeOverride() throws Exception {
        ScheduledTaskSchedule platform = platformSchedule();
        when(definitions.executionScope(any())).thenReturn(ExecutionScope.PLATFORM);
        when(schedules.createSchedule(any())).thenReturn(platform);

        mockMvc.perform(post("/api/v1/scheduled-tasks/schedules")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"definitionId":"201","scheduleCode":"cleanup","scheduleName":"Cleanup",
                                 "executionMode":"ASYNC_JOB","triggerType":"FIXED_DELAY","fixedDelaySeconds":900,
                                 "executionScope":"APP","sourceAppId":"999"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.executionScope").value("PLATFORM"))
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasKey("sourceAppId")))
                .andExpect(jsonPath("$.data.sourceAppId").isEmpty());

        verify(definitions).get(1L, 201L);
        verify(schedules).createSchedule(argThat(command -> command.executionScope() == ExecutionScope.PLATFORM
                && command.sourceAppId() == null && command.tenantId().equals(1L)));
    }

    @Test
    void platformManualTriggerRetainsStoredScopeAndTrustedUser() throws Exception {
        ScheduledTaskSchedule platform = platformSchedule();
        ScheduledTaskTriggerRecord record = ScheduledTaskTriggerRecord.createRunning(501L, platform,
                ScheduledTaskSchedulerType.SPRING, ScheduledTaskTriggerType.MANUAL, NOW, NOW,
                "admin", "SINGLETON", "platform-test");
        when(schedules.getVisible(1L, 1L, 101L)).thenReturn(platform);
        when(triggerOrchestrator.trigger(any())).thenReturn(ScheduledTaskTriggerResult.direct(501L));
        when(triggerRecords.findById(1L, 501L)).thenReturn(java.util.Optional.of(record));

        mockMvc.perform(post("/api/v1/scheduled-tasks/schedules/101/trigger").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.executionScope").value("PLATFORM"))
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasKey("sourceAppId")))
                .andExpect(jsonPath("$.data.sourceAppId").isEmpty());

        verify(triggerOrchestrator).trigger(argThat(command -> command.executionScope() == ExecutionScope.PLATFORM
                && command.sourceAppId() == null && command.requester().actorId().equals(1001L)));
    }

    @Test
    void hiddenScheduleCannotBeDisabledThroughItsId() throws Exception {
        when(schedules.getVisible(1L, 1L, 101L)).thenThrow(
                new io.saasforge.scheduledtask.core.service.ScheduledTaskNotFoundException("SCHEDULED_TASK_SCHEDULE_NOT_FOUND"));
        mockMvc.perform(post("/api/v1/scheduled-tasks/schedules/101/disable").header("Authorization", bearer()))
                .andExpect(status().isNotFound());
        verify(schedules, org.mockito.Mockito.never()).disable(any(), any());
    }

    private static ScheduledTaskSchedule platformSchedule() {
        return ScheduledTaskSchedule.create(101L, 1L, null, 201L, "cleanup", "Cleanup",
                ScheduledTaskSchedulerType.SPRING, ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY, null, Duration.ofMinutes(15), "UTC", Map.of(),
                ScheduledTaskClusterPolicy.SINGLETON, ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE, 3, Duration.ofMinutes(10), NOW, ExecutionScope.PLATFORM);
    }

    @Test
    void syncScheduleRefreshesSchedulerAndReturnsExternalSyncFields() throws Exception {
        ScheduledTaskSchedule schedule = schedule();
        schedule.markExternalSchedulerSyncFailed("admin unavailable", Instant.parse("2026-07-22T08:00:00Z"));
        when(schedules.getVisible(1L, 1L, 101L)).thenReturn(schedule);

        mockMvc.perform(post("/api/v1/scheduled-tasks/schedules/101/sync")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.externalSchedulerSyncStatus").value("FAILED"))
                .andExpect(jsonPath("$.data.externalSchedulerError").value("external scheduler sync failed"));

        verify(schedulerAdapter).refresh(schedule);
    }

    @Test
    void manuallyTriggersScheduleUsingCurrentSecurityContext() throws Exception {
        ScheduledTaskSchedule schedule = schedule();
        ScheduledTaskTriggerRecord triggerRecord = triggerRecord();
        when(clock.instant()).thenReturn(NOW);
        when(schedules.getVisible(1L, 1L, 101L)).thenReturn(schedule);
        when(triggerOrchestrator.trigger(any(TriggerScheduledTaskCommand.class)))
                .thenReturn(ScheduledTaskTriggerResult.direct(501L));
        when(triggerRecords.findById(1L, 501L)).thenReturn(java.util.Optional.of(triggerRecord));
        ArgumentCaptor<TriggerScheduledTaskCommand> captor = ArgumentCaptor.forClass(TriggerScheduledTaskCommand.class);

        mockMvc.perform(post("/api/v1/scheduled-tasks/schedules/101/trigger")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("501"))
                .andExpect(jsonPath("$.data.scheduleId").value("101"))
                .andExpect(jsonPath("$.data.triggerType").value("MANUAL"))
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.resultSummary.processedJobs").value(3))
                .andExpect(jsonPath("$.data.resultSummary.executedRunnableJobs").value(2))
                .andExpect(jsonPath("$.data.resultSummary.timedOutRunningJobs").value(1));

        verify(triggerOrchestrator).trigger(captor.capture());
        assertThat(captor.getValue().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().sourceAppId()).isEqualTo(1L);
        assertThat(captor.getValue().requester().actorId()).isEqualTo(1001L);
        assertThat(captor.getValue().triggerType()).isEqualTo(ScheduledTaskTriggerType.MANUAL);
        verify(authorizationPort).authorize(any(), argThat(request ->
                request.permissionCode().equals("scheduled-task:schedule:trigger")));
    }

    @Test
    void listsTriggerRecordsWithExecutionResultSummary() throws Exception {
        when(triggerRecords.page(any())).thenReturn(new ScheduledTaskTriggerRecordPage(
                List.of(triggerRecord()),
                1,
                1,
                20
        ));

        mockMvc.perform(get("/api/v1/scheduled-tasks/triggers")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("501"))
                .andExpect(jsonPath("$.data.items[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.items[0].resultSummary.processedJobs").value(3))
                .andExpect(jsonPath("$.data.items[0].resultSummary.executedRunnableJobs").value(2))
                .andExpect(jsonPath("$.data.items[0].resultSummary.timedOutRunningJobs").value(1));

        verify(authorizationPort).authorize(any(), argThat(request ->
                request.permissionCode().equals("scheduled-task:trigger:read")));
    }

    private static ScheduledTaskDefinition definition() {
        return ScheduledTaskDefinition.create(201L, 1L, new ScheduledTaskDefinitionDescriptor(
                "cleanup",
                "Cleanup",
                ScheduledTaskSource.CODE_REGISTERED,
                "cleanup-handler",
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                Duration.ofHours(1),
                "UTC",
                Map.of(),
                Map.of(),
                true
        ), NOW);
    }

    private static ScheduledTaskSchedule schedule() {
        return ScheduledTaskSchedule.rehydrate(
                101L,
                1L,
                1L,
                201L,
                "cleanup",
                "Cleanup",
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                Duration.ofMinutes(15),
                "UTC",
                Map.of("retentionDays", 30),
                ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3,
                Duration.ofMinutes(10),
                ScheduledTaskScheduleStatus.ENABLED,
                NOW.plus(Duration.ofMinutes(15)),
                null,
                NOW.minus(Duration.ofHours(1)),
                NOW,
                0
        , null, io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus.NOT_SYNCED, null, null, io.saasforge.security.ExecutionScope.APP);
    }

    private static ScheduledTaskTriggerRecord triggerRecord() {
        return ScheduledTaskTriggerRecord.rehydrate(501L,
                1L,
                1L,
                101L,
                201L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskTriggerType.MANUAL,
                NOW,
                NOW,
                "admin-node-1",
                "SINGLETON",
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                ScheduledTaskTriggerStatus.SUCCEEDED,
                901L,
                Map.of(
                        "processedJobs", 3,
                        "executedRunnableJobs", 2,
                        "timedOutRunningJobs", 1
                ),
                null,
                null,
                NOW.plusSeconds(1),
                NOW,
                NOW.plusSeconds(1),
                1,
                io.saasforge.security.ExecutionScope.APP);
    }

}
