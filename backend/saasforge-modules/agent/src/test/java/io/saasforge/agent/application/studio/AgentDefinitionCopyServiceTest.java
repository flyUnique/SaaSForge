package io.saasforge.agent.application.studio;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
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

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

class AgentDefinitionCopyServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-17T09:00:00Z");
    private static final MetadataOwner ACCESS_SCOPE = MetadataOwner.tenant(22L, 11L);
    private static final MetadataOwner SOURCE_SCOPE = MetadataOwner.app(22L);

    @Test
    void restoresTheExactCommittedCopyAfterAResponseWasLostWithoutCreatingAnotherDefinition() {
        var definitions = mock(AgentDefinitionRepository.class);
        var definitionService = mock(AgentDefinitionService.class);
        var drafts = mock(AgentDraftService.class);
        var command = command("copy-key", "Support Copy");
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(ACCESS_SCOPE), 101L))
                .thenReturn(Optional.of(definition(101L, 7L, "source")));
        when(definitions.findExactByCode(SOURCE_SCOPE, command.code()))
                .thenReturn(Optional.of(definition(202L, 7L, command.code())));
        when(drafts.findCopyMutation(context(), 202L,
                AgentDefinitionCopyService.copyMutationMarker(context(), 101L, command)))
                .thenReturn(Optional.of(new AgentDraftViews.DraftView(503L, 202L, "APP", true, null,
                        AgentDraftContent.empty(), null, null, null, 1L, NOW)));
        var service = new AgentDefinitionCopyService(definitions, mock(AgentReleaseRepository.class),
                definitionService, drafts, new InlineTransactions());

        assertThat(service.copy(context(), 101L, command))
                .isEqualTo(new AgentDefinitionCopyService.CopyResult(202L, 503L, 1L));
        verifyNoInteractions(definitionService);
        verify(drafts, never()).save(any(), any(), any());
    }

    @Test
    void refusesAnotherCreatorsCodeEvenWhenTheCallerKnowsTheMutationId() {
        var definitions = mock(AgentDefinitionRepository.class);
        var definitionService = mock(AgentDefinitionService.class);
        var drafts = mock(AgentDraftService.class);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(ACCESS_SCOPE), 101L))
                .thenReturn(Optional.of(definition(101L, 7L, "source")));
        when(definitions.findExactByCode(SOURCE_SCOPE, "support-copy"))
                .thenReturn(Optional.of(definition(202L, 8L, "support-copy")));
        var service = new AgentDefinitionCopyService(definitions, mock(AgentReleaseRepository.class),
                definitionService, drafts, new InlineTransactions());

        assertThatThrownBy(() -> service.copy(context(), 101L, command("known-key", "Support Copy")))
                .isInstanceOf(AgentDefinitionCodeConflictException.class);
        verifyNoInteractions(definitionService, drafts);
    }

    @Test
    void refusesChangedOrOverwrittenCopyMarkersInsteadOfReturningAnUnrelatedDefinition() {
        var definitions = mock(AgentDefinitionRepository.class);
        var definitionService = mock(AgentDefinitionService.class);
        var drafts = mock(AgentDraftService.class);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(ACCESS_SCOPE), 101L))
                .thenReturn(Optional.of(definition(101L, 7L, "source")));
        when(definitions.findExactByCode(SOURCE_SCOPE, "support-copy"))
                .thenReturn(Optional.of(definition(202L, 7L, "support-copy")));
        when(drafts.findCopyMutation(any(), eq(202L), any())).thenReturn(Optional.empty());
        var service = new AgentDefinitionCopyService(definitions, mock(AgentReleaseRepository.class),
                definitionService, drafts, new InlineTransactions());

        assertThatThrownBy(() -> service.copy(context(), 101L, command("known-key", "Changed name")))
                .isInstanceOf(AgentDefinitionCodeConflictException.class);
        verifyNoInteractions(definitionService);
        verify(drafts, never()).save(any(), any(), any());
    }

    @Test
    void copyMarkerCoversTheNormalizedCommandAndTrustedAppTenantAndActor() {
        var command = command("same-key", "Support Copy");
        String original = AgentDefinitionCopyService.copyMutationMarker(context(), 101L, command);
        assertThat(original).matches("agent-copy:v1:[0-9a-f]{64}");
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(), 101L,
                new AgentDefinitionCopyService.CopyDefinition(command.sourceType(), command.sourceReleaseId(),
                        " support-copy ", " Support Copy ", null, " same-key "))).isEqualTo(original);
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(), 102L, command)).isNotEqualTo(original);
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(), 101L, command("same-key", "Changed"))).isNotEqualTo(original);
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(), 101L, command("other-key", "Support Copy"))).isNotEqualTo(original);
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(), 101L,
                new AgentDefinitionCopyService.CopyDefinition(command.sourceType(), 302L, command.code(), command.name(), null, command.mutationId())))
                .isNotEqualTo(original);
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(), 101L,
                new AgentDefinitionCopyService.CopyDefinition(AgentDefinitionCopyService.SourceType.DRAFT, null, command.code(), command.name(), null, command.mutationId())))
                .isNotEqualTo(original);
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(), 101L,
                new AgentDefinitionCopyService.CopyDefinition(command.sourceType(), 301L, "changed-code", command.name(), null, command.mutationId())))
                .isNotEqualTo(original);
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(), 101L,
                new AgentDefinitionCopyService.CopyDefinition(command.sourceType(), 301L, command.code(), command.name(), "description", command.mutationId())))
                .isNotEqualTo(original);
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(23L, 11L, 7L), 101L, command)).isNotEqualTo(original);
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(22L, 12L, 7L), 101L, command)).isNotEqualTo(original);
        assertThat(AgentDefinitionCopyService.copyMutationMarker(context(22L, 11L, 8L), 101L, command)).isNotEqualTo(original);
    }

    @Test
    void restoresAConcurrentCopyOnlyAfterTheNativeOwnerCodeConflict() {
        var definitions = mock(AgentDefinitionRepository.class);
        var definitionService = mock(AgentDefinitionService.class);
        var drafts = mock(AgentDraftService.class);
        var command = new AgentDefinitionCopyService.CopyDefinition(AgentDefinitionCopyService.SourceType.DRAFT,
                null, "support-copy", "Support Copy", null, "concurrent-key");
        var draft = new AgentDraftViews.DraftView(503L, 202L, "APP", true, null,
                AgentDraftContent.empty(), null, null, null, 1L, NOW);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(ACCESS_SCOPE), 101L))
                .thenReturn(Optional.of(definition(101L, 7L, "source")));
        when(definitions.findExactByCode(SOURCE_SCOPE, command.code()))
                .thenReturn(Optional.empty(), Optional.of(definition(202L, 7L, command.code())));
        when(drafts.get(context(), 101L)).thenReturn(draft);
        when(definitionService.create(eq(context()), any())).thenThrow(new AgentDefinitionCodeConflictException());
        when(drafts.findCopyMutation(context(), 202L, AgentDefinitionCopyService.copyMutationMarker(context(), 101L, command)))
                .thenReturn(Optional.of(draft));
        var service = new AgentDefinitionCopyService(definitions, mock(AgentReleaseRepository.class),
                definitionService, drafts, new InlineTransactions());

        assertThat(service.copy(context(), 101L, command)).isEqualTo(new AgentDefinitionCopyService.CopyResult(202L, 503L, 1L));
        verify(drafts, never()).save(any(), any(), any());
    }

    private static AgentDefinitionCopyService.CopyDefinition command(String key, String name) {
        return new AgentDefinitionCopyService.CopyDefinition(AgentDefinitionCopyService.SourceType.RELEASE,
                301L, "support-copy", name, null, key);
    }

    private static AgentDefinition definition(long id, long actor, String code) {
        return AgentDefinition.create(id, SOURCE_SCOPE, code, "Support Copy", null, actor, NOW);
    }

    @Test
    void copiesPersistedDraftIntoANewDefinitionWithoutCopyingRuntimeState() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        AgentReleaseRepository releases = mock(AgentReleaseRepository.class);
        AgentDefinitionService definitionService = mock(AgentDefinitionService.class);
        AgentDraftService draftService = mock(AgentDraftService.class);
        AgentDefinition source = AgentDefinition.create(
                101L, SOURCE_SCOPE, "support", "Support", null, 7L, NOW
        );
        AgentDraftContent content = AgentDraftContent.empty();
        when(definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(ACCESS_SCOPE), 101L)).thenReturn(Optional.of(source));
        when(draftService.get(context(), 101L)).thenReturn(new AgentDraftViews.DraftView(
                501L, 101L, "APP", true, null, content,
                null, null, null, 3L, NOW
        ));
        when(definitionService.create(eq(context()), any())).thenReturn(new AgentDefinitionViews.DefinitionDetail(
                new AgentDefinitionViews.DefinitionSummary(
                        202L, "APP", "support-copy", "Support Copy", null,
                        AgentDefinitionStatus.ACTIVE, 0, 0L, NOW, null
                ),
                List.of(),
                List.of()
        ));
        when(draftService.save(eq(context()), eq(202L), any())).thenReturn(new AgentDraftViews.DraftView(
                503L, 202L, "APP", true, null, content,
                null, null, null, 1L, NOW
        ));
        AgentDefinitionCopyService service = new AgentDefinitionCopyService(
                definitions, releases, definitionService, draftService, new InlineTransactions()
        );

        AgentDefinitionCopyService.CopyResult result = service.copy(
                context(),
                101L,
                new AgentDefinitionCopyService.CopyDefinition(
                        AgentDefinitionCopyService.SourceType.DRAFT,
                        null,
                        "support-copy",
                        "Support Copy",
                        null,
                        "copy-mutation"
                )
        );

        assertThat(result.definitionId()).isEqualTo(202L);
        assertThat(result.draftId()).isEqualTo(503L);
        ArgumentCaptor<AgentDefinitionCommands.CreateDefinition> create =
                ArgumentCaptor.forClass(AgentDefinitionCommands.CreateDefinition.class);
        verify(definitionService).create(eq(context()), create.capture());
        assertThat(create.getValue().scope()).isEqualTo(io.saasforge.metadata.MetadataScope.APP);
        ArgumentCaptor<AgentDraftCommands.SaveDraft> save =
                ArgumentCaptor.forClass(AgentDraftCommands.SaveDraft.class);
        verify(draftService).save(eq(context()), eq(202L), save.capture());
        assertThat(save.getValue().content()).isSameAs(content);
        assertThat(save.getValue().expectedVersionNo()).isZero();
    }

    private static SecurityContext context() {
        return context(22L, 11L, 7L);
    }

    private static SecurityContext context(long appId, long tenantId, long actorId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-11", "ADMIN", "Tenant 11", 0L),
                new AppContext(appId, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, actorId, "Ada", "INTERNAL"),
                Set.of("AGENT_MANAGER", "SUPER_ADMIN"),
                Set.of("agent:definition:manage"),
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
