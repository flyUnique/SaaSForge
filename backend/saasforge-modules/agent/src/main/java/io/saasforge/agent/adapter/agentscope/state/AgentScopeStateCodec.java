package io.saasforge.agent.adapter.agentscope.state;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.port.payload.AgentPayloadCodec;

import io.agentscope.core.Version;
import io.agentscope.core.state.State;
import io.agentscope.core.util.JsonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The only serialization boundary for SDK types. Stored class names are never instantiated. */
public final class AgentScopeStateCodec {
    public static final int MAX_STATE_BYTES = 1024 * 1024;
    static final int CODEC_VERSION = 1;
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final AgentPayloadCodec payloadCodec;

    public AgentScopeStateCodec(AgentPayloadCodec payloadCodec) {
        Objects.requireNonNull(payloadCodec, "payloadCodec");
        this.payloadCodec =
                payloadCodec instanceof io.saasforge.agent.adapter.payload.JsonAgentPayloadCodec canonical
                        ? canonical.withPayloadLimit(MAX_STATE_BYTES)
                        : payloadCodec;
    }

    public AgentStoredPayload encodeState(
            AgentSessionKey key, Long sessionId, String stateKey, State state) {
        return encode(
                context(key, sessionId, stateKey),
                "state",
                sdkTree(Objects.requireNonNull(state, "state")));
    }

    public <T extends State> T decodeState(
            AgentSessionKey key,
            Long sessionId,
            String stateKey,
            AgentStoredPayload payload,
            Class<T> type) {
        return decodeSdk(decode(context(key, sessionId, stateKey), payload, "state"), type);
    }

    public AgentStoredPayload encodeList(
            AgentSessionKey key, Long sessionId, String stateKey, List<? extends State> states) {
        return encode(context(key, sessionId, stateKey), "list", sdkTree(List.copyOf(states)));
    }

    public <T extends State> List<T> decodeList(
            AgentSessionKey key,
            Long sessionId,
            String stateKey,
            AgentStoredPayload payload,
            Class<T> type) {
        JsonNode values = decode(context(key, sessionId, stateKey), payload, "list");
        if (!values.isArray()) throw unsupported();
        List<T> result = new ArrayList<>();
        for (JsonNode value : values) result.add(decodeSdk(value, type));
        return List.copyOf(result);
    }

    public AgentStoredPayload encodeWorkspace(
            AgentSessionKey key,
            Long sessionId,
            String namespace,
            String path,
            Map<String, Object> value) {
        return encode(
                workspaceContext(key, sessionId, namespace, path),
                "workspace",
                json.valueToTree(value));
    }

    public Map<String, Object> decodeWorkspace(
            AgentSessionKey key,
            Long sessionId,
            String namespace,
            String path,
            AgentStoredPayload payload) {
        JsonNode value =
                decode(workspaceContext(key, sessionId, namespace, path), payload, "workspace");
        if (!value.isObject()) throw unsupported();
        return json.convertValue(value, new TypeReference<Map<String, Object>>() {});
    }

    private static <T extends State> T decodeSdk(JsonNode value, Class<T> type) {
        Objects.requireNonNull(type, "type");
        try {
            return JsonUtils.getJsonCodec().fromJson(value.toString(), type);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("AGENT_SCOPE_STATE_DECODE_FAILED");
        }
    }

    private JsonNode sdkTree(Object value) {
        try {
            return json.readTree(JsonUtils.getJsonCodec().toJson(value));
        } catch (JacksonException ex) {
            throw new IllegalStateException("AGENT_SCOPE_STATE_ENCODE_FAILED");
        }
    }

    private AgentStoredPayload encode(
            AgentPayloadContext context, String kind, JsonNode value) {
        ObjectNode envelope = json.createObjectNode();
        envelope.put("sdkVersion", Version.VERSION)
                .put("codecVersion", CODEC_VERSION)
                .put("kind", kind)
                .set("value", value);
        return payloadCodec.encode(context, envelope);
    }

    private JsonNode decode(
            AgentPayloadContext context, AgentStoredPayload payload, String kind) {
        JsonNode envelope = payloadCodec.decode(context, payload);
        if (!supportsSdkVersion(envelope.path("sdkVersion").asText())
                || envelope.path("codecVersion").asInt(-1) != CODEC_VERSION
                || !kind.equals(envelope.path("kind").asText())
                || !envelope.hasNonNull("value")) throw unsupported();
        return envelope.get("value");
    }

    static boolean supportsSdkVersion(String version) {
        // The 2.0.3 persisted JSON schema is readable by 2.0.5.
        return "2.0.3".equals(version) || Version.VERSION.equals(version);
    }

    private static IllegalStateException unsupported() {
        return new IllegalStateException("AGENT_SCOPE_STATE_FORMAT_UNSUPPORTED");
    }

    public static String requireStateKey(String stateKey) {
        if (stateKey == null || !stateKey.matches("[A-Za-z0-9_.:-]{1,128}"))
            throw new IllegalArgumentException("AGENT_SCOPE_STATE_KEY_INVALID");
        return stateKey;
    }

    private static AgentPayloadContext context(
            AgentSessionKey key, Long sessionId, String stateKey) {
        return new AgentPayloadContext(
                key.scope(),
                "agent_scope_session_state",
                sessionId,
                key.userKey() + ":" + key.sessionKey() + ":" + requireStateKey(stateKey));
    }

    private static AgentPayloadContext workspaceContext(
            AgentSessionKey key, Long sessionId, String namespace, String path) {
        return new AgentPayloadContext(
                key.scope(),
                "agent_scope_workspace_entry",
                sessionId,
                key.userKey() + ":" + key.sessionKey() + ":" + namespace + ":" + path);
    }
}
