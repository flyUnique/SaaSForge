package io.saasforge.ai.port;

import io.saasforge.ai.core.AiPromptTemplate;

import java.util.List;
import java.util.Optional;

public interface AiPromptTemplateRepository {
    List<AiPromptTemplate> pageExact(Long appId, Long ownerTenantId, String useCaseCode, int offset, int limit);
    long countExact(Long appId, Long ownerTenantId, String useCaseCode);
    Optional<AiPromptTemplate> findExactById(Long appId, Long ownerTenantId, String useCaseCode, Long versionId);


    void insert(AiPromptTemplate template);

    void update(AiPromptTemplate value);

    Optional<AiPromptTemplate> findEffectiveActive(Long appId, Long tenantId, String useCaseCode, int templateVersion);

    Optional<AiPromptTemplate> findByScope(Long appId, Long tenantId, String useCaseCode, int templateVersion);

    Optional<AiPromptTemplate> findActiveByScope(Long appId, Long tenantId, String useCaseCode);

    List<AiPromptTemplate> listVisible(Long appId, Long tenantId, String useCaseCode);

    int deleteDraftsByScope(Long appId, Long tenantId, String useCaseCode);
}
