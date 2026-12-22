package io.saasforge.agent.application.studio;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentStudioRollbackServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-17T09:00:00Z");
    private static final MetadataOwner SCOPE = MetadataOwner.tenant(22L, 11L);

    @Test
    void repointsAliasThroughDefinitionService() {
        AgentDefinitionService definitions = mock(AgentDefinitionService.class);
        AgentReleaseRepository releases = mock(AgentReleaseRepository.class);
        AgentAliasRepository aliases = mock(AgentAliasRepository.class);
        AgentRelease release = activeRelease(601L);
        AgentAlias current = alias(701L, 600L, 2L);
        AgentAlias rolledBack = alias(701L, 601L, 3L);
        AgentDefinitionViews.AliasView result = AgentStudioVersionQueryService.aliasView(rolledBack);
        when(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 601L)).thenReturn(Optional.of(release));
        when(aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 101L, "prod")).thenReturn(Optional.of(current));
        when(definitions.putAlias(eq(context()), any())).thenReturn(result);
        when(aliases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 701L)).thenReturn(Optional.of(rolledBack));

        AgentStudioRollbackService service = new AgentStudioRollbackService(
                definitions,
                releases,
                aliases,
                new InlineTransactions());

        AgentDefinitionViews.AliasView actual = service.rollback(
                context(),
                101L,
                new AgentStudioRollbackService.RollbackAlias(601L, "prod", 2L, "rollback-1")
        );

        assertThat(actual.releaseId()).isEqualTo(601L);
        ArgumentCaptor<AgentDefinitionCommands.PutAlias> command =
                ArgumentCaptor.forClass(AgentDefinitionCommands.PutAlias.class);
        verify(definitions).putAlias(eq(context()), command.capture());
        assertThat(command.getValue().expectedVersionNo()).isEqualTo(2L);
        assertThat(command.getValue().releaseId()).isEqualTo(601L);
    }

    @Test
    void treatsAlreadyTargetedAliasAsAReplayWithoutAnotherMutation() {
        AgentDefinitionService definitions = mock(AgentDefinitionService.class);
        AgentReleaseRepository releases = mock(AgentReleaseRepository.class);
        AgentAliasRepository aliases = mock(AgentAliasRepository.class);
        AgentRelease release = activeRelease(601L);
        AgentAlias current = alias(701L, 601L, 4L);
        when(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 601L)).thenReturn(Optional.of(release));
        when(aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 101L, "prod")).thenReturn(Optional.of(current));

        AgentStudioRollbackService service = new AgentStudioRollbackService(
                definitions,
                releases,
                aliases,
                new InlineTransactions());

        AgentDefinitionViews.AliasView actual = service.rollback(
                context(),
                101L,
                new AgentStudioRollbackService.RollbackAlias(601L, "prod", 1L, "rollback-replay")
        );

        assertThat(actual.versionNo()).isEqualTo(4L);
        verify(definitions, never()).putAlias(any(), any());
    }

    private static AgentRelease activeRelease(Long id) {
        AgentDraftContent draft = AgentDraftContent.empty();
        AgentReleaseContent content = new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                "debug-model",
                Set.of("CHAT"),
                "Answer using verified sources only",
                draft.inputMessageClassification(),
                draft.outputMessageClassification(),
                draft.outputSchema(),
                draft.retentionPolicy(),
                draft.timingPolicy(),
                draft.audiences(),
                draft.allowedPrincipalTypes(),
                draft.allowedAuthenticationMethods(),
                draft.maxModelTurns(),
                draft.maxToolCalls(),
                draft.maxWriteActions(),
                draft.maxWallClockMillis(),
                draft.maxInputTokens(),
                draft.maxOutputTokens(),
                draft.maxOutputBytes(),
                draft.minimumRiskLevel(),
                draft.minimumApprovalMode(),
                draft.modelParameterOverrides(),
                draft.conversationExperience()
        );
        return AgentRelease.stage(
                id, SCOPE, 101L, 1, content, List.of(), List.of(),
                "release-1", "request-hash", 7L, NOW
        ).activate(7L, NOW);
    }

    private static AgentAlias alias(Long id, Long releaseId, long versionNo) {
        return new AgentAlias(
                id, SCOPE, 101L, "prod", releaseId, AgentAliasStatus.ACTIVE,
                7L, NOW, versionNo > 1L ? 7L : null, versionNo > 1L ? NOW : null, versionNo
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(11L, "tenant-11", "ORGANIZATION", "Tenant 11", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7L, "Ada", "INTERNAL"),
                Set.of("AGENT_MANAGER"),
                Set.of("agent:definition:publish"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-studio",
                AuthenticationMethod.BEARER
        ).withSessionId(9001L);
    }

    private static final class InlineTransactions implements TransactionOperations {
        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    }
}
