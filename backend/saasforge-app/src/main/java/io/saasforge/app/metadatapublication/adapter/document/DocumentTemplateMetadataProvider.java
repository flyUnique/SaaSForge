package io.saasforge.app.metadatapublication.adapter.document;

import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplatePublicationService;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class DocumentTemplateMetadataProvider implements MetadataVersionProvider, MetadataPublicationProvider {
    private final DocumentTemplateRevisionRepository revisions;
    private final DocumentTemplatePublicationService publications;
    private final DocumentTemplateContentCodec codec;
    private final NativeMetadataVersionSupport support;
    public DocumentTemplateMetadataProvider(DocumentTemplateRevisionRepository revisions, DocumentTemplatePublicationService publications,
            DocumentTemplateContentCodec codec, MetadataSnapshotCodec snapshots) {
        this.revisions = revisions; this.publications = publications; this.codec = codec;
        this.support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP), snapshots.withMaximumBytes(maximumSnapshotBytes()));
    }
    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() { return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_ALIAS,Set.of(MetadataScope.APP),"DOCUMENT_TEMPLATE_PUBLISHED_REVISION",false,false,"DOCUMENT_PUBLICATION_IS_NATIVE_AUTHORITY",null); }
    @Override public String resourceType() { return "DOCUMENT_TEMPLATE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        publications.requireRead(context);
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        var head = publications.head(identity.appId(), templateId(identity));
        var revision = revisions.find(identity.appId(), head.templateId(), revisionId).orElseThrow(DocumentTemplateMetadataProvider::notFound);
        return view(identity, head, revision);
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var head = publications.head(identity.appId(), templateId(identity));
        return new MetadataRevisionPage(revisions.list(identity.appId(), head.templateId(), offset, pageSize).stream()
                .map(revision -> view(identity, head, revision)).toList(), revisions.count(identity.appId(), head.templateId()));
    }
    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        support.requireReadContext(context, revision.identity());
        try { publications.requireManage(context); }
        catch (ApplicationException denied) {
            if (denied.errorType() != ErrorType.FORBIDDEN) throw denied;
            return List.of(new Capability(Action.PUBLISH, "发布", false, "缺少文档模板管理权限"));
        }
        return List.of(new Capability(Action.PUBLISH, "发布", "DRAFT".equals(revision.lifecycle()),
                "DRAFT".equals(revision.lifecycle()) ? null : "仅当前草稿可以发布"));
    }
    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        if (action != Action.PUBLISH) throw new IllegalArgumentException("Unsupported document publication action");
        var current = get(context, expected.identity(), expected.id());
        if (!Objects.equals(current.contentRevision(), expected.contentRevision()) || !"DRAFT".equals(current.lifecycle())) {
            throw new ApplicationException(ErrorType.CONFLICT, "DOCUMENT_PUBLICATION_CONFLICT", "Document draft changed");
        }
        var row = revisions.find(expected.identity().appId(), templateId(expected.identity()), expected.id()).orElseThrow(DocumentTemplateMetadataProvider::notFound);
        return publications.publish(context, row.templateId(), row.id(), row.digest()).id();
    }
    private MetadataRevision view(MetadataIdentity identity, DocumentTemplateRevisionRepository.Head head, DocumentTemplateRevision revision) {
        if (!identity.appId().equals(revision.appId()) || !head.templateId().equals(revision.templateId())) throw notFound();
        var content = codec.decode(revision.snapshotJson());
        String lifecycle = revision.id().equals(head.draftRevisionId()) ? "DRAFT" : revision.id().equals(head.publishedRevisionId()) ? "PUBLISHED" : "HISTORICAL";
        return support.revision(identity, revision.id(), revision.revisionNo(), revision.changedBy(), revision.changedAt(), lifecycle,
                revision.id().equals(head.publishedRevisionId()) && content.template().status() == io.saasforge.document.domain.DocumentTemplateStatus.ACTIVE, revision.id() + ":" + head.rowVersionNo() + ":" + revision.digest(),
                1, Map.of("template", content.template(), "mappings", content.mappings()));
    }
    private static Long templateId(MetadataIdentity identity) {
        try {
            long id = Long.parseLong(identity.resourceKey());
            if (id > 0) return id;
        } catch (NumberFormatException ignored) { }
        throw notFound();
    }
    private static ApplicationException notFound() { return new ApplicationException(ErrorType.NOT_FOUND, "DOCUMENT_TEMPLATE_NOT_FOUND", "Document revision not found"); }
}
