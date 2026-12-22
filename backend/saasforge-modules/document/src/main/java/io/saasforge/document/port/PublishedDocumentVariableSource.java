package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateSnapshot;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Exact App publication selected by the caller's document-variable catalog. */
public record PublishedDocumentVariableSource(SecurityContext viewer, Long revisionId, DocumentTemplateSnapshot template)
        implements SystemFileStorageProof {
    public static final String PURPOSE = "document_template_source";

    public PublishedDocumentVariableSource {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(template, "template");
        if (revisionId == null || revisionId <= 0 || !template.appId().equals(viewer.appId())) {
            throw new IllegalArgumentException("Published document source must belong to the viewer App");
        }
    }

    public String reference() {
        return "document-template-options:" + template.id() + ":" + revisionId + ":" + viewer.sessionId();
    }
}
