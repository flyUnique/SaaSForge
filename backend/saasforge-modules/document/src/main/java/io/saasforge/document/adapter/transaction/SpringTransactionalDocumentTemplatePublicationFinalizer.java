package io.saasforge.document.adapter.transaction;

import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplateFiles;
import io.saasforge.document.application.DocumentTemplatePublicationAuthority;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.PreparedDocumentTemplatePublication;
import io.saasforge.document.port.DocumentTemplatePublicationFinalizer;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.Objects;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Short transaction after file access and parsing: authorize, lock, recheck, CAS and action. */
public class SpringTransactionalDocumentTemplatePublicationFinalizer implements DocumentTemplatePublicationFinalizer {
    private final DocumentTemplateRevisionRepository revisions;
    private final AuthorizationPort authorization;
    private final DocumentTemplateContentCodec codec;
    private final Clock clock;

    public SpringTransactionalDocumentTemplatePublicationFinalizer(DocumentTemplateRevisionRepository revisions,
            AuthorizationPort authorization, DocumentTemplateContentCodec codec, Clock clock) {
        this.revisions = Objects.requireNonNull(revisions, "revisions");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    @Transactional
    public DocumentTemplateRevision publish(SecurityContext context, PreparedDocumentTemplatePublication prepared) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Document publication finalization requires a write transaction");
        }
        Objects.requireNonNull(prepared, "prepared");
        DocumentTemplatePublicationAuthority.authorize(context, authorization, DocumentTemplateFiles.MANAGE_PERMISSION);
        if (!context.appId().equals(prepared.appId())) throw DocumentTemplatePublicationAuthority.denied();
        var head = revisions.lock(context.appId(), prepared.templateId()).orElseThrow(DocumentTemplatePublicationAuthority::notFound);
        if (head.rowVersionNo() != prepared.expectedRowVersionNo()) throw DocumentTemplatePublicationAuthority.conflict();
        var revision = revisions.find(context.appId(), prepared.templateId(), prepared.revisionId()).orElseThrow(DocumentTemplatePublicationAuthority::notFound);
        DocumentTemplatePublicationAuthority.requireDraft(context, prepared.templateId(), head, revision, prepared.digest(), codec);
        revisions.publish(context.appId(), prepared.templateId(), revision.id(), head.rowVersionNo(), context.actor().actorId(), clock.instant());
        return revision;
    }
}
