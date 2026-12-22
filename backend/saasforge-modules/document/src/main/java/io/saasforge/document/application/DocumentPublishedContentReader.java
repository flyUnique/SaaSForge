package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentTemplateContent;

import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import java.util.List;
import java.util.Optional;

public final class DocumentPublishedContentReader {
    public record Published(Long revisionId, DocumentTemplateContent content) { }

    private final DocumentTemplateRevisionRepository revisions;
    private final DocumentTemplateContentCodec codec;

    public DocumentPublishedContentReader(DocumentTemplateRevisionRepository revisions, DocumentTemplateContentCodec codec) {
        this.revisions = revisions;
        this.codec = codec;
    }

    public Optional<DocumentTemplateContent> find(Long appId, Long templateId) {
        requireApp(appId);
        return revisions.published(appId, templateId).map(this::decode);
    }

    /** Reads the single published snapshot selected by the App/code/version unique index. */
    public Optional<DocumentTemplateContent> findByKey(Long appId, String templateCode, String templateVersion) {
        requireApp(appId);
        if (templateCode == null || templateCode.isBlank() || templateVersion == null || templateVersion.isBlank()) {
            throw new IllegalArgumentException("Template code and version required");
        }
        return revisions.publishedByKey(appId, templateCode, templateVersion).map(this::decode);
    }

    /** Resolves an explicitly pinned revision that has actually been published; never falls back to the current authoring or published head. */
    public Optional<DocumentTemplateContent> exactPublished(Long appId, Long templateId, Long revisionId) {
        requireApp(appId);
        if (revisionId == null || revisionId <= 0) throw new IllegalArgumentException("Pinned document revision required");
        return revisions.findPublishedRevision(appId, templateId, revisionId).map(this::decode);
    }

    public Optional<Published> findPublished(Long appId, Long templateId) {
        requireApp(appId);
        return revisions.published(appId, templateId).map(revision -> new Published(revision.id(), decode(revision)));
    }

    public List<Published> listPublished(Long appId) {
        requireApp(appId);
        return revisions.listPublished(appId).stream().map(revision -> new Published(revision.id(), decode(revision))).toList();
    }

    public List<DocumentTemplateContent> list(Long appId) {
        requireApp(appId);
        return revisions.listPublished(appId).stream().map(this::decode).toList();
    }

    private DocumentTemplateContent decode(DocumentTemplateRevision revision) {
        if (!codec.digest(revision.snapshotJson()).equals(revision.digest())) throw new IllegalStateException("DOCUMENT_REVISION_DIGEST_MISMATCH");
        var content = codec.decode(revision.snapshotJson());
        if (!content.template().appId().equals(revision.appId()) || !content.template().id().equals(revision.templateId())) {
            throw new IllegalStateException("DOCUMENT_REVISION_SCOPE_MISMATCH");
        }
        return content;
    }

    private static void requireApp(Long appId) {
        if (appId == null || appId <= 0) throw new IllegalArgumentException("Positive App required");
    }
}
