package io.saasforge.agent.application.runtime;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

class AgentRunCancellationServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-26T11:00:00Z");
    private static final String HASH =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void requestDerivesScopeFromSecurityContextAndCancelsSameAsyncJobAfterCommit() {
        AgentRunHostService coordinator = mock(AgentRunHostService.class);
        AsyncJobControlService jobControl = mock(AsyncJobControlService.class);
        AgentRun run = runningRun();
        when(coordinator.requestCancellation(
                        org.mockito.ArgumentMatchers.eq(SCOPE),
                        org.mockito.ArgumentMatchers.eq(run.id()),
                        org.mockito.ArgumentMatchers.any(SecurityContext.class)))
                .thenReturn(new AgentRunCancellationResult(run, true));
        AgentRunCancellationService service =
                new AgentRunCancellationService(
                        coordinator,
                        jobControl,
                        org.springframework.transaction.support.TransactionOperations
                                .withoutTransaction(),
                        actions());

        service.request(securityContext(), run.id(), "cancel-idem-1");

        verify(jobControl).cancel(SCOPE.tenantId(), SCOPE.sourceAppId(), run.asyncJobId());
    }

    @Test
    void protectiveScopedCancellationSignalsOnlyAfterCommitWithoutConstructingPrincipal() {
        var coordinator = mock(AgentRunHostService.class);
        var control = mock(AsyncJobControlService.class);
        var run = runningRun();
        when(coordinator.requestCancellation(SCOPE, run.id()))
                .thenReturn(new AgentRunCancellationResult(run, true));
        var service =
                new AgentRunCancellationService(
                        coordinator,
                        control,
                        org.springframework.transaction.support.TransactionOperations
                                .withoutTransaction(),
                        actions());
        org.springframework.transaction.support.TransactionSynchronizationManager
                .initSynchronization();
        try {
            service.requestScoped(SCOPE, run.id(), "protective");
            org.mockito.Mockito.verifyNoInteractions(control);
            for (var synchronization :
                    org.springframework.transaction.support.TransactionSynchronizationManager
                            .getSynchronizations()) {
                synchronization.afterCommit();
            }
            verify(control).cancel(SCOPE.tenantId(), SCOPE.sourceAppId(), run.asyncJobId());
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager
                    .clearSynchronization();
        }
    }

    @Test
    void requestRejectsBlankIdempotencyKeyBeforeCoordinator() {
        AgentRunCancellationService service =
                new AgentRunCancellationService(
                        mock(AgentRunHostService.class),
                        mock(AsyncJobControlService.class),
                        org.springframework.transaction.support.TransactionOperations
                                .withoutTransaction(),
                        actions());

        assertThatThrownBy(() -> service.request(securityContext(), 3001L, " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idempotencyKey");
    }

    private static AgentAfterCommitActions actions() {
        return new AgentAfterCommitActions(
                org.springframework.transaction.support.TransactionOperations.withoutTransaction());
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(SCOPE.tenantId(), "tenant-a", "COMPANY", "Tenant A", 1L),
                new AppContext(SCOPE.sourceAppId(), "platform", "Platform Console", 1L),
                Set.of(SCOPE.tenantId()),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of("OPS"),
                Set.of("agent:run"),
                List.of(new SecurityDataScope("agent", DataScopeType.ALL, null)),
                301L,
                Set.of(301L),
                Set.of(401L),
                "trace-1",
                AuthenticationMethod.BEARER,
                9001L);
    }

    private static AgentRun runningRun() {
        return AgentRun.rehydrate(
                3001L,
                SCOPE,
                1001L,
                2001L,
                4001L,
                7001L,
                "run-idem-1",
                HASH,
                AgentRunStatus.CANCEL_REQUESTED,
                new AgentRunIdentitySnapshot(
                        SCOPE.sourceAppId(),
                        "platform",
                        "Platform Console",
                        1L,
                        SCOPE.tenantId(),
                        PrincipalType.SYS_USER,
                        501L,
                        AuthenticationMethod.BEARER,
                        9001L,
                        "trace-1",
                        HASH,
                        HASH,
                        HASH,
                        HASH),
                NOW.minus(Duration.ofMinutes(1)),
                NOW.plus(Duration.ofMinutes(15)),
                NOW,
                null,
                null,
                null,
                7L,
                8L);
    }
}
