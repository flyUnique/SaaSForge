package io.saasforge.workflow.core.form;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowFormDataValidatorTest {

    private final WorkflowFormDataValidator validator = new WorkflowFormDataValidator();

    @Test
    void acceptsJsonObjectField() {
        WorkflowFormSchema schema = schema(jsonObjectField());

        assertThatCode(() -> validator.validateForSubmit(schema, Map.of(
                "group", Map.of("decision", "PASS", "reviewRemark", "可用")
        ))).doesNotThrowAnyException();
    }

    @Test
    void rejectsNonObjectForJsonObjectField() {
        WorkflowFormSchema schema = schema(jsonObjectField());

        assertThatThrownBy(() -> validator.validateForSubmit(schema, Map.of("group", List.of("bad"))))
                .isInstanceOf(WorkflowFormException.class);
    }

    @Test
    void skipsMinLengthForBlankOptionalText() {
        WorkflowFormSchema schema = schema(textField("optionalName", false, 2, 160));

        assertThatCode(() -> validator.validateForSubmit(schema, Map.of("optionalName", "")))
                .doesNotThrowAnyException();
    }

    @Test
    void enforcesMinLengthForFilledOptionalText() {
        WorkflowFormSchema schema = schema(textField("optionalName", false, 2, 160));

        assertThatThrownBy(() -> validator.validateForSubmit(schema, Map.of("optionalName", "A")))
                .isInstanceOf(WorkflowFormException.class)
                .hasMessageContaining("optionalName text is shorter than the configured minimum");
    }

    private static WorkflowFormSchema schema(WorkflowFormField field) {
        return new WorkflowFormSchema("name_check_review", 1, List.of(field));
    }

    private static WorkflowFormField jsonObjectField() {
        return new WorkflowFormField(
                "group",
                WorkflowFormFieldType.JSON_OBJECT,
                WorkflowFormStorage.EXTENSION,
                "结果分组",
                true,
                WorkflowFormSensitivity.NORMAL,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                List.of(),
                List.of()
        );
    }

    private static WorkflowFormField textField(String key, boolean required, Integer minLength, Integer maxLength) {
        return new WorkflowFormField(
                key,
                WorkflowFormFieldType.TEXT,
                WorkflowFormStorage.CORE,
                "文本",
                required,
                WorkflowFormSensitivity.NORMAL,
                minLength,
                maxLength,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                List.of(),
                List.of()
        );
    }
}
