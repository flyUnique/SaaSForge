package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class ExchangeNativeMetadataDefinitions {
    private ExchangeNativeMetadataDefinitions() { }
    public static final NativeMetadataContentDefinition<DataSourceVersionEntity> EXCHANGE_DATA_SOURCE = NativeMetadataContentDefinition.create(
            "EXCHANGE_DATA_SOURCE", "数据源版本非凭据定义", List.of(new MetadataBodyField<>("resource_policy", DataSourceVersionEntity::getResourcePolicyJson, DataSourceVersionEntity::setResourcePolicyJson)), row -> {
                if (row.getOwnerAppId() == null || row.getDataSourceId() == null || row.getId() == null
                        || row.getContentDigest() == null || row.getContentDigest().isBlank()) return null;
                MetadataScope scope;
                if ("APP".equals(row.getOwnerScope()) && row.getOwnerTenantId() == null) scope = MetadataScope.APP;
                else if ("TENANT".equals(row.getOwnerScope()) && row.getOwnerTenantId() != null) scope = MetadataScope.TENANT;
                else return null;
                return new MetadataContentReference(new MetadataIdentity(scope, row.getOwnerAppId(), row.getOwnerTenantId(),
                        "EXCHANGE_DATA_SOURCE", row.getDataSourceId().toString()), row.getId(), row.getContentDigest(), 1, null, null);
            });

    public static final NativeMetadataContentDefinition<QueryVersionEntity> EXCHANGE_QUERY_VERSION = NativeMetadataContentDefinition.create(
            "EXCHANGE_QUERY_VERSION", "查询版本定义", List.of(new MetadataBodyField<>("query_sql", QueryVersionEntity::getSql, QueryVersionEntity::setSql),
                    new MetadataBodyField<>("security_scope_contract", QueryVersionEntity::getSecurityScopeContractJson, QueryVersionEntity::setSecurityScopeContractJson),
                    new MetadataBodyField<>("parameter_schema", QueryVersionEntity::getParameterSchemaJson, QueryVersionEntity::setParameterSchemaJson),
                    new MetadataBodyField<>("output_schema", QueryVersionEntity::getOutputSchemaJson, QueryVersionEntity::setOutputSchemaJson)), row -> {
                if (row.getOwnerAppId() == null || row.getQueryId() == null || row.getId() == null
                        || row.getContentDigest() == null || row.getContentDigest().isBlank()) return null;
                MetadataScope scope;
                if ("APP".equals(row.getOwnerScope()) && row.getOwnerTenantId() == null) scope = MetadataScope.APP;
                else if ("TENANT".equals(row.getOwnerScope()) && row.getOwnerTenantId() != null) scope = MetadataScope.TENANT;
                else return null;
                return new MetadataContentReference(new MetadataIdentity(scope, row.getOwnerAppId(), row.getOwnerTenantId(),
                        "EXCHANGE_QUERY_VERSION", row.getQueryId().toString()), row.getId(), row.getContentDigest(), 1, null, null);
            });

    public static final NativeMetadataContentDefinition<TemplateVersionEntity> EXCHANGE_TEMPLATE = NativeMetadataContentDefinition.create(
            "EXCHANGE_TEMPLATE", "交换模板版本定义", List.of(new MetadataBodyField<>("definition", TemplateVersionEntity::getDefinitionJson, TemplateVersionEntity::setDefinitionJson)), row -> {
                if (row.getOwnerAppId() == null || row.getTemplateId() == null || row.getId() == null
                        || row.getContentDigest() == null || row.getContentDigest().isBlank()) return null;
                MetadataScope scope;
                if ("APP".equals(row.getOwnerScope()) && row.getOwnerTenantId() == null) scope = MetadataScope.APP;
                else if ("TENANT".equals(row.getOwnerScope()) && row.getOwnerTenantId() != null) scope = MetadataScope.TENANT;
                else return null;
                return new MetadataContentReference(new MetadataIdentity(scope, row.getOwnerAppId(), row.getOwnerTenantId(),
                        "EXCHANGE_TEMPLATE", row.getTemplateId().toString()), row.getId(), row.getContentDigest(), 1, null, null);
            });
}
