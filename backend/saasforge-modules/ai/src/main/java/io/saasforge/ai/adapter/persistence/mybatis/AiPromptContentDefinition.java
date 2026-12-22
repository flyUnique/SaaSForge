package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class AiPromptContentDefinition {
    public static final String COLUMNS = "id,app_id,tenant_id,use_case_code,template_version,system_prompt_template,user_prompt_template,variable_schema_json,output_json_schema,temperature,max_output_tokens,status,created_by,updated_by,created_at,updated_at,version_no";
    public static final NativeMetadataContentDefinition<AiPromptTemplateEntity> DEFINITION = NativeMetadataContentDefinition.create(
            "AI_PROMPT", "AI 提示词正文", "ai-prompt-content", List.of(
                    new MetadataBodyField<>("system_prompt_template", row -> row.systemPromptTemplate, (row, value) -> row.systemPromptTemplate = value),
                    new MetadataBodyField<>("user_prompt_template", row -> row.userPromptTemplate, (row, value) -> row.userPromptTemplate = value),
                    new MetadataBodyField<>("variable_schema_json", row -> row.variableSchemaJson, (row, value) -> row.variableSchemaJson = value),
                    new MetadataBodyField<>("output_json_schema", row -> row.outputJsonSchema, (row, value) -> row.outputJsonSchema = value)),
            row -> row.versionNo == null ? null : new MetadataContentReference(new MetadataIdentity(
                    row.tenantId == null ? MetadataScope.APP : MetadataScope.TENANT, row.appId, row.tenantId, "AI_PROMPT", row.useCaseCode),
                    row.id, Long.toString(row.versionNo), 1, null, null));

    private AiPromptContentDefinition() { }
}
