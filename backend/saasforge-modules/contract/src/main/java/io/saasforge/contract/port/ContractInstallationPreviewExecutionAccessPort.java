package io.saasforge.contract.port;

import io.saasforge.security.SecurityContext;

/** The current request is the requester authority; the SYSTEM executor remains a separate job fact. */
public interface ContractInstallationPreviewExecutionAccessPort {
    SecurityContext resolve(ContractInstallationPreviewRepository.Request request);
    void requireCurrent(SecurityContext original, ContractInstallationPreviewRepository.Purpose purpose);
}
