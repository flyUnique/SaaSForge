package io.saasforge.app.workflow.designer;


import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.core.scope.AgentMetadataOwners;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.WorkflowDataClassification;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources;
import io.saasforge.workflow.core.graph.WorkflowDataLimits;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.graph.WorkflowNodeDataContractRequest;
import io.saasforge.workflow.core.graph.WorkflowNodeOutputContract;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.graph.WorkflowValueShape;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Operation-local projection of the exact registered capability; no runtime or business reads. */
final class WorkflowDesignerToolContracts {
    private final WorkflowTemplate template;
    private final ObjectMapper mapper;
    private final Map<String, AgentCapabilityVersion> versions = new LinkedHashMap<>();

    WorkflowDesignerToolContracts(WorkflowTemplate template, SecurityContext context, AgentCapabilityRepository repository, ObjectMapper mapper) {
        io.saasforge.workflow.core.template.WorkflowTemplateReleaseAuthority.requireScope(context, template.appId(), template.tenantId());
        this.template = template;
        this.mapper = mapper;
        for (WorkflowNodeTemplate node : template.nodes()) {
            findVersion(repository, template.appId(), template.tenantId(), node)
                    .ifPresent(value -> versions.put(node.nodeKey(), value));
        }
    }

    static Optional<AgentCapabilityVersion> findVersion(AgentCapabilityRepository repository, Long appId, Long tenantId,
            WorkflowNodeTemplate node) {
        if (repository == null || node.nodeType() != WorkflowNodeType.TOOL) { return Optional.empty(); }
        var owner = AgentMetadataOwners.fromCoordinates(appId, tenantId);
        try {
            Object code = node.config().get("capabilityCode");
            Object version = node.config().get("capabilityVersion");
            if (!(code instanceof String text) || version == null) { return Optional.empty(); }
            var ref = AgentCapabilityRef.of(text, Integer.parseInt(version.toString()));
            return repository.findVisibleVersionByRef(AgentMetadataLookup.forOwner(owner), ref)
                    .filter(value -> value.scope().appId().equals(appId)
                            && (value.scope().tenantId() == null || value.scope().tenantId().equals(tenantId))
                            && value.ref().equals(ref) && value.status() == AgentCapabilityVersionStatus.ACTIVE);
        } catch (IllegalArgumentException unavailable) {
            return Optional.empty();
        }
    }

    AgentCapabilityVersion version(String nodeKey) { return versions.get(nodeKey); }

    String outputUnavailableReason(String nodeKey) {
        AgentCapabilityVersion version = versions.get(nodeKey);
        return version != null && version.scope().tenantId() != null && template.tenantId() == null
                ? "WORKFLOW_TENANT_TOOL_OUTPUT_CONTRACT_UNAVAILABLE" : WorkflowDesignerAnalysisService.UNAVAILABLE;
    }

    Map<String, Object> argumentsSchema(String nodeKey) {
        AgentCapabilityVersion version = versions.get(nodeKey);
        return version == null ? Map.of() : schema(version.inputSchema(), 0);
    }

    List<WorkflowDesignerAnalysisResponse.Field> arguments(String nodeKey) {
        AgentCapabilityVersion version = versions.get(nodeKey);
        if (version == null) { return List.of(); }
        List<WorkflowDesignerAnalysisResponse.Field> fields = new ArrayList<>();
        fields(version.inputSchema(), "", true, fields, 0);
        return List.copyOf(fields);
    }

    static WorkflowNodeOutputContract project(WorkflowNodeDataContractRequest request, AgentCapabilityVersion version) {
        var hasher = new WorkflowTemplateContentHasher();
        var binding = new WorkflowDataContractSources.ProducerBinding(version.scope().appId(), version.scope().tenantId(),
                version.capabilityId(), version.id(), version.ref().capabilityCode(), version.ref().capabilityVersion(), version.contentHash());
        String bindingId = WorkflowDataContractSources.producerBindingId(binding, hasher);
        var fact = new WorkflowDataContractSources.RegisteredProducer(request.node().nodeKey(), bindingId, null,
                WorkflowDataContractSources.ClassificationNamespace.AGENT, version.dataClassification().name());
        String factId = WorkflowDataContractSources.factId(fact, hasher);
        var envelope = new WorkflowDataContractSources.Envelope(request.node().nodeKey(), WorkflowDataContractSources.EnvelopeVersion.TOOL_RESULT_V1);
        String envelopeId = WorkflowDataContractSources.factId(envelope, hasher);
        var sources = new WorkflowDataContractSources.Catalog(Map.of(factId, fact, envelopeId, envelope), Map.of(bindingId, binding), Map.of());
        WorkflowDataClassification classification = switch (version.dataClassification()) {
            case PUBLIC -> WorkflowDataClassification.NORMAL;
            case INTERNAL, CONFIDENTIAL -> WorkflowDataClassification.SENSITIVE;
            case RESTRICTED -> WorkflowDataClassification.RESTRICTED;
        };
        var protection = new WorkflowValueShape.Protection(classification, true, true);
        List<String> facts = List.of(factId, envelopeId);
        Map<String, WorkflowValueShape.Property> properties = new TreeMap<>();
        for (String key : List.of("schemaVersion", "toolCallId", "outputDigest")) {
            properties.put(key, new WorkflowValueShape.Property(true, new WorkflowValueShape.Scalar(WorkflowDataType.STRING, false, protection, facts)));
        }
        properties.put("budgetOverrun", new WorkflowValueShape.Property(true,
                new WorkflowValueShape.Scalar(WorkflowDataType.BOOLEAN, false, protection, facts)));
        properties.put("output", new WorkflowValueShape.Property(true, shape(version.outputSchema(), protection, facts, 0)));
        var root = new WorkflowValueShape.ObjectShape(false, protection, facts, properties);
        Map<String, WorkflowValueShape.ObjectShape> ports = new TreeMap<>();
        request.outputPorts().forEach(port -> ports.put(port, root));
        return new WorkflowNodeOutputContract(binding, sources, root, ports, WorkflowDataLimits.nativeMaximums());
    }

    private static WorkflowValueShape shape(JsonNode schema, WorkflowValueShape.Protection protection, List<String> facts, int depth) {
        if (depth > 8 || schema.has("$ref") || schema.has("oneOf") || schema.has("anyOf") || schema.has("allOf")) {
            throw new IllegalArgumentException("Unsupported workflow output shape");
        }
        WorkflowDataType type = type(schema);
        if (type == WorkflowDataType.OBJECT) {
            Map<String, WorkflowValueShape.Property> properties = new TreeMap<>();
            if (schema.path("properties").size() > 64) { throw new IllegalArgumentException("Schema field limit exceeded"); }
            schema.path("properties").properties().iterator().forEachRemaining(entry -> properties.put(entry.getKey(),
                    new WorkflowValueShape.Property(required(schema, entry.getKey()), shape(entry.getValue(), protection, facts, depth + 1))));
            return new WorkflowValueShape.ObjectShape(nullable(schema), protection, facts, properties);
        }
        if (type == WorkflowDataType.LIST) {
            return new WorkflowValueShape.ListShape(nullable(schema), protection, facts, Math.max(0, schema.path("minItems").asInt(0)),
                    Math.min(512, schema.path("maxItems").asInt(512)), shape(schema.path("items"), protection, facts, depth + 1));
        }
        if (type == null) { throw new IllegalArgumentException("Schema type is unavailable"); }
        return new WorkflowValueShape.Scalar(type, nullable(schema), protection, facts);
    }

    private void fields(JsonNode schema, String path, boolean required, List<WorkflowDesignerAnalysisResponse.Field> fields, int depth) {
        if (depth > 8 || fields.size() >= 256) { return; }
        WorkflowDataType type = type(schema);
        if (type == WorkflowDataType.OBJECT && schema.path("properties").isObject()) {
            schema.path("properties").properties().iterator().forEachRemaining(entry -> fields(entry.getValue(), path.isEmpty() ? entry.getKey() : path + "." + entry.getKey(),
                    required && required(schema, entry.getKey()), fields, depth + 1));
        } else if (!path.isEmpty() && type != null) {
            List<Object> values = schema.path("enum").isArray() ? mapper.convertValue(schema.path("enum"), new TypeReference<>() { }) : List.of();
            fields.add(new WorkflowDesignerAnalysisResponse.Field(path, schema.path("title").asText(path), type,
                    type == WorkflowDataType.LIST ? type(schema.path("items")) : null, required, nullable(schema),
                    schema.path("description").isTextual() ? schema.path("description").textValue() : null, values));
        }
    }

    private Map<String, Object> schema(JsonNode source, int depth) {
        if (!source.isObject() || depth > 12) { return Map.of(); }
        Map<String, Object> result = new LinkedHashMap<>();
        Set<String> scalarKeys = Set.of("type", "title", "description", "required", "enum", "const", "minimum", "maximum", "exclusiveMinimum",
                "exclusiveMaximum", "multipleOf", "minLength", "maxLength", "pattern", "format", "minItems", "maxItems", "uniqueItems", "nullable");
        source.properties().iterator().forEachRemaining(entry -> {
            if (scalarKeys.contains(entry.getKey())) { result.put(entry.getKey(), mapper.convertValue(entry.getValue(), Object.class)); }
            else if (entry.getKey().equals("properties")) {
                Map<String, Object> properties = new LinkedHashMap<>();
                entry.getValue().properties().iterator().forEachRemaining(property -> properties.put(property.getKey(), schema(property.getValue(), depth + 1)));
                result.put("properties", properties);
            } else if (entry.getKey().equals("items")) { result.put("items", schema(entry.getValue(), depth + 1)); }
            else if (entry.getKey().equals("additionalProperties") && entry.getValue().isBoolean()) { result.put(entry.getKey(), entry.getValue().booleanValue()); }
        });
        return java.util.Collections.unmodifiableMap(result);
    }

    private static boolean required(JsonNode schema, String name) {
        for (JsonNode required : schema.path("required")) { if (name.equals(required.asText())) { return true; } }
        return false;
    }

    private static boolean nullable(JsonNode schema) {
        if (schema.path("nullable").asBoolean(false)) { return true; }
        for (JsonNode type : schema.path("type")) { if (type.asText().equals("null")) { return true; } }
        return false;
    }

    private static WorkflowDataType type(JsonNode schema) {
        JsonNode type = schema.path("type");
        if (type.isArray()) { for (JsonNode item : type) { if (!item.asText().equals("null")) { type = item; break; } } }
        return switch (type.asText()) {
            case "boolean" -> WorkflowDataType.BOOLEAN;
            case "number", "integer" -> WorkflowDataType.NUMBER;
            case "string" -> WorkflowDataType.STRING;
            case "array" -> WorkflowDataType.LIST;
            case "object" -> WorkflowDataType.OBJECT;
            default -> null;
        };
    }
}
