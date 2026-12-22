package io.saasforge.app.agent.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskExecutionContext;
import io.saasforge.scheduledtask.core.service.ScheduledTaskRequester;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

class AgentRunScheduledTaskHandlerTest {

    private static final Instant NOW = Instant.parse("2026-09-17T02:00:00Z");
    private static final String DIGEST = "a".repeat(64);
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(22L, 33L);
    private static final MetadataOwner TENANT = MetadataOwner.tenant(33L, 22L);
    private final JsonMapper json = new JsonMapper();
    private final AgentScheduleBindingRepository bindings = mock(AgentScheduleBindingRepository.class);
    private final AgentAliasRepository aliases = mock(AgentAliasRepository.class);
    private final AgentReleaseRepository releases = mock(AgentReleaseRepository.class);
    private final AgentPayloadCodec payloads = mock(AgentPayloadCodec.class);
    private final AgentCurrentSecurityContextResolver identities = mock(AgentCurrentSecurityContextResolver.class);
    private final AgentRunSubmissionService submissions = mock(AgentRunSubmissionService.class);
    private final AgentThreadRepository threads = mock(AgentThreadRepository.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final SecurityContext current = mock(SecurityContext.class);
    private final AgentRunScheduledTaskHandler handler = new AgentRunScheduledTaskHandler(
            bindings, aliases, releases, payloads, identities, submissions, threads,
            new TransactionTemplate(transactions), json, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void registersForEveryTrustedAppAndDelegatesCronOwnershipToScheduledTask() {
        assertThat(handler.supportsApp(1L)).isTrue();
        assertThat(handler.supportsApp(9002L)).isTrue();
        assertThat(handler.definition().handlerKey()).isEqualTo("agent-schedule-dispatch");
        assertThat(handler.definition().allowTenantSchedule()).isTrue();
        assertThat(handler.autoCreateDefaultSchedule()).isFalse();
        assertThat(handler.supportedExecutionModes()).containsExactly(ScheduledTaskExecutionMode.ASYNC_JOB);
    }

    @Test
    void rejectsPayloadWithoutOpaqueBindingIdBeforeReadingAgentState() {
        assertThatThrownBy(() -> handler.executeDirect(execution(Map.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("AGENT_SCHEDULE_BINDING_ID_INVALID");
    }

    @Test
    void rejectsAnIdentityFromADifferentAppBeforeReadingAnyReceiptOrAlias() {
        route(AgentAliasStatus.ACTIVE);
        when(current.appId()).thenReturn(44L);

        assertThatThrownBy(() -> handler.executeDirect(execution(Map.of("agentScheduleBindingId", "77"))))
                .isInstanceOf(IllegalStateException.class).hasMessage("AGENT_SCHEDULE_BINDING_MISMATCH");
        verifyNoInteractions(aliases, threads, submissions, payloads);
    }

    @Test
    void disabledAliasCannotStartANewScheduledThreadEvenWithActiveRelease() {
        route(AgentAliasStatus.DISABLED);

        assertThatThrownBy(() -> handler.executeDirect(execution(Map.of("agentScheduleBindingId", "77"))))
                .isInstanceOf(ApplicationException.class).extracting("errorCode").isEqualTo("AGENT_SCHEDULE_ALIAS_UNAVAILABLE");
        verify(submissions, never()).submit(any());
    }

    @Test
    void rejectsAChangedRouteBeforeSubmittingThePreviouslyReadRelease() {
        var alias = route(AgentAliasStatus.ACTIVE);
        when(aliases.lockActiveRoute(TENANT, alias)).thenReturn(false);

        assertThatThrownBy(() -> handler.executeDirect(execution(Map.of("agentScheduleBindingId", "77"))))
                .isInstanceOf(ApplicationException.class).extracting("errorCode").isEqualTo("AGENT_SCHEDULE_ALIAS_UNAVAILABLE");
        verify(submissions, never()).submit(any());
    }

    @Test
    void locksTheExactRouteUntilSubmissionCommitsThenRecoversTheReceiptWithoutRerouting() {
        var alias = route(AgentAliasStatus.ACTIVE);
        when(aliases.lockActiveRoute(TENANT, alias)).thenReturn(true);
        var execution = execution(Map.of("agentScheduleBindingId", "77"));
        var first = handler.executeDirect(execution);
        assertThat(first.summary()).containsExactlyInAnyOrderEntriesOf(
                Map.of("agentThreadId", "101", "agentRunId", "103", "agentReleaseId", "90"));
        var submitted = ArgumentCaptor.forClass(SubmitAgentRunCommand.class);
        var order = inOrder(transactions, aliases, submissions);
        order.verify(transactions).getTransaction(any());
        order.verify(aliases).lockActiveRoute(TENANT, alias);
        order.verify(submissions).submit(submitted.capture());
        order.verify(transactions).commit(any());
        var command = submitted.getValue();
        assertThat(command.scope()).isEqualTo(SCOPE);
        assertThat(command.agentReleaseId()).isEqualTo(90L);
        assertThat(command.idempotencyKey()).isEqualTo("agent-schedule-11-trigger-55");

        var thread = AgentThread.create(101L, SCOPE, 88L, 90L, PrincipalType.SYS_USER, 66L,
                AuthenticationMethod.BEARER, command.idempotencyKey(), command.requestHash(), NOW);
        when(threads.findByCreatorAndIdempotencyKey(SCOPE, PrincipalType.SYS_USER, 66L, command.idempotencyKey()))
                .thenReturn(Optional.of(thread));
        when(submissions.findThreadReceipt(current, 101L, command.idempotencyKey())).thenReturn(Optional.of(
                new SubmitAgentRunResult(101L, 102L, 103L, 104L, 1, AgentRunStatus.RUNNING, false, true)));
        when(aliases.findVisibleByCode(AgentMetadataLookup.forOwner(TENANT), 88L, "prod")).thenReturn(Optional.empty());

        assertThat(handler.executeDirect(execution)).isEqualTo(first);
        when(submissions.findThreadReceipt(current, 101L, command.idempotencyKey())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> handler.executeDirect(execution))
                .isInstanceOf(IllegalStateException.class).hasMessage("AGENT_SCHEDULE_RECEIPT_UNAVAILABLE");
        verify(submissions).submit(any());
        verify(aliases).findVisibleByCode(AgentMetadataLookup.forOwner(TENANT), 88L, "prod");
    }

    @Test
    void doesNotTreatAnUnrelatedThreadWithTheSameKeyAsAReceipt() {
        route(AgentAliasStatus.ACTIVE);
        String key = "agent-schedule-11-trigger-55";
        var unrelated = AgentThread.create(102L, SCOPE, 88L, 90L, PrincipalType.SYS_USER, 66L,
                AuthenticationMethod.BEARER, key, DIGEST, NOW);
        when(threads.findByCreatorAndIdempotencyKey(SCOPE, PrincipalType.SYS_USER, 66L, key))
                .thenReturn(Optional.of(unrelated));

        assertThatThrownBy(() -> handler.executeDirect(execution(Map.of("agentScheduleBindingId", "77"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("AGENT_SCHEDULE_REQUEST_MISMATCH");
        verify(submissions, never()).submit(any());
        verify(submissions, never()).findThreadReceipt(any(), any(), any());
    }

    private AgentAlias route(AgentAliasStatus status) {
        var identity = new AgentRunIdentitySnapshot(33L, "test-app", "Test app", 1L, 22L,
                PrincipalType.SYS_USER, 66L, AuthenticationMethod.BEARER, 78L, "trace", DIGEST, DIGEST, DIGEST, DIGEST);
        var binding = new AgentScheduleBinding(77L, SCOPE, 11L, 88L, "prod", new AgentStoredPayload("{}", DIGEST),
                json.createObjectNode(), identity, PrincipalType.SYS_USER, 66L, PrincipalType.SYS_USER, 66L, NOW, NOW, 0L);
        when(bindings.findById(SCOPE, 77L)).thenReturn(Optional.of(binding));
        when(identities.resolve(identity)).thenReturn(current);
        when(current.appId()).thenReturn(33L);
        when(current.tenantId()).thenReturn(22L);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(payloads.decode(AgentPayloadContexts.scheduleInput(SCOPE, 77L), binding.storedInput()))
                .thenReturn(json.createObjectNode().put("question", "test"));
        var alias = new AgentAlias(89L, TENANT, 88L, "prod", 90L, status, 66L, NOW, null, null, 3L);
        when(aliases.findVisibleByCode(AgentMetadataLookup.forOwner(TENANT), 88L, "prod")).thenReturn(Optional.of(alias));
        var release = mock(AgentRelease.class);
        when(release.id()).thenReturn(90L);
        when(release.definitionId()).thenReturn(88L);
        when(release.scope()).thenReturn(TENANT);
        when(release.status()).thenReturn(AgentReleaseStatus.ACTIVE);
        var content = mock(AgentReleaseContent.class);
        when(release.content()).thenReturn(content);
        when(content.inputMessageClassification()).thenReturn(AgentDataClassification.INTERNAL);
        when(content.maxWallClockMillis()).thenReturn(30000L);
        var day = Duration.ofDays(1);
        when(content.retentionPolicy()).thenReturn(new AgentRetentionPolicy(day, day, day, day));
        when(releases.findVisibleById(AgentMetadataLookup.forOwner(TENANT), 90L)).thenReturn(Optional.of(release));
        when(submissions.submit(any())).thenReturn(new SubmitAgentRunResult(
                101L, 102L, 103L, 104L, 1, AgentRunStatus.QUEUED, true, false));
        return alias;
    }

    private static ScheduledTaskExecutionContext execution(Map<String, Object> payload) {
        ScheduledTaskSchedule schedule = ScheduledTaskSchedule.create(
                11L, 22L, 33L, 44L, "agent-test", "Agent test", ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB, ScheduledTaskScheduleType.CRON, "0 0 9 * * ?", null,
                "Asia/Shanghai", Map.of(), ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING, ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3, Duration.ofSeconds(30), Instant.parse("2026-09-17T00:00:00Z"),
                io.saasforge.security.ExecutionScope.APP);
        return new ScheduledTaskExecutionContext(
                schedule, 55L, Instant.parse("2026-09-17T01:00:00Z"), payload,
                ScheduledTaskRequester.system()
        );
    }
}
