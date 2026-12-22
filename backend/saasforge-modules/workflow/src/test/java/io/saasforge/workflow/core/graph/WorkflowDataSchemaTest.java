package io.saasforge.workflow.core.graph;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowDataSchemaTest {

    @Test
    void freezesFieldsInLexicographicPathOrder() {
        WorkflowDataSchema schema = new WorkflowDataSchema(
                "customer-output",
                "v1",
                WorkflowDataClassification.NORMAL,
                true,
                List.of(
                        field("customer.name"),
                        field("account.id")
                )
        );

        assertThat(schema.fields()).extracting(WorkflowDataField::path)
                .containsExactly("account.id", "customer.name");
    }

    @Test
    void rejectsInvalidFieldAndSchemaShapesWithoutTreatingNullAsSafe() {
        assertThatThrownBy(() -> new WorkflowDataField(
                "customer.name", null, null, true, false, WorkflowDataClassification.NORMAL, true, true
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowDataField(
                "customer.name", WorkflowDataType.STRING, null, true, false, null, true, true
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowDataField(
                "customer.items", WorkflowDataType.LIST, null, true, false, WorkflowDataClassification.NORMAL, true, true
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowDataField(
                "customer.name", WorkflowDataType.STRING, WorkflowDataType.STRING, true, false,
                WorkflowDataClassification.NORMAL, true, true
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowDataSchema(
                "customer", "v1", WorkflowDataClassification.NORMAL, true,
                List.of(field("customer"), field("customer.name"))
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnsafeAndNonAsciiPathGrammarButAllowsRequiredNullableValue() {
        for (String invalid : List.of("__proto__", "customer.constructor", "customer-name", "customer name",
                "customer[0]", "customer.*", "customer..name", "客户.name")) {
            assertThatThrownBy(() -> field(invalid)).isInstanceOf(IllegalArgumentException.class);
        }

        WorkflowDataField nullable = new WorkflowDataField(
                "_customer.name2",
                WorkflowDataType.STRING,
                null,
                true,
                true,
                WorkflowDataClassification.PERSONAL,
                true,
                false
        );

        assertThat(nullable.required()).isTrue();
        assertThat(nullable.nullable()).isTrue();
    }

    @Test
    void defensivelyFreezesSchemasAndContractsInDeterministicOrder() {
        List<WorkflowDataField> callerFields = new java.util.ArrayList<>(List.of(field("z"), field("a")));
        WorkflowDataSchema schema = new WorkflowDataSchema("key", "v1", WorkflowDataClassification.NORMAL, true, callerFields);
        callerFields.clear();
        Map<String, WorkflowDataSchema> outputs = new java.util.LinkedHashMap<>();
        outputs.put("z", schema);
        outputs.put("a", schema);
        WorkflowNodeDataContract contract = new WorkflowNodeDataContract(schema, outputs);
        outputs.clear();

        assertThat(schema.fields()).extracting(WorkflowDataField::path).containsExactly("a", "z");
        assertThatThrownBy(() -> schema.fields().add(field("x"))).isInstanceOf(UnsupportedOperationException.class);
        assertThat(contract.outputSchemasByPort().keySet()).containsExactly("a", "z");
        assertThatThrownBy(() -> contract.outputSchemasByPort().put("x", schema))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsNullContractInputsAndBothParentChildOverlapOrders() {
        WorkflowDataSchema schema = new WorkflowDataSchema(
                "key", "v1", WorkflowDataClassification.NORMAL, true, List.of()
        );
        assertThatThrownBy(() -> new WorkflowDataSchema("key", "v1", WorkflowDataClassification.NORMAL, true, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowNodeDataContract(null, Map.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowNodeDataContract(schema, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowNodeDataContract(schema, Map.of(" ", schema)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowDataSchema(
                "key", "v1", WorkflowDataClassification.NORMAL, true,
                List.of(field("customer.name"), field("customer"))
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exposesOnlyClosedDataTypeAndClassificationSets() {
        assertThat(WorkflowDataType.values()).containsExactly(
                WorkflowDataType.BOOLEAN, WorkflowDataType.NUMBER, WorkflowDataType.STRING,
                WorkflowDataType.LIST, WorkflowDataType.OBJECT
        );
        assertThat(WorkflowDataClassification.values()).containsExactly(
                WorkflowDataClassification.NORMAL, WorkflowDataClassification.PERSONAL,
                WorkflowDataClassification.SENSITIVE, WorkflowDataClassification.RESTRICTED
        );
        assertThat(WorkflowDataClassification.SENSITIVE.isSensitive()).isTrue();
        assertThat(WorkflowDataClassification.RESTRICTED.isSensitive()).isTrue();
        assertThat(WorkflowDataClassification.NORMAL.isSensitive()).isFalse();
        assertThat(WorkflowDataClassification.PERSONAL.isSensitive()).isFalse();
    }

    @Test
    void rejectsEveryTrustedRequestAndContractNullBoundary() {
        assertThatThrownBy(() -> new WorkflowNodeDataContractRequest(0L, null, "flow", 1,
                WorkflowNodeDataContractResolverTest.node("node"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowNodeDataContractRequest(1L, -1L, "flow", 1,
                WorkflowNodeDataContractResolverTest.node("node"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowNodeDataContractRequest(1L, null, "flow", 0,
                WorkflowNodeDataContractResolverTest.node("node"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowNodeDataContractRequest(1L, null, "flow", 1, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowDataSchema(" ", "v1", WorkflowDataClassification.NORMAL, true, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowDataSchema("key", null, WorkflowDataClassification.NORMAL, true, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowDataSchema("key", "v1", null, true, List.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowDataSchema("key", "v1", WorkflowDataClassification.NORMAL, true,
                java.util.Arrays.asList(field("x"), null))).isInstanceOf(NullPointerException.class);
        WorkflowDataSchema schema = new WorkflowDataSchema("key", "v1", WorkflowDataClassification.NORMAL, true, List.of());
        java.util.Map<String, WorkflowDataSchema> nullPort = new java.util.HashMap<>();
        nullPort.put(null, schema);
        assertThatThrownBy(() -> new WorkflowNodeDataContract(schema, nullPort)).isInstanceOf(RuntimeException.class);
        java.util.Map<String, WorkflowDataSchema> nullSchema = new java.util.HashMap<>();
        nullSchema.put("ok", null);
        assertThatThrownBy(() -> new WorkflowNodeDataContract(schema, nullSchema)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejectsExactDuplicatePathAndIndependentNullAndBlankSchemaIdentity() {
        assertThatThrownBy(() -> new WorkflowDataSchema(null, "v1", WorkflowDataClassification.NORMAL, true, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowDataSchema("key", " ", WorkflowDataClassification.NORMAL, true, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowDataSchema("key", "v1", WorkflowDataClassification.NORMAL, true,
                List.of(field("same"), field("same")))).isInstanceOf(IllegalArgumentException.class);
    }

    private static WorkflowDataField field(String path) {
        return new WorkflowDataField(
                path,
                WorkflowDataType.STRING,
                null,
                true,
                false,
                WorkflowDataClassification.NORMAL,
                true,
                true
        );
    }
}
