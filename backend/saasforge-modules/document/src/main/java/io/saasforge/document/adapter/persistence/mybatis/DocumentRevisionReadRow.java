package io.saasforge.document.adapter.persistence.mybatis;

import io.saasforge.document.domain.DocumentTemplateRevision;
import java.time.Instant;

/** Live revision descriptor; snapshot is hydrated only after the exact content reference has been selected. */
public final class DocumentRevisionReadRow {
    public Long id;
    public Long appId;
    public Long templateId;
    public long revisionNo;
    public String snapshotJson;
    public String digest;
    public String changedByType;
    public Long changedBy;
    public String executionReference;
    public Instant changedAt;

    public static DocumentRevisionReadRow from(DocumentTemplateRevision revision) {
        var row = new DocumentRevisionReadRow();
        row.id = revision.id(); row.appId = revision.appId(); row.templateId = revision.templateId();
        row.revisionNo = revision.revisionNo(); row.snapshotJson = revision.snapshotJson(); row.digest = revision.digest();
        row.changedByType = revision.changedByType(); row.changedBy = revision.changedBy();
        row.executionReference = revision.executionReference(); row.changedAt = revision.changedAt();
        return row;
    }

    public DocumentTemplateRevision toDomain() {
        return new DocumentTemplateRevision(id, appId, templateId, revisionNo, snapshotJson, digest,
                changedByType, changedBy, executionReference, changedAt);
    }
}
