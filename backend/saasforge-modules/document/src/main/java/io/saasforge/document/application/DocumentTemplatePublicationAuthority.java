package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentTemplateContent;

import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.DocumentTemplateSourceType;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.port.DocumentTemplateRevisionRepository.Head;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Shared authorization and exact content checks for preparation and finalization. */
public final class DocumentTemplatePublicationAuthority {
    private DocumentTemplatePublicationAuthority() { }

    public static void authorize(SecurityContext context, AuthorizationPort authorization, String permission) {
        Objects.requireNonNull(context, "context");
        requireActor(context);
        var decision = authorization.authorize(context, new AuthorizationRequest(permission,
                DocumentTemplateFiles.RESOURCE_CODE, DataScopeType.ALL, context.tenantId()));
        if (decision == null || !decision.isAllowed()) throw denied();
    }

    public static void requireActor(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER || context.actor().actorId() == null || context.actor().actorId() <= 0) throw denied();
    }

    public static DocumentTemplateContent requireDraft(SecurityContext context, Long templateId, Head head,
            DocumentTemplateRevision revision, String expectedDigest, DocumentTemplateContentCodec codec) {
        if (!context.appId().equals(head.appId()) || !templateId.equals(head.templateId())
                || !context.appId().equals(revision.appId()) || !templateId.equals(revision.templateId())
                || !revision.id().equals(head.draftRevisionId()) || !revision.digest().equals(expectedDigest)
                || !codec.digest(revision.snapshotJson()).equals(revision.digest())) throw conflict();
        var content = codec.decode(revision.snapshotJson());
        var template = content.template();
        if (!context.appId().equals(template.appId()) || !templateId.equals(template.id())) throw conflict();
        if (template.status() != DocumentTemplateStatus.RETIRED
                && (template.status() != DocumentTemplateStatus.ACTIVE || template.source().type() != DocumentTemplateSourceType.FILE_ASSET)) {
            throw new ApplicationException(ErrorType.CONFLICT, "DOCUMENT_PUBLICATION_SOURCE_REQUIRED", "A managed file and active or retired content are required");
        }
        return content;
    }

    public static ApplicationException denied() { return new ApplicationException(ErrorType.FORBIDDEN, "DOCUMENT_TEMPLATE_PERMISSION_DENIED", "Document template permission required"); }
    public static ApplicationException notFound() { return new ApplicationException(ErrorType.NOT_FOUND, "DOCUMENT_TEMPLATE_NOT_FOUND", "Document template not found"); }
    public static ApplicationException conflict() { return new ApplicationException(ErrorType.CONFLICT, "DOCUMENT_PUBLICATION_CONFLICT", "Document draft changed; reload before publishing"); }
}
