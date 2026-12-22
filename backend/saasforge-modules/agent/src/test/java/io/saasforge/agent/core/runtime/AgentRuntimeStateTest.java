package io.saasforge.agent.core.runtime;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentThreadBusyException;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentRuntimeStateTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(202L, 101L);
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");

    @Test
    void stateVocabulariesAreExactForRuntime() {
        assertThat(Arrays.stream(AgentRunStatus.values()).map(Enum::name))
                .containsExactly("QUEUED", "RUNNING", "WAITING_APPROVAL", "CANCEL_REQUESTED", "CANCELLED", "SUCCEEDED", "FAILED", "EXPIRED");
        assertThat(Arrays.stream(AgentRunStepType.values()).map(Enum::name))
                .containsExactly("CONTEXT", "MODEL", "TOOL");
        assertThat(Arrays.stream(AgentRunStepStatus.values()).map(Enum::name))
                .containsExactly("PENDING", "RUNNING", "WAITING", "SUCCEEDED", "FAILED", "CANCELLED");
        assertThat(Arrays.stream(AgentToolCallStatus.values()).map(Enum::name))
                .containsExactly("PROPOSED", "WAITING_APPROVAL", "APPROVED", "EXECUTING", "SUCCEEDED", "FAILED", "UNKNOWN", "REJECTED", "EXPIRED", "CANCELLED");
        assertThat(Arrays.stream(AgentMessageRole.values()).map(Enum::name))
                .containsExactly("USER", "ASSISTANT");
    }

    @Test
    void identitySnapshotContainsOnlyStableIdentifiersAndMustMatchRunScope() {
        AgentRunIdentitySnapshot snapshot = snapshot();

        assertThat(snapshot.sourceAppId()).isEqualTo(SCOPE.sourceAppId());
        assertThat(snapshot.tenantId()).isEqualTo(SCOPE.tenantId());
        snapshot.validateScope(SCOPE);

        assertThatThrownBy(() -> snapshot.validateScope(new AgentRuntimeScope(202L, 102L)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("scope");
        assertThatThrownBy(() -> new AgentRunIdentitySnapshot(
                101L,
                "platform",
                "Platform Console",
                1L,
                202L,
                PrincipalType.SYS_USER,
                9_001L,
                AuthenticationMethod.BEARER,
                8_001L,
                "trace-1",
                "not-a-hex-digest",
                hexDigest("02"),
                hexDigest("03"),
                hexDigest("04")
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("roleDigest");
    }

    @Test
    void runDeadlineAndTerminalStateAreImmutable() {
        AgentRun queued = queuedRun();
        AgentRun running = queued.start(9_002L, NOW.plusSeconds(1));
        AgentRun waiting = running.waitForApproval(NOW.plusSeconds(2));
        AgentRun resumed = waiting.resumeAfterApproval(NOW.plusSeconds(3));
        AgentRun succeeded = resumed.succeed(9_003L, NOW.plusSeconds(4));

        assertThat(succeeded.status()).isEqualTo(AgentRunStatus.SUCCEEDED);
        assertThat(succeeded.deadlineAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(succeeded.versionNo()).isEqualTo(4L);
        assertThatThrownBy(() -> succeeded.waitForApproval(NOW.plusSeconds(5)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> {
            throw AgentThreadBusyException.forThread(1_001L);
        })
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_THREAD_BUSY");
    }

    @Test
    void runEventSequenceMustAdvanceMonotonicallyWhenPersistingEvents() {
        AgentRun queued = queuedRun();

        AgentRun running = queued.start(9_002L, NOW.plusSeconds(1)).withLastEventSequence(1L);
        AgentRun succeeded = running.succeed(9_003L, NOW.plusSeconds(2)).withLastEventSequence(2L);

        assertThat(running.lastEventSequence()).isEqualTo(1L);
        assertThat(succeeded.lastEventSequence()).isEqualTo(2L);
        assertThatThrownBy(() -> running.withLastEventSequence(1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("eventSequence");
        assertThatThrownBy(() -> running.withLastEventSequence(0L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("eventSequence");
    }

    @Test
    void threadPinsReleaseAndAllocatesMonotonicMessageSequence() {
        AgentThread thread = AgentThread.create(
                1_001L,
                SCOPE,
                501L,
                601L,
                PrincipalType.SYS_USER,
                9_001L,
                AuthenticationMethod.BEARER,
                "thread-idem-1",
                "thread-request-hash-1",
                NOW
        );

        assertThat(thread.agentReleaseId()).isEqualTo(601L);
        assertThat(thread.allocateNextMessageSequence(0L).messageSequence()).isEqualTo(1);
        assertThat(thread.allocateNextMessageSequence(0L).threadVersionNo()).isEqualTo(1L);
        assertThatThrownBy(() -> thread.allocateNextMessageSequence(9L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("version");
    }

    @Test
    void messageRetentionTombstoneClearsEnvelopeButPreservesDigestAndRelations() {
        AgentMessage message = AgentMessage.create(
                2_001L,
                SCOPE,
                1_001L,
                3_001L,
                1,
                AgentMessageRole.USER,
                AgentDataClassification.INTERNAL,
                storedPayload(),
                digest("11"),
                "safe user request",
                NOW.plusSeconds(60),
                PrincipalType.SYS_USER,
                9_001L,
                NOW
        );

        AgentMessage redacted = message.redactStoredContent(NOW.plusSeconds(61));
        AgentMessage redactedAgain = redacted.redactStoredContent(NOW.plusSeconds(70));

        assertThat(redacted.storedContent().isRedacted()).isTrue();
        assertThat(redacted.contentFingerprint()).isEqualTo(message.contentFingerprint());
        assertThat(redacted.threadId()).isEqualTo(message.threadId());
        assertThat(redacted.runId()).isEqualTo(message.runId());
        assertThat(redacted.redactedAt()).isEqualTo(NOW.plusSeconds(61));
        assertThat(redactedAgain.redactedAt()).isEqualTo(redacted.redactedAt());
    }

    @Test
    void stepAndToolCallTerminalStatesCannotBeRevived() {
        AgentRunStep step = AgentRunStep.pending(4_001L, SCOPE, 3_001L, 1, AgentRunStepType.TOOL, "tool-step-1", NOW)
                .start(NOW.plusSeconds(1))
                .succeed(NOW.plusSeconds(2));

        assertThatThrownBy(() -> step.cancel(NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);

        AgentToolCall proposed = AgentToolCall.propose(
                5_001L,
                SCOPE,
                3_001L,
                4_001L,
                701L,
                AgentCapabilityRef.of("file.parse", 2),
                storedPayload(),
                digest("aa"),
                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                AgentApprovalMode.SINGLE,
                "parse-file-1",
                NOW
        );

        AgentToolCall unknown = proposed.waitForApproval(6_001L, NOW.plusSeconds(1))
                .approve(NOW.plusSeconds(2))
                .startExecution("sandbox-receipt-1", NOW.plusSeconds(3))
                .markUnknown("AGENT_TOOL_OUTCOME_UNKNOWN", digest("33"), NOW.plusSeconds(4));

        assertThat(unknown.status()).isEqualTo(AgentToolCallStatus.UNKNOWN);
        assertThat(unknown.executionReceipt()).isEqualTo("sandbox-receipt-1");
        assertThat(unknown.attemptOutputFingerprint()).isEqualTo(digest("33"));
        assertThatThrownBy(() -> unknown.succeed(storedPayload(), digest("44"), NOW.plusSeconds(5)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void pendingStepCanFinishAtomicallyWithStartedAtFilled() {
        AgentRunStep succeeded = AgentRunStep.pending(
                        4_002L,
                        SCOPE,
                        3_001L,
                        2,
                        AgentRunStepType.TOOL,
                        "tool-step-2",
                        NOW
                )
                .succeed(NOW.plusSeconds(1));
        AgentRunStep failed = AgentRunStep.pending(
                        4_003L,
                        SCOPE,
                        3_001L,
                        3,
                        AgentRunStepType.TOOL,
                        "tool-step-3",
                        NOW
                )
                .fail("AGENT_TOOL_REJECTED", NOW.plusSeconds(2));
        AgentRunStep cancelled = AgentRunStep.pending(
                        4_004L,
                        SCOPE,
                        3_001L,
                        4,
                        AgentRunStepType.TOOL,
                        "tool-step-4",
                        NOW
                )
                .cancel(NOW.plusSeconds(3));

        assertThat(succeeded.startedAt()).isEqualTo(succeeded.terminalAt());
        assertThat(failed.startedAt()).isEqualTo(failed.terminalAt());
        assertThat(cancelled.startedAt()).isEqualTo(cancelled.terminalAt());
    }

    @Test
    void stepLifecycleMustMatchPersistenceTimestampContract() {
        AgentRunStep pending = AgentRunStep.pending(
                4_005L,
                SCOPE,
                3_001L,
                5,
                AgentRunStepType.TOOL,
                "tool-step-5",
                NOW
        );
        AgentRunStep waiting = pending.start(NOW.plusSeconds(1)).waitForExternal(NOW.plusSeconds(2));
        AgentRunStep resumed = waiting.resumeFromExternal(NOW.plusSeconds(3));

        assertThat(resumed.status()).isEqualTo(AgentRunStepStatus.PENDING);
        assertThat(resumed.startedAt()).isNull();
        assertThat(resumed.terminalAt()).isNull();
        assertThat(resumed.terminalReasonCode()).isNull();

        assertThatThrownBy(() -> AgentRunStep.rehydrate(
                4_006L,
                SCOPE,
                3_001L,
                6,
                AgentRunStepType.TOOL,
                AgentRunStepStatus.PENDING,
                "tool-step-6",
                NOW,
                NOW.plusSeconds(1),
                null,
                null,
                0L
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("pending step");
        assertThatThrownBy(() -> AgentRunStep.rehydrate(
                4_007L,
                SCOPE,
                3_001L,
                7,
                AgentRunStepType.TOOL,
                AgentRunStepStatus.RUNNING,
                "tool-step-7",
                NOW,
                null,
                null,
                null,
                0L
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("active step");
    }

    private static AgentRun queuedRun() {
        return AgentRun.queue(
                3_001L,
                SCOPE,
                1_001L,
                601L,
                2_001L,
                7_001L,
                "run-idem-1",
                "run-request-hash-1",
                snapshot(),
                NOW,
                NOW.plusSeconds(300)
        );
    }

    private static AgentRunIdentitySnapshot snapshot() {
        return new AgentRunIdentitySnapshot(
                101L,
                "platform",
                "Platform Console",
                1L,
                202L,
                PrincipalType.SYS_USER,
                9_001L,
                AuthenticationMethod.BEARER,
                8_001L,
                "trace-1",
                hexDigest("01"),
                hexDigest("02"),
                hexDigest("03"),
                hexDigest("04")
        );
    }

    private static AgentStoredPayload storedPayload() {
        return new AgentStoredPayload("{}", hexDigest("aa"));
    }

    private static AgentPayloadDigest digest(String prefix) {
        return new AgentPayloadDigest(hexDigest(prefix));
    }

    private static String hexDigest(String prefix) {
        return prefix + "0".repeat(64 - prefix.length());
    }
}
