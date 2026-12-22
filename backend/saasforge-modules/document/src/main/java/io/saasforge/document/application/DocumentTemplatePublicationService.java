package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentTemplateContent;

import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.DocumentTemplateFileLimits;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.PreparedDocumentTemplatePublication;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplatePublicationFinalizer;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReadAppSharedFileContentCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public class DocumentTemplatePublicationService {
    private final DocumentTemplateRepository templates;
    private final DocumentTemplateMappingRepository mappings;
    private final DocumentTemplateRevisionRepository revisions;
    private final FileApplicationService files;
    private final AuthorizationPort authorization;
    private final DocumentTemplateContentCodec codec;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final Supplier<List<DocumentTemplateRenderer>> renderers;
    private final DocumentTemplatePublicationFinalizer finalizer;

    public DocumentTemplatePublicationService(DocumentTemplateRepository templates, DocumentTemplateMappingRepository mappings,
            DocumentTemplateRevisionRepository revisions, FileApplicationService files, AuthorizationPort authorization,
            DocumentTemplateContentCodec codec, Supplier<Long> ids, Clock clock, Supplier<List<DocumentTemplateRenderer>> renderers,
            DocumentTemplatePublicationFinalizer finalizer) {
        this.templates = templates; this.mappings = mappings; this.revisions = revisions; this.files = files;
        this.authorization = authorization; this.codec = codec; this.ids = ids; this.clock = clock; this.renderers = renderers;
        this.finalizer = Objects.requireNonNull(finalizer, "finalizer");
    }

    public void requireRead(SecurityContext context) { DocumentTemplatePublicationAuthority.authorize(context, authorization, DocumentTemplateFiles.READ_PERMISSION); }
    public void requireManage(SecurityContext context) { DocumentTemplatePublicationAuthority.authorize(context, authorization, DocumentTemplateFiles.MANAGE_PERMISSION); }

    public void lockForEdit(SecurityContext context, Long templateId) {
        requireManage(context);
        revisions.lock(context.appId(), templateId).orElseThrow(DocumentTemplatePublicationAuthority::notFound);
    }

    public void requireTemplateIdentity(SecurityContext context, Long templateId, String code, String version) {
        requireManage(context);
        var head = revisions.head(context.appId(), templateId).orElseThrow(DocumentTemplatePublicationAuthority::notFound);
        if (head.publishedRevisionId() == null) return;
        var published = revisions.find(context.appId(), templateId, head.publishedRevisionId())
                .orElseThrow(DocumentTemplatePublicationAuthority::notFound);
        var template = codec.decode(published.snapshotJson()).template();
        if (!template.templateCode().equals(code) || !template.templateVersion().equals(version)) {
            throw new ApplicationException(ErrorType.CONFLICT, "DOCUMENT_TEMPLATE_IDENTITY_IMMUTABLE",
                    "published document identity is immutable; create a new template for another code or version");
        }
    }

    public DocumentTemplateRevision stage(SecurityContext context, Long templateId) {
        requireManage(context);
        var head = revisions.lock(context.appId(), templateId).orElseThrow(DocumentTemplatePublicationAuthority::notFound);
        var template = templates.findById(context.appId(), templateId).orElseThrow(DocumentTemplatePublicationAuthority::notFound);
        var content = DocumentTemplateContent.from(template, mappings.findByAppIdAndTemplateId(context.appId(), templateId));
        String json = codec.encode(content);
        var revision = new DocumentTemplateRevision(ids.get(), context.appId(), templateId, head.revisionNo() + 1,
                json, codec.digest(json), "SYS_USER", context.actor().actorId(), null, clock.instant());
        revisions.append(revision, head.rowVersionNo());
        return revision;
    }

    public DocumentTemplateRevision publish(SecurityContext context, Long templateId, Long revisionId, String expectedDigest) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Document publication preparation must run outside transaction");
        }
        requireManage(context);
        var head = revisions.head(context.appId(), templateId).orElseThrow(DocumentTemplatePublicationAuthority::notFound);
        var revision = revisions.find(context.appId(), templateId, revisionId).orElseThrow(DocumentTemplatePublicationAuthority::notFound);
        var content = DocumentTemplatePublicationAuthority.requireDraft(context, templateId, head, revision, expectedDigest, codec);
        var prepared = new PreparedDocumentTemplatePublication(context.appId(), templateId, revision.id(), head.rowVersionNo(), revision.digest());
        var template = content.template();
        if (template.status() == DocumentTemplateStatus.RETIRED) {
            return finalizer.publish(context, prepared);
        }
        var file = files.readAppSharedContentForAccessBounded(new ReadAppSharedFileContentCommand(context,
                template.source().fileTenantId(), template.source().fileCode(), FileAccessAction.PREVIEW,
                new ExpectedFileBinding(DocumentTemplateFiles.BIZ_TYPE, templateId.toString(), DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE),
                Set.of(template.contentType())), DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES);
        if (!codec.digest(file.bytes()).equals(template.checksumSha256())) {
            throw new ApplicationException(ErrorType.CONFLICT, "DOCUMENT_PUBLICATION_SOURCE_CHANGED", "Document source checksum changed");
        }
        var renderer = renderers.get().stream().filter(item -> item.templateType() == template.templateType()).findFirst()
                .orElseThrow(() -> new ApplicationException(ErrorType.CONFLICT, "DOCUMENT_RENDERER_UNAVAILABLE", "Document renderer is unavailable"));
        renderer.render(template, file.bytes(), Map.of());
        return finalizer.publish(context, prepared);
    }

    public void requireDeletion(SecurityContext context, Long templateId) {
        requireManage(context);
        if (revisions.count(context.appId(), templateId) > 0) {
            throw new ApplicationException(ErrorType.CONFLICT, "DOCUMENT_TEMPLATE_HISTORY_RETAINED", "Document content history must be retained; publish a retired revision instead");
        }
    }

    public DocumentTemplateRevisionRepository.Head head(Long appId, Long templateId) {
        return revisions.head(appId, templateId).orElseThrow(DocumentTemplatePublicationAuthority::notFound);
    }

}
