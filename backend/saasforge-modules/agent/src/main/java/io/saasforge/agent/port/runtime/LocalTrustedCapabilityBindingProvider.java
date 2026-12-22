package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.capability.AgentCapabilityDeclaration;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import java.util.Objects;

/** One declared native executable contract serves runtime handlers and installation admission. */
public interface LocalTrustedCapabilityBindingProvider extends LocalTrustedCapabilityHandler {
    LocalTrustedCapabilityDefinition definition();

    @Override
    default boolean supportsDefinition(AgentCapabilityDeclaration declaration) {
        Objects.requireNonNull(declaration, "declaration");
        var registered = Objects.requireNonNull(definition(), "definition");
        return declaration.kind() == AgentCapabilityKind.TOOL
                && declaration.specification().executionTarget() == AgentCapabilityExecutionTarget.LOCAL_TRUSTED
                && registered.capabilityCode().equals(declaration.code())
                && registered.inputSchemaDigest().equals(AgentCanonicalJson.sha256Hex(declaration.specification().inputSchema()))
                && registered.outputSchemaDigest().equals(AgentCanonicalJson.sha256Hex(declaration.specification().outputSchema()));
    }

    @Override
    default String deploymentRevision(AgentCapabilityDeclaration declaration) {
        if (!supportsDefinition(declaration)) throw new IllegalArgumentException("LOCAL_EXECUTOR_DECLARATION_UNSUPPORTED");
        return definition().deploymentManifestDigest();
    }
}
