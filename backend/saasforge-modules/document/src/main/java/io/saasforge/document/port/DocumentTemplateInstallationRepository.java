package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.metadata.installation.NativeInstallationReference;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Native independent content, validation facts and current-selection CAS; author drafts are separate. */
public interface DocumentTemplateInstallationRepository {
    record RevisionFact(Long id, long revisionNo, String digest, String changedByType, Long changedBy, String executionReference, Instant changedAt) { }
    record Publication(Long id, Long revisionId, Long actorId, Instant at) { }
    record State(Long templateId, long rowVersionNo, long revisionNo, Long draftRevisionId, Long publishedRevisionId,
            Instant updatedAt, MetadataMaintenanceActor updatedBy, String authorJson, String mappingsJson, List<RevisionFact> revisions, List<Publication> publications) {
        public State { revisions = List.copyOf(revisions); publications = List.copyOf(publications); }
    }
    record Candidate(Long appId, Long templateId, Long revisionId, String resourceCode, NativeInstallationReference reference,
            Long preparationActionId, Long beforePublishedRevisionId, String baselineDigest, Long actorId, Long operationTenantId, Instant at) { }
    record Evidence(Long id, Long appId, Long templateId, Long candidateRevisionId, Long validationRevisionId, String operation,
            String inputDigest, String sourceDigest, String previewDigest, String baselineDigest, Long actorId, Long operationTenantId, Instant at, Instant expiresAt) { }
    record Transition(Long id, Long appId, Long templateId, Long candidateRevisionId, Long validationId, Long journalActionId,
            String operation, long beforeRowVersionNo, Long beforeRevisionId, Long afterRevisionId, Long actorId, Instant at) { }
    State inspect(Long appId, DocumentTemplateIdentity identity, boolean lock);
    void createInstallationRoot(DocumentTemplateContent content, MetadataMaintenanceActor actor, Instant at);
    void reserve(DocumentTemplateRevision revision, State expected, Instant at);
    Optional<DocumentTemplateRevision> revision(Long appId, Long templateId, Long revisionId);
    Optional<Candidate> candidate(Long appId, DocumentTemplateIdentity identity, NativeInstallationReference reference);
    Optional<Candidate> candidateByRevision(Long appId, Long templateId, Long revisionId);
    void appendCandidate(Candidate candidate);
    void appendEvidence(Evidence evidence);
    Optional<Evidence> evidence(Long appId, Long templateId, Long evidenceId);
    Optional<Evidence> latestEvidence(Long appId, Long templateId, Long candidateRevisionId, String operation);
    void appendTransition(Transition transition);
    void selectPublication(Long appId, State expected, Long selectedRevisionId, MetadataMaintenanceActor actor, Instant at);
    void appendPublication(Long appId, Long templateId, Publication publication);
}
