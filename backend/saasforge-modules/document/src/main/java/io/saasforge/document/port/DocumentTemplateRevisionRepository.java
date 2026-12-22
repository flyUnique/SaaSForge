package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateRevision;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface DocumentTemplateRevisionRepository {
    record Head(Long appId, Long templateId, long rowVersionNo, long revisionNo, Long draftRevisionId, Long publishedRevisionId) { }
    Optional<Head> head(Long appId, Long templateId);
    Optional<Head> lock(Long appId, Long templateId);
    Optional<DocumentTemplateRevision> find(Long appId, Long templateId, Long revisionId);
    List<DocumentTemplateRevision> list(Long appId, Long templateId, int offset, int limit);
    long count(Long appId, Long templateId);
    Optional<DocumentTemplateRevision> published(Long appId, Long templateId);
    Optional<DocumentTemplateRevision> publishedByKey(Long appId, String templateCode, String templateVersion);
    Optional<DocumentTemplateRevision> findPublishedRevision(Long appId, Long templateId, Long revisionId);
    List<DocumentTemplateRevision> listPublished(Long appId);
    Optional<DocumentTemplateRevision> findPublishedSource(Long appId, Long templateId, Long fileOwnerTenantId, String fileCode);
    void append(DocumentTemplateRevision revision, long expectedRowVersionNo);
    void publish(Long appId, Long templateId, Long revisionId, long expectedRowVersionNo, Long actorId, Instant at);
}
