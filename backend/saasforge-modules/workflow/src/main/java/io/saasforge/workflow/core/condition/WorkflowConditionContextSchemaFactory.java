package io.saasforge.workflow.core.condition;

import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import io.saasforge.workflow.core.graph.WorkflowDataContractSnapshot;
import io.saasforge.workflow.core.graph.WorkflowDataField;
import io.saasforge.workflow.core.graph.WorkflowDataSchema;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** The existing condition whitelist and identity, shared without reading runtime values. */
public final class WorkflowConditionContextSchemaFactory {
    private final WorkflowTemplateContentHasher hasher;

    public WorkflowConditionContextSchemaFactory(WorkflowTemplateContentHasher hasher) {
        this.hasher = Objects.requireNonNull(hasher, "hasher");
    }

    public ExpressionContextSchema create(WorkflowDataContractSnapshot snapshot) {
        return create(Objects.requireNonNull(snapshot, "snapshot").schema());
    }

    public ExpressionContextSchema create(WorkflowDataSchema schema) {
        List<ExpressionSchemaField> fields = new ArrayList<>();
        for (WorkflowDataField field : schema.fields()) {
            if (!field.exposable() || field.classification().isSensitive()
                    || !scalar(field.type()) && !(field.type() == WorkflowDataType.LIST && scalar(field.elementType()))) {
                continue;
            }
            fields.add(new ExpressionSchemaField("input." + field.path(), ExpressionValueType.valueOf(field.type().name()),
                    field.elementType() == null ? null : ExpressionValueType.valueOf(field.elementType().name()),
                    field.nullable(), field.required(), field.classification().name()));
        }
        for (String name : List.of("workflow.flowCode", "workflow.version", "workflow.nodeKey", "evaluation.releaseDigest", "evaluation.ruleKey")) {
            fields.add(new ExpressionSchemaField(name, name.equals("workflow.version") ? ExpressionValueType.NUMBER : ExpressionValueType.STRING,
                    null, false, true, "NORMAL"));
        }
        fields.sort(Comparator.comparing(ExpressionSchemaField::path));
        return new ExpressionContextSchema("workflow-condition-v1:" + hasher.inputContractDigest(schema.contractKey(), schema.contractVersion()), fields);
    }

    private boolean scalar(WorkflowDataType type) {
        return type == WorkflowDataType.BOOLEAN || type == WorkflowDataType.NUMBER || type == WorkflowDataType.STRING;
    }
}
