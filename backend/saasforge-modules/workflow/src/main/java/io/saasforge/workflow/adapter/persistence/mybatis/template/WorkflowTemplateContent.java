package io.saasforge.workflow.adapter.persistence.mybatis.template;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class WorkflowTemplateContent {
    public static final String DESCRIPTOR_COLUMNS = "id,app_id,tenant_id,flow_code,flow_name,flow_mode,version,status,"
            + "service_scope,content_hash,description,published_at,published_by,created_at,updated_at,version_no,"
            + "created_by_type,created_by_id,created_execution_reference,"
            + "updated_by_type,updated_by_id,updated_execution_reference";
    public static final NativeMetadataContentDefinition<WorkflowTemplateEntity> DEFINITION = NativeMetadataContentDefinition.create(
            "WORKFLOW_TEMPLATE", "工作流模板正文", List.of(
                    new MetadataBodyField<>("nodes_payload", WorkflowTemplateEntity::getNodesPayload, WorkflowTemplateEntity::setNodesPayload),
                    new MetadataBodyField<>("config_payload", WorkflowTemplateEntity::getConfigPayload, WorkflowTemplateEntity::setConfigPayload),
                    new MetadataBodyField<>("graph_payload", WorkflowTemplateEntity::getGraphPayload, WorkflowTemplateEntity::setGraphPayload),
                    new MetadataBodyField<>("compiled_payload", WorkflowTemplateEntity::getCompiledPayload, WorkflowTemplateEntity::setCompiledPayload),
                    new MetadataBodyField<>("designer_payload", WorkflowTemplateEntity::getDesignerPayload, WorkflowTemplateEntity::setDesignerPayload)),
            row -> new MetadataContentReference(new MetadataIdentity(row.getTenantId() == null ? MetadataScope.APP : MetadataScope.TENANT,
                    row.getAppId(), row.getTenantId(), "WORKFLOW_TEMPLATE", row.getFlowCode()), row.getId(),
                    Long.toString(row.getVersionNo()), 1, null, null));

    private WorkflowTemplateContent() { }
}
