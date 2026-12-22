package io.saasforge.contract.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class ContractTemplateContent {
    public static final String DESCRIPTOR_COLUMNS = "id,app_id,template_id,version_no,version_name,status,document_template_id,document_revision_id,document_mapping_id,validation_status,validation_errors,change_summary,created_by,updated_by,submitted_by,published_by,retired_by,created_at,updated_at,submitted_at,published_at,retired_at,row_version_no,preview_input_hash,preview_pdf_checksum,preview_page_count,previewed_at";
    public static final NativeMetadataContentDefinition<ContractTemplateVersionEntity> DEFINITION = NativeMetadataContentDefinition.create(
            "CONTRACT_TEMPLATE", "合同模板定义正文", List.of(
                    new MetadataBodyField<>("variable_schema", ContractTemplateVersionEntity::getVariableSchema, ContractTemplateVersionEntity::setVariableSchema),
                    new MetadataBodyField<>("signer_schema", ContractTemplateVersionEntity::getSignerSchema, ContractTemplateVersionEntity::setSignerSchema),
                    new MetadataBodyField<>("sign_field_schema", ContractTemplateVersionEntity::getSignFieldSchema, ContractTemplateVersionEntity::setSignFieldSchema),
                    new MetadataBodyField<>("sample_data", ContractTemplateVersionEntity::getSampleData, ContractTemplateVersionEntity::setSampleData)),
            row -> row.getRowVersionNo() == null ? null : new MetadataContentReference(new MetadataIdentity(MetadataScope.APP,
                    row.getAppId(), "CONTRACT_TEMPLATE", row.getTemplateId().toString()), row.getId(), row.getRowVersionNo().toString(), 1, null, null));
    private ContractTemplateContent() { }
}
