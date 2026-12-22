package io.saasforge.app.workflow.designer;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.dialect.Draft202012;
import com.networknt.schema.path.PathType;

import java.util.List;

/** Uses the same JSON Schema implementation as the Agent runner, without remote resource loading. */
final class WorkflowDesignerArgumentValidator {
    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDialect(Draft202012.getInstance(), builder -> builder
            .schemaRegistryConfig(SchemaRegistryConfig.builder().pathType(PathType.JSON_POINTER).build())
            .resourceLoaders(loaders -> loaders.values(values -> {
                values.clear();
                values.add(iri -> { throw new IllegalArgumentException("External sample schema resources are unavailable"); });
            })));

    private WorkflowDesignerArgumentValidator() { }

    static List<WorkflowTemplateValidationResult.Error> validate(String nodeKey, AgentCapabilityVersion version, JsonNode arguments) {
        if (version == null || version.inputSchema() == null) { return List.of(); }
        try {
            return SCHEMAS.getSchema(version.inputSchema()).validate(arguments).stream().limit(32)
                    .map(error -> new WorkflowTemplateValidationResult.Error("WORKFLOW_SAMPLE_ARGUMENT_SCHEMA_INVALID",
                            "Resolved arguments do not satisfy the registered capability schema (" + error.getKeyword() + ")",
                            nodeKey, null, "arguments", null, "/arguments" + error.getInstanceLocation(), null, null))
                    .toList();
        } catch (RuntimeException failure) {
            throw new io.saasforge.workflow.core.graph.WorkflowDataSchemaUnavailableException();
        }
    }
}
