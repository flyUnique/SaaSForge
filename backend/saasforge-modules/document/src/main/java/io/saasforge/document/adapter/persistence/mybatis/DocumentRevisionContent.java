package io.saasforge.document.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class DocumentRevisionContent {
    public static final NativeMetadataContentDefinition<DocumentRevisionReadRow> DEFINITION = NativeMetadataContentDefinition.create(
            "DOCUMENT_TEMPLATE", "文档模板与映射发布正文", List.of(
                    new MetadataBodyField<>("snapshot_json", row -> row.snapshotJson, (row, value) -> row.snapshotJson = value)),
            row -> new MetadataContentReference(new MetadataIdentity(MetadataScope.APP, row.appId,
                    "DOCUMENT_TEMPLATE", row.templateId.toString()), row.id, row.digest, 1, null, null));
    private DocumentRevisionContent() { }
}
