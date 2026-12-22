package io.saasforge.contract.port;

import io.saasforge.contract.domain.ContractTemplateVersion;

public interface ContractTemplateOptionRepository {

    void replaceDraftOptions(ContractTemplateVersion version);

    void deleteDraftOptions(Long appId, Long versionId);

    void deleteTemplateOptions(Long appId, Long templateId);
}
