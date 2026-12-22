package io.saasforge.contract.port;

import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;

/** Formal publication metadata fences only; source/PDF rendering and object IO have already completed. */
public interface ContractInstallationPublicationFiles {
    void requireAvailable(SecurityContext original,NativeMetadataOwner owner,NativeInstallationReference reference,
            ContractInstallationPreviewProofRepository.Proof proof,DocumentTemplateInstallationService.Source document);
}
