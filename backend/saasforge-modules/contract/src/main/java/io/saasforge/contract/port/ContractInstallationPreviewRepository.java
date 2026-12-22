package io.saasforge.contract.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import java.time.Instant;
import java.util.Optional;

/** Native preview input is immutable; the actual persisted job is associated once in the same short transaction. */
public interface ContractInstallationPreviewRepository {
    enum Purpose { INSTALL, RESTORE_PUBLISHED }
    record Request(Long id, Long appId, Long candidateVersionId, Long operationTenantId, Long requestedBy, Long sessionId,
            Purpose purpose, Long targetVersionId, Long publicationActionId,
            String inputDigest, String baselineDigest, String contentDigest, String dependenciesDigest,
            Instant requestedAt, Instant expiresAt, Long jobId) {
        public Request {
            for (var idValue : new Long[]{id,appId,candidateVersionId,operationTenantId,requestedBy,sessionId})
                if (idValue==null || idValue<=0) throw new IllegalArgumentException("Invalid native preview identity");
            if (jobId!=null && jobId<=0) throw new IllegalArgumentException("Invalid native preview job");
            java.util.Objects.requireNonNull(purpose);
            if (targetVersionId==null || targetVersionId<=0
                    || purpose==Purpose.INSTALL && (!candidateVersionId.equals(targetVersionId) || publicationActionId!=null)
                    || purpose==Purpose.RESTORE_PUBLISHED && (publicationActionId==null || publicationActionId<=0 || candidateVersionId.equals(targetVersionId)))
                throw new IllegalArgumentException("Invalid qualified preview target");
            for (var digest : new String[]{inputDigest,baselineDigest,contentDigest,dependenciesDigest})
                if (digest==null || !digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid native preview digest");
            java.util.Objects.requireNonNull(requestedAt);java.util.Objects.requireNonNull(expiresAt);
            if (!expiresAt.isAfter(requestedAt) || expiresAt.isAfter(requestedAt.plusSeconds(600))) throw new IllegalArgumentException("Invalid native preview lease");
        }
    }
    String dependenciesDigest(ContractTemplateDefinition definition);
    String lockDependencies(ContractTemplateDefinition definition);
    Optional<Request> current(Long appId,Long candidateId,String inputDigest,Instant now);
    Optional<Request> find(Long appId,Long requestId);
    Optional<Request> findByJob(Long appId,Long jobId);
    void insert(Request request);
    void attachJob(Request request,AsyncJob job);
}
