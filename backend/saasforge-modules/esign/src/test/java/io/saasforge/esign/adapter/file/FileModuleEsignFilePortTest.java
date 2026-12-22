package io.saasforge.esign.adapter.file;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.port.EsignArchiveStorageProof;
import io.saasforge.esign.port.EsignFilePort.BoundSource;
import io.saasforge.esign.port.EsignProviderExecution;
import io.saasforge.esign.port.EsignPrepareStorageProof;
import io.saasforge.esign.port.EsignSourceFile;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileAccessMetadata;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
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
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class FileModuleEsignFilePortTest {

    private static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    @Test
    void openSourceFileRequiresAccessibleBusinessBindingBeforeInternalRead() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        FileModuleEsignFilePort port = new FileModuleEsignFilePort(fileService);
        SecurityContext context = context();
        when(fileService.isBoundToBizRef(context, "F_SOURCE", "order", "123"))
                .thenReturn(true);
        when(fileService.readInternalContent(any(), any())).thenReturn(new InternalFileContent(
                "F_SOURCE",
                "source.pdf",
                "application/pdf",
                3L,
                null,
                new byte[] {1, 2, 3}
        ));

        EsignSourceFile sourceFile = port.openSourceFile(context, "F_SOURCE", "order", "123");

        assertThat(sourceFile.filename()).isEqualTo("source.pdf");
        assertThat(sourceFile.content()).containsExactly(1, 2, 3);
        ArgumentCaptor<ReadInternalFileContentCommand> command =
                ArgumentCaptor.forClass(ReadInternalFileContentCommand.class);
        verify(fileService).readInternalContent(command.capture(), org.mockito.ArgumentMatchers.any());
        assertThat(command.getValue().tenantId()).isEqualTo(context.tenantId());
        assertThat(command.getValue().fileCode()).isEqualTo("F_SOURCE");
        assertThat(command.getValue().purpose()).isEqualTo("esign_source_file");
        assertThat(command.getValue().allowedContentTypes()).containsExactlyInAnyOrder(
                "application/pdf",
                DOCX_CONTENT_TYPE
        );
    }

    @Test
    void openSourceFileAllowsDocxSourceFile() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        FileModuleEsignFilePort port = new FileModuleEsignFilePort(fileService);
        SecurityContext context = context();
        when(fileService.isBoundToBizRef(context, "F_SOURCE_DOCX", "order", "123"))
                .thenReturn(true);
        when(fileService.readInternalContent(any(), any())).thenReturn(new InternalFileContent(
                "F_SOURCE_DOCX",
                "source.docx",
                DOCX_CONTENT_TYPE,
                3L,
                null,
                new byte[] {1, 2, 3}
        ));

        EsignSourceFile sourceFile = port.openSourceFile(context, "F_SOURCE_DOCX", "order", "123");

        assertThat(sourceFile.filename()).isEqualTo("source.docx");
        assertThat(sourceFile.contentType()).isEqualTo(DOCX_CONTENT_TYPE);
    }

    @Test
    void openSourceFileRejectsFileOutsideBusinessBinding() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        FileModuleEsignFilePort port = new FileModuleEsignFilePort(fileService);
        SecurityContext context = context();
        when(fileService.isBoundToBizRef(context, "F_SOURCE", "order", "123"))
                .thenReturn(false);

        assertThatThrownBy(() -> port.openSourceFile(context, "F_SOURCE", "order", "123"))
                .isInstanceOf(FileAccessDeniedException.class);

        verify(fileService, never()).readInternalContent(any(), any());
    }

    @Test
    void admissionDescribesTheExactBoundSourceWithoutOpeningItsBytes() {
        var service = mock(FileApplicationService.class);
        var port = new FileModuleEsignFilePort(service);
        var executor = context();
        when(service.lockOwnedContentMetadata(any())).thenReturn(
                new FileAccessMetadata("F_SOURCE", 101L, "source.pdf", "application/pdf", 3L, "a".repeat(64)));

        assertThat(port.describeBoundSourceContentType(executor,
                new BoundSource("F_SOURCE", "order", "123", "SIGNED_INPUT"))).isEqualTo("application/pdf");

        var query = ArgumentCaptor.forClass(ReadOwnedFileContentCommand.class);
        verify(service).lockOwnedContentMetadata(query.capture());
        assertThat(query.getValue().context()).isSameAs(executor);
        assertThat(query.getValue().ownerTenantId()).isEqualTo(executor.tenantId());
        assertThat(query.getValue().fileCode()).isEqualTo("F_SOURCE");
        assertThat(query.getValue().expectedBinding().bizType()).isEqualTo("order");
        assertThat(query.getValue().expectedBinding().bizId()).isEqualTo("123");
        assertThat(query.getValue().expectedBinding().bizRole()).isEqualTo("SIGNED_INPUT");
        verifyNoMoreInteractions(service);
    }

    @Test
    void preparationReadsOnlyItsExactBusinessBindingWithTypedStorageProof() {
        FileApplicationService service = mock(FileApplicationService.class);
        FileRepository files = mock(FileRepository.class);
        var port = new FileModuleEsignFilePort(service, files);
        var user = context();
        var system = SecurityContext.systemExecution(user.tenantContext(), user.appContext(), "trace-esign", "async_job:9002");
        var source = new EsignPrepareStorageProof.FlowSource(new EsignProviderExecution.JobClaim(1L, 1L, 9002L, 2, null),
                1001L, 7L, EsignProvider.ESIGNBAO, "F_SOURCE", "order", "123");
        var file = asset("F_SOURCE", "source.pdf");
        var binding = mock(FileBinding.class);
        when(binding.bindingId()).thenReturn(4001L);
        when(binding.tenantId()).thenReturn(1L);
        when(binding.sourceAppId()).thenReturn(1L);
        when(binding.fileId()).thenReturn(file.fileId());
        when(binding.bizType()).thenReturn("order");
        when(binding.bizId()).thenReturn("123");
        when(binding.bizRole()).thenReturn("original-contract");
        when(binding.matches("order", "123")).thenReturn(true);
        when(files.findAssetByCode(1L, "F_SOURCE")).thenReturn(Optional.of(file));
        when(files.findBindingsByFileId(1L, 1L, file.fileId())).thenReturn(List.of(binding));
        when(service.readInternalContent(any(), any())).thenReturn(new InternalFileContent(
                "F_SOURCE", "source.pdf", "application/pdf", 3L, null, new byte[]{7, 8, 9}));

        assertThat(port.openOwnedPreparationSource(system, source).content()).containsExactly(7, 8, 9);
        var command = ArgumentCaptor.forClass(ReadInternalFileContentCommand.class);
        var execution = ArgumentCaptor.forClass(InternalFileExecutionContext.class);
        verify(service).readInternalContent(command.capture(), execution.capture());
        assertThat(command.getValue().expectedBinding().bizRole()).isEqualTo("original-contract");
        assertThat(execution.getValue().storageProof()).isInstanceOfSatisfying(EsignPrepareStorageProof.class, proof -> {
            assertThat(proof.source()).isEqualTo(source);
            assertThat(proof.bindingId()).isEqualTo(4001L);
        });
    }

    @Test
    void archiveSuppliesExactSystemJobAndSignedContentProofToFile() throws IOException {
        FileApplicationService fileService = mock(FileApplicationService.class);
        var port = new FileModuleEsignFilePort(fileService);
        var user = context();
        byte[] bytes = {7, 8, 9};
        var proof = new EsignArchiveStorageProof(new EsignProviderExecution.JobClaim(1L, 1L, 9002L, 2, null),
                1001L, 7L, EsignProvider.ESIGNBAO, "vendor-flow", "order", "123",
                "application/pdf", bytes.length, Sha256Digests.bytes(bytes));
        var system = SecurityContext.systemExecution(user.tenantContext(), user.appContext(), "trace-esign", proof.reference());
        when(fileService.directUploadReplacingActiveRole(any())).thenReturn(asset("F_SIGNED", "signed.pdf"));
        assertThat(port.saveOwnedSignedArchive(system, proof, "signed.pdf", bytes)).isEqualTo("F_SIGNED");
        var captor = ArgumentCaptor.forClass(DirectFileUploadCommand.class);
        verify(fileService).directUploadReplacingActiveRole(captor.capture());
        assertThat(captor.getValue().storageProof()).isEqualTo(proof);
        assertThat(captor.getValue().idempotencyKey()).isEqualTo("esign_signed_file:1001");
        assertThat(captor.getValue().checksumSha256()).isEqualTo(proof.sha256());
        assertThat(captor.getValue().inputStream().readAllBytes()).containsExactly(bytes);
    }

    @Test
    void saveSignedFileReplacingActiveRoleUsesSignedRoleAndProvidedIdempotencyKey() throws IOException {
        FileApplicationService fileService = mock(FileApplicationService.class);
        FileModuleEsignFilePort port = new FileModuleEsignFilePort(fileService);
        SecurityContext context = context();
        when(fileService.listByBizRefAndRole(context, "order", "123", FileModuleEsignFilePort.SIGNED_FILE_BIZ_ROLE))
                .thenReturn(List.of());
        when(fileService.directUploadReplacingActiveRole(any()))
                .thenReturn(asset("F_SIGNED", "signed.pdf"));

        String fileCode = port.saveSignedFileReplacingActiveRole(
                context,
                "order",
                "123",
                "signed.pdf",
                "application/pdf",
                new byte[] {7, 8, 9},
                "esign_signed_file:1001"
        );

        assertThat(fileCode).isEqualTo("F_SIGNED");
        ArgumentCaptor<DirectFileUploadCommand> command = ArgumentCaptor.forClass(DirectFileUploadCommand.class);
        verify(fileService).directUploadReplacingActiveRole(command.capture());
        DirectFileUploadCommand value = command.getValue();
        assertThat(value.context()).isSameAs(context);
        assertThat(value.filePurpose()).isEqualTo(FileModuleEsignFilePort.SIGNED_FILE_BIZ_ROLE);
        assertThat(value.bizType()).isEqualTo("order");
        assertThat(value.bizId()).isEqualTo("123");
        assertThat(value.bizRole()).isEqualTo(FileModuleEsignFilePort.SIGNED_FILE_BIZ_ROLE);
        assertThat(value.visibility()).isEqualTo(FileVisibility.INTERNAL);
        assertThat(value.sensitivityLevel()).isEqualTo(FileSensitivityLevel.INTERNAL);
        assertThat(value.idempotencyKey()).isEqualTo("esign_signed_file:1001");
        assertThat(value.inputStream().readAllBytes()).containsExactly(7, 8, 9);
    }

    @Test
    void saveSignedFileReplacingActiveRoleReusesExistingFileWithSameIdempotencyKey() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        FileModuleEsignFilePort port = new FileModuleEsignFilePort(fileService);
        SecurityContext context = context();
        when(fileService.listByBizRefAndRole(context, "order", "123", FileModuleEsignFilePort.SIGNED_FILE_BIZ_ROLE))
                .thenReturn(List.of(asset("F_SIGNED_EXISTING", "signed.pdf", "esign_signed_file:1001")));

        String fileCode = port.saveSignedFileReplacingActiveRole(
                context,
                "order",
                "123",
                "signed.pdf",
                "application/pdf",
                new byte[] {7, 8, 9},
                "esign_signed_file:1001"
        );

        assertThat(fileCode).isEqualTo("F_SIGNED_EXISTING");
        verify(fileService, never()).directUploadReplacingActiveRole(any());
    }

    @Test
    void saveSignedFileReplacingActiveRoleDoesNotReuseOtherRoleFileWithSameIdempotencyKey() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        FileModuleEsignFilePort port = new FileModuleEsignFilePort(fileService);
        SecurityContext context = context();
        when(fileService.listByBizRefAndRole(context, "order", "123", FileModuleEsignFilePort.SIGNED_FILE_BIZ_ROLE))
                .thenReturn(List.of());
        when(fileService.directUploadReplacingActiveRole(any()))
                .thenReturn(asset("F_SIGNED_NEW", "signed.pdf", "esign_signed_file:1001"));

        String fileCode = port.saveSignedFileReplacingActiveRole(
                context,
                "order",
                "123",
                "signed.pdf",
                "application/pdf",
                new byte[] {7, 8, 9},
                "esign_signed_file:1001"
        );

        assertThat(fileCode).isEqualTo("F_SIGNED_NEW");
        verify(fileService).listByBizRefAndRole(context, "order", "123", FileModuleEsignFilePort.SIGNED_FILE_BIZ_ROLE);
        verify(fileService).directUploadReplacingActiveRole(any());
    }

    private static FileAsset asset(String fileCode, String filename) {
        return asset(fileCode, filename, null);
    }

    private static FileAsset asset(String fileCode, String filename, String idempotencyKey) {
        return FileAsset.availableDirect(
                1L,
                1L,
                fileCode,
                filename,
                "application/pdf",
                ".pdf",
                3L,
                null,
                "local",
                "bucket",
                "objects/" + fileCode,
                idempotencyKey,
                FileSensitivityLevel.INTERNAL,
                FileActorType.SYSTEM,
                0L,
                Instant.parse("2026-07-27T08:00:00Z")
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "PLATFORM", "Tenant 1", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "user-1001", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-esign"
        );
    }
}
