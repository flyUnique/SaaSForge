package io.saasforge.agent.adapter.agentscope.model;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.agentscope.core.Version;
import io.agentscope.core.message.Msg;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.util.JsonUtils;
import java.util.List;

/** Shared request shape keeps compaction sizing aligned with durable model admission. */
final class AgentScopeModelRequest {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    private AgentScopeModelRequest() {}

    static long estimateInputTokens(ObjectNode request, List<Msg> messages,
            io.saasforge.ai.core.AiModelProfile profile, Long sessionId) {
        return Math.addExact(requireBoundedRequest(request),
                AgentScopeModelMedia.tokenReserve(messages, profile, sessionId));
    }

    static int requireBoundedRequest(ObjectNode request) {
        int bytes = request.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        if (bytes > 256 * 1024)
            throw new AgentRuntimePolicyException("AGENT_MODEL_REQUEST_LIMIT_EXCEEDED");
        return bytes;
    }

    static ObjectNode create(AgentScopeInvocation invocation, Long id, List<Msg> messages,
            List<ToolSchema> tools, GenerateOptions options, AgentScopeModelPurpose purpose) {
        var run = invocation.run();
        ObjectNode request = JSON.createObjectNode();
        try {
            request.set(
                    "messages",
                    JSON.readTree(JsonUtils.getJsonCodec().toJson(messages)));
            request.set(
                    "tools", JSON.readTree(JsonUtils.getJsonCodec().toJson(tools)));
        } catch (RuntimeException ex) {
            throw new AgentRuntimePolicyException("AGENT_MODEL_REQUEST_INVALID");
        }
        if (options != null) {
            ObjectNode requested = JSON.createObjectNode();
            requested.set(
                    "responseFormat",
                    JSON.valueToTree(options.getResponseFormat()));
            requested.set("toolChoice", JSON.valueToTree(options.getToolChoice()));
            requested.put("temperature", options.getTemperature());
            requested.put("topP", options.getTopP());
            requested.put("maxTokens", options.getMaxTokens());
            request.set("requestedGeneration", requested);
        }
        request.put("purpose", purpose.name());
        request.put("engine", "agentscope");
        request.put("sdkVersion", Version.VERSION);
        request.put("observationId", id.toString());
        request.put("runId", run.id().toString());
        request.put("leaseFence", invocation.lease().fence());
        return request;
    }
}
