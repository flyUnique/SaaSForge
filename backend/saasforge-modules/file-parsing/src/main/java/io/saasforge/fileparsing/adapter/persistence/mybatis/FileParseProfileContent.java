package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class FileParseProfileContent {
    public static final NativeMetadataContentDefinition<FileParseProfileVersionEntity> DEFINITION = NativeMetadataContentDefinition.create(
            "FILE_PARSE_PROFILE", "文件解析配置正文", List.of(
                    new MetadataBodyField<>("input_policy", row -> row.inputPolicy, (row, value) -> row.inputPolicy = value),
                    new MetadataBodyField<>("stage_config", row -> row.stageConfig, (row, value) -> row.stageConfig = value),
                    new MetadataBodyField<>("output_schema", row -> row.outputSchema, (row, value) -> row.outputSchema = value),
                    new MetadataBodyField<>("quality_policy", row -> row.qualityPolicy, (row, value) -> row.qualityPolicy = value),
                    new MetadataBodyField<>("review_policy", row -> row.reviewPolicy, (row, value) -> row.reviewPolicy = value),
                    new MetadataBodyField<>("retention_policy", row -> row.retentionPolicy, (row, value) -> row.retentionPolicy = value)),
            row -> row.rowVersionNo == null ? null : new MetadataContentReference(new MetadataIdentity(MetadataScope.APP,
                    row.appId, "FILE_PARSE_PROFILE", row.profileId.toString()), row.id, row.rowVersionNo.toString(), 1, null, null));
    private FileParseProfileContent() { }
}
