package io.saasforge.contract.adapter.file;

import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.port.ContractInstallationPublicationFiles;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import java.util.Objects;
import java.util.Set;

public final class FileModuleContractInstallationPublicationFiles implements ContractInstallationPublicationFiles {
    private final FileApplicationService files;
    private final DocumentInstallationPublicationFiles documents;
    public FileModuleContractInstallationPublicationFiles(FileApplicationService files,DocumentInstallationPublicationFiles documents) {
        this.files=Objects.requireNonNull(files);this.documents=Objects.requireNonNull(documents);
    }
    @Override public void requireAvailable(SecurityContext original,NativeMetadataOwner owner,NativeInstallationReference reference,
            ContractInstallationPreviewProofRepository.Proof proof,DocumentTemplateInstallationService.Source document) {
        documents.requireAvailable(original,owner,reference,document.revision(),document.content());
        var metadata=files.describeOwnedContentAccessForUpdate(new ReadOwnedFileContentCommand(original,original.tenantId(),proof.fileCode(),FileAccessAction.PREVIEW,
                new ExpectedFileBinding(ContractInstallationPreviewSubmissionService.BIZ_TYPE,proof.requestId().toString(),ContractInstallationPreviewExecutionGuard.ROLE),Set.of("application/pdf")));
        if (!metadata.fileId().equals(proof.fileId()) || !metadata.checksumSha256().equals(proof.pdfChecksum()) || !"application/pdf".equals(metadata.contentType()))
            throw new IllegalStateException("CONTRACT_INSTALLATION_PREVIEW_FILE_CHANGED");
    }
}
