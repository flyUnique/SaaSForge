package io.saasforge.contract.adapter.file;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.port.ContractInstallationPreviewFiles;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.file.application.ReserveFileUploadCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import org.springframework.transaction.support.TransactionOperations;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.SecurityContext;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Writes only the real running attempt's private PDF; no native template version is published here. */
public final class FileModuleContractInstallationPreviewFiles implements ContractInstallationPreviewFiles {
    private final FileApplicationService files;
    private final FileRepository repository;
    private final ContractInstallationPreviewExecutionGuard authority;
    private final TransactionOperations transactions;
    public FileModuleContractInstallationPreviewFiles(FileApplicationService files,FileRepository repository,ContractInstallationPreviewExecutionGuard authority,TransactionOperations transactions) {
        this.files=Objects.requireNonNull(files);this.repository=Objects.requireNonNull(repository);this.authority=Objects.requireNonNull(authority);this.transactions=Objects.requireNonNull(transactions);
    }
    @Override public Stored save(SecurityContext executor,ContractInstallationPreviewRepository.Request request,AsyncJob job,ContractPdfDocument document,io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Native preview File IO requires no transaction");
        Objects.requireNonNull(document);fence.requireCurrent(false);authority.requireExecution(executor,request,job);var bytes=document.content();
        if (bytes.length>16*1024*1024) throw new IllegalArgumentException("Contract preview PDF exceeds the native file limit");
        var key="contract-installation-preview:"+job.jobId()+":"+job.attempts()+":"+document.checksumSha256();
        var reference=new ExpectedFileBinding(ContractInstallationPreviewSubmissionService.BIZ_TYPE,request.id().toString(),ContractInstallationPreviewExecutionGuard.ROLE);
        var reserved=Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            authority.requireExecution(executor,request,job);
            return files.reserveInternalDirectUpload(new ReserveFileUploadCommand(executor,document.filename(),"application/pdf",(long)bytes.length,
                    document.checksumSha256(),ContractInstallationPreviewExecutionGuard.ROLE,reference,FileVisibility.INTERNAL,FileSensitivityLevel.INTERNAL,key));
        }));
        fence.probe(() -> files.writeReservedInternalUpload(executor,reserved.fileCode(),reference,bytes));
        var asset=Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            authority.requireExecution(executor,request,job);
            return files.completeReservedInternalUpload(executor,reserved.fileCode(),reference);
        }));
        authority.requireExecution(executor,request,job);
        var bindings=repository.findActiveBindingsByFileId(request.operationTenantId(),request.appId(),asset.fileId()).stream()
                .filter(value -> value.matchesRole(ContractInstallationPreviewSubmissionService.BIZ_TYPE,request.id().toString(),ContractInstallationPreviewExecutionGuard.ROLE)
                    && value.visibility()==FileVisibility.INTERNAL && value.boundByType()==FileActorType.SYSTEM && value.boundById()==null
                    && Objects.equals(value.boundExecutionReference(),executor.executionReference())).toList();
        if (!asset.isAvailable() || !asset.tenantId().equals(request.operationTenantId()) || asset.createdByType()!=FileActorType.SYSTEM || asset.createdById()!=null
                || !asset.checksumSha256().equals(document.checksumSha256()) || !"application/pdf".equals(asset.contentType())
                || asset.sizeBytes()!=bytes.length || asset.sensitivityLevel()!=FileSensitivityLevel.INTERNAL || bindings.size()!=1)
            throw new IllegalStateException("CONTRACT_INSTALLATION_PREVIEW_FILE_CHANGED");
        return new Stored(asset.fileId(),asset.fileCode(),asset.checksumSha256());
    }
}
