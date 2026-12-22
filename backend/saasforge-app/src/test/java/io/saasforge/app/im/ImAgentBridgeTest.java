package io.saasforge.app.im;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.runtime.AgentRunCancellationService;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunResult;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.app.im.agent.ImAgentBridge;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImSubmissionGuard;
import io.saasforge.im.core.ImAgentState;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.security.PrincipalType;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

class ImAgentBridgeTest {
    private final Instant now = Instant.parse("2026-09-08T09:00:00Z");
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final AgentRuntimeScope scope = new AgentRuntimeScope(101L, 201L);
    private final AgentRunRepository runs = mock(AgentRunRepository.class);
    private final AgentRunResultRepository results = mock(AgentRunResultRepository.class);
    private final AgentMessageRepository messages = mock(AgentMessageRepository.class);
    private final AgentPayloadCodec payloads =
            mock(AgentPayloadCodec.class);
    private final ImAgentBridge bridge =
            new ImAgentBridge(
                    mock(ImIdentityPort.class),
                    new ImApplicationPolicy(new ImScope(101L, 201L)::equals),
                    mock(ImSubmissionGuard.class),
                    new TransactionTemplate(),
                    mock(AgentThreadService.class),
                    mock(AgentRunSubmissionService.class),
                    mock(AgentRunCancellationService.class),
                    mock(AgentThreadRepository.class),
                    runs,
                    results,
                    messages,
                    mock(ImMessageRepository.class),
                    payloads,
                    mock(ImAccess.class),
                    (s, run) -> null,
                    Clock.fixed(now, ZoneOffset.UTC));

    @Test
    void usesExactCanonicalAcceptedMessageAndNeverDependsOnRequesterSessionOrRecentHistory() {
        var run =
                AgentRun.queue(
                                701L,
                                scope,
                                601L,
                                501L,
                                602L,
                                801L,
                                "im:901",
                                "a".repeat(64),
                                new AgentRunIdentitySnapshotFactory()
                                        .snapshot(
                                                ImIdentityAdapterTest.context(
                                                        101L, 201L, 301L, 401L)),
                                now,
                                now.plusSeconds(60))
                        .start(301L, now)
                        .succeed(301L, now);
        var digest = new AgentPayloadDigest("b".repeat(64));
        var content = json.createObjectNode().put("text", "canonical answer");
        var accepted =
                new AgentRunResult(
                        702L,
                        scope,
                        701L,
                        603L,
                        705L,
                        706L,
                        1,
                        "turn-701",
                        io.saasforge.agent.core.crypto.AgentCanonicalJson.sha256Hex(content),
                        now,
                        PrincipalType.SYSTEM,
                        null,
                        801L);
        var stored =
                new AgentStoredPayload("{}", "b".repeat(64));
        var output =
                AgentMessage.create(
                        603L,
                        scope,
                        601L,
                        701L,
                        1200,
                        AgentMessageRole.ASSISTANT,
                        AgentDataClassification.INTERNAL,
                        stored,
                        digest,
                        "ASSISTANT_MESSAGE",
                        now.plusSeconds(3600),
                        PrincipalType.SYS_USER,
                        301L,
                        now);
        when(runs.findById(scope, 701L)).thenReturn(Optional.of(run));
        when(results.findByRunId(scope, 701L)).thenReturn(Optional.of(accepted));
        when(messages.findById(scope, 603L)).thenReturn(Optional.of(output));
        when(payloads.decode(any(), any())).thenReturn(content);
        var result = bridge.status(new ImScope(101L, 201L), 701L);
        assertThat(result.state()).isEqualTo(ImAgentState.SUCCEEDED);
        assertThat(result.resultKey()).isEqualTo("agent-message:603");
        assertThat(result.output().parts().getFirst().text()).isEqualTo("canonical answer");
        when(payloads.decode(any(), any())).thenReturn(json.getNodeFactory().textNode("tampered"));
        assertThat(bridge.status(new ImScope(101L, 201L), 701L).failureCode())
                .isEqualTo("IM_AGENT_RESULT_UNAVAILABLE");
        when(payloads.decode(any(), any())).thenReturn(content);
        when(messages.findById(scope, 603L)).thenReturn(Optional.empty());
        assertThat(bridge.status(new ImScope(101L, 201L), 701L).failureCode())
                .isEqualTo("IM_AGENT_RESULT_UNAVAILABLE");
    }
}
