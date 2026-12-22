package io.saasforge.expression.schema;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionSchemaFieldTest {

    @Test
    void requiresOneScalarElementTypeOnlyForLists() {
        ExpressionSchemaField list = new ExpressionSchemaField(
                "variables.amounts", ExpressionValueType.LIST, ExpressionValueType.NUMBER,
                false, true, "INTERNAL");

        assertThat(list.elementType()).isEqualTo(ExpressionValueType.NUMBER);
        assertThatThrownBy(() -> new ExpressionSchemaField(
                "variables.amounts", ExpressionValueType.LIST, null,
                false, true, "INTERNAL"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionSchemaField(
                "variables.amounts", ExpressionValueType.LIST, ExpressionValueType.OBJECT,
                false, true, "INTERNAL"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionSchemaField(
                "input.amount", ExpressionValueType.NUMBER, ExpressionValueType.NUMBER,
                false, true, "INTERNAL"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
