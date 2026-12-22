package io.saasforge.contract.port;

import io.saasforge.contract.domain.ContractTemplateVersion;

import java.util.List;
import java.util.Optional;

public interface ContractTemplateVersionRepository {

    Optional<ContractTemplateVersion> findById(Long appId, Long versionId);

    Optional<ContractTemplateVersion> findCurrentPublished(Long appId, Long templateId);

    List<ContractTemplateVersion> findPage(Long appId, Long templateId, long offset, int limit);

    long count(Long appId, Long templateId);

    int findLatestVersionNo(Long appId, Long templateId);

    void insert(ContractTemplateVersion version);

    boolean update(ContractTemplateVersion version, long expectedRowVersionNo);

    boolean deleteDraft(Long appId, Long versionId, long expectedRowVersionNo);

    void deleteByTemplate(Long appId, Long templateId);
}
