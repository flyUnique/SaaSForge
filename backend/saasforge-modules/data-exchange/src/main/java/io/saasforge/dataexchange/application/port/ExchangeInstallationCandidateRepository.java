package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.release.ExchangeRestoration;
import io.saasforge.dataexchange.application.release.ExchangeReuseSelection;
import io.saasforge.dataexchange.application.release.ExchangeRestorationPlan;

import io.saasforge.dataexchange.application.release.ExchangeCandidateRef;
import io.saasforge.dataexchange.application.release.ExchangeCandidateBindings;
import io.saasforge.dataexchange.application.release.ExchangeCandidateReview;
import io.saasforge.dataexchange.application.release.ExchangePreparationInput;
import io.saasforge.dataexchange.application.release.ExchangeWorkbookReservation;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService.Validation;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Head;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Publication;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import java.util.Objects;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;

import java.time.Instant;
import java.util.Optional;

/** Owned immutable native candidates and independent review facts, scoped by full installation identity. */
public interface ExchangeInstallationCandidateRepository {
    Optional<ExchangeReuseSelection> findReuse(NativeMetadataOwner owner, ExchangeResourceType type,
            NativeInstallationReference installation, Long operationTenantId, String stepKey);
    Optional<ExchangeReuseSelection> findReuse(ExchangeCandidateRef ref);
    Optional<ExchangeReuseSelection> findReuseByVersion(NativeMetadataOwner owner, ExchangeResourceType type,
            NativeInstallationReference installation, Long operationTenantId, Long versionId);
    void recordReuse(ExchangeReuseSelection selection);
    void seal(ExchangeCandidateRef ref, ExchangeDataSourceVersion version, ExchangeCandidateBindings bindings, Long actorId, Instant now);
    void seal(ExchangeCandidateRef ref, ExchangeQueryVersion version, ExchangeCandidateBindings bindings, Long actorId, Instant now);
    void seal(ExchangeCandidateRef ref, ExchangeTemplateVersion version, ExchangeCandidateBindings bindings, Long actorId, Instant now);
    Optional<Candidate> findByVersion(NativeMetadataOwner owner, ExchangeResourceType type, Long versionId);
    boolean lockOwnedResource(NativeMetadataOwner owner, ExchangeResourceType type, Long resourceId);
    void recordRestorationValidation(ExchangeRestorationPlan plan);
    Optional<ExchangeRestorationPlan> findRestorationValidation(ExchangeCandidateRef ref, String planDigest);
    Optional<ExchangeRestoration> findRestoration(ExchangeCandidateRef ref);
    void recordRestoration(ExchangeRestoration fact);
    Optional<Candidate> find(ExchangeCandidateRef ref);
    Optional<Candidate> lock(ExchangeCandidateRef ref);
    Optional<ExchangePreparationInput> findPreparation(NativeMetadataOwner owner, ExchangeResourceType type,
            NativeInstallationReference preparation, Long operationTenantId, String stepKey);
    void recordPreparation(ExchangePreparationInput input);
    void reserveWorkbook(ExchangeWorkbookReservation reservation);
    Optional<ExchangeWorkbookReservation> findWorkbookReservation(Long appId, Long fileTenantId, Long versionId);
    Optional<ExchangeCandidateReview> findReview(ExchangeCandidateRef ref);
    Optional<Head> findHead(ExchangeCandidateRef ref);
    Optional<Head> lockHead(ExchangeCandidateRef ref);
    boolean advanceHead(ExchangeCandidateRef ref, Head expected, Long versionId, boolean enabled, Instant now);
    boolean publish(ExchangeCandidateRef ref, ExchangeDataSourceVersion version);
    boolean publish(ExchangeCandidateRef ref, ExchangeQueryVersion version);
    boolean publish(ExchangeCandidateRef ref, ExchangeTemplateVersion version);
    Optional<Publication> findPublication(ExchangeCandidateRef ref);
    void recordPublication(Publication publication);
    Optional<Validation> findValidation(ExchangeCandidateRef ref);
    /** Authoritative time for short-lived database preparation proofs; never supplied by a client. */
    Instant validationTime();
    void recordValidation(Validation validation);
    void submit(ExchangeCandidateReview review);
    boolean decide(ExchangeCandidateReview review);

    record Candidate(ExchangeCandidateRef ref, String contentDigest, ExchangeCandidateBindings bindings, VersionAudit originAudit,
                     ExchangeVersionStatus status) {
        public Candidate {
            Objects.requireNonNull(ref, "ref");
            ExchangeContentDigest.requireLowercaseSha256(contentDigest, "contentDigest");
            if (!ref.equals(Objects.requireNonNull(bindings, "bindings").ref()))
                throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_PLAN_INVALID");
            Objects.requireNonNull(originAudit, "originAudit").requireStatus(ExchangeVersionStatus.SEALED);
            Objects.requireNonNull(status, "status");
        }

        public String bindingDigest() { return bindings.digest(); }

        public String subjectDigest() {
            return ExchangeContentDigest.sha256("exchange-installation-candidate-v1", ref.owner().scope(), ref.owner().appId(),
                    ref.owner().tenantId(), ref.type(), ref.resourceId(), ref.versionId(), ref.preparation().installationId(), ref.preparation().planRevision(), ref.preparation().materialDigest(), ref.operationTenantId(),
                    ref.stepKey(), contentDigest, bindingDigest(), originAudit.createdBy(), originAudit.lastEditedBy(), originAudit.createdAt());
        }
    }
}
