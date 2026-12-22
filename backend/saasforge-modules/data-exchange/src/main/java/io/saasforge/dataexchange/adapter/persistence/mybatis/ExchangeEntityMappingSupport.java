package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.common.CodeVersionAudit;
import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
final class ExchangeEntityMappingSupport {

    private ExchangeEntityMappingSupport() {
    }

    static void populateScopedResource(
            AbstractScopedResourceEntity entity,
            Long appId,
            Long id,
            String scope,
            Long tenantId,
            Long currentPublishedVersionId,
            boolean enabled,
            Instant createdAt,
            Instant updatedAt
    ) {
        entity.setId(id);
        entity.setAppId(appId);
        entity.setMetadataScope(scope);
        entity.setTenantId(tenantId);
        entity.setCurrentPublishedVersionId(currentPublishedVersionId);
        entity.setEnabled(enabled);
        entity.setCreatedAt(createdAt);
        entity.setUpdatedAt(updatedAt);
    }

    static void populateVersion(
            AbstractVersionEntity entity,
            Long id,
            int versionNo,
            String source,
            String contentDigest,
            String status,
            VersionAudit audit,
            Instant createdAt
    ) {
        entity.setId(id);
        entity.setVersionNo(versionNo);
        entity.setSource(source);
        entity.setContentDigest(contentDigest);
        entity.setStatus(status);
        entity.setCreatedBy(audit.createdBy());
        entity.setLastEditedBy(audit.lastEditedBy());
        entity.setSubmittedBy(audit.submittedBy());
        entity.setApprovedBy(audit.approvedBy());
        entity.setCreatedAt(createdAt);
        entity.setSubmittedAt(audit.submittedAt());
        entity.setDecidedAt(audit.decidedAt());
        if (audit.codeAudit() != null) {
            var facts = audit.codeAudit();
            entity.setCodeRegistrationActorType(facts.registration().execution().actorType().name());
            entity.setCodeRegistrationActorId(facts.registration().execution().actorId());
            entity.setCodeRegistrationExecutionRef(facts.registration().execution().executionRef());
            entity.setCodeRegistrationAt(facts.registration().occurredAt());
            entity.setCodePublicationActorType(facts.publication().execution().actorType().name());
            entity.setCodePublicationActorId(facts.publication().execution().actorId());
            entity.setCodePublicationExecutionRef(facts.publication().execution().executionRef());
            entity.setCodePublicationAt(facts.publication().occurredAt());
            if (facts.retirement() != null) {
                entity.setCodeRetirementActorType(facts.retirement().execution().actorType().name());
                entity.setCodeRetirementActorId(facts.retirement().execution().actorId());
                entity.setCodeRetirementExecutionRef(facts.retirement().execution().executionRef());
                entity.setCodeRetirementAt(facts.retirement().occurredAt());
            }
        }
    }

    static VersionAudit toAudit(AbstractVersionEntity entity) {
        return new VersionAudit(
                entity.getCreatedBy(),
                entity.getLastEditedBy(),
                entity.getSubmittedBy(),
                entity.getApprovedBy(),
                entity.getCreatedAt(),
                entity.getSubmittedAt(),
                entity.getDecidedAt(),
                entity.getCodeRegistrationActorType() == null ? null : new CodeVersionAudit(
                        action(entity.getCodeRegistrationActorType(), entity.getCodeRegistrationActorId(),
                                entity.getCodeRegistrationExecutionRef(), entity.getCodeRegistrationAt()),
                        action(entity.getCodePublicationActorType(), entity.getCodePublicationActorId(),
                                entity.getCodePublicationExecutionRef(), entity.getCodePublicationAt()),
                        entity.getCodeRetirementActorType() == null ? null : action(entity.getCodeRetirementActorType(),
                                entity.getCodeRetirementActorId(), entity.getCodeRetirementExecutionRef(), entity.getCodeRetirementAt()))
        );
    }
    private static CodeVersionAudit.Action action(String actorType, Long actorId, String executionRef, Instant occurredAt) {
        return new CodeVersionAudit.Action(new CodeVersionExecution(PrincipalType.valueOf(actorType), actorId, executionRef), occurredAt);
    }
}
