package io.saasforge.iam.adapter.persistence.mybatis.initialization;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class IamInitializationContent {
    public static final NativeMetadataContentDefinition<IamTenantAppInitializationTemplateVersionEntity> DEFINITION = NativeMetadataContentDefinition.create(
            "IAM_INITIALIZATION_TEMPLATE", "IAM 初始化发布定义正文", List.of(
                    new MetadataBodyField<>("role_definitions", IamTenantAppInitializationTemplateVersionEntity::getRoleDefinitions, IamTenantAppInitializationTemplateVersionEntity::setRoleDefinitions),
                    new MetadataBodyField<>("data_scope_definitions", IamTenantAppInitializationTemplateVersionEntity::getDataScopeDefinitions, IamTenantAppInitializationTemplateVersionEntity::setDataScopeDefinitions),
                    new MetadataBodyField<>("role_permission_grants", IamTenantAppInitializationTemplateVersionEntity::getRolePermissionGrants, IamTenantAppInitializationTemplateVersionEntity::setRolePermissionGrants),
                    new MetadataBodyField<>("role_data_scope_grants", IamTenantAppInitializationTemplateVersionEntity::getRoleDataScopeGrants, IamTenantAppInitializationTemplateVersionEntity::setRoleDataScopeGrants)),
            row -> row.getPublicationDigest() == null ? null : new MetadataContentReference(new MetadataIdentity(MetadataScope.APP,
                    row.getAppId(), "IAM_INITIALIZATION_TEMPLATE", row.getTemplateId().toString()), row.getId(), row.getPublicationDigest(), 1, null, null));
    private IamInitializationContent() { }
}
