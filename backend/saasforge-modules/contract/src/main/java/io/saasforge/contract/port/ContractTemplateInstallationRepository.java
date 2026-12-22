package io.saasforge.contract.port;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.security.SecurityContext;
import java.time.Instant;
import java.util.Optional;

/** Independent native installation records. Ordinary version readers cannot select a candidate. */
public interface ContractTemplateInstallationRepository {
    record State(ContractTemplate root, boolean installationOnly, int latestBusinessVersion, String fullNativeJson) { }
    record Candidate(ContractTemplateVersion version, ContractTemplateDefinition definition, NativeInstallationReference reference,
            SecurityContext original, DocumentTemplateInstallationService.Prepared plannedDocument, String beforeStateDigest, Long beforePublishedVersionId, Instant preparedAt) {
        public Candidate {
            java.util.Objects.requireNonNull(version); java.util.Objects.requireNonNull(definition);
            java.util.Objects.requireNonNull(reference); java.util.Objects.requireNonNull(original); java.util.Objects.requireNonNull(preparedAt);
            if (original.actor().actorType() != io.saasforge.security.PrincipalType.SYS_USER
                    || original.authMethod() != io.saasforge.security.AuthenticationMethod.BEARER
                    || original.sessionId() == null || original.sessionId() <= 0 || !original.appId().equals(version.appId())
                    || beforeStateDigest == null || !beforeStateDigest.matches("[0-9a-f]{64}")) throw invalid();
            var policy = version.signingPolicy(); var options = version.signingOptions();
            var ids = new ContractTemplateDefinition.NativeIdentities(version.appId(), version.templateId(), version.id(), version.versionNo(),
                    policy == null ? null : policy.id(), options.entities().stream().map(ContractTemplateVersion.ContractTemplateEntityOption::id).toList(),
                    options.signers().stream().map(ContractTemplateVersion.ContractTemplateSignerOption::id).toList(),
                    options.seals().stream().map(ContractTemplateVersion.ContractTemplateSealOption::id).toList());
            if (!definition.withNativeIdentities(ids, original.actor().actorId(), preparedAt).equals(version)) throw invalid();
            if (plannedDocument != null && (!plannedDocument.owner().scope().equals(MetadataScope.APP)
                    || !original.appId().equals(plannedDocument.owner().appId())
                    || !version.documentTemplateId().equals(plannedDocument.templateId())
                    || !version.documentRevisionId().equals(plannedDocument.revisionId())
                    || !reference.installationId().equals(plannedDocument.reference().installationId())
                    || reference.planRevision() != plannedDocument.reference().planRevision())) throw invalid();
        }
        private static IllegalArgumentException invalid() { return new IllegalArgumentException("CONTRACT_INSTALLATION_CANDIDATE_INVALID"); }
    }
    State inspect(Long appId, String templateCode, boolean lock);
    void createRoot(ContractTemplate template);
    Candidate reserve(SecurityContext original, NativeInstallationReference reference, ContractTemplateDefinition definition,
            ContractTemplateVersion nativeDraft, DocumentTemplateInstallationService.Prepared plannedDocument, State expected, Instant at);
    Optional<Candidate> find(Long appId, String templateCode, NativeInstallationReference reference);
    Optional<Candidate> findById(Long appId, Long candidateVersionId);
}
