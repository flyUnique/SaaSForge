package io.saasforge.workflow.adapter.persistence.mybatis.template;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.template.StoredTemplateDataException;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.template.WorkflowTemplateAudit;
import io.saasforge.security.PrincipalType;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class WorkflowTemplateEntityConverter {

    private static final TypeReference<List<WorkflowNodeTemplate>> NODE_TEMPLATE_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<WorkflowGraphEdge>> GRAPH_EDGE_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public WorkflowTemplateEntityConverter(ObjectMapper objectMapper, Clock clock) {
        Objects.requireNonNull(clock, "clock");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null")
                .rebuild()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    }

    public WorkflowTemplateEntity toEntity(WorkflowTemplate template) {
        Objects.requireNonNull(template, "template must not be null");
        WorkflowTemplateEntity entity = new WorkflowTemplateEntity();
        entity.setId(template.id());
        entity.setTenantId(template.tenantId());
        entity.setAppId(template.appId());
        entity.setFlowCode(template.flowCode());
        entity.setFlowName(template.flowName());
        entity.setFlowMode(template.flowMode().name());
        entity.setVersion(template.version());
        entity.setStatus(template.status().name());
        entity.setServiceScope(template.serviceScope());
        entity.setNodesPayload(writeJson(template.nodes()));
        entity.setConfigPayload(writeJson(template.templateConfig()));
        entity.setGraphPayload(writeGraphDefinition(template.graphDefinition()));
        entity.setCompiledPayload(writeJson(template.compiledPayload()));
        entity.setDesignerPayload(writeJson(template.graphDefinition().designerPayload()));
        entity.setContentHash(template.contentHash());
        entity.setDescription(template.description());
        entity.setPublishedAt(template.publishedAt());
        var audit = template.audit();
        entity.setCreatedAt(audit.createdAt());
        entity.setUpdatedAt(audit.updatedAt());
        entity.setVersionNo(audit.versionNo());
        entity.setCreatedByType(audit.createdBy().type().name());
        entity.setCreatedById(audit.createdBy().id());
        entity.setCreatedExecutionReference(audit.createdBy().executionReference());
        entity.setUpdatedByType(audit.updatedBy().type().name());
        entity.setUpdatedById(audit.updatedBy().id());
        entity.setUpdatedExecutionReference(audit.updatedBy().executionReference());
        return entity;
    }

    public WorkflowTemplate toDomain(WorkflowTemplateEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        WorkflowFlowMode mode = readFlowMode(entity.getFlowMode());
        WorkflowTemplateStatus status = readStatus(entity.getStatus());
        List<WorkflowNodeTemplate> nodes = readJson(entity.getNodesPayload(), NODE_TEMPLATE_LIST, List.of());
        Map<String, Object> config = readJsonObject(entity.getConfigPayload());
        WorkflowGraphDefinition graph = readGraphDefinition(entity.getGraphPayload(), entity.getDesignerPayload());
        Map<String, Object> compiled = readJsonObject(entity.getCompiledPayload());
        try {
            return new WorkflowTemplate(
                    entity.getId(),
                    entity.getAppId(),
                    entity.getTenantId(),
                    entity.getFlowCode(),
                    entity.getFlowName(),
                    mode,
                    entity.getVersion(),
                    status,
                    entity.getServiceScope(),
                    nodes,
                    config,
                    graph,
                    compiled,
                    entity.getContentHash(),
                    entity.getDescription(),
                    entity.getPublishedAt(),
                    new WorkflowTemplateAudit(
                            new MetadataMaintenanceActor(PrincipalType.valueOf(entity.getCreatedByType()), entity.getCreatedById(),
                                    entity.getCreatedExecutionReference()),
                            entity.getCreatedAt(),
                            new MetadataMaintenanceActor(PrincipalType.valueOf(entity.getUpdatedByType()), entity.getUpdatedById(),
                                    entity.getUpdatedExecutionReference()),
                            entity.getUpdatedAt(), entity.getVersionNo())
            );
        } catch (IllegalArgumentException | NullPointerException invalidModel) {
            throw StoredTemplateDataException.invalid();
        }
    }

    String writeCompiledPayload(Map<String, Object> compiledPayload) {
        return writeJson(compiledPayload);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("Failed to serialize workflow template payload", ex);
        }
    }

    private WorkflowFlowMode readFlowMode(String value) {
        if (value == null || value.isBlank()) {
            throw StoredTemplateDataException.invalid();
        }
        try {
            return WorkflowFlowMode.valueOf(value);
        } catch (IllegalArgumentException invalidMode) {
            throw StoredTemplateDataException.invalid();
        }
    }

    private WorkflowTemplateStatus readStatus(String value) {
        if (value == null) {
            throw StoredTemplateDataException.invalid();
        }
        try {
            return WorkflowTemplateStatus.valueOf(value);
        } catch (IllegalArgumentException invalidStatus) {
            throw StoredTemplateDataException.invalid();
        }
    }

    private String writeGraphDefinition(WorkflowGraphDefinition graphDefinition) {
        return writeJson(Map.of(
                "edges", graphDefinition.edges(),
                "limits", graphDefinition.limits()
        ));
    }

    private WorkflowGraphDefinition readGraphDefinition(String graphValue, String designerValue) {
        Map<String, Object> graph = readJsonObject(graphValue);
        List<WorkflowGraphEdge> edges = convertValue(graph.get("edges"), GRAPH_EDGE_LIST, List.of());
        Map<String, Object> limits = objectValue(graph.get("limits"));
        if (graph.containsKey("designerPayload")) {
            throw StoredTemplateDataException.invalid();
        }
        Map<String, Object> designer = readNullableJsonObject(designerValue);
        if (designer == null) {
            throw StoredTemplateDataException.invalid();
        }
        try {
            return new WorkflowGraphDefinition(edges, limits, designer);
        } catch (IllegalArgumentException | NullPointerException invalidModel) {
            throw StoredTemplateDataException.invalid();
        }
    }

    private Map<String, Object> readJsonObject(String value) {
        Map<String, Object> result = readJson(value, JSON_OBJECT, Map.of());
        if (result == null) { throw StoredTemplateDataException.invalid(); }
        return result;
    }

    private Map<String, Object> readNullableJsonObject(String value) {
        return readJson(value, JSON_OBJECT, null);
    }

    private Map<String, Object> objectValue(Object value) {
        return convertValue(value, JSON_OBJECT, Map.of());
    }

    private <T> T convertValue(Object value, TypeReference<T> typeReference, T defaultValue) {
        if (value == null) {
            throw StoredTemplateDataException.invalid();
        }
        try {
            return objectMapper.convertValue(value, typeReference);
        } catch (JacksonException | IllegalArgumentException ex) {
            throw StoredTemplateDataException.invalid();
        }
    }

    private <T> T readJson(String value, TypeReference<T> typeReference, T defaultValue) {
        if (value == null || value.isBlank()) {
            throw StoredTemplateDataException.invalid();
        }
        try {
            return objectMapper.readValue(value, typeReference);
        } catch (JacksonException ex) {
            throw StoredTemplateDataException.invalid();
        }
    }
}
