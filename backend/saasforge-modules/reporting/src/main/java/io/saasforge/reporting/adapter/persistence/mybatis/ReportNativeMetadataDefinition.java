package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionEntity;
import java.util.List;

public final class ReportNativeMetadataDefinition {
    private ReportNativeMetadataDefinition() { }
    public static final NativeMetadataContentDefinition<ReportVersionEntity> CONTENT = NativeMetadataContentDefinition.create(
            "REPORT_VERSION", "报表版本正文", List.of(new MetadataBodyField<>("definition_json",
                    ReportVersionEntity::getDefinitionJson, ReportVersionEntity::setDefinitionJson)), row -> {
                if (row.getAppId() == null || row.getReportDefinitionId() == null || row.getId() == null
                        || row.getVersionNo() < 0 || row.getDefinitionContentDigest() == null) return null;
                return new MetadataContentReference(new MetadataIdentity(MetadataScope.APP, row.getAppId(),
                        "REPORT_VERSION", row.getReportDefinitionId().toString()), row.getId(),
                        Long.toString(row.getVersionNo()), 1, null, null);
            });
}
