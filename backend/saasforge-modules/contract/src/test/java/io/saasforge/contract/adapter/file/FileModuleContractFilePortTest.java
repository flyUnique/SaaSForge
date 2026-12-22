package io.saasforge.contract.adapter.file;

import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.port.ContractFilePort.StoredContractFile;
import io.saasforge.file.application.ReserveFileUploadCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import org.springframework.transaction.support.TransactionOperations;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileModuleContractFilePortTest {

    @Test
    void storesPreviewPdfWithDedicatedBindingAndReturnsRealBoundAt() throws IOException {
        FileApplicationService fileService = mock(FileApplicationService.class);
        FileRepository files = mock(FileRepository.class);
        Instant boundAt = Instant.parse("2026-08-11T08:00:00Z");
        byte[] content = new byte[] {37, 80, 68, 70};
        String checksum = checksum(content);
        FileAsset asset = FileAsset.availableDirect(
                7001L, 101L, "FILE-PREVIEW", "preview.pdf", "application/pdf", "pdf",
                (long) content.length, checksum, "memory", "bucket", "preview.pdf",
                "preview-key", FileSensitivityLevel.INTERNAL, FileActorType.SYSTEM, null, boundAt
        );
        FileBinding binding = new FileBinding(7101L, 101L, 1L, 7001L, "CONTRACT_TEMPLATE_PREVIEW", "ctpa-" + "a".repeat(64), "CONTRACT_TEMPLATE_PREVIEW", FileVisibility.INTERNAL, 0, FileActorType.SYSTEM, null, boundAt, null, "test:FileModuleContractFilePortTest:bind", null, null, null);
        when(fileService.reserveInternalDirectUpload(any())).thenReturn(asset);
        when(fileService.completeReservedInternalUpload(any(), any(), any())).thenReturn(asset);
        when(files.findActiveBindingsByFileId(101L, 1L, 7001L)).thenReturn(List.of(binding));
        FileModuleContractFilePort port = new FileModuleContractFilePort(fileService, files, TransactionOperations.withoutTransaction());
        ContractPdfDocument document = new ContractPdfDocument(
                "preview.pdf", content, checksum,
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)), List.of()
        );

        StoredContractFile result = port.savePreviewFile(
                context(), 9001L, "ctpa-" + "a".repeat(64), document);

        assertThat(result).isEqualTo(new StoredContractFile(
                "FILE-PREVIEW", checksum, "application/pdf", boundAt));
        ArgumentCaptor<ReserveFileUploadCommand> command = ArgumentCaptor.forClass(ReserveFileUploadCommand.class);
        verify(fileService).reserveInternalDirectUpload(command.capture());
        assertThat(command.getValue().binding().bizType()).isEqualTo("CONTRACT_TEMPLATE_PREVIEW");
        assertThat(command.getValue().binding().bizId()).isEqualTo("ctpa-" + "a".repeat(64));
        assertThat(command.getValue().binding().bizRole()).isEqualTo("CONTRACT_TEMPLATE_PREVIEW");
        assertThat(command.getValue().purpose()).isEqualTo("CONTRACT_TEMPLATE_PREVIEW");
        assertThat(command.getValue().contentType()).isEqualTo("application/pdf");
        assertThat(command.getValue().checksumSha256()).isEqualTo(checksum);
        assertThat(command.getValue().idempotencyKey())
                .isEqualTo("contract-template-preview:9001:" + checksum);
        verify(fileService).writeReservedInternalUpload(command.getValue().context(), result.fileCode(), command.getValue().binding(), content);
    }

    @Test
    void storesExactGeneratedPdfWithTypedChecksumBindingAndVersionedIdempotency() throws IOException {
        FileApplicationService fileService = mock(FileApplicationService.class);
        FileRepository files = mock(FileRepository.class);
        SecurityContext context = context();
        byte[] content = new byte[] {37, 80, 68, 70, 45, 49};
        String checksum = checksum(content);
        ContractPdfDocument document = pdf(content, checksum);
        FileAsset legacyDocx = asset(
                7201L, "FILE-LEGACY-DOCX",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                null, "contract-generated:5001"
        );
        FileAsset generatedPdf = asset(
                7202L, "FILE-GENERATED-PDF", "application/pdf", checksum,
                "contract-generated-pdf:5001:3:" + checksum
        );
        when(fileService.listByBizRefAndRole(
                context, "CONTRACT_INSTANCE", "5001", "CONTRACT_GENERATED_FILE"
        )).thenReturn(List.of(legacyDocx));
        when(fileService.findAvailableByIdempotencyKey(
                context, "contract-generated-pdf:5001:3:" + checksum
        )).thenReturn(Optional.empty());
        when(fileService.reserveInternalDirectUpload(any())).thenReturn(generatedPdf);
        when(fileService.completeReservedInternalUploadReplacingActiveRole(any(), any(), any())).thenReturn(generatedPdf);
        when(files.findActiveBindingsByFileId(101L, 1L, 7202L)).thenReturn(List.of(
                binding(7302L, 7202L, "CONTRACT_INSTANCE", "5001", "CONTRACT_GENERATED_FILE")
        ));
        FileModuleContractFilePort port = new FileModuleContractFilePort(fileService, files, TransactionOperations.withoutTransaction());

        StoredContractFile result = port.saveGeneratedPdf(context, 5001L, 3, document);

        assertThat(result).isEqualTo(new StoredContractFile(
                "FILE-GENERATED-PDF", checksum, "application/pdf",
                Instant.parse("2026-08-11T08:00:00Z")
        ));
        ArgumentCaptor<ReserveFileUploadCommand> command = ArgumentCaptor.forClass(ReserveFileUploadCommand.class);
        verify(fileService).reserveInternalDirectUpload(command.capture());
        assertThat(command.getValue().filename()).isEqualTo("contract.pdf");
        assertThat(command.getValue().contentType()).isEqualTo("application/pdf");
        assertThat(command.getValue().checksumSha256()).isEqualTo(checksum);
        assertThat(command.getValue().binding().bizType()).isEqualTo("CONTRACT_INSTANCE");
        assertThat(command.getValue().binding().bizId()).isEqualTo("5001");
        assertThat(command.getValue().binding().bizRole()).isEqualTo("CONTRACT_GENERATED_FILE");
        assertThat(command.getValue().purpose()).isEqualTo("CONTRACT_GENERATED_FILE");
        assertThat(command.getValue().idempotencyKey())
                .isEqualTo("contract-generated-pdf:5001:3:" + checksum);
        verify(fileService).writeReservedInternalUpload(command.getValue().context(), result.fileCode(), command.getValue().binding(), content);
        verify(fileService, never()).listByBizRefAndRole(
                context, "CONTRACT_INSTANCE", "5001", "CONTRACT_GENERATED_FILE");
    }

    @Test
    void generatedPdfRejectsExistingAssetWithWrongChecksum() {
        byte[] content = new byte[] {37, 80, 68, 70, 45, 50};
        String checksum = checksum(content);
        assertGeneratedPdfRejected(
                pdf(content, checksum),
                asset(7401L, "FILE-WRONG-CHECKSUM", "application/pdf", "f".repeat(64),
                        "contract-generated-pdf:5001:3:" + checksum),
                List.of(binding(
                        7501L, 7401L, "CONTRACT_INSTANCE", "5001", "CONTRACT_GENERATED_FILE"))
        );
    }

    @Test
    void generatedPdfRejectsExistingAssetWithWrongContentType() {
        byte[] content = new byte[] {37, 80, 68, 70, 45, 51};
        String checksum = checksum(content);
        assertGeneratedPdfRejected(
                pdf(content, checksum),
                asset(7402L, "FILE-WRONG-TYPE", "application/octet-stream", checksum,
                        "contract-generated-pdf:5001:3:" + checksum),
                List.of(binding(
                        7502L, 7402L, "CONTRACT_INSTANCE", "5001", "CONTRACT_GENERATED_FILE"))
        );
    }

    @Test
    void generatedPdfRejectsExistingAssetWithoutExpectedBinding() {
        byte[] content = new byte[] {37, 80, 68, 70, 45, 52};
        String checksum = checksum(content);
        assertGeneratedPdfRejected(
                pdf(content, checksum),
                asset(7403L, "FILE-WRONG-BINDING", "application/pdf", checksum,
                        "contract-generated-pdf:5001:3:" + checksum),
                List.of(binding(
                        7503L, 7403L, "CONTRACT_INSTANCE", "5001", "ESIGN_SIGNED_FILE"))
        );
    }

    @Test
    void generatedPdfLookupRejectsTwoActiveRoleAssetsEvenWhenRequestedCodeMatchesOne() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        FileRepository files = mock(FileRepository.class);
        SecurityContext context = context();
        FileAsset requested = asset(
                7601L, "FILE-REQUESTED", "application/pdf", "a".repeat(64), "generated-a"
        );
        FileAsset conflicting = asset(
                7602L, "FILE-CONFLICTING", "application/pdf", "b".repeat(64), "generated-b"
        );
        when(fileService.listByBizRefAndRole(
                context, "CONTRACT_INSTANCE", "5001", "CONTRACT_GENERATED_FILE"
        )).thenReturn(List.of(requested, conflicting));
        when(files.findActiveBindingsByFileId(101L, 1L, 7601L)).thenReturn(List.of(
                binding(7701L, 7601L, "CONTRACT_INSTANCE", "5001", "CONTRACT_GENERATED_FILE")
        ));
        FileModuleContractFilePort port = new FileModuleContractFilePort(fileService, files, TransactionOperations.withoutTransaction());

        Optional<StoredContractFile> result = port.findAvailableGeneratedPdf(
                context, 5001L, "FILE-REQUESTED");

        assertThat(result).isEmpty();
    }

    private static SecurityContext context() {
        return io.saasforge.security.SecurityContext.systemExecution(new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0), new AppContext(1L, "platform", "Platform Console", 0), "trace-contract", "async_job:9001", Set.of(), List.of());
    }

    private static String checksum(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static ContractPdfDocument pdf(byte[] content, String checksum) {
        return new ContractPdfDocument(
                "contract.pdf", content, checksum,
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)), List.of()
        );
    }

    private static FileAsset asset(
            Long fileId,
            String fileCode,
            String contentType,
            String checksum,
            String idempotencyKey
    ) {
        return FileAsset.availableDirect(
                fileId, 101L, fileCode, "contract-file", contentType, "pdf", 4L, checksum,
                "memory", "bucket", fileCode + ".bin", idempotencyKey,
                FileSensitivityLevel.INTERNAL, FileActorType.SYSTEM, null,
                Instant.parse("2026-08-11T08:00:00Z")
        );
    }

    private static FileBinding binding(
            Long bindingId,
            Long fileId,
            String bizType,
            String bizId,
            String bizRole
    ) {
        return new FileBinding(bindingId, 101L, 1L, fileId, bizType, bizId, bizRole, FileVisibility.INTERNAL, 0, FileActorType.SYSTEM, null, Instant.parse("2026-08-11T08:00:00Z"), null, "test:FileModuleContractFilePortTest:bind", null, null, null);
    }

    private static void assertGeneratedPdfRejected(
            ContractPdfDocument document,
            FileAsset existing,
            List<FileBinding> bindings
    ) {
        FileApplicationService fileService = mock(FileApplicationService.class);
        FileRepository files = mock(FileRepository.class);
        SecurityContext context = context();
        String idempotencyKey = "contract-generated-pdf:5001:3:" + document.checksumSha256();
        when(fileService.reserveInternalDirectUpload(any())).thenReturn(existing);
        when(fileService.completeReservedInternalUploadReplacingActiveRole(any(), any(), any())).thenReturn(existing);
        when(files.findActiveBindingsByFileId(101L, 1L, existing.fileId())).thenReturn(bindings);
        FileModuleContractFilePort port = new FileModuleContractFilePort(fileService, files, TransactionOperations.withoutTransaction());

        assertThatThrownBy(() -> port.saveGeneratedPdf(context, 5001L, 3, document))
                .isInstanceOf(IllegalStateException.class);
        verify(fileService, never()).directUploadReplacingActiveRole(any());
    }
}
