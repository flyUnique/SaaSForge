package io.saasforge.app.agent.schedule;

import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentScheduleServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-17T02:00:00Z");
    private static final SecurityContext USER = new SecurityContext(
            new TenantContext(22L, "admin", "ADMIN", "Admin", 1L), new AppContext(44L, "app-b", "App B", 1L),
            Set.of(22L), new SecurityActor(PrincipalType.SYS_USER, 66L, "Operator", "ADMIN"), Set.of(),
            Set.of("agent:definition:manage"), List.of(), null, Set.of(), Set.of(), "trace", AuthenticationMethod.BEARER, 77L);
    private final JsonMapper json = new JsonMapper();
    private final AgentScheduleBindingRepository bindings = mock(AgentScheduleBindingRepository.class);
    private final AgentAliasRepository aliases = mock(AgentAliasRepository.class);
    private final ScheduledTaskDefinitionRepository definitions = mock(ScheduledTaskDefinitionRepository.class);
    private final ScheduledTaskScheduleService schedules = mock(ScheduledTaskScheduleService.class);
    private final AgentPayloadCodec payloads = mock(AgentPayloadCodec.class);
    private final AgentScheduleService service = new AgentScheduleService(bindings, aliases, mock(ScheduledTaskDefinitionService.class),
            definitions, schedules, payloads, TransactionOperations.withoutTransaction(), () -> 9L,
            Clock.fixed(NOW, ZoneOffset.UTC), json);

    @Test
    void allowsSavingAnInactiveScheduleButRejectsImmediateActivationWithoutARoute() {
        var definition = mock(ScheduledTaskDefinition.class);
        when(definition.id()).thenReturn(7L);
        when(definitions.findVisibleByCode(44L, "agent-run")).thenReturn(Optional.of(definition));
        var schedule = mock(ScheduledTaskSchedule.class);
        when(schedule.id()).thenReturn(8L);
        when(schedules.createSchedule(any())).thenReturn(schedule);
        when(payloads.encode(any(), any())).thenReturn(new AgentStoredPayload("{}", "a".repeat(64)));

        service.create(USER, command(false));
        assertThatThrownBy(() -> service.create(USER, command(true)))
                .isInstanceOf(ApplicationException.class).extracting("errorCode").isEqualTo("AGENT_SCHEDULE_ALIAS_UNAVAILABLE");
        verify(bindings).insert(any());
        verify(schedules).createSchedule(any());
        verify(schedules, never()).enable(any(), any());
    }

    @Test
    void checksSharedAliasInTheConsumerTenantOnEnableButAlwaysAllowsDisabling() {
        var scope = new AgentRuntimeScope(22L, 44L);
        var binding = new AgentScheduleBinding(9L, scope, 8L, 10L, "prod", new AgentStoredPayload("{}", "a".repeat(64)),
                json.createObjectNode(), new AgentRunIdentitySnapshotFactory().snapshot(USER),
                PrincipalType.SYS_USER, 66L, PrincipalType.SYS_USER, 66L, NOW, NOW, 0L);
        when(bindings.findById(scope, 9L)).thenReturn(Optional.of(binding));
        var alias = new AgentAlias(11L, MetadataOwner.app(44L), 10L, "prod", 12L,
                AgentAliasStatus.ACTIVE, 66L, NOW, null, null, 1L);
        when(aliases.findVisibleByCode(new AgentMetadataLookup(44L, 22L), 10L, "prod")).thenReturn(Optional.of(alias));
        when(aliases.lockActiveRoute(MetadataOwner.tenant(44L, 22L), alias)).thenReturn(false, true);

        service.setEnabled(USER, 10L, 9L, false);
        assertThatThrownBy(() -> service.setEnabled(USER, 10L, 9L, true))
                .isInstanceOf(ApplicationException.class).extracting("errorCode").isEqualTo("AGENT_SCHEDULE_ALIAS_UNAVAILABLE");
        service.setEnabled(USER, 10L, 9L, true);
        verify(schedules).disable(22L, 8L);
        verify(schedules).enable(22L, 8L);
    }

    private AgentScheduleService.CreateCommand command(boolean enabled) {
        return new AgentScheduleService.CreateCommand(10L, "Daily", "prod", "0 0 9 * * ?", "Asia/Shanghai",
                json.createObjectNode(), enabled);
    }
}
