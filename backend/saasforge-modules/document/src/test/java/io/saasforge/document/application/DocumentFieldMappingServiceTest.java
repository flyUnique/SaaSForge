package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentFieldMappingRule;
import io.saasforge.document.domain.DocumentFieldMappingType;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentValueTransform;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentFieldMappingServiceTest {

    @Test
    void mapsNestedBusinessDataAndBuildsRequiredFields() {
        DocumentTemplateMappingDefinition definition = definition(List.of(
                text("company_name", "company.nameEnglish", true, List.of(
                        DocumentValueTransform.TRIM,
                        DocumentValueTransform.UPPERCASE
                )),
                text("director_1", "directors[0].name", false, List.of(DocumentValueTransform.TRIM)),
                checkbox("private_company", "company.privateCompany", false),
                checkbox("not_private_company", "company.privateCompany", true)
        ));

        DocumentFieldMappingResult result = new DocumentFieldMappingService().map(definition, Map.of(
                "company", Map.of("nameEnglish", "  Sample Ltd ", "privateCompany", true),
                "directors", List.of(Map.of("name", "  Ada Chan "))
        ));

        assertThat(result.fields()).containsEntry("company_name", "SAMPLE LTD")
                .containsEntry("director_1", "Ada Chan")
                .containsEntry("private_company", "On")
                .containsEntry("not_private_company", "Off");
        assertThat(result.requiredFields()).containsExactly("company_name");
    }

    @Test
    void usesDefaultValueWhenSourcePathIsMissing() {
        DocumentTemplateMappingDefinition definition = definition(List.of(
                text("company_name", "company.nameEnglish", true, List.of())
        ));

        DocumentFieldMappingResult result = new DocumentFieldMappingService().map(
                definition,
                Map.of("company", Map.of())
        );

        assertThat(result.fields()).containsEntry("company_name", "N/A");
    }

    @Test
    void rejectsMissingRequiredSourceValue() {
        DocumentTemplateMappingDefinition definition = new DocumentTemplateMappingDefinition(List.of(
                new DocumentFieldMappingRule(
                        "company_name",
                        "company.nameEnglish",
                        DocumentFieldMappingType.TEXT,
                        true,
                        null,
                        List.of(),
                        null,
                        null,
                        false
                )
        ));

        assertThatThrownBy(() -> new DocumentFieldMappingService().map(definition, Map.of("company", Map.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("required document mapping value is missing: targetField=company_name, sourcePath=company.nameEnglish");
    }

    @Test
    void rejectsDuplicateTargetFields() {
        assertThatThrownBy(() -> definition(List.of(
                text("company_name", "company.nameEnglish", false, List.of()),
                text("company_name", "company.nameChinese", false, List.of())
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("duplicate targetField: company_name");
    }

    @Test
    void emptyMappingDefinitionPassesTopLevelScalarBusinessDataThroughAsDirectFields() {
        DocumentFieldMappingResult result = new DocumentFieldMappingService().map(
                new DocumentTemplateMappingDefinition(List.of()),
                Map.of(
                        "contractNo", "CTR-001",
                        "partyBName", "示例外部成员",
                        "nested", Map.of("ignored", true),
                        "items", List.of("ignored"),
                        "blank", ""
                )
        );

        assertThat(result.fields())
                .containsEntry("contractNo", "CTR-001")
                .containsEntry("partyBName", "示例外部成员")
                .containsEntry("blank", "")
                .doesNotContainKeys("nested", "items");
        assertThat(result.requiredFields()).isEmpty();
    }

    private static DocumentTemplateMappingDefinition definition(List<DocumentFieldMappingRule> fields) {
        return new DocumentTemplateMappingDefinition(fields);
    }

    private static DocumentFieldMappingRule text(
            String targetField,
            String sourcePath,
            boolean required,
            List<DocumentValueTransform> transforms
    ) {
        return new DocumentFieldMappingRule(
                targetField,
                sourcePath,
                DocumentFieldMappingType.TEXT,
                required,
                "N/A",
                transforms,
                null,
                null,
                false
        );
    }

    private static DocumentFieldMappingRule checkbox(String targetField, String sourcePath, boolean invertBoolean) {
        return new DocumentFieldMappingRule(
                targetField,
                sourcePath,
                DocumentFieldMappingType.CHECKBOX,
                false,
                null,
                List.of(),
                "On",
                "Off",
                invertBoolean
        );
    }
}
