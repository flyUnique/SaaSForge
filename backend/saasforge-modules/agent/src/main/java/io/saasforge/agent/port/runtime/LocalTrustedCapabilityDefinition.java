package io.saasforge.agent.port.runtime;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.capability.AgentCapabilityDefinitions;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;


public record LocalTrustedCapabilityDefinition(String capabilityCode, JsonNode inputSchema,
        JsonNode outputSchema, String deploymentManifestDigest) {
    public LocalTrustedCapabilityDefinition {
        if (capabilityCode == null || !capabilityCode.matches("[A-Za-z][A-Za-z0-9._-]{0,139}"))
            throw new IllegalArgumentException("invalid local executor code");
        if (deploymentManifestDigest == null || !deploymentManifestDigest.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("invalid local executor deployment manifest");
        inputSchema = AgentCapabilityDefinitions.schema(inputSchema);
        outputSchema = AgentCapabilityDefinitions.schema(outputSchema);
    }
    @Override public JsonNode inputSchema() { return inputSchema.deepCopy(); }
    @Override public JsonNode outputSchema() { return outputSchema.deepCopy(); }
    public String inputSchemaDigest() { return AgentCanonicalJson.sha256Hex(inputSchema); }
    public String outputSchemaDigest() { return AgentCanonicalJson.sha256Hex(outputSchema); }

}
