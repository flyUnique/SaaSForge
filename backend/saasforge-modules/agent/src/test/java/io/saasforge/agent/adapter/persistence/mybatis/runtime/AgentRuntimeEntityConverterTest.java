package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;

class AgentRuntimeEntityConverterTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(990101L, 1L);
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final AgentRuntimeEntityConverter converter = new AgentRuntimeEntityConverter();

    @Test
    void runtimeEntitiesUseAssignedIdsAndExplicitRuntimeScopeColumns() {
        List<Class<?>> entityTypes =
                List.of(
                        AgentThreadEntity.class,
                        AgentMessageEntity.class,
                        AgentRunEntity.class,
                        AgentRunStepEntity.class,
                        AgentToolCallEntity.class,
                        AgentRunEventEntity.class);

        for (Class<?> entityType : entityTypes) {
            TableId tableId = field(entityType, "id").getAnnotation(TableId.class);
            assertThat(tableId).as("%s.id TableId", entityType.getSimpleName()).isNotNull();
            assertThat(tableId.type())
                    .as("%s id strategy", entityType.getSimpleName())
                    .isEqualTo(IdType.ASSIGN_ID);
            assertThat(field(entityType, "tenantId").getAnnotation(TableField.class).value())
                    .isEqualTo("tenant_id");
            assertThat(field(entityType, "sourceAppId").getAnnotation(TableField.class).value())
                    .isEqualTo("source_app_id");
        }
    }

    @Test
    void converterRoundTripsRuntimeFactsWithoutLosingScopeIdentityOrStoredEnvelopeMetadata() {
        AgentThread thread =
                AgentThread.create(
                        101001L,
                        SCOPE,
                        102001L,
                        103001L,
                        PrincipalType.SYS_USER,
                        9001L,
                        AuthenticationMethod.BEARER,
                        "thread-idem",
                        hex("11"),
                        NOW);
        AgentMessage message =
                AgentMessage.create(
                        104001L,
                        SCOPE,
                        thread.id(),
                        null,
                        1,
                        AgentMessageRole.USER,
                        AgentDataClassification.CONFIDENTIAL,
                        storedPayload("aa"),
                        digest("aa"),
                        "safe user prompt",
                        NOW.plusSeconds(600),
                        PrincipalType.SYS_USER,
                        9001L,
                        NOW.plusSeconds(1));
        AgentRun run =
                AgentRun.rehydrate(
                        105001L,
                        SCOPE,
                        thread.id(),
                        thread.agentReleaseId(),
                        message.id(),
                        106001L,
                        "run-idem",
                        hex("12"),
                        AgentRunStatus.SUCCEEDED,
                        snapshot(),
                        NOW.plusSeconds(2),
                        NOW.plusSeconds(600),
                        NOW.plusSeconds(3),
                        NOW.plusSeconds(20),
                        9002L,
                        "AGENT_RUN_SUCCEEDED",
                        7L,
                        3L);
        AgentRunStep step =
                AgentRunStep.pending(
                                108001L,
                                SCOPE,
                                run.id(),
                                1,
                                AgentRunStepType.TOOL,
                                "tool-step",
                                NOW.plusSeconds(4))
                        .start(NOW.plusSeconds(5))
                        .fail("TOOL_FAILED", NOW.plusSeconds(6));
        AgentToolCall toolCall =
                AgentToolCall.propose(
                                109001L,
                                SCOPE,
                                run.id(),
                                step.id(),
                                110001L,
                                AgentCapabilityRef.of("file.parse", 2),
                                storedPayload("bb"),
                                digest("bb"),
                                NOW.plusSeconds(700),
                                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                                AgentApprovalMode.SINGLE,
                                "tool-idem",
                                NOW.plusSeconds(7))
                        .waitForApproval(111001L, NOW.plusSeconds(8))
                        .approve(NOW.plusSeconds(9))
                        .startExecution("receipt-1", NOW.plusSeconds(10))
                        .succeed(
                                storedPayload("cc"),
                                digest("cc"),
                                NOW.plusSeconds(800),
                                NOW.plusSeconds(11));
        AgentRunEvent event =
                new AgentRunEvent(
                        112001L,
                        SCOPE,
                        run.id(),
                        7L,
                        "RUN_SUCCEEDED",
                        OBJECT_MAPPER.createObjectNode().put("safe", true),
                        NOW.plusSeconds(13));

        assertThat(converter.toThread(converter.toThreadEntity(thread))).isEqualTo(thread);
        assertThat(
                        converter
                                .toMessage(converter.toMessageEntity(message))
                                .storedContent()
                                .digest())
                .isEqualTo(hex("aa"));
        assertThat(converter.toRun(converter.toRunEntity(run)).terminalReasonCode())
                .isEqualTo("AGENT_RUN_SUCCEEDED");
        assertThat(converter.toRunStep(converter.toRunStepEntity(step)).status())
                .isEqualTo(AgentRunStepStatus.FAILED);
        assertThat(converter.toToolCall(converter.toToolCallEntity(toolCall)).status())
                .isEqualTo(AgentToolCallStatus.SUCCEEDED);
        assertThat(converter.toToolCall(converter.toToolCallEntity(toolCall)).minimumApprovalMode())
                .isEqualTo(AgentApprovalMode.SINGLE);
        assertThat(
                        converter
                                .toToolCall(converter.toToolCallEntity(toolCall))
                                .argumentsRetentionExpiresAt())
                .isEqualTo(NOW.plusSeconds(700));
        assertThat(
                        converter
                                .toToolCall(converter.toToolCallEntity(toolCall))
                                .resultRetentionExpiresAt())
                .isEqualTo(NOW.plusSeconds(800));
        assertThat(converter.toRunEvent(converter.toRunEventEntity(event)).safePayload())
                .isEqualTo(event.safePayload());
    }

    private static AgentRunIdentitySnapshot snapshot() {
        return new AgentRunIdentitySnapshot(
                SCOPE.sourceAppId(),
                "platform",
                "Platform Console",
                1L,
                SCOPE.tenantId(),
                PrincipalType.SYS_USER,
                9001L,
                AuthenticationMethod.BEARER,
                8001L,
                "trace-1",
                hex("01"),
                hex("02"),
                hex("03"),
                hex("04"));
    }

    private static AgentStoredPayload storedPayload(String prefix) {
        return new AgentStoredPayload("{}", hex(prefix));
    }

    private static AgentPayloadDigest digest(String prefix) {
        return new AgentPayloadDigest(hex(prefix));
    }

    private static String hex(String prefix) {
        return prefix + "0".repeat(64 - prefix.length());
    }

    private static Field field(Class<?> type, String name) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException ex) {
            throw new AssertionError("missing field " + type.getSimpleName() + "." + name, ex);
        }
    }
}
