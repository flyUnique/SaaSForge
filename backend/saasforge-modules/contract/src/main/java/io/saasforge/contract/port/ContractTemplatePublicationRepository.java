package io.saasforge.contract.port;

import io.saasforge.contract.domain.ContractTemplateDefinition;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** Exact immutable native publication facts; incomplete historical actions are ineligible. */
public interface ContractTemplatePublicationRepository {
    record Publication(Long actionId, Long appId, Long templateId, Long versionId, int businessVersion,
            ContractTemplateDefinition content, Long publishedBy, Instant publishedAt) {
        public Publication {
            for (var id : new Long[]{actionId, appId, templateId, versionId, publishedBy})
                if (id == null || id <= 0) throw new IllegalArgumentException("Invalid native publication identity");
            if (businessVersion <= 0 || !appId.equals(Objects.requireNonNull(content).document().appId()))
                throw new IllegalArgumentException("Invalid native publication scope");
            Objects.requireNonNull(publishedAt);
        }
    }
    Optional<Publication> findByVersion(Long appId, String templateCode, Long versionId);
    Optional<Publication> findByBusinessVersion(Long appId, String templateCode, int businessVersion);
}
