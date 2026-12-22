package io.saasforge.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec;
import io.saasforge.agent.adapter.payload.JsonAgentPayloadCodec;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.security.PrincipalType;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.Version;
import io.agentscope.core.state.AgentState;

import org.junit.jupiter.api.Test;

import java.util.List;
import tools.jackson.databind.json.JsonMapper;

class AgentScopeStateCodecTest {

    @Test
    void sdkStateRoundTripStoresDirectJson() {
        AgentScopeStateCodec codec = codec();
        AgentSessionKey key = key(11L, 21L, 31L, 41L, 51L);
        AgentState state =
                AgentState.builder()
                        .userId(key.userKey())
                        .sessionId(key.sessionKey())
                        .context(
                                List.of(
                                        Msg.builder()
                                                .role(MsgRole.USER)
                                                .content(
                                                        TextBlock.builder()
                                                                .text("private-context-marker")
                                                                .build())
                                                .build()))
                        .build();
        AgentStoredPayload payload = codec.encodeState(key, 101L, "agent_state", state);
        assertThat(payload.payload()).contains("private-context-marker");
        assertThat(payload.payload()).contains("\"sdkVersion\":\"" + Version.VERSION + "\"");
        assertThat(payload.digest()).hasSize(64);
        assertThat(
                        codec.decodeState(key, 101L, "agent_state", payload, AgentState.class)
                                .getContext()
                                .getFirst()
                                .getTextContent())
                .isEqualTo("private-context-marker");

    }

    @Test
    void digestMismatchCannotBeReadAsAnEmptyConversation() {
        AgentScopeStateCodec codec = codec();
        AgentSessionKey key = key(11L, 21L, 31L, 41L, 51L);
        AgentStoredPayload saved =
                codec.encodeState(key, 101L, "agent_state", AgentState.builder().build());
        AgentStoredPayload corrupt = new AgentStoredPayload(
                saved.payload().replace("\"sdkVersion\":\"" + Version.VERSION + "\"", "\"sdkVersion\":\"tampered\""),
                saved.digest());
        assertThatThrownBy(
                        () ->
                                codec.decodeState(
                                        key, 101L, "agent_state", corrupt, AgentState.class))
                .isInstanceOf(AgentPayloadException.class);
    }

    @Test
    void readsPreviousSdkStateWithCurrentCodecButRejectsUnknownVersion() {
        var json = new JsonMapper();
        var payloads = new JsonAgentPayloadCodec(json, 1024 * 1024);
        var codec = new AgentScopeStateCodec(payloads);
        var key = key(11L, 21L, 31L, 41L, 51L);
        var context = new AgentPayloadContext(key.scope(), "agent_scope_session_state", 101L,
                key.userKey() + ":" + key.sessionKey() + ":agent_state");
        var envelope = json.createObjectNode()
                .put("sdkVersion", "2.0.3").put("codecVersion", 1).put("kind", "state");
        envelope.set("value", json.readTree("""
                {"session_id":"41:51","context":[{"role":"USER","id":"old-message",
                 "content":[{"type":"text","text":"existing conversation"}]}]}
                """));
        assertThat(codec.decodeState(key, 101L, "agent_state", payloads.encode(context, envelope),
                AgentState.class).getContext().getFirst().getTextContent())
                .isEqualTo("existing conversation");

        envelope.put("sdkVersion", "unknown");
        assertThatThrownBy(() -> codec.decodeState(key, 101L, "agent_state",
                payloads.encode(context, envelope), AgentState.class))
                .hasMessage("AGENT_SCOPE_STATE_FORMAT_UNSUPPORTED");
    }

    private static AgentSessionKey key(
            Long app, Long tenant, Long principal, Long thread, Long release) {
        return new AgentSessionKey(
                new AgentRuntimeScope(tenant, app),
                PrincipalType.SYS_USER,
                principal,
                thread,
                release);
    }

    private static AgentScopeStateCodec codec() {
        return new AgentScopeStateCodec(new JsonAgentPayloadCodec(new tools.jackson.databind.json.JsonMapper(), 1024 * 1024));
    }
}
