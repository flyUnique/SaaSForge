package io.saasforge.agent.application.studio;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDraft;
import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentDraftServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-17T09:00:00Z");
    private static final MetadataOwner SCOPE = MetadataOwner.tenant(22L, 11L);

    @Test
    void copyRecoveryRequiresTheFullPersistedMarkerAndStopsAfterAnOrdinaryEdit() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));
        InMemoryDrafts drafts = new InMemoryDrafts();
        AgentDraftService service = service(definitions, drafts);
        String marker = "agent-copy:v1:" + "a".repeat(64);
        var first = service.save(context(), 101L, new AgentDraftCommands.SaveDraft(0L, marker, withInstruction("Original copy")));

        assertThat(service.findCopyMutation(context(), 101L, marker)).contains(first);
        assertThat(service.findCopyMutation(context(), 101L, "agent-copy:v1:" + "b".repeat(64))).isEmpty();
        service.save(context(), 101L, new AgentDraftCommands.SaveDraft(first.versionNo(), "ordinary-edit", withInstruction("Edited")));
        assertThat(service.findCopyMutation(context(), 101L, marker)).isEmpty();
    }

    @Test
    void returningToTheCopyMarkerCannotRecoverALaterEditedSnapshot() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));
        InMemoryDrafts drafts = new InMemoryDrafts();
        AgentDraftService service = service(definitions, drafts);
        String marker = "agent-copy:v1:" + "a".repeat(64);
        var first = service.save(context(), 101L, new AgentDraftCommands.SaveDraft(0L, marker, withInstruction("Original copy")));
        assertThat(service.findCopyMutation(context(), 101L, marker)).contains(first);
        var second = service.save(context(), 101L, new AgentDraftCommands.SaveDraft(first.versionNo(), "ordinary-edit", withInstruction("Second")));
        var third = service.save(context(), 101L, new AgentDraftCommands.SaveDraft(second.versionNo(), marker, withInstruction("Different content with the old marker")));

        assertThat(third.versionNo()).isEqualTo(3L);
        assertThat(drafts.draft.lastMutationId()).isEqualTo(marker);
        assertThat(service.findCopyMutation(context(), 101L, marker)).isEmpty();
    }

    @Test
    void materializingTheInitialCopyCannotReplayItsOldCreationResult() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));
        InMemoryDrafts drafts = new InMemoryDrafts();
        AgentDraftService service = service(definitions, drafts);
        String marker = "agent-copy:v1:" + "a".repeat(64);
        var first = service.save(context(), 101L, new AgentDraftCommands.SaveDraft(0L, marker, withInstruction("Original copy")));
        drafts.draft = drafts.draft.markMaterialized(301L, first.versionNo(), "b".repeat(64), NOW);

        assertThat(drafts.draft.versionNo()).isEqualTo(1L);
        assertThat(drafts.draft.lastMutationId()).isEqualTo(marker);
        assertThat(service.findCopyMutation(context(), 101L, marker)).isEmpty();
    }

    @Test
    void pristineDatabaseCreationTimestampsStillRecoverButAReleaseBasedDraftDoesNot() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        var root = definition();
        var persistedRoot = new AgentDefinition(root.id(), root.scope(), root.code(), root.name(), root.description(),
                root.status(), 0, root.createdBy(), root.createdAt(), null, root.createdAt(), 0L);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(persistedRoot));
        InMemoryDrafts drafts = new InMemoryDrafts();
        AgentDraftService service = service(definitions, drafts);
        String marker = "agent-copy:v1:" + "a".repeat(64);
        var first = service.save(context(), 101L, new AgentDraftCommands.SaveDraft(0L, marker, withInstruction("Original copy")));
        assertThat(service.findCopyMutation(context(), 101L, marker)).contains(first);
        var original = drafts.draft;
        drafts.draft = AgentDraft.create(original.id(), SCOPE, 101L, 301L, original.content(), 7L, NOW)
                .update(original.content(), marker, original.lastMutationRequestHash(), 7L, NOW);
        assertThat(drafts.draft.versionNo()).isEqualTo(1L);
        assertThat(service.findCopyMutation(context(), 101L, marker)).isEmpty();
    }

    @Test
    void savesOnceAndReturnsCommittedDraftForAnIdenticalRetry() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        when(definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));
        InMemoryDrafts drafts = new InMemoryDrafts();
        AgentDraftService service = service(definitions, drafts);
        AgentDraftContent content = withInstruction("Answer using verified sources only");

        AgentDraftViews.DraftView first = service.save(
                context(),
                101L,
                new AgentDraftCommands.SaveDraft(0L, "mutation-a", content)
        );
        AgentDraftViews.DraftView retry = service.save(
                context(),
                101L,
                new AgentDraftCommands.SaveDraft(0L, "mutation-a", content)
        );

        assertThat(first.versionNo()).isEqualTo(1L);
        assertThat(retry.versionNo()).isEqualTo(1L);
        assertThat(drafts.insertCount).isEqualTo(1);
    }

    @Test
    void rejectsStaleVersionAndReportsIncompleteSectionsWithoutPublishing() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        when(definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));
        InMemoryDrafts drafts = new InMemoryDrafts();
        AgentDraftService service = service(definitions, drafts);
        service.save(context(), 101L, new AgentDraftCommands.SaveDraft(
                0L,
                "mutation-a",
                withInstruction("First")
        ));

        assertThatThrownBy(() -> service.save(context(), 101L, new AgentDraftCommands.SaveDraft(
                0L,
                "mutation-b",
                withInstruction("Second")
        ))).isInstanceOfSatisfying(
                ApplicationException.class,
                exception -> assertThat(exception.errorCode()).isEqualTo("AGENT_DRAFT_VERSION_CONFLICT")
        );

        AgentDraftViews.ValidationResult validation = service.validate(context(), 101L, AgentDraftContent.empty());
        assertThat(validation.valid()).isFalse();
        assertThat(validation.issues())
                .extracting(AgentDraftViews.ValidationIssue::code)
                .contains("AGENT_MODEL_REQUIRED", "AGENT_INSTRUCTION_REQUIRED");
    }

    @Test
    void preservesAuthorizedAvatarAcrossAutosavesUntilExplicitlyCleared() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        when(definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));
        InMemoryDrafts drafts = new InMemoryDrafts();
        AgentDraftService service = service(definitions, drafts);

        AgentDraftViews.DraftView first = service.save(context(), 101L, new AgentDraftCommands.SaveDraft(
                0L, "avatar", withInstruction("First"), 808L, false
        ));
        AgentDraftViews.DraftView autosaved = service.save(context(), 101L, new AgentDraftCommands.SaveDraft(
                first.versionNo(), "autosave", withInstruction("Second"), null, false
        ));
        AgentDraftViews.DraftView cleared = service.save(context(), 101L, new AgentDraftCommands.SaveDraft(
                autosaved.versionNo(), "clear", withInstruction("Third"), null, true
        ));

        assertThat(autosaved.content().conversationExperience().avatarFileId()).isEqualTo(808L);
        assertThat(cleared.content().conversationExperience().avatarFileId()).isNull();
    }

    @Test
    void readsTransientDraftWithoutStartingAWriteTransaction() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        when(definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));

        InlineTransactions transactions = new InlineTransactions();
        AgentDraftService service = new AgentDraftService(
                definitions,
                new InMemoryDrafts(),
                transactions,
                () -> 501L,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AgentDraftValidation(),
                org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentReleaseRepository.class)
        );

        AgentDraftViews.DraftView draft = service.get(context(), 101L);

        assertThat(draft.persisted()).isFalse();

        assertThat(transactions.executionCount()).isZero();
    }

    @Test
    void resetsFromVisibleReleaseAndReplaysTheOriginalMutation() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        AgentReleaseRepository releases = mock(AgentReleaseRepository.class);
        when(definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));
        AgentRelease release = release(601L, withInstruction("Published instruction"));
        when(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 601L)).thenReturn(Optional.of(release));
        InMemoryDrafts drafts = new InMemoryDrafts();

        AgentDraftService service = new AgentDraftService(
                definitions, drafts, new InlineTransactions(), () -> 501L,
                Clock.fixed(NOW, ZoneOffset.UTC), new AgentDraftValidation(), releases
        );

        AgentDraftViews.DraftView saved = service.save(context(), 101L, new AgentDraftCommands.SaveDraft(
                0L, "save-1", withInstruction("Working instruction")
        ));
        AgentDraftViews.DraftView reset = service.reset(context(), 101L, new AgentDraftCommands.ResetDraft(
                saved.versionNo(), 601L, "reset-1"
        ));
        AgentDraftViews.DraftView replay = service.reset(context(), 101L, new AgentDraftCommands.ResetDraft(
                saved.versionNo(), 601L, "reset-1"
        ));

        assertThat(reset.baseReleaseId()).isEqualTo(601L);
        assertThat(reset.content().systemInstruction()).isEqualTo("Published instruction");
        assertThat(reset.versionNo()).isEqualTo(2L);
        assertThat(replay.versionNo()).isEqualTo(2L);
    }

    @Test
    void rejectsResetFromAnotherDefinitionWithoutChangingDraft() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        AgentReleaseRepository releases = mock(AgentReleaseRepository.class);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));
        AgentRelease unrelated = release(601L, 102L, withInstruction("Unrelated release"));
        when(releases.findVisibleById(AgentMetadataLookup.forOwner(SCOPE), 601L)).thenReturn(Optional.of(unrelated));
        InMemoryDrafts drafts = new InMemoryDrafts();
        AgentDraftService service = new AgentDraftService(
                definitions, drafts, new InlineTransactions(), () -> 501L,
                Clock.fixed(NOW, ZoneOffset.UTC), new AgentDraftValidation(), releases
        );
        service.save(context(), 101L, new AgentDraftCommands.SaveDraft(0L, "save-1", withInstruction("Working instruction")));

        assertThatThrownBy(() -> service.reset(context(), 101L, new AgentDraftCommands.ResetDraft(1L, 601L, "reset-1")))
                .isInstanceOf(io.saasforge.agent.core.scope.AgentMetadataNotFoundException.class);

        assertThat(service.get(context(), 101L).content().systemInstruction()).isEqualTo("Working instruction");
        assertThat(service.get(context(), 101L).versionNo()).isEqualTo(1L);
    }

    @Test
    void rejectsStaleResetVersionWithoutOverwritingSavedContent() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        AgentReleaseRepository releases = mock(AgentReleaseRepository.class);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));
        when(releases.findVisibleById(AgentMetadataLookup.forOwner(SCOPE), 601L))
                .thenReturn(Optional.of(release(601L, withInstruction("Published instruction"))));
        InMemoryDrafts drafts = new InMemoryDrafts();
        AgentDraftService service = new AgentDraftService(
                definitions, drafts, new InlineTransactions(), () -> 501L,
                Clock.fixed(NOW, ZoneOffset.UTC), new AgentDraftValidation(), releases
        );
        service.save(context(), 101L, new AgentDraftCommands.SaveDraft(0L, "save-1", withInstruction("Working instruction")));

        assertThatThrownBy(() -> service.reset(context(), 101L, new AgentDraftCommands.ResetDraft(0L, 601L, "reset-1")))
                .isInstanceOfSatisfying(ApplicationException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("AGENT_DRAFT_VERSION_CONFLICT"));

        assertThat(service.get(context(), 101L).content().systemInstruction()).isEqualTo("Working instruction");
        assertThat(service.get(context(), 101L).versionNo()).isEqualTo(1L);
    }

    private static AgentDraftService service(
            AgentDefinitionRepository definitions,
            AgentDraftRepository drafts
    ) {
        return new AgentDraftService(
                definitions,
                drafts,
                new InlineTransactions(),
                () -> 501L,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AgentDraftValidation(),
                org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentReleaseRepository.class)
        );
    }

    private static AgentDefinition definition() {
        return AgentDefinition.create(101L, SCOPE, "support", "Support", null, 7L, NOW);
    }

    private static AgentDraftContent withInstruction(String instruction) {
        AgentDraftContent empty = AgentDraftContent.empty();
        return new AgentDraftContent(
                "debug-model", empty.modelParameterOverrides(), instruction,
                empty.inputMessageClassification(), empty.outputMessageClassification(), empty.outputSchema(),
                empty.retentionPolicy(), empty.timingPolicy(), empty.audiences(), empty.allowedPrincipalTypes(),
                empty.allowedAuthenticationMethods(), empty.maxModelTurns(), empty.maxToolCalls(),
                empty.maxWriteActions(), empty.maxWallClockMillis(), empty.maxInputTokens(), empty.maxOutputTokens(),
                empty.maxOutputBytes(), empty.minimumRiskLevel(), empty.minimumApprovalMode(),
                empty.conversationExperience(),
                empty.capabilityBindings(), empty.skillBindings()
        );
    }

    private static AgentRelease release(Long id, AgentDraftContent draft) {
        return release(id, 101L, draft);
    }

    private static AgentRelease release(Long id, Long definitionId, AgentDraftContent draft) {
        AgentReleaseContent content = new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                draft.modelProfileCode(),
                Set.of("CHAT"),
                draft.systemInstruction(),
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
        return AgentRelease.stage(id, SCOPE, definitionId, 1, content, List.of(), List.of(),
                "release-1", "a".repeat(64), 7L, NOW);
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(11L, "tenant-11", "ORGANIZATION", "Tenant 11", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7L, "Ada", "INTERNAL"),
                Set.of("AGENT_MANAGER"),
                Set.of("agent:definition:manage"),
                List.of(new SecurityDataScope("agent:definition", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-studio",
                AuthenticationMethod.BEARER
        ).withSessionId(9001L);
    }

    @Test
    void deletedDraftCannotBeResurrectedByAnOldInitialSaveOrAnOldVersionAfterRecreation() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(definition()));
        InMemoryDrafts drafts = new InMemoryDrafts();
        var service = service(definitions, drafts);
        drafts.emptyVersion = 4;
        assertThat(service.get(context(), 101L).versionNo()).isEqualTo(4);
        var initial = new AgentDraftCommands.SaveDraft(0L, "before-deletion", withInstruction("Original edit"));
        assertThatThrownBy(() -> service.save(context(), 101L, initial))
                .extracting("errorCode").isEqualTo("AGENT_DRAFT_VERSION_CONFLICT");
        var created = service.save(context(), 101L,
                new AgentDraftCommands.SaveDraft(4L, "new-draft", withInstruction("New content")));
        assertThat(created.versionNo()).isEqualTo(5);
        assertThatThrownBy(() -> service.save(context(), 101L,
                new AgentDraftCommands.SaveDraft(1L, "old-request", withInstruction("Restored old edit"))))
                .extracting("errorCode").isEqualTo("AGENT_DRAFT_VERSION_CONFLICT");
        assertThat(service.get(context(), 101L)).isEqualTo(created);
    }

    private static final class InMemoryDrafts implements AgentDraftRepository {
        private long emptyVersion;

        public long emptyVersion(MetadataOwner scope, Long definitionId) {
            return emptyVersion;
        }

        private AgentDraft draft;
        private int insertCount;

        @Override
        public Optional<AgentDraft> find(MetadataOwner scope, Long definitionId) {
            return Optional.ofNullable(draft)
                    .filter(row -> row.scope().equals(scope) && row.definitionId().equals(definitionId));
        }

        @Override
        public void insert(AgentDraft draft) {
            this.draft = draft;
            insertCount++;
        }

        @Override
        public boolean updateIfVersionMatches(AgentDraft next, long expectedVersionNo) {
            if (draft == null || draft.versionNo() != expectedVersionNo) {
                return false;
            }
            draft = next;
            return true;
        }

        @Override
        public AgentDraft lock(MetadataOwner scope, Long definitionId) {
            return find(scope, definitionId).orElseThrow();
        }

        @Override
        public boolean existsByMaterializedReleaseId(io.saasforge.metadata.MetadataOwner scope, Long releaseId) {
                return false;
            }
    }

    private static final class InlineTransactions implements TransactionOperations {
        private boolean active;
        private int executionCount;

        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            executionCount++;
            active = true;
            try {
                return action.doInTransaction(new SimpleTransactionStatus());
            } finally {
                active = false;
            }
        }

        private boolean active() {
            return active;
        }

        private int executionCount() {
            return executionCount;
        }
    }
}
