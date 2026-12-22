package io.saasforge.agent.application.runtime;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.port.runtime.AgentFinalResponsePolicy;
import io.saasforge.agent.port.runtime.AgentFinalResponseReferencePolicy;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;

import java.util.Iterator;
import java.util.Objects;
import java.util.Set;

public final class AgentFinalResponseValidator {

    private static final Set<String> RESERVED_REFERENCE_FIELDS = Set.of(
            "references",
            "artifactRef",
            "contentRef",
            "externalRef"
    );

    private final ObjectMapper objectMapper;
    private final SchemaRegistry schemaRegistry;

    public AgentFinalResponseValidator() {
        this(new tools.jackson.databind.json.JsonMapper(), SchemaRegistry.withDialect(Draft202012.getInstance()));
    }

    AgentFinalResponseValidator(ObjectMapper objectMapper, SchemaRegistry schemaRegistry) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.schemaRegistry = Objects.requireNonNull(schemaRegistry, "schemaRegistry must not be null");
    }

    public AgentFinalResponseValidation validate(
            AgentFinalResponsePolicy policy,
            JsonNode assistantContent
    ) {
        AgentFinalResponsePolicy requiredPolicy = Objects.requireNonNull(policy, "policy must not be null");
        JsonNode output = Objects.requireNonNull(assistantContent, "assistantContent must not be null").deepCopy();
        if (requiredPolicy.referencePolicy() == AgentFinalResponseReferencePolicy.INLINE_ONLY
                && containsReservedReference(output)) {
            throw new AgentFinalResponseValidationException("AGENT_FINAL_REFERENCE_FORBIDDEN");
        }
        byte[] canonicalBytes = AgentCanonicalJson.canonicalBytes(output);
        if (canonicalBytes.length > requiredPolicy.maxOutputBytes()) {
            throw new AgentFinalResponseValidationException("AGENT_FINAL_OUTPUT_TOO_LARGE");
        }
        validateSchema(requiredPolicy, output);
        return new AgentFinalResponseValidation(
                output,
                AgentCanonicalJson.sha256Hex(output),
                canonicalBytes.length,
                requiredPolicy.responseDataClassification()
        );
    }

    private void validateSchema(AgentFinalResponsePolicy policy, JsonNode output) {
        try {
            Schema schema = schemaRegistry.getSchema(objectMapper.readTree(policy.responseJsonSchema()));
            if (!schema.validate(output).isEmpty()) {
                throw new AgentFinalResponseValidationException("AGENT_FINAL_SCHEMA_INVALID");
            }
        } catch (AgentFinalResponseValidationException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new AgentFinalResponseValidationException("AGENT_FINAL_SCHEMA_INVALID");
        }
    }

    private boolean containsReservedReference(JsonNode node) {
        if (node.isObject()) {
            Iterator<String> names = node.propertyNames().iterator();
            while (names.hasNext()) {
                String name = names.next();
                if (RESERVED_REFERENCE_FIELDS.contains(name) || containsReservedReference(node.get(name))) {
                    return true;
                }
            }
            return false;
        }
        if (node.isArray()) {
            for (JsonNode child : node) {
                if (containsReservedReference(child)) {
                    return true;
                }
            }
        }
        return false;
    }
}
