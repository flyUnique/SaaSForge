package io.saasforge.agent.application.thread;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.core.thread.AgentMessageSequenceAllocation;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentConversationRunReader;
import io.saasforge.agent.support.InMemoryMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.ai.port.AiProviderCapability;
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
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

class AgentThreadServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final AgentRuntimeScope RUNTIME_SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final MetadataOwner METADATA_SCOPE = MetadataOwner.tenant(22L, 11L);
    private static final Instant NOW = Instant.parse("2026-08-27T09:00:00Z");
    private static final String HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void readsLatestRunFromOwnedScopedThreadInsteadOfUnboundUserMessages() {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryReleaseRepository releases = new InMemoryReleaseRepository();
        threads.insert(thread(1001L, 1001L, 2001L, 501L, 1));
        releases.put(activeRelease(2001L, 1001L));
        threads.latestRunId = 9007199254740993L;
        AgentThreadService service = service(new InMemoryAliasRepository(), releases,
                threads, new InMemoryMessageRepository());
        assertThat(service.get(securityContext(501L), 1001L).latestRunId()).isEqualTo(9007199254740993L);
        assertThat(threads.latestRunScopes).containsExactly(new AgentRuntimeScope(11L, 22L));
        assertThatThrownBy(() -> service.get(securityContext(502L), 1001L))
                .isInstanceOf(AgentMetadataNotFoundException.class);
        assertThat(threads.latestRunScopes).hasSize(1);
    }

    @Test
    void listsOwnedThreadsWithStableCursorWithoutRequiringReleasePayload() {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        threads.insert(thread(1001L, 1001L, 2001L, 501L, 1));
        threads.insert(thread(1002L, 1001L, 2001L, 501L, 2));
        threads.insert(thread(1003L, 1001L, 2001L, 502L, 1));
        AgentThreadService service = service(new InMemoryAliasRepository(), new InMemoryReleaseRepository(),
                threads, new InMemoryMessageRepository());
        AgentRuntimeViews.ThreadPage first = service.list(securityContext(501L), 0L, 1);
        assertThat(first.items()).extracting(AgentRuntimeViews.ThreadView::threadId).containsExactly(1002L);
        assertThat(first.nextBeforeThreadId()).isEqualTo(1002L);
        AgentRuntimeViews.ThreadPage second = service.list(securityContext(501L), first.nextBeforeThreadId(), 1);
        assertThat(second.items()).extracting(AgentRuntimeViews.ThreadView::threadId).containsExactly(1001L);
        assertThat(second.nextBeforeThreadId()).isNull();
        assertThat(service.list(securityContext(503L), 0L, 1).items()).isEmpty();
    }

    @Test
    void threadCursorDistinguishesTheFirstPageFromTheLargestId() {
        var threads = new InMemoryThreadRepository();
        threads.insert(thread(Long.MAX_VALUE, 1001L, 2001L, 501L, 2));
        threads.insert(thread(1L, 1001L, 2001L, 501L, 1));
        var service = service(new InMemoryAliasRepository(), new InMemoryReleaseRepository(),
                threads, new InMemoryMessageRepository());
        var caller = securityContext(501L);

        var first = service.list(caller, 0, 1);
        assertThat(first.items()).extracting(AgentRuntimeViews.ThreadView::threadId).containsExactly(Long.MAX_VALUE);
        assertThat(first.nextBeforeThreadId()).isEqualTo(Long.MAX_VALUE);
        var last = service.list(caller, first.nextBeforeThreadId(), 1);
        assertThat(last.items()).extracting(AgentRuntimeViews.ThreadView::threadId).containsExactly(1L);
        assertThat(last.nextBeforeThreadId()).isNull();
        assertThat(service.list(caller, 1L, 1).items()).isEmpty();
    }

    @Test
    void negativeThreadCursorCannotRestartPagination() {
        var service = service(new InMemoryAliasRepository(), new InMemoryReleaseRepository(),
                new InMemoryThreadRepository(), new InMemoryMessageRepository());
        assertThatThrownBy(() -> service.list(securityContext(501L), -1L, 20))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("beforeThreadId");
    }

    @Test
    void creationReceiptIsReadOnlyAndBoundToTheOriginalOwnerAndRoute() {
        var aliases = new InMemoryAliasRepository();
        var releases = new InMemoryReleaseRepository();
        var threads = new InMemoryThreadRepository();
        var service = service(aliases, releases, threads, new InMemoryMessageRepository());
        var owner = securityContext(501L);
        var request = new AgentThreadCommands.CreateThread(1001L, "prod", "create-only");
        assertThat(service.findCreationReceipt(owner, request)).isEmpty();
        assertThat(threads.rows).isEmpty();
        assertThat(aliases.findByCodeScopes).isEmpty();
        aliases.put(alias(7001L, 1001L, "prod", 2001L));
        releases.put(activeRelease(2001L, 1001L));
        var created = service.create(owner, request);
        aliases.put(alias(7001L, 1001L, "prod", 2002L));

        assertThat(service.findCreationReceipt(owner, request))
                .map(AgentRuntimeViews.ThreadView::threadId).contains(created.threadId());
        assertThat(service.findCreationReceipt(securityContext(502L), request)).isEmpty();
        assertThat(service.findCreationReceipt(securityContext(501L, new AgentRuntimeScope(11L, 23L)), request)).isEmpty();
        assertThat(service.findCreationReceipt(securityContext(501L, new AgentRuntimeScope(12L, 22L)), request)).isEmpty();
        assertThatThrownBy(() -> service.findCreationReceipt(owner,
                new AgentThreadCommands.CreateThread(1001L, "other", "create-only")))
                .isInstanceOf(AgentIdempotencyConflictException.class);
        assertThatThrownBy(() -> service.findCreationReceipt(owner,
                new AgentThreadCommands.CreateThread(1002L, "prod", "create-only")))
                .isInstanceOf(AgentIdempotencyConflictException.class);
        assertThat(aliases.findByCodeScopes).hasSize(1);
        assertThat(releases.findByIdScopes).hasSize(1);
        assertThat(threads.rows).hasSize(1);
    }

    @Test
    void createPinsActiveReleaseFromAliasAndReturnsOriginalThreadOnIdempotentReplay() {
        InMemoryAliasRepository aliases = new InMemoryAliasRepository();
        InMemoryReleaseRepository releases = new InMemoryReleaseRepository();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        aliases.put(alias(7001L, 1001L, "prod", 2001L));
        releases.put(activeRelease(2001L, 1001L));
        AgentThreadService service = service(aliases, releases, threads, new InMemoryMessageRepository());

        AgentRuntimeViews.ThreadView created = service.create(
                securityContext(501L),
                new AgentThreadCommands.CreateThread(1001L, "prod", "thread-idem-1")
        );

        assertThat(created.threadId()).isEqualTo(9001L);
        assertThat(created.agentDefinitionId()).isEqualTo(1001L);
        assertThat(created.agentReleaseId()).isEqualTo(2001L);
        assertThat(created.idempotentReplay()).isFalse();
        assertThat(aliases.findByCodeScopes).containsExactly(AgentMetadataLookup.forOwner(METADATA_SCOPE));
        assertThat(releases.findByIdScopes).containsExactly(AgentMetadataLookup.forOwner(METADATA_SCOPE));

        aliases.put(alias(7001L, 1001L, "prod", 2002L));
        releases.put(activeRelease(2002L, 1001L));
        AgentRuntimeViews.ThreadView replay = service.create(
                securityContext(501L),
                new AgentThreadCommands.CreateThread(1001L, "prod", "thread-idem-1")
        );

        assertThat(replay.threadId()).isEqualTo(created.threadId());
        assertThat(replay.agentReleaseId()).isEqualTo(2001L);
        assertThat(replay.idempotentReplay()).isTrue();
        assertThat(threads.rows).hasSize(1);
    }

    @Test
    void createReplayPreservesTheStoredThreadIdentity() {
        InMemoryAliasRepository aliases = new InMemoryAliasRepository();
        InMemoryReleaseRepository releases = new InMemoryReleaseRepository();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();

        aliases.put(alias(7001L, 1001L, "prod", 2001L));
        releases.put(activeRelease(2001L, 1001L));
        AgentThreadService service = service(
                aliases,
                releases,
                threads,
                new InMemoryMessageRepository(),
                new RecordingPayloadCodec());

        AgentRuntimeViews.ThreadView created = service.create(
                securityContext(501L),
                new AgentThreadCommands.CreateThread(1001L, "prod", "thread-idem-1")
        );
        service.create(
                securityContext(501L),
                new AgentThreadCommands.CreateThread(1001L, "prod", "thread-idem-1")
        );

        assertThat(threads.rows).hasSize(1);
        assertThat(threads.rows.get(created.threadId()).creatorPrincipalId()).isEqualTo(501L);
        assertThat(threads.rows.get(created.threadId()).scope()).isEqualTo(RUNTIME_SCOPE);
    }

    @Test
    void messageCursorUsesTheOldestIncludedSequenceAcrossGaps() {
        var threads = new InMemoryThreadRepository();
        var messages = new InMemoryMessageRepository();
        var thread = thread(1001L, 1001L, 2001L, 501L, 9);
        threads.rows.put(thread.id(), thread);
        for (int sequence : List.of(3, 4, 8, 9)) {
            messages.insert(message(5000L + sequence, thread.id(), sequence, "Item " + sequence, sequence == 8));
        }
        var codec = new RecordingPayloadCodec();
        var service = service(new InMemoryAliasRepository(), new InMemoryReleaseRepository(), threads, messages, codec);
        var context = securityContext(501L);

        var newest = service.listMessages(context, thread.id(), 0, 2);
        assertThat(newest.items()).extracting(AgentRuntimeViews.MessageSummary::messageSequence)
                .containsExactly(8, 9);
        assertThat(newest.items()).extracting(AgentRuntimeViews.MessageSummary::contentAvailable)
                .containsExactly(false, true);
        assertThat(newest.nextBeforeSequenceExclusive()).isEqualTo(8L);
        var previous = service.listMessages(context, thread.id(), newest.nextBeforeSequenceExclusive(), 2);
        assertThat(previous.items()).extracting(AgentRuntimeViews.MessageSummary::messageSequence)
                .containsExactly(3, 4);
        assertThat(previous.nextBeforeSequenceExclusive()).isNull();
        var single = service.listMessages(context, thread.id(), 8, 1);
        assertThat(single.items()).singleElement().extracting(AgentRuntimeViews.MessageSummary::messageSequence)
                .isEqualTo(4);
        assertThat(single.nextBeforeSequenceExclusive()).isEqualTo(4L);
        var empty = service.listMessages(context, thread.id(), 3, 2);
        assertThat(empty.items()).isEmpty();
        assertThat(empty.nextBeforeSequenceExclusive()).isNull();
        assertThat(codec.revealContexts).isEmpty();
    }

    @Test
    void conversationOnlyDecodesTheRequestedWindowAcrossSequenceGaps() {
        var threads = new InMemoryThreadRepository();
        var messages = new InMemoryMessageRepository();
        var thread = thread(1001L, 1001L, 2001L, 501L, 9);
        threads.insert(thread);
        for (int sequence : List.of(1, 3, 7, 9)) {
            messages.insert(message(5000L + sequence, thread.id(), sequence, "Item " + sequence, false));
        }
        var codec = new RecordingPayloadCodec();
        var service = service(new InMemoryAliasRepository(), new InMemoryReleaseRepository(), threads, messages, codec);
        var conversations = new AgentConversationQueryService(service, mock(AgentConversationRunReader.class),
                mock(AgentRunStepRepository.class), mock(AgentApprovalRepository.class));
        var context = securityContext(501L, RUNTIME_SCOPE, Set.of("agent:run:read"));

        var page = conversations.snapshot(context, thread.id(), 0, 2);
        assertThat(page.messages()).extracting(item -> item.summary().messageSequence()).containsExactly(7, 9);
        assertThat(page.nextBeforeSequenceExclusive()).isEqualTo(7L);
        assertThat(messages.requestedContents()).containsExactly(List.of(5007L, 5009L));
        assertThat(codec.revealContexts).containsExactly(
                AgentPayloadContexts.messageContent(RUNTIME_SCOPE, 5007L),
                AgentPayloadContexts.messageContent(RUNTIME_SCOPE, 5009L));
    }

    @Test
    void conversationHeadReadsContinuationAndInvalidationTogether() {
        var threads = new InMemoryThreadRepository();
        var thread = thread(1001L, 1001L, 2001L, 501L, 1);
        threads.insert(thread);
        var leases = mock(AgentSessionLeaseRepository.class);
        var service = new AgentThreadService(
                new InMemoryAliasRepository(), new InMemoryReleaseRepository(), threads,
                new InMemoryMessageRepository(), new RecordingPayloadCodec(), new ImmediateTransactions(),
                () -> 9001L, Clock.fixed(NOW, ZoneOffset.UTC), () -> null, leases);
        var conversations = new AgentConversationQueryService(service, mock(AgentConversationRunReader.class),
                mock(AgentRunStepRepository.class), mock(AgentApprovalRepository.class));

        var head = conversations.head(securityContext(501L, RUNTIME_SCOPE, Set.of("agent:run:read")), thread.id());

        assertThat(head.continuationBlockCode()).isNull();
        assertThat(head.assistantSourceUnavailable()).isFalse();
        assertThat(mockingDetails(leases).getInvocations()).hasSize(1);
    }

    @Test
    void messageCursorCannotReadPastTheVisibleThreadWatermark() {
        var threads = new InMemoryThreadRepository();
        var messages = new InMemoryMessageRepository();
        var thread = thread(1001L, 1001L, 2001L, 501L, 9);
        threads.insert(thread);
        messages.insert(message(5009L, thread.id(), 9, "Visible", false));
        messages.insert(message(5010L, thread.id(), 10, "After the snapshot", false));
        var service = service(new InMemoryAliasRepository(), new InMemoryReleaseRepository(),
                threads, messages, new RecordingPayloadCodec());
        var context = securityContext(501L);

        var first = service.listMessages(context, thread.id(), 0, 20);
        assertThat(first.items()).extracting(AgentRuntimeViews.MessageSummary::messageSequence).containsExactly(9);
        assertThat(service.listMessages(context, thread.id(), Long.MAX_VALUE, 20)).isEqualTo(first);
        assertThatThrownBy(() -> service.listMessages(context, thread.id(), -1, 20))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("beforeSequence");
        assertThatThrownBy(() -> service.listMessages(securityContext(502L), thread.id(), 0, 20))
                .isInstanceOf(AgentMetadataNotFoundException.class);
    }

    @Test
    void messageListReturnsOnlySafeSummariesAndDetailDecodesAfterVisibilityCheck() {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        RecordingPayloadCodec payloadCodec = new RecordingPayloadCodec();
        AgentThread thread = thread(1001L, 1001L, 2001L, 501L, 2);
        threads.rows.put(thread.id(), thread);
        messages.insert(message(5001L, thread.id(), 1, "Need help", false));
        AgentThreadService service = service(
                new InMemoryAliasRepository(),
                new InMemoryReleaseRepository(),
                threads,
                messages,
                payloadCodec
        );

        AgentRuntimeViews.MessagePage page = service.listMessages(securityContext(501L), thread.id(), 0L, 10);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().messageId()).isEqualTo(5001L);
        assertThat(page.items().getFirst().safeSummary()).isEqualTo("Need help");
        assertThat(page.items().getFirst().contentAvailable()).isTrue();
        assertThat(payloadCodec.revealContexts).isEmpty();

        AgentRuntimeViews.MessageDetail detail = service.getMessage(securityContext(501L), thread.id(), 5001L);

        assertThat(detail.content().get("text").asText()).isEqualTo("decoded");
        assertThat(payloadCodec.revealContexts)
                .containsExactly(AgentPayloadContexts.messageContent(RUNTIME_SCOPE, 5001L));
        assertThatThrownBy(() -> service.getMessage(securityContext(502L), thread.id(), 5001L))
                .isInstanceOf(AgentMetadataNotFoundException.class);
        assertThat(payloadCodec.revealContexts).hasSize(1);
    }

    @Test
    void redactedMessageDetailReturnsPayloadRedactedErrorCodeWithoutDecoding() {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        RecordingPayloadCodec payloadCodec = new RecordingPayloadCodec();
        AgentThread thread = thread(1001L, 1001L, 2001L, 501L, 1);
        threads.rows.put(thread.id(), thread);
        messages.insert(message(5001L, thread.id(), 1, "Expired message", true));
        AgentThreadService service = service(
                new InMemoryAliasRepository(),
                new InMemoryReleaseRepository(),
                threads,
                messages,
                payloadCodec
        );

        assertThatThrownBy(() -> service.getMessage(securityContext(501L), thread.id(), 5001L))
                .isInstanceOfSatisfying(ApplicationException.class, exception ->
                        assertThat(exception.errorCode()).isEqualTo("AGENT_PAYLOAD_REDACTED"));
        assertThat(payloadCodec.revealContexts).isEmpty();
    }

    @Test
    void expiredMessageIsUnavailableBeforeCleanupAndNeverDecodes() {
        var threads = new InMemoryThreadRepository();
        var messages = new InMemoryMessageRepository();
        var payloadCodec = new RecordingPayloadCodec();
        var thread = thread(1001L, 1001L, 2001L, 501L, 1);
        threads.insert(thread);
        var original = message(5001L, thread.id(), 1, "Expired message", false);
        messages.insert(
                AgentMessage.create(
                        original.id(),
                        original.scope(),
                        original.threadId(),
                        null,
                        1,
                        original.role(),
                        original.dataClassification(),
                        original.storedContent(),
                        new AgentPayloadDigest(HASH),
                        original.safeSummary(),
                        NOW,
                        original.createdByType(),
                        original.createdById(),
                        original.createdAt()));
        var service =
                service(
                        new InMemoryAliasRepository(),
                        new InMemoryReleaseRepository(),
                        threads,
                        messages,
                        payloadCodec);
        assertThatThrownBy(() -> service.getMessage(securityContext(501L), thread.id(), 5001L))
                .isInstanceOfSatisfying(
                        ApplicationException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo("AGENT_PAYLOAD_EXPIRED"));
        assertThat(
                        service.listMessages(securityContext(501L), thread.id(), 0, 10)
                                .items()
                                .getFirst()
                                .contentAvailable())
                .isFalse();
        assertThat(payloadCodec.revealContexts).isEmpty();
    }

    @Test
    void canonicalAnswerWithoutSourceAuthorizationFailsClosedBeforeDecode() {
        var threads = new InMemoryThreadRepository();
        var messages = spy(new InMemoryMessageRepository());
        var payloadCodec = new RecordingPayloadCodec();
        var thread = thread(1001L, 1001L, 2001L, 501L, 1);
        threads.insert(thread);
        var original = message(5001L, thread.id(), 1, "Answer", false);
        messages.insert(
                AgentMessage.create(
                        original.id(),
                        original.scope(),
                        original.threadId(),
                        6001L,
                        1,
                        AgentMessageRole.ASSISTANT,
                        original.dataClassification(),
                        original.storedContent(),
                        new AgentPayloadDigest(HASH),
                        original.safeSummary(),
                        original.retentionExpiresAt(),
                        PrincipalType.SYSTEM,
                        null,
                        original.createdAt()));
        var service =
                service(
                        new InMemoryAliasRepository(),
                        new InMemoryReleaseRepository(),
                        threads,
                        messages,
                        payloadCodec);
        assertThatThrownBy(() -> service.getMessage(securityContext(501L), thread.id(), 5001L))
                .isInstanceOfSatisfying(
                        ApplicationException.class,
                        ex ->
                                assertThat(ex.errorCode())
                                        .isEqualTo("AGENT_SESSION_SOURCE_UNAVAILABLE"));
        verify(messages, never()).findById(thread.scope(), 5001L);
        assertThat(messages.requestedContents()).isEmpty();
        assertThat(payloadCodec.revealContexts).isEmpty();
    }

    private static AgentThreadService service(
            InMemoryAliasRepository aliases,
            InMemoryReleaseRepository releases,
            InMemoryThreadRepository threads,
            InMemoryMessageRepository messages
    ) {
        return service(aliases, releases, threads, messages, new RecordingPayloadCodec());
    }

    private static AgentThreadService service(
            InMemoryAliasRepository aliases,
            InMemoryReleaseRepository releases,
            InMemoryThreadRepository threads,
            InMemoryMessageRepository messages,
            RecordingPayloadCodec payloadCodec) {
        Supplier<Long> ids = new Supplier<>() {
            private long next = 9001L;

            @Override
            public Long get() {
                return next++;
            }
        };
        return new AgentThreadService(
                aliases,
                releases,
                threads,
                messages,
                payloadCodec,
                new ImmediateTransactions(),
                ids,
                Clock.fixed(NOW, ZoneOffset.UTC),
                () -> null,
                mock(AgentSessionLeaseRepository.class)
        );
    }

    private static SecurityContext securityContext(Long principalId) {
        return securityContext(principalId, RUNTIME_SCOPE);
    }

    private static SecurityContext securityContext(Long principalId, AgentRuntimeScope scope) {
        return securityContext(principalId, scope, Set.of("agent:run"));
    }

    private static SecurityContext securityContext(Long principalId, AgentRuntimeScope scope, Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(scope.tenantId(), "tenant-a", "COMPANY", "Tenant A", 1L),
                new AppContext(scope.sourceAppId(), "platform", "Platform Console", 1L),
                Set.of(scope.tenantId()),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "Admin " + principalId, "INTERNAL"),
                Set.of("OPS"),
                permissions,
                List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-" + principalId,
                AuthenticationMethod.BEARER,
                8000L + principalId
        );
    }

    private static AgentAlias alias(Long aliasId, Long definitionId, String code, Long releaseId) {
        return new AgentAlias(
                aliasId,
                METADATA_SCOPE,
                definitionId,
                code,
                releaseId,
                AgentAliasStatus.ACTIVE,
                501L,
                NOW.minus(Duration.ofMinutes(10)),
                null,
                null,
                1L
        );
    }

    private static AgentRelease activeRelease(Long releaseId, Long definitionId) {
        return AgentRelease.rehydrate(
                releaseId,
                METADATA_SCOPE,
                definitionId,
                1,
                AgentReleaseStatus.ACTIVE,
                releaseContent(),
                List.of(),
                "release-idem-" + releaseId,
                HASH,
                HASH,
                501L,
                NOW.minus(Duration.ofMinutes(8)),
                501L,
                NOW.minus(Duration.ofMinutes(7)),
                null,
                null,
                1L
        );
    }

    private static AgentReleaseContent releaseContent() {
        return new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                "planner-safe",
                Set.of(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                "Use safe instructions",
                AgentDataClassification.CONFIDENTIAL,
                AgentDataClassification.INTERNAL,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                new AgentRetentionPolicy(Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7)),
                new AgentTimingPolicy(Duration.ofMinutes(5)),
                Set.of("agent-runtime"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4,
                8,
                1,
                300_000L,
                16_000L,
                2_000L,
                65_536L,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }

    private static AgentThread thread(
            Long threadId,
            Long definitionId,
            Long releaseId,
            Long principalId,
            int lastSequence
    ) {
        return new AgentThread(
                threadId,
                RUNTIME_SCOPE,
                definitionId,
                releaseId,
                PrincipalType.SYS_USER,
                principalId,
                AuthenticationMethod.BEARER,
                "thread-idem",
                HASH,
                lastSequence,
                NOW.minus(Duration.ofMinutes(5)),
                1L
        );
    }

    private static AgentMessage message(Long messageId, Long threadId, int sequence, String safeSummary, boolean redacted) {
        AgentStoredPayload payload = redacted
                ? AgentStoredPayload.redacted(HASH, NOW)
                : new AgentStoredPayload("{}", HASH);
        return AgentMessage.create(
                messageId,
                RUNTIME_SCOPE,
                threadId,
                null,
                sequence,
                AgentMessageRole.USER,
                AgentDataClassification.CONFIDENTIAL,
                payload,
                new AgentPayloadDigest(HASH),
                safeSummary,
                NOW.plus(Duration.ofDays(7)),
                PrincipalType.SYS_USER,
                501L,
                NOW.minus(Duration.ofMinutes(1))
        );
    }

    private static final class ImmediateTransactions implements TransactionOperations {

        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    }

    private static final class RecordingPayloadCodec implements AgentPayloadCodec {

        private final List<AgentPayloadContext> revealContexts = new ArrayList<>();

        @Override
        public AgentStoredPayload encode(AgentPayloadContext context, JsonNode plaintext) {
            return new AgentStoredPayload("{}", HASH);
        }

        @Override
        public AgentPayloadDigest fingerprint(AgentPayloadContext context, JsonNode plaintext) {
            return new AgentPayloadDigest(HASH);
        }

        @Override
        public JsonNode decode(AgentPayloadContext context, AgentStoredPayload storedPayload) {
            revealContexts.add(context);
            return OBJECT_MAPPER.createObjectNode().put("text", "decoded");
        }
    }

    private static final class InMemoryAliasRepository implements AgentAliasRepository {
        @Override public boolean lockActiveRoute(MetadataOwner consumer, AgentAlias alias) {
            return alias.status() == AgentAliasStatus.ACTIVE && alias.scope().appId().equals(consumer.appId());
        }


        private final Map<String, AgentAlias> rows = new HashMap<>();
        private final List<AgentMetadataLookup> findByCodeScopes = new ArrayList<>();

        private void put(AgentAlias alias) {
            rows.put(key(alias.scope(), alias.definitionId(), alias.code()), alias);
        }

        @Override
        public void insert(AgentAlias alias) {
            put(alias);
        }

        @Override
        public Optional<AgentAlias> findVisibleById(AgentMetadataLookup scope, Long id) {
            return rows.values().stream()
                    .filter(alias -> AgentMetadataLookup.forOwner(alias.scope()).equals(scope) && alias.id().equals(id))
                    .findFirst();
        }

        @Override
        public Optional<AgentAlias> findVisibleByCode(AgentMetadataLookup scope, Long definitionId, String code) {
            findByCodeScopes.add(scope);
            return Optional.ofNullable(rows.get(key(scope, definitionId, code)));
        }

        @Override
        public List<AgentAlias> listVisibleByDefinition(
                AgentMetadataLookup accessScope,
                Long definitionId,
                long afterIdExclusive,
                int limit
        ) {
            return List.of();
        }

        @Override
        public boolean compareAndSetRelease(
                MetadataOwner rowScope,
                Long aliasId,
                long expectedVersionNo,
                Long releaseId,
                Long updatedBy,
                Instant now
        ) {
            return false;
        }

        private static String key(AgentMetadataLookup scope, Long definitionId, String code) {
            return scope.appId() + ":" + scope.tenantId() + ":" + definitionId + ":" + code;
        }

        private static String key(MetadataOwner scope, Long definitionId, String code) {
            return key(AgentMetadataLookup.forOwner(scope), definitionId, code);
        }
    }

    private static final class InMemoryReleaseRepository implements AgentReleaseRepository {
        @Override public boolean hasActiveReferences(io.saasforge.metadata.MetadataOwner owner, Long versionId) {
                throw new UnsupportedOperationException("Native reference lookup is not used by this fixture");
            }
            public io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native publication history not used by this fixture"); }
        @Override public void lockExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native history lock not used by this fixture"); }

        @Override public java.util.List<io.saasforge.agent.core.definition.AgentRelease> pageExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, int offset, int limit) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public long countExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public java.util.Optional<io.saasforge.agent.core.definition.AgentRelease> findExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, Long id) { throw new UnsupportedOperationException("History not used by this fixture"); }

        private final Map<Long, AgentRelease> rows = new HashMap<>();
        private final List<AgentMetadataLookup> findByIdScopes = new ArrayList<>();

        private void put(AgentRelease release) {
            rows.put(release.id(), release);
        }

        @Override
        public void insert(AgentRelease release) {
            put(release);
        }

        @Override
        public Optional<AgentRelease> findVisibleById(AgentMetadataLookup scope, Long id) {
            findByIdScopes.add(scope);
            return Optional.ofNullable(rows.get(id)).filter(release -> AgentMetadataLookup.forOwner(release.scope()).equals(scope));
        }

        @Override
        public Optional<AgentRelease> findVisibleByDefinitionAndReleaseNo(AgentMetadataLookup scope, Long definitionId, int releaseNo) {
            return Optional.empty();
        }

        @Override
        public Optional<AgentRelease> findByDefinitionAndIdempotencyKey(MetadataOwner scope, Long definitionId, String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public List<AgentRelease> listVisibleByDefinition(
                AgentMetadataLookup accessScope,
                Long definitionId,
                Integer beforeReleaseNoExclusive,
                int limit
        ) {
            return List.of();
        }

        @Override
        public boolean updateStatusIfVersionMatches(AgentRelease next, long expectedVersionNo) {
            return false;
        }

        @Override
        public java.util.Optional<io.saasforge.agent.core.definition.AgentRelease> findByIdForUpdate(io.saasforge.metadata.MetadataOwner scope, Long id) {
                return findVisibleById(AgentMetadataLookup.forOwner(scope), id).filter(row -> row.scope().equals(scope));
            }

        @Override
        public java.util.List<io.saasforge.agent.port.metadata.AgentStagedReleaseCandidate> listStagedBefore(
                    java.time.Instant createdBefore,
                    java.time.Instant afterCreatedAt,
                    long afterReleaseIdExclusive,
                    int limit
            ) {
                return java.util.List.of();
            }
    }

    private static final class InMemoryThreadRepository implements AgentThreadRepository {
        private Long latestRunId;
        private final List<AgentRuntimeScope> latestRunScopes = new ArrayList<>();

        @Override
        public Optional<Long> findLatestRunId(AgentRuntimeScope scope, Long threadId) {
            latestRunScopes.add(scope);
            return Optional.ofNullable(latestRunId);
        }

        private final Map<Long, AgentThread> rows = new HashMap<>();

        @Override
        public AgentThread insert(AgentThread thread) {
            rows.put(thread.id(), thread);
            return thread;
        }

        public List<AgentThread> listByCreator(AgentRuntimeScope scope, PrincipalType creatorType,
                Long creatorId, long beforeIdExclusive, int limit) {
            return rows.values().stream().filter(row -> row.scope().equals(scope))
                    .filter(row -> row.creatorPrincipalType() == creatorType && row.creatorPrincipalId().equals(creatorId))
                    .filter(row -> beforeIdExclusive == 0 || row.id() < beforeIdExclusive)
                    .sorted(Comparator.comparing(AgentThread::id).reversed()).limit(limit).toList();
        }

        @Override
        public Optional<AgentThread> findById(AgentRuntimeScope scope, Long threadId) {
            return Optional.ofNullable(rows.get(threadId)).filter(thread -> thread.scope().equals(scope));
        }

        @Override
        public Optional<AgentThread> findByIdForUpdate(AgentRuntimeScope scope, Long threadId) {
            return findById(scope, threadId);
        }

        @Override
        public Optional<AgentThread> findByCreatorAndIdempotencyKey(
                AgentRuntimeScope scope,
                PrincipalType creatorType,
                Long creatorId,
                String idempotencyKey
        ) {
            return rows.values().stream()
                    .filter(thread -> thread.scope().equals(scope))
                    .filter(thread -> thread.creatorPrincipalType() == creatorType)
                    .filter(thread -> thread.creatorPrincipalId().equals(creatorId))
                    .filter(thread -> thread.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public Optional<AgentMessageSequenceAllocation> advanceMessageSequence(
                AgentRuntimeScope scope,
                Long threadId,
                long expectedVersionNo,
                long expectedLastSequence,
                Instant now
        ) {
            return Optional.empty();
        }
    }
}
