package io.saasforge.workflow.core.form;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowFormSchemaValidatorTest {

    private final WorkflowFormSchemaValidator validator = new WorkflowFormSchemaValidator();

    @Test
    void validatesRuntimeSchemaAgainstHandlerContract() {
        WorkflowFormSchema schema = schema(
                coreField("companyNameEn", WorkflowFormFieldType.TEXT, true),
                extensionField("customerRemark", WorkflowFormFieldType.TEXTAREA)
        );

        assertThatCode(() -> validator.validate(schema, contract())).doesNotThrowAnyException();
    }

    @Test
    void roundTripsSchemaUsingStableFormMap() {
        WorkflowFormSchema schema = schema(
                coreField("companyNameEn", WorkflowFormFieldType.TEXT, true),
                new WorkflowFormField(
                        "shareCapital",
                        WorkflowFormFieldType.DECIMAL,
                        WorkflowFormStorage.EXTENSION,
                        "注册资本",
                        false,
                        WorkflowFormSensitivity.NORMAL,
                        null,
                        null,
                        BigDecimal.ZERO,
                        new BigDecimal("999999999.99"),
                        2,
                        null,
                        null,
                        List.of(),
                        null,
                        List.of(new WorkflowFormCondition(
                                "companyNameEn",
                                WorkflowFormConditionOperator.NOT_EMPTY,
                                null
                        )),
                        List.of()
                )
        );

        Map<String, Object> encoded = WorkflowFormSchemaCodec.encode(schema);
        WorkflowFormSchema decoded = WorkflowFormSchemaCodec.decodeFromNodeConfig(Map.of("form", encoded))
                .orElseThrow();

        assertThat(decoded).isEqualTo(schema);
        assertThat(WorkflowFormSchemaCodec.decodeFromNodeConfig(Map.of("unrelated", "value"))).isEmpty();
    }

    @Test
    void rejectsDuplicateAndMissingCoreFields() {
        WorkflowFormSchema duplicate = schema(
                coreField("companyNameEn", WorkflowFormFieldType.TEXT, true),
                coreField("companyNameEn", WorkflowFormFieldType.TEXT, true)
        );
        WorkflowFormSchema missing = schema(extensionField("customerRemark", WorkflowFormFieldType.TEXT));

        assertValidationFailure(duplicate, "companyNameEn", "DUPLICATE_FIELD");
        assertValidationFailure(missing, "companyNameEn", "REQUIRED_CORE_FIELD_MISSING");
    }

    @Test
    void rejectsDeletionOfOptionalCoreContractFields() {
        WorkflowFormContract contract = new WorkflowFormContract(
                "company_registration",
                1,
                3,
                Map.of(
                        "companyNameEn", WorkflowFormFieldType.TEXT,
                        "internalReference", WorkflowFormFieldType.TEXT
                ),
                Set.of("companyNameEn"),
                Map.of(
                        "companyNameEn", Set.of(WorkflowFormSensitivity.NORMAL),
                        "internalReference", Set.of(WorkflowFormSensitivity.NORMAL)
                ),
                true,
                Set.of(WorkflowFormFieldType.TEXT, WorkflowFormFieldType.TEXTAREA),
                Set.of(WorkflowFormSensitivity.NORMAL),
                Set.of(),
                Set.of()
        );

        assertThatThrownBy(() -> validator.validate(
                schema(coreField("companyNameEn", WorkflowFormFieldType.TEXT, true)),
                contract
        )).isInstanceOf(WorkflowFormException.class)
                .satisfies(error -> assertFieldError(
                        (WorkflowFormException) error,
                        "internalReference",
                        "CORE_FIELD_MISSING"
                ));
    }

    @Test
    void rejectsWeakenedOrIncompatibleCoreFields() {
        WorkflowFormSchema optional = schema(coreField("companyNameEn", WorkflowFormFieldType.TEXT, false));
        WorkflowFormSchema wrongType = schema(coreField("companyNameEn", WorkflowFormFieldType.INTEGER, true));

        assertValidationFailure(optional, "companyNameEn", "REQUIRED_CORE_FIELD_OPTIONAL");
        assertValidationFailure(wrongType, "companyNameEn", "CORE_FIELD_TYPE_MISMATCH");
    }

    @Test
    void rejectsForbiddenOrUnsupportedExtensionFields() {
        WorkflowFormSchema extension = schema(
                coreField("companyNameEn", WorkflowFormFieldType.TEXT, true),
                extensionField("registrationDate", WorkflowFormFieldType.DATE)
        );

        WorkflowFormContract extensionsForbidden = new WorkflowFormContract(
                "company_registration",
                1,
                3,
                Map.of("companyNameEn", WorkflowFormFieldType.TEXT),
                Set.of("companyNameEn"),
                Map.of("companyNameEn", Set.of(WorkflowFormSensitivity.NORMAL)),
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of()
        );

        assertThatThrownBy(() -> validator.validate(extension, extensionsForbidden))
                .isInstanceOf(WorkflowFormException.class)
                .satisfies(error -> assertFieldError((WorkflowFormException) error,
                        "registrationDate", "EXTENSION_NOT_ALLOWED"));
        assertValidationFailure(extension, "registrationDate", "EXTENSION_TYPE_NOT_ALLOWED");
    }

    @Test
    void rejectsUnknownConditionFieldsAndUnsupportedSchemaVersion() {
        WorkflowFormField conditional = copyWithConditions(
                coreField("companyNameEn", WorkflowFormFieldType.TEXT, true),
                List.of(new WorkflowFormCondition(
                        "unknownField",
                        WorkflowFormConditionOperator.EQUALS,
                        "yes"
                )),
                List.of()
        );
        WorkflowFormSchema unknownCondition = schema(conditional);
        WorkflowFormSchema obsolete = new WorkflowFormSchema(
                "company_registration",
                4,
                List.of(coreField("companyNameEn", WorkflowFormFieldType.TEXT, true))
        );

        assertValidationFailure(unknownCondition, "companyNameEn.visibleWhen", "UNKNOWN_CONDITION_FIELD");
        assertValidationFailure(obsolete, "schemaVersion", "UNSUPPORTED_SCHEMA_VERSION");
    }

    @Test
    void rejectsUnsafeFieldConfiguration() {
        WorkflowFormField hiddenRequiredCore = copyWithConditions(
                coreField("companyNameEn", WorkflowFormFieldType.TEXT, true),
                List.of(new WorkflowFormCondition(
                        "companyNameEn",
                        WorkflowFormConditionOperator.NOT_EMPTY,
                        null
                )),
                List.of()
        );
        WorkflowFormField restrictedDefault = new WorkflowFormField(
                "secret",
                WorkflowFormFieldType.TEXT,
                WorkflowFormStorage.EXTENSION,
                "秘密",
                false,
                WorkflowFormSensitivity.RESTRICTED,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                "must-not-be-stored",
                List.of(),
                List.of()
        );
        WorkflowFormField invalidSelect = new WorkflowFormField(
                "industry",
                WorkflowFormFieldType.SELECT,
                WorkflowFormStorage.EXTENSION,
                "行业",
                false,
                WorkflowFormSensitivity.PERSONAL,
                null,
                null,
                null,
                null,
                2,
                "raw-regex-is-not-a-code!",
                "industries",
                List.of("consulting"),
                null,
                List.of(),
                List.of()
        );

        assertValidationFailure(schema(hiddenRequiredCore), "companyNameEn.visibleWhen",
                "REQUIRED_CORE_FIELD_CANNOT_BE_HIDDEN");
        assertValidationFailure(schema(
                coreField("companyNameEn", WorkflowFormFieldType.TEXT, true), restrictedDefault),
                "secret.defaultValue", "SENSITIVE_DEFAULT_NOT_ALLOWED");
        WorkflowFormException error = validationFailure(schema(
                coreField("companyNameEn", WorkflowFormFieldType.TEXT, true), invalidSelect));
        assertThat(fieldErrors(error))
                .extracting(entry -> entry.get("code"))
                .contains("OPTIONS_AND_DICTIONARY_CONFLICT", "DECIMAL_SCALE_NOT_ALLOWED",
                        "FORMAT_CODE_NOT_ALLOWED", "DICTIONARY_CODE_NOT_ALLOWED",
                        "EXTENSION_SENSITIVITY_NOT_ALLOWED");
    }

    @Test
    void exposesStableExceptionFactoriesWithoutRejectedValues() {
        WorkflowFormException error = WorkflowFormException.validationFailed(List.of(
                new WorkflowFormFieldError("companyNameEn", "REQUIRED", "英文名称不能为空")
        ));

        assertThat(error.errorCode()).isEqualTo("WORKFLOW_FORM_VALIDATION_FAILED");
        assertThat(error.details()).containsOnlyKeys("fieldErrors");
        assertThat(fieldErrors(error).getFirst())
                .containsOnlyKeys("field", "code", "message")
                .doesNotContainKey("rejectedValue");
        assertThat(WorkflowFormException.notFound().errorCode()).isEqualTo("WORKFLOW_FORM_NOT_FOUND");
        assertThat(WorkflowFormException.notConfigured(1L).errorCode())
                .isEqualTo("WORKFLOW_FORM_NOT_CONFIGURED");
        assertThat(WorkflowFormException.handlerNotFound("missing").errorCode())
                .isEqualTo("WORKFLOW_FORM_HANDLER_NOT_FOUND");
        assertThat(WorkflowFormException.schemaOutdated(3).errorCode())
                .isEqualTo("WORKFLOW_FORM_SCHEMA_OUTDATED");
        assertThat(WorkflowFormException.revisionConflict("revision").errorCode())
                .isEqualTo("WORKFLOW_FORM_REVISION_CONFLICT");
        assertThat(WorkflowFormException.nodeNotOperable("node").errorCode())
                .isEqualTo("WORKFLOW_NODE_NOT_OPERABLE");
        assertThat(WorkflowFormException.duplicateSubmission("node").errorCode())
                .isEqualTo("WORKFLOW_FORM_DUPLICATE_SUBMISSION");
    }

    private WorkflowFormContract contract() {
        return new WorkflowFormContract(
                "company_registration",
                1,
                3,
                Map.of("companyNameEn", WorkflowFormFieldType.TEXT),
                Set.of("companyNameEn"),
                Map.of("companyNameEn", Set.of(WorkflowFormSensitivity.NORMAL)),
                true,
                Set.of(WorkflowFormFieldType.TEXT, WorkflowFormFieldType.TEXTAREA),
                Set.of(WorkflowFormSensitivity.NORMAL),
                Set.of(),
                Set.of()
        );
    }

    private WorkflowFormSchema schema(WorkflowFormField... fields) {
        return new WorkflowFormSchema("company_registration", 1, List.of(fields));
    }

    private WorkflowFormField coreField(String key, WorkflowFormFieldType type, boolean required) {
        return field(key, type, WorkflowFormStorage.CORE, required);
    }

    private WorkflowFormField extensionField(String key, WorkflowFormFieldType type) {
        return field(key, type, WorkflowFormStorage.EXTENSION, false);
    }

    private WorkflowFormField field(
            String key,
            WorkflowFormFieldType type,
            WorkflowFormStorage storage,
            boolean required
    ) {
        return new WorkflowFormField(
                key,
                type,
                storage,
                key,
                required,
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

    private WorkflowFormField copyWithConditions(
            WorkflowFormField field,
            List<WorkflowFormCondition> visibleWhen,
            List<WorkflowFormCondition> requiredWhen
    ) {
        return new WorkflowFormField(
                field.key(),
                field.type(),
                field.storage(),
                field.label(),
                field.required(),
                field.sensitivity(),
                field.minLength(),
                field.maxLength(),
                field.minimum(),
                field.maximum(),
                field.decimalScale(),
                field.formatCode(),
                field.dictionaryCode(),
                field.options(),
                field.defaultValue(),
                visibleWhen,
                requiredWhen
        );
    }

    private void assertValidationFailure(WorkflowFormSchema schema, String field, String code) {
        assertFieldError(validationFailure(schema), field, code);
    }

    private WorkflowFormException validationFailure(WorkflowFormSchema schema) {
        try {
            validator.validate(schema, contract());
            throw new AssertionError("Expected validation to fail");
        } catch (WorkflowFormException exception) {
            return exception;
        }
    }

    private void assertFieldError(WorkflowFormException error, String field, String code) {
        assertThat(fieldErrors(error)).anySatisfy(entry -> {
            assertThat(entry.get("field")).isEqualTo(field);
            assertThat(entry.get("code")).isEqualTo(code);
        });
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> fieldErrors(WorkflowFormException error) {
        return (List<Map<String, Object>>) error.details().get("fieldErrors");
    }
}
