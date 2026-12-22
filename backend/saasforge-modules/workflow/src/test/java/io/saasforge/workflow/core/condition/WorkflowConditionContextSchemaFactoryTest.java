package io.saasforge.workflow.core.condition;

import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import io.saasforge.workflow.core.graph.WorkflowDataClassification;
import io.saasforge.workflow.core.graph.WorkflowDataField;
import io.saasforge.workflow.core.graph.WorkflowDataSchema;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowConditionContextSchemaFactoryTest {
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();
    private final WorkflowConditionContextSchemaFactory factory = new WorkflowConditionContextSchemaFactory(hasher);

    @Test
    void exactWhitelistFlagsMetadataOrderingAndIdentityMatchOldFlatSemantics() {
        var schema = new WorkflowDataSchema("key", "version", WorkflowDataClassification.RESTRICTED, false, List.of(
                field("number", WorkflowDataType.NUMBER, null, WorkflowDataClassification.NORMAL, true, true, false),
                field("personal", WorkflowDataType.STRING, null, WorkflowDataClassification.PERSONAL, true, false, true),
                field("list", WorkflowDataType.LIST, WorkflowDataType.BOOLEAN, WorkflowDataClassification.NORMAL, true, false, true),
                field("secret", WorkflowDataType.NUMBER, null, WorkflowDataClassification.SENSITIVE, true, true, false),
                field("restricted", WorkflowDataType.STRING, null, WorkflowDataClassification.RESTRICTED, true, true, false),
                field("hidden", WorkflowDataType.BOOLEAN, null, WorkflowDataClassification.NORMAL, false, true, false),
                field("object", WorkflowDataType.OBJECT, null, WorkflowDataClassification.NORMAL, true, true, false),
                field("objects", WorkflowDataType.LIST, WorkflowDataType.OBJECT, WorkflowDataClassification.NORMAL, true, true, false)));
        var actual = factory.create(schema);
        assertThat(actual.fields()).containsExactly(
                new ExpressionSchemaField("evaluation.releaseDigest", ExpressionValueType.STRING, null, false, true, "NORMAL"),
                new ExpressionSchemaField("evaluation.ruleKey", ExpressionValueType.STRING, null, false, true, "NORMAL"),
                new ExpressionSchemaField("input.list", ExpressionValueType.LIST, ExpressionValueType.BOOLEAN, true, false, "NORMAL"),
                new ExpressionSchemaField("input.number", ExpressionValueType.NUMBER, null, false, true, "NORMAL"),
                new ExpressionSchemaField("input.personal", ExpressionValueType.STRING, null, true, false, "PERSONAL"),
                new ExpressionSchemaField("workflow.flowCode", ExpressionValueType.STRING, null, false, true, "NORMAL"),
                new ExpressionSchemaField("workflow.nodeKey", ExpressionValueType.STRING, null, false, true, "NORMAL"),
                new ExpressionSchemaField("workflow.version", ExpressionValueType.NUMBER, null, false, true, "NORMAL"));
        assertThat(actual.schemaVersion()).isEqualTo("workflow-condition-v1:" + hasher.inputContractDigest("key", "version"));
    }

    @Test
    void emptyInputStillHasExactlyFiveMetadataFieldsAndIdentityTracksContractVersion() {
        var first = factory.create(new WorkflowDataSchema("key", "v1", WorkflowDataClassification.NORMAL, true, List.of()));
        var second = factory.create(new WorkflowDataSchema("key", "v2", WorkflowDataClassification.NORMAL, true, List.of()));
        assertThat(first.fields()).hasSize(5);
        assertThat(first.fields()).allSatisfy(field -> { assertThat(field.required()).isTrue(); assertThat(field.nullable()).isFalse(); });
        assertThat(first.schemaVersion()).isNotEqualTo(second.schemaVersion());
        assertThatThrownBy(() -> new WorkflowConditionContextSchemaFactory(null)).isInstanceOf(NullPointerException.class);
    }

    private static WorkflowDataField field(String path, WorkflowDataType type, WorkflowDataType elementType,
            WorkflowDataClassification classification, boolean exposable, boolean required, boolean nullable) {
        return new WorkflowDataField(path, type, elementType, required, nullable, classification, exposable, false);
    }
}
