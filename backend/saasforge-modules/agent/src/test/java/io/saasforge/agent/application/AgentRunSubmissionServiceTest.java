package io.saasforge.agent.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentThreadBusyException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageSequenceAllocation;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.execution.AgentRunDispatchPort;
import io.saasforge.agent.port.execution.AgentRunDispatchRequest;
import io.saasforge.agent.port.execution.AgentRunDispatchResult;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.support.InMemoryMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunDeliveryCandidate;
import io.saasforge.agent.port.runtime.AgentRunPageQuery;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunWakeCandidate;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AgentRunSubmissionServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-26T09:00:00Z");
    private static final String DIGEST_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String DIGEST_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String DIGEST_C = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc";
    private static final String DIGEST_D = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd";
    private static final String DIGEST_E = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee";

    @ParameterizedTest
    @EnumSource(value = PrincipalType.class, names = {"SYS_USER", "CUSTOMER", "GRANT"})
    void registeredCallerTypesKeepTheirIdentityWhenSubmitting(PrincipalType type) {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        RecordingDispatcher dispatcher = new RecordingDispatcher();
        AgentRunSubmissionService service = service(threads, messages, runs,
                new RecordingPayloadCodec(), dispatcher, new RecordingTransactions(),
                new SequentialIdSupplier(1001L, 1002L, 1003L));

        service.submit(command(null, "registered-caller", type));

        assertThat(threads.rows.get(1001L).creatorPrincipalType()).isEqualTo(type);
        assertThat(runs.rows.values()).singleElement()
                .satisfies(run -> assertThat(run.identitySnapshot().principalType()).isEqualTo(type));
        assertThat(dispatcher.requests).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(value = PrincipalType.class, names = {"SYSTEM", "ANONYMOUS"})
    void rejectsUnregisteredCallerBeforeCreatingOrDispatchingRuntimeWork(PrincipalType type) {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        RecordingDispatcher dispatcher = new RecordingDispatcher();
        AgentRunSubmissionService service = service(threads, messages, runs,
                new RecordingPayloadCodec(), dispatcher, new RecordingTransactions(),
                new SequentialIdSupplier(1001L, 1002L, 1003L));

        assertThatThrownBy(() -> service.submit(command(null, "unregistered-caller", type)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(threads.rows).isEmpty();
        assertThat(messages.rows()).isEmpty();
        assertThat(runs.rows).isEmpty();
        assertThat(dispatcher.requests).isEmpty();
    }

    @Test
    void staleSkillStopsAdmissionBeforePersistingMessagesOrDispatching() {
        var messages = new InMemoryMessageRepository();
        var runs = new InMemoryRunRepository();
        var dispatcher = new RecordingDispatcher();
        var skills = mock(AgentSkillReleaseRepository.class);
        var command = command(null, "retired-skill");
        var unavailable = new io.saasforge.error.ApplicationException(
                io.saasforge.error.ErrorType.CONFLICT, "AGENT_SKILL_DEPENDENCY_NOT_ACTIVE", "skill is unavailable");
        org.mockito.Mockito.doThrow(unavailable).when(skills).lockRunDependencies(
                io.saasforge.metadata.MetadataOwner.tenant(SCOPE.sourceAppId(), SCOPE.tenantId()),
                command.agentReleaseId());
        var service = new AgentRunSubmissionService(new InMemoryThreadRepository(), messages, runs,
                new RecordingPayloadCodec(), dispatcher, new RecordingTransactions(),
                new SequentialIdSupplier(1001L, 1002L, 1003L), Clock.fixed(NOW, ZoneOffset.UTC),
                mock(AgentSessionLeaseRepository.class), skills);

        assertThatThrownBy(() -> service.submit(command)).isSameAs(unavailable);
        assertThat(messages.rows()).isEmpty();
        assertThat(runs.rows).isEmpty();
        assertThat(dispatcher.requests).isEmpty();
    }

    @Test
    void submitCreatesThreadInputMessageQueuedRunAndSchedulesAsyncJobWithinTransaction() {
        RecordingTransactions transactions = new RecordingTransactions();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        RecordingPayloadCodec payloadCodec = new RecordingPayloadCodec();
        RecordingDispatcher dispatcher = new RecordingDispatcher(
                transactions,
                new AgentRunDispatchResult(1004L, NOW.plus(Duration.ofMinutes(10)))
        );
        AgentRunSubmissionService service = service(
                threads,
                messages,
                runs,
                payloadCodec,
                dispatcher,
                transactions,
                new SequentialIdSupplier(1001L, 1002L, 1003L)
        );

        SubmitAgentRunResult result = service.submit(command(null, "start-kyc"));

        assertThat(result).isEqualTo(new SubmitAgentRunResult(
                1001L,
                1002L,
                1003L,
                1004L,
                1,
                AgentRunStatus.QUEUED,
                true,
                false
        ));
        assertThat(transactions.committed).isEqualTo(1);
        assertThat(threads.rows).containsOnlyKeys(1001L);
        assertThat(messages.rows()).containsOnlyKeys(1002L);
        assertThat(runs.rows).containsOnlyKeys(1003L);

        AgentThread thread = threads.rows.get(1001L);
        assertThat(thread.scope()).isEqualTo(SCOPE);
        assertThat(thread.lastMessageSequence()).isEqualTo(1);
        assertThat(thread.versionNo()).isEqualTo(1L);
        assertThat(thread.idempotencyKey()).isEqualTo("start-kyc");

        AgentMessage message = messages.rows().get(1002L);
        assertThat(message.threadId()).isEqualTo(1001L);
        assertThat(message.runId()).isNull();
        assertThat(message.messageSequence()).isEqualTo(1);
        assertThat(message.dataClassification()).isEqualTo(AgentDataClassification.CONFIDENTIAL);
        assertThat(message.safeSummary()).isEqualTo("Need KYC assistance");
        assertThat(message.storedContent().digest()).isEqualTo(DIGEST_A);
        assertThat(messages.insertCalls()).isEqualTo(1);

        AgentRun run = runs.rows.get(1003L);
        assertThat(run.scope()).isEqualTo(SCOPE);
        assertThat(run.threadId()).isEqualTo(1001L);
        assertThat(run.inputMessageId()).isEqualTo(1002L);
        assertThat(run.asyncJobId()).isEqualTo(1004L);
        assertThat(run.deadlineAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(run.status()).isEqualTo(AgentRunStatus.QUEUED);
        assertThat(run.identitySnapshot().traceId()).isEqualTo("trace-start-kyc");

        assertThat(payloadCodec.contexts).containsOnly(AgentPayloadContexts.messageContent(SCOPE, 1002L));
        assertThat(dispatcher.requests).containsOnly(new AgentRunDispatchRequest(
                SCOPE,
                1001L,
                1003L,
                PrincipalType.SYS_USER,
                501L,
                "start-kyc",
                "trace-start-kyc",
                Map.of(),
                Duration.ofMinutes(10)
        ));
        assertThat(dispatcher.calledInTransaction).containsOnly(true);
    }

    @Test
    void submitKeepsCommandDeadlineWhenAsyncJobDeadlineIsSlightlyLater() {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        RecordingDispatcher dispatcher = new RecordingDispatcher(new AgentRunDispatchResult(
                1004L,
                NOW.plus(Duration.ofMinutes(10)).plusMillis(50)
        ));
        AgentRunSubmissionService service = service(
                threads,
                messages,
                runs,
                new RecordingPayloadCodec(),
                dispatcher,
                new RecordingTransactions(),
                new SequentialIdSupplier(1001L, 1002L, 1003L)
        );

        service.submit(command(null, "start-kyc"));

        assertThat(runs.rows.get(1003L).deadlineAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(dispatcher.requests.getFirst().timeout()).isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void submitRejectsAsyncJobDeadlineEarlierThanRunDeadline() {
        AgentRunSubmissionService service = service(
                new InMemoryThreadRepository(),
                new InMemoryMessageRepository(),
                new InMemoryRunRepository(),
                new RecordingPayloadCodec(),
                new RecordingDispatcher(new AgentRunDispatchResult(
                        1004L,
                        NOW.plus(Duration.ofMinutes(10)).minusMillis(1)
                )),
                new RecordingTransactions(),
                new SequentialIdSupplier(1001L, 1002L, 1003L)
        );

        assertThatThrownBy(() -> service.submit(command(null, "start-kyc")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("agent async job deadline is earlier than run deadline");
    }

    @Test
    void submitReplayPreservesOneThreadAndRun() {
        RecordingTransactions transactions = new RecordingTransactions();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();

        AgentRunSubmissionService service = service(
                threads,
                messages,
                runs,
                new RecordingPayloadCodec(),
                new RecordingDispatcher(transactions, new AgentRunDispatchResult(1004L, NOW.plus(Duration.ofMinutes(10)))),
                transactions,
                new SequentialIdSupplier(1001L, 1002L, 1003L));

        service.submit(command(null, "start-kyc"));
        service.submit(command(1001L, "start-kyc"));

        assertThat(threads.rows).hasSize(1);
        assertThat(runs.rows).hasSize(1);
        assertThat(messages.rows()).hasSize(1);
        assertThat(threads.rows.get(1001L).creatorPrincipalId()).isEqualTo(501L);
    }

    @Test
    void submitContinuesExistingThreadWithNextMessageSequence() {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        RecordingDispatcher dispatcher = new RecordingDispatcher(new AgentRunDispatchResult(
                3003L,
                NOW.plus(Duration.ofMinutes(10))
        ));
        Instant createdAt = NOW.minus(Duration.ofMinutes(5));
        threads.rows.put(2001L, AgentThread.create(
                2001L,
                SCOPE,
                301L,
                401L,
                PrincipalType.SYS_USER,
                501L,
                AuthenticationMethod.BEARER,
                "thread-start",
                DIGEST_B,
                createdAt
        ));
        threads.rows.put(2001L, new AgentThread(
                2001L,
                SCOPE,
                301L,
                401L,
                PrincipalType.SYS_USER,
                501L,
                AuthenticationMethod.BEARER,
                "thread-start",
                DIGEST_B,
                2,
                createdAt,
                2L
        ));
        AgentRunSubmissionService service = service(
                threads,
                messages,
                runs,
                new RecordingPayloadCodec(),
                dispatcher,
                new RecordingTransactions(),
                new SequentialIdSupplier(3001L, 3002L)
        );

        SubmitAgentRunResult result = service.submit(command(2001L, "continue-kyc"));

        assertThat(result.threadId()).isEqualTo(2001L);
        assertThat(result.inputMessageId()).isEqualTo(3001L);
        assertThat(result.runId()).isEqualTo(3002L);
        assertThat(result.asyncJobId()).isEqualTo(3003L);
        assertThat(result.messageSequence()).isEqualTo(3);
        assertThat(result.threadCreated()).isFalse();
        assertThat(result.idempotentReplay()).isFalse();
        assertThat(threads.rows.get(2001L).lastMessageSequence()).isEqualTo(3);
        assertThat(threads.rows.get(2001L).versionNo()).isEqualTo(3L);
        assertThat(messages.rows().get(3001L).messageSequence()).isEqualTo(3);
        assertThat(runs.rows.get(3002L).threadId()).isEqualTo(2001L);
        assertThat(dispatcher.requests).hasSize(1);
    }

    @Test
    void submitReturnsExistingRunForIdempotentReplayWithoutDispatchingAgain() {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        RecordingDispatcher dispatcher = new RecordingDispatcher();
        Instant createdAt = NOW.minus(Duration.ofMinutes(1));
        AgentThread thread = new AgentThread(
                4001L,
                SCOPE,
                301L,
                401L,
                PrincipalType.SYS_USER,
                501L,
                AuthenticationMethod.BEARER,
                "thread-start",
                DIGEST_B,
                1,
                createdAt,
                1L
        );
        AgentMessage message = AgentMessage.create(
                4002L,
                SCOPE,
                4001L,
                null,
                1,
                io.saasforge.agent.core.thread.AgentMessageRole.USER,
                AgentDataClassification.CONFIDENTIAL,
                storedPayload(),
                new AgentPayloadDigest(DIGEST_A),
                "Need KYC assistance",
                NOW.plus(Duration.ofDays(7)),
                PrincipalType.SYS_USER,
                501L,
                createdAt
        );
        AgentRun run = AgentRun.queue(
                4003L,
                SCOPE,
                4001L,
                401L,
                4002L,
                4004L,
                "continue-kyc",
                DIGEST_B,
                identity("continue-kyc"),
                createdAt,
                NOW.plus(Duration.ofMinutes(10))
        );
        threads.rows.put(thread.id(), thread);
        messages.insert(message);
        runs.rows.put(run.id(), run);
        AgentRunSubmissionService service = service(
                threads,
                messages,
                runs,
                new RecordingPayloadCodec(),
                dispatcher,
                new RecordingTransactions(),
                new SequentialIdSupplier(9001L, 9002L, 9003L)
        );

        SubmitAgentRunResult result = service.submit(command(4001L, "continue-kyc"));

        assertThat(service.matchesRequest(SCOPE, run.id(), run.idempotencyKey(), run.requestHash())).isTrue();
        assertThat(service.matchesRequest(SCOPE, run.id(), "different", run.requestHash())).isFalse();
        assertThat(service.matchesRequest(SCOPE, run.id(), run.idempotencyKey(), DIGEST_A)).isFalse();
        assertThat(service.matchesRequest(new AgentRuntimeScope(11L, 23L),
                run.id(), run.idempotencyKey(), run.requestHash())).isFalse();

        assertThat(result).isEqualTo(new SubmitAgentRunResult(
                4001L,
                4002L,
                4003L,
                4004L,
                1,
                AgentRunStatus.QUEUED,
                false,
                true
        ));
        assertThat(messages.rows()).containsOnlyKeys(4002L);
        assertThat(runs.rows).containsOnlyKeys(4003L);
        assertThat(dispatcher.requests).isEmpty();
    }

    @Test
    void submitRejectsNewRunWhenThreadAlreadyHasActiveRun() {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        AgentThread thread = new AgentThread(
                5001L,
                SCOPE,
                301L,
                401L,
                PrincipalType.SYS_USER,
                501L,
                AuthenticationMethod.BEARER,
                "thread-start",
                DIGEST_B,
                1,
                NOW,
                1L
        );
        AgentRun active = AgentRun.queue(
                5003L,
                SCOPE,
                5001L,
                401L,
                5002L,
                5004L,
                "other-request",
                DIGEST_C,
                identity("other-request"),
                NOW,
                NOW.plus(Duration.ofMinutes(10))
        );
        threads.rows.put(thread.id(), thread);
        runs.rows.put(active.id(), active);
        AgentRunSubmissionService service = service(
                threads,
                messages,
                runs,
                new RecordingPayloadCodec(),
                new RecordingDispatcher(),
                new RecordingTransactions(),
                new SequentialIdSupplier(9001L, 9002L, 9003L)
        );

        assertThatThrownBy(() -> service.submit(command(5001L, "new-request")))
                .isInstanceOf(AgentThreadBusyException.class);
        assertThat(messages.rows()).isEmpty();
    }

    @Test
    void submitDoesNotDispatchWhenPersistenceFails() {
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryMessageRepository messages = new InMemoryMessageRepository();
        messages.failInsert();
        RecordingDispatcher dispatcher = new RecordingDispatcher();
        AgentRunSubmissionService service = service(
                threads,
                messages,
                new InMemoryRunRepository(),
                new RecordingPayloadCodec(),
                dispatcher,
                new RecordingTransactions(),
                new SequentialIdSupplier(6001L, 6002L, 6003L, 6004L)
        );

        assertThatThrownBy(() -> service.submit(command(null, "fail-message-insert")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("message insert failed");
        assertThat(dispatcher.requests).isEmpty();
    }

    private static AgentRunSubmissionService service(
            AgentThreadRepository threads,
            AgentMessageRepository messages,
            AgentRunRepository runs,
            AgentPayloadCodec payloadCodec,
            AgentRunDispatchPort dispatcher,
            TransactionOperations transactions,
            Supplier<Long> idSupplier) {
        return new AgentRunSubmissionService(
                threads,
                messages,
                runs,
                payloadCodec,
                dispatcher,
                transactions,
                idSupplier,
                Clock.fixed(NOW, ZoneOffset.UTC),
                mock(AgentSessionLeaseRepository.class),
                mock(AgentSkillReleaseRepository.class));
    }

    private static SubmitAgentRunCommand command(Long threadId, String idempotencyKey) {
        return command(threadId, idempotencyKey, PrincipalType.SYS_USER);
    }

    private static SubmitAgentRunCommand command(Long threadId, String idempotencyKey, PrincipalType principalType) {
        return new SubmitAgentRunCommand(
                SCOPE,
                threadId,
                301L,
                401L,
                principalType,
                501L,
                AuthenticationMethod.BEARER,
                701L,
                "platform",
                "Platform Console",
                8L,
                "trace-" + idempotencyKey,
                Map.of(),
                DIGEST_C,
                DIGEST_D,
                DIGEST_E,
                DIGEST_A,
                idempotencyKey,
                DIGEST_B,
                OBJECT_MAPPER.createObjectNode().put("message", "please help with kyc"),
                AgentDataClassification.CONFIDENTIAL,
                "Need KYC assistance",
                NOW.plus(Duration.ofDays(7)),
                NOW.plus(Duration.ofMinutes(10))
        );
    }

    private static AgentRunIdentitySnapshot identity(String idempotencyKey) {
        return new AgentRunIdentitySnapshot(
                SCOPE.sourceAppId(),
                "platform",
                "Platform Console",
                8L,
                SCOPE.tenantId(),
                PrincipalType.SYS_USER,
                501L,
                AuthenticationMethod.BEARER,
                701L,
                "trace-" + idempotencyKey,
                DIGEST_C,
                DIGEST_D,
                DIGEST_E,
                DIGEST_A
        );
    }

    private static AgentStoredPayload storedPayload() {
        return new AgentStoredPayload("{}", DIGEST_A);
    }

    private static final class RecordingTransactions implements TransactionOperations {

        private boolean inside;
        private int committed;

        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            inside = true;
            try {
                T result = action.doInTransaction(new SimpleTransactionStatus());
                committed++;
                return result;
            } finally {
                inside = false;
            }
        }
    }

    private static final class SequentialIdSupplier implements Supplier<Long> {

        private final Queue<Long> values = new ArrayDeque<>();

        private SequentialIdSupplier(Long... values) {
            this.values.addAll(List.of(values));
        }

        @Override
        public Long get() {
            return values.remove();
        }
    }

    private static final class RecordingPayloadCodec implements AgentPayloadCodec {

        private final List<AgentPayloadContext> contexts = new ArrayList<>();

        @Override
        public AgentStoredPayload encode(AgentPayloadContext context, JsonNode plaintext) {
            contexts.add(context);
            return storedPayload();
        }

        @Override
        public AgentPayloadDigest fingerprint(AgentPayloadContext context, JsonNode plaintext) {
            return new AgentPayloadDigest(DIGEST_A);
        }

        @Override
        public JsonNode decode(AgentPayloadContext context, AgentStoredPayload storedPayload) {
            throw new UnsupportedOperationException("not needed by submission tests");
        }
    }

    private static final class RecordingDispatcher implements AgentRunDispatchPort {

        private final List<AgentRunDispatchRequest> requests = new ArrayList<>();
        private final List<Boolean> calledInTransaction = new ArrayList<>();
        private final RecordingTransactions transactions;
        private final AgentRunDispatchResult result;

        private RecordingDispatcher() {
            this(null, new AgentRunDispatchResult(9999L, NOW.plus(Duration.ofMinutes(10))));
        }

        private RecordingDispatcher(AgentRunDispatchResult result) {
            this(null, result);
        }

        private RecordingDispatcher(RecordingTransactions transactions, AgentRunDispatchResult result) {
            this.transactions = transactions;
            this.result = result;
        }

        @Override
        public AgentRunDispatchResult dispatch(AgentRunDispatchRequest request) {
            requests.add(request);
            if (transactions != null) {
                calledInTransaction.add(transactions.inside);
            }
            return result;
        }
    }

    private static final class InMemoryThreadRepository implements AgentThreadRepository {

        private final Map<Long, AgentThread> rows = new HashMap<>();

        @Override
        public AgentThread insert(AgentThread thread) {
            rows.put(thread.id(), thread);
            return thread;
        }

        @Override
        public Optional<AgentThread> findById(AgentRuntimeScope scope, Long threadId) {
            return Optional.ofNullable(rows.get(threadId))
                    .filter(thread -> thread.scope().equals(scope));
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
            AgentThread current = findById(scope, threadId).orElseThrow();
            if (current.versionNo() != expectedVersionNo || current.lastMessageSequence() != expectedLastSequence) {
                return Optional.empty();
            }
            AgentMessageSequenceAllocation allocation = current.allocateNextMessageSequence(expectedVersionNo);
            rows.put(threadId, new AgentThread(
                    current.id(),
                    current.scope(),
                    current.agentDefinitionId(),
                    current.agentReleaseId(),
                    current.creatorPrincipalType(),
                    current.creatorPrincipalId(),
                    current.authenticationMethod(),
                    current.idempotencyKey(),
                    current.requestHash(),
                    allocation.messageSequence(),
                    current.createdAt(),
                    allocation.threadVersionNo()
            ));
            return Optional.of(allocation);
        }

        @Override
        public java.util.List<io.saasforge.agent.core.thread.AgentThread> listByCreator(io.saasforge.agent.core.scope.AgentRuntimeScope scope, io.saasforge.security.PrincipalType creatorType,
                    Long creatorId, long beforeIdExclusive, int limit) {
                throw new UnsupportedOperationException("agent thread listing is not supported by this adapter");
            }

        @Override
        public java.util.Optional<Long> findLatestRunId(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long threadId) {
                throw new UnsupportedOperationException("agent latest run query is not supported by this adapter");
            }
    }

    private static final class InMemoryRunRepository implements AgentRunRepository {

        private final Map<Long, AgentRun> rows = new HashMap<>();

        @Override
        public void insert(AgentRun run) {
            rows.put(run.id(), run);
        }

        @Override
        public Optional<AgentRuntimeScope> findScopeByTenantAndId(Long tenantId, Long runId) {
            return Optional.ofNullable(rows.get(runId))
                    .map(AgentRun::scope)
                    .filter(scope -> Objects.equals(scope.tenantId(), tenantId));
        }

        @Override
        public List<AgentRunWakeCandidate> listApprovalResumeCandidates(long afterRunIdExclusive, int limit) {
            return List.of();
        }

        @Override
        public List<AgentRunDeliveryCandidate> listDeliveryReconciliationCandidates(
                long afterRunIdExclusive,
                int limit
        ) {
            return List.of();
        }

        @Override
        public Optional<AgentRun> findByThreadAndIdempotencyKey(
                AgentRuntimeScope scope,
                Long threadId,
                String idempotencyKey
        ) {
            return rows.values().stream()
                    .filter(run -> run.scope().equals(scope))
                    .filter(run -> run.threadId().equals(threadId))
                    .filter(run -> run.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public Optional<AgentRun> findById(AgentRuntimeScope scope, Long runId) {
            return Optional.ofNullable(rows.get(runId))
                    .filter(run -> run.scope().equals(scope));
        }

        @Override
        public Optional<AgentRun> findByIdForUpdate(AgentRuntimeScope scope, Long runId) {
            return findById(scope, runId);
        }

        @Override
        public Optional<AgentRun> findActiveByThreadId(AgentRuntimeScope scope, Long threadId) {
            return rows.values().stream()
                    .filter(run -> run.scope().equals(scope))
                    .filter(run -> run.threadId().equals(threadId))
                    .filter(run -> !terminal(run.status()))
                    .findFirst();
        }

        @Override
        public List<Summary> listSummaries(AgentRuntimeScope scope, AgentRunPageQuery query) {
            return rows.values().stream()
                    .filter(run -> run.scope().equals(scope))
                    .map(Summary::from)
                    .toList();
        }

        @Override
        public boolean updateIfVersionMatches(AgentRun next, long expectedVersionNo) {
            AgentRun current = rows.get(next.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            rows.put(next.id(), next);
            return true;
        }

        private static boolean terminal(AgentRunStatus status) {
            return status == AgentRunStatus.CANCELLED
                    || status == AgentRunStatus.SUCCEEDED
                    || status == AgentRunStatus.FAILED
                    || status == AgentRunStatus.EXPIRED;
        }

        @Override
        public boolean approvalResumeReady(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long runId) {
                throw new UnsupportedOperationException("AGENT_APPROVAL_WAKE_QUERY_UNAVAILABLE");
            }

        @Override
        public boolean existsByRelease(io.saasforge.metadata.MetadataOwner releaseScope, Long releaseId) {
                return false;
            }
    }
}
