package io.saasforge.app.testsupport;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityDefinition;
import io.saasforge.app.agent.tool.AgentCreateFollowUpTodoToolHandler;
import io.saasforge.app.agent.tool.AgentOpenTodoListToolHandler;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import java.util.Set;
import java.util.List;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Explicit test governance for the actual local handlers, independent of database bootstrap data. */
public final class AgentTodoToolFixtures {
    private AgentTodoToolFixtures() {
    }

    public static String deploymentManifest() {
        try (var bytes = new ByteArrayOutputStream()) {
            for (var name : List.of("AgentOpenTodoListToolHandler", "AgentCreateFollowUpTodoToolHandler", "AgentTodoToolDefinitions")) {
                try (var source = AgentTodoToolFixtures.class.getClassLoader().getResourceAsStream(
                        "io/saasforge/app/agent/tool/" + name + ".class")) {
                    if (source == null) {
                        throw new IllegalStateException("Local executor artifact missing: " + name);
                    }
                    bytes.write(name.getBytes(StandardCharsets.UTF_8));
                    bytes.write(source.readAllBytes());
                }
            }
            return Sha256Digests.bytes(bytes.toByteArray());
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot describe controlled local executor deployment", failure);
        }
    }

    public static AgentCapabilitySpecification specification(LocalTrustedCapabilityDefinition definition) {
        boolean write = switch (definition.capabilityCode()) {
            case AgentOpenTodoListToolHandler.CAPABILITY_CODE -> false;
            case AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE -> true;
            default -> throw new IllegalArgumentException("Unsupported fixture tool");
        };
        var mapper = new tools.jackson.databind.json.JsonMapper();
        var retry = mapper.createObjectNode();
        if (write) {
            retry.put("maxAttempts", 1);
        }
        return new AgentCapabilitySpecification(
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                definition.inputSchema(), definition.outputSchema(), AgentDataClassification.INTERNAL,
                Set.of(write ? "agent:tool-todo:create-follow-up" : "agent:tool-todo:read-open"),
                Set.of(PrincipalType.SYS_USER), Set.of(AuthenticationMethod.BEARER), Set.of("agent"),
                write ? AgentCapabilityRiskLevel.BUSINESS_MUTATION : AgentCapabilityRiskLevel.READ_ONLY,
                write ? AgentApprovalMode.SINGLE : AgentApprovalMode.NONE,
                write ? AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED : AgentCapabilityIdempotencyMode.IDEMPOTENT,
                retry, mapper.createObjectNode().put("unit", "TOOL_CALL").put("amount", 1),
                5000, write ? 4096 : 1024, write ? 4096 : 65536, null);
    }
}
