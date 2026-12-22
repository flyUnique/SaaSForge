package io.saasforge.contract.port;

import io.saasforge.contract.domain.ContractTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public interface ContractTemplateRepository {

    Optional<ContractTemplate> findById(Long appId, Long templateId);

    Optional<ContractTemplate> findByCode(Long appId, String templateCode);

    List<ContractTemplate> findPage(Long appId, long offset, int limit);

    long count(Long appId);

    void insert(ContractTemplate template);

    boolean update(ContractTemplate template, long expectedVersionNo);

    void appendChange(ContractTemplateChange change);

    void detachChangeVersion(Long appId, Long templateId, Long versionId);

    boolean detachCurrentPublishedVersion(Long appId, Long templateId, long expectedVersionNo);

    boolean hasRetainedHistory(Long appId, Long templateId);

    void deleteChanges(Long appId, Long templateId);

    boolean deleteTemplate(Long appId, Long templateId, long expectedVersionNo);

    record ContractTemplateChange(
            Long id,
            Long appId,
            Long templateId,
            Long versionId,
            String action,
            Long operatorId,
            Map<String, Object> snapshot,
            String reason,
            Instant createdAt
    ) {
        public ContractTemplateChange {
            Objects.requireNonNull(id, "id must not be null");
            Objects.requireNonNull(appId, "appId must not be null");
            Objects.requireNonNull(templateId, "templateId must not be null");
            Objects.requireNonNull(action, "action must not be null");
            Objects.requireNonNull(operatorId, "operatorId must not be null");
            snapshot = Map.copyOf(Objects.requireNonNull(snapshot, "snapshot must not be null"));
            Objects.requireNonNull(createdAt, "createdAt must not be null");
        }
    }
}
