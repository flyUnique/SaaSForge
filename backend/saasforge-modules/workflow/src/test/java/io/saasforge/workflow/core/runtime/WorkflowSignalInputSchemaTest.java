package io.saasforge.workflow.core.runtime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowSignalInputSchemaTest {
    @ParameterizedTest
    @ValueSource(strings = {"string", "number", "integer", "boolean", "array"})
    void rejectsRootSchemasThatCannotBeSentAsSignalPayload(String type) {
        Map<String, Object> schema = type.equals("array")
                ? Map.of("type", type, "items", Map.of("type", "string")) : Map.of("type", type);
        assertThatThrownBy(() -> WorkflowSignalInputSchema.validateDefinition(schema))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("object");
    }

    @Test
    void acceptsScalarAndArrayFieldsInsideTheObjectPayload() {
        assertThatCode(() -> WorkflowSignalInputSchema.validatePayload(Map.of("type", "object", "properties",
                Map.of("tags", Map.of("type", "array", "items", Map.of("type", "string")))),
                Map.of("tags", java.util.List.of("received")))).doesNotThrowAnyException();
    }
}
