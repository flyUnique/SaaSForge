package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.InternalArtifactBindingPolicy;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedUploadResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class InternalArtifactApplicationServiceTest {

    private static final Long TENANT_ID = 101L;
    private static final Long SOURCE_APP_ID = 7L;
    private static final String EXECUTION_REF = "job:42:attempt:2";
    private static final Instant NOW = Instant.parse("2026-08-24T01:00:00Z");
    private static final ExpectedFileBinding TARGET = new ExpectedFileBinding("FILE_PARSE_REQUEST", "request-201", "OCR_RAW");

    @Test
    void executionArtifactRecordsSystemWithoutFakeIdentityAndKeepsExecutionBinding() {
        var files = mock(FileRepository.class);
        service(files, mock(ObjectStoragePort.class))
                .createDirectForExecution(new CreateInternalArtifactCommand(TENANT_ID, TARGET, "application/pdf", 3L, sha256(new byte[]{1, 2, 3}), new ByteArrayInputStream(new byte[]{1, 2, 3}), "execution-201", new io.saasforge.security.AppContext(2L, "test", "Test", 0L), "test:artifact:" + "execution-201"));
        var asset = ArgumentCaptor.forClass(FileAsset.class);
        var binding = ArgumentCaptor.forClass(FileBinding.class);
        verify(files).saveAsset(asset.capture()); verify(files).saveBinding(binding.capture());
        assertThat(asset.getValue().createdByType()).isEqualTo(FileActorType.SYSTEM);
        assertThat(asset.getValue().createdById()).isNull();
        assertThat(binding.getValue().boundByType()).isEqualTo(FileActorType.SYSTEM);
        assertThat(binding.getValue().boundById()).isNull();
        assertThat(binding.getValue().bizId()).isEqualTo(TARGET.bizId());
    }

    @Test
    void directCreationUsesServerFilenameRestrictedAssetAndExactArtifactBinding() {
        FileRepository files = mock(FileRepository.class);
        ObjectStoragePort storage = mock(ObjectStoragePort.class);

        InternalFileDescriptor descriptor = service(files, storage)
                .createDirect(new CreateInternalArtifactCommand(TENANT_ID, TARGET, "image/png; charset=binary", 3L, sha256(new byte[]{1, 2, 3}), new ByteArrayInputStream(new byte[]{1, 2, 3}), "stage-2", new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test:artifact:" + "stage-2"));

        assertThat(descriptor.filename()).startsWith("internal-").endsWith(".png");
        assertThat(descriptor.contentType()).isEqualTo("image/png");
        ArgumentCaptor<FileAsset> asset = ArgumentCaptor.forClass(FileAsset.class);
        ArgumentCaptor<FileBinding> binding = ArgumentCaptor.forClass(FileBinding.class);
        verify(files).saveAsset(asset.capture());
        verify(files).saveBinding(binding.capture());
        assertThat(asset.getValue().sensitivityLevel()).isEqualTo(FileSensitivityLevel.RESTRICTED);
        assertThat(binding.getValue()).extracting(FileBinding::bizType, FileBinding::bizId, FileBinding::bizRole,
                        FileBinding::visibility)
                .containsExactly("FILE_PARSE_REQUEST", "request-201", "OCR_RAW", FileVisibility.COMPLIANCE);
        verify(storage).putObject(any());
    }

    @Test
    void directCreationRejectsDeclaredSizeOrChecksumThatDoesNotMatchContentBeforeStorageWrite() {
        ObjectStoragePort storage = mock(ObjectStoragePort.class);

        assertThatThrownBy(() -> service(mock(FileRepository.class), storage)
                .createDirect(new CreateInternalArtifactCommand(TENANT_ID, TARGET, "image/png", 2L, sha256(new byte[]{1, 2, 3}), new ByteArrayInputStream(new byte[]{1, 2, 3}), "stage-size", new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test:artifact:" + "stage-size")))
                .isInstanceOf(FileValidationException.class);
        assertThatThrownBy(() -> service(mock(FileRepository.class), storage)
                .createDirect(new CreateInternalArtifactCommand(TENANT_ID, TARGET, "image/png", 3L, "a".repeat(64), new ByteArrayInputStream(new byte[]{1, 2, 3}), "stage-checksum", new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test:artifact:" + "stage-checksum")))
                .isInstanceOf(FileValidationException.class);
        verify(storage, never()).putObject(any());
    }

    @Test
    void directCreationDeletesStoredObjectOnLocalFailureAndTransactionRollbackButNotCommit() {
        FileRepository failingFiles = mock(FileRepository.class);
        ObjectStoragePort failedStorage = mock(ObjectStoragePort.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("database failed")).when(failingFiles).saveAsset(any());

        assertThatThrownBy(() -> service(failingFiles, failedStorage)
                .createDirect(directCommand("stage-local"))).isInstanceOf(IllegalStateException.class);
        verify(failedStorage).deleteObject(any());

        FileRepository files = mock(FileRepository.class);
        ObjectStoragePort storage = mock(ObjectStoragePort.class);
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service(files, storage).createDirect(directCommand("stage-rollback"));
            TransactionSynchronizationManager.getSynchronizations().forEach(
                    synchronization -> synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            verify(storage).deleteObject(any());
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
            TransactionSynchronizationManager.clearSynchronization();
        }

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            ObjectStoragePort committedStorage = mock(ObjectStoragePort.class);
            service(mock(FileRepository.class), committedStorage)
                    .createDirect(directCommand("stage-commit"));
            TransactionSynchronizationManager.getSynchronizations().forEach(
                    synchronization -> synchronization.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
            verify(committedStorage, never()).deleteObject(any());
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void directCreationIsIdempotentForARecordedSystemArtifact() {
        FileRepository files = mock(FileRepository.class);
        FileAsset existing = FileAsset.availableInternalDirect(201L, TENANT_ID, "file-201", "image/png", 3L,
                sha256(new byte[]{1, 2, 3}), "local", "test", "internal/101/file-201.artifact", "stage-idempotent", NOW);
        when(files.findAssetByIdempotencyKey(TENANT_ID, FileActorType.SYSTEM, null, "stage-idempotent"))
                .thenReturn(Optional.of(existing));
        when(files.hasActiveBinding(TENANT_ID, 1L, existing.fileId(), TARGET.bizType(), TARGET.bizId(), TARGET.bizRole()))
                .thenReturn(true);

        assertThat(service(files, mock(ObjectStoragePort.class))
                .createDirect(directCommand("stage-idempotent")))
                .isEqualTo(new InternalFileDescriptor("file-201", "internal-file-201.png", "image/png", 3L,
                        sha256(new byte[]{1, 2, 3})));
        verify(files, never()).saveAsset(any());
    }

    @Test
    void rejectsIdempotencyKeyReuseForDifferentDirectArtifactParameters() {
        FileRepository files = mock(FileRepository.class);
        FileAsset existing = FileAsset.availableInternalDirect(201L, TENANT_ID, "file-201", "image/png", 3L,
                sha256(new byte[]{1, 2, 3}), "local", "test", "internal/101/file-201.artifact", "stage-idempotent", NOW);
        when(files.findAssetByIdempotencyKey(TENANT_ID, FileActorType.SYSTEM, null, "stage-idempotent"))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service(files, mock(ObjectStoragePort.class))
                .createDirect(new CreateInternalArtifactCommand(TENANT_ID, TARGET, "image/png", 4L, sha256(new byte[]{1, 2, 3, 4}), new ByteArrayInputStream(new byte[]{1, 2, 3, 4}), "stage-idempotent", new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test:artifact:" + "stage-idempotent")))
                .isInstanceOf(FileValidationException.class)
                .hasMessageContaining("idempotencyKey conflicts");
        assertThatThrownBy(() -> service(files, mock(ObjectStoragePort.class))
                .createDirect(directCommand("stage-idempotent")))
                .isInstanceOf(FileValidationException.class)
                .hasMessageContaining("idempotencyKey conflicts");
    }

    @Test
    void deletesOnlyExclusiveSelectedArtifactsAndRejectsSharedOrInputBindings() {
        FileRepository files = mock(FileRepository.class);
        ObjectStoragePort storage = mock(ObjectStoragePort.class);
        FileAsset asset = internalAsset();
        FileBinding selected = binding("OCR_RAW");
        when(files.findAssetsByBizRef(TENANT_ID, 1L, "FILE_PARSE_REQUEST", "request-201")).thenReturn(List.of(asset));
        when(files.findAssetByIdForUpdate(TENANT_ID, asset.fileId())).thenReturn(Optional.of(asset));
        when(files.findAllActiveBindingsByFileIdForInternalExecution(TENANT_ID, asset.fileId())).thenReturn(List.of(selected));

        service(files, storage).deleteExclusive(
                new DeleteExclusiveInternalArtifactsCommand(TENANT_ID, "FILE_PARSE_REQUEST", "request-201", Set.of("OCR_RAW"), 1L, "artifact-test"));
        var deleted = ArgumentCaptor.forClass(FileAsset.class);
        var unbound = ArgumentCaptor.forClass(FileBinding.class);
        verify(files).saveBinding(unbound.capture());
        verify(files).saveAssetForObjectDeletion(deleted.capture(), org.mockito.ArgumentMatchers.eq(1L));
        assertThat(deleted.getValue().status()).isEqualTo(io.saasforge.file.domain.FileAssetStatus.DELETED);
        assertThat(deleted.getValue().deletedAt()).isEqualTo(NOW);
        assertThat(unbound.getValue().unboundByType()).isEqualTo(FileActorType.SYSTEM);
        assertThat(unbound.getValue().unboundById()).isNull();
        assertThat(unbound.getValue().unboundExecutionReference()).isEqualTo("artifact-test");
        verify(storage, never()).deleteObject(any());

        when(files.findAllActiveBindingsByFileIdForInternalExecution(TENANT_ID, asset.fileId())).thenReturn(List.of(selected, binding("EVIDENCE")));
        assertThatThrownBy(() -> service(files, mock(ObjectStoragePort.class))
                .deleteExclusive(new DeleteExclusiveInternalArtifactsCommand(TENANT_ID, "FILE_PARSE_REQUEST", "request-201", Set.of("OCR_RAW"), 1L, "artifact-test")))
                .isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> service(files, mock(ObjectStoragePort.class))
                .deleteExclusive(new DeleteExclusiveInternalArtifactsCommand(TENANT_ID, "FILE_PARSE_REQUEST", "request-201", Set.of("INPUT"), 1L, "artifact-test")))
                .isInstanceOf(FileValidationException.class);
    }

    @Test
    void artifactPolicyRegistryKeepsFileParsingAndSandboxRolesSeparate() {
        InternalArtifactBindingPolicyRegistry registry = new InternalArtifactBindingPolicyRegistry(Set.of(
                policy("FILE_PARSE_REQUEST", Set.of("EXTRACTED"), Set.of("EXTRACTED")),
                policy("SANDBOX_WORKSPACE_ARTIFACT", Set.of("STDOUT"), Set.of("STDOUT"))
        ));

        assertThat(registry.requireCreatable("FILE_PARSE_REQUEST", "EXTRACTED")).isNotNull();
        assertThat(registry.requireCreatable("SANDBOX_WORKSPACE_ARTIFACT", "STDOUT")).isNotNull();
        assertThatThrownBy(() -> registry.requireCreatable("FILE_PARSE_REQUEST", "STDOUT"))
                .isInstanceOf(FileValidationException.class);
    }

    @Test
    void verifiedUploadSeparatesStorageIoFromCurrentTransactionalCompletionForBothApps() {
        for (Long app : List.of(7L, 8L)) {
            var files = mock(FileRepository.class); var storage = mock(ObjectStoragePort.class);
            var asset = pendingUpload(); var binding = uploadBinding(app);
            when(files.findAssetByCode(TENANT_ID, asset.fileCode())).thenReturn(Optional.of(asset));
            when(files.findAssetByIdForUpdate(TENANT_ID, asset.fileId())).thenReturn(Optional.of(asset));
            when(files.findBindingsByFileId(TENANT_ID, app, asset.fileId())).thenReturn(List.of(binding));
            var checksum = sha256(new byte[]{1, 2, 3});
            when(storage.getObjectMetadata(asset.objectKey())).thenReturn(new ObjectMetadata(asset.objectKey(), "image/png", 3L, checksum));
            when(storage.openObjectBounded(asset.objectKey(),3)).thenAnswer(call->{assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();return new ByteArrayInputStream(new byte[]{1,2,3});});
            var service = service(files, storage);
            var verified = service.verifyUpload(new FinalizeInternalArtifactCommand(TENANT_ID, app, asset.fileCode(), "image/png", 3L, checksum));
            assertThat(verified.fileId()).isEqualTo(asset.fileId()); assertThat(verified.sourceAppId()).isEqualTo(app);
            verify(files, never()).findAssetByIdForUpdate(any(), any()); verify(files, never()).saveAsset(any());
            org.mockito.Mockito.clearInvocations(storage);
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                var descriptor = service.finalizeVerifiedUpload(verified);
                assertThat(descriptor.checksumSha256()).isEqualTo(checksum);
                org.mockito.Mockito.verifyNoInteractions(storage);
            } finally {TransactionSynchronizationManager.setActualTransactionActive(false);}
            var saved = ArgumentCaptor.forClass(FileAsset.class); verify(files).saveAsset(saved.capture());
            assertThat(saved.getValue().isAvailable()).isTrue();
            when(files.findAssetByIdForUpdate(TENANT_ID, asset.fileId())).thenReturn(Optional.of(saved.getValue()));
            assertThat(service.finalizeVerifiedUpload(verified).fileCode()).isEqualTo(asset.fileCode());
            org.mockito.Mockito.verifyNoMoreInteractions(storage);
        }
    }

    @Test
    void uploadVerificationRejectsIoInsideTransactionAndChangedOrForeignCompletion() {
        var files = mock(FileRepository.class); var storage = mock(ObjectStoragePort.class); var asset = pendingUpload();
        when(files.findAssetByCode(TENANT_ID, asset.fileCode())).thenReturn(Optional.of(asset));
        when(files.findAssetByIdForUpdate(TENANT_ID, asset.fileId())).thenReturn(Optional.of(asset));
        when(files.findBindingsByFileId(TENANT_ID, 7L, asset.fileId())).thenReturn(List.of(uploadBinding(7L)));
        var checksum = sha256(new byte[]{1, 2, 3});
        when(storage.getObjectMetadata(asset.objectKey())).thenReturn(new ObjectMetadata(asset.objectKey(), "image/png", 3L, checksum));
        when(storage.openObjectBounded(asset.objectKey(),3)).thenAnswer(call->new ByteArrayInputStream(new byte[]{1,2,3}));
        var service = service(files, storage);
        var command = new FinalizeInternalArtifactCommand(TENANT_ID, 7L, asset.fileCode(), "image/png", 3L, checksum);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {assertThatThrownBy(() -> service.verifyUpload(command)).isInstanceOf(FileValidationException.class);}
        finally {TransactionSynchronizationManager.setActualTransactionActive(false);}
        org.mockito.Mockito.verifyNoInteractions(storage);
        var verified = service.verifyUpload(command);
        assertThatThrownBy(() -> service(files, storage).finalizeVerifiedUpload(verified)).isInstanceOf(FileValidationException.class);
        when(files.findAssetByIdForUpdate(TENANT_ID, asset.fileId())).thenReturn(Optional.of(asset.cancelUpload(NOW)));
        assertThatThrownBy(() -> service.finalizeVerifiedUpload(verified)).isInstanceOf(FileValidationException.class);
        verify(files, never()).saveAsset(any());
        assertThatThrownBy(() -> service.verifyUpload(new FinalizeInternalArtifactCommand(TENANT_ID, 8L, asset.fileCode(), "image/png", 3L, checksum)))
                .isInstanceOf(FileValidationException.class);
    }

    @Test void knownOriginalExecutionMayVerifyAlreadyUploadedBytesAfterExpiryWithoutReopeningTheUploadWindow() {
        var files=mock(FileRepository.class);var storage=mock(ObjectStoragePort.class);var asset=pendingUpload();
        when(files.findAssetByCode(TENANT_ID,asset.fileCode())).thenReturn(Optional.of(asset));
        when(files.findAssetByIdForUpdate(TENANT_ID,asset.fileId())).thenReturn(Optional.of(asset));
        when(files.findBindingsByFileId(TENANT_ID,7L,asset.fileId())).thenReturn(List.of(uploadBinding(7L)));
        var service=service(files,storage,Clock.fixed(NOW.plusSeconds(120),ZoneOffset.UTC));
        var expected=sha256(new byte[]{1,2,3});var command=new FinalizeInternalArtifactCommand(TENANT_ID,7L,asset.fileCode(),"image/png",3L,expected);
        assertThatThrownBy(()->service.verifyUpload(command)).isInstanceOf(FileValidationException.class);
        assertThatThrownBy(()->service.verifyUploadForExecution(command,TARGET,"other-execution")).isInstanceOf(FileValidationException.class);
        org.mockito.Mockito.verifyNoInteractions(storage);
        when(storage.getObjectMetadata(asset.objectKey())).thenReturn(new ObjectMetadata(asset.objectKey(),"image/png",3L,null));
        when(storage.openObjectBounded(asset.objectKey(),3)).thenReturn(new ByteArrayInputStream(new byte[]{1,2,3}));
        var verified=service.verifyUploadForExecution(command,TARGET,EXECUTION_REF);
        org.mockito.Mockito.clearInvocations(storage);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {assertThat(service.finalizeVerifiedUpload(verified).checksumSha256()).isEqualTo(expected);}
        finally {TransactionSynchronizationManager.setActualTransactionActive(false);}
        org.mockito.Mockito.verifyNoInteractions(storage);
        when(files.findAssetByCode(TENANT_ID,asset.fileCode())).thenReturn(Optional.of(asset.cancelUpload(NOW)));
        assertThatThrownBy(()->service.verifyUploadForExecution(command,TARGET,EXECUTION_REF)).isInstanceOf(FileValidationException.class);
        org.mockito.Mockito.verifyNoInteractions(storage);
    }

    @Test void uploadVerificationHashesActualBoundedBytesWithoutTrustingClientMetadata() {
        var files=mock(FileRepository.class);var storage=mock(ObjectStoragePort.class);var asset=pendingUpload();
        when(files.findAssetByCode(TENANT_ID,asset.fileCode())).thenReturn(Optional.of(asset));
        when(files.findBindingsByFileId(TENANT_ID,7L,asset.fileId())).thenReturn(List.of(uploadBinding(7L)));
        var expected=sha256(new byte[]{1,2,3});var command=new FinalizeInternalArtifactCommand(TENANT_ID,7L,asset.fileCode(),"image/png",3L,expected);
        when(storage.getObjectMetadata(asset.objectKey())).thenReturn(new ObjectMetadata(asset.objectKey(),"image/png",3L,expected));
        when(storage.openObjectBounded(asset.objectKey(),3)).thenReturn(new ByteArrayInputStream(new byte[]{3,2,1}));
        assertThatThrownBy(()->service(files,storage).verifyUpload(command)).isInstanceOf(FileValidationException.class);
        when(storage.getObjectMetadata(asset.objectKey())).thenReturn(new ObjectMetadata(asset.objectKey(),"image/png",3L,null));
        when(storage.openObjectBounded(asset.objectKey(),3)).thenReturn(new ByteArrayInputStream(new byte[]{1,2,3}));
        assertThat(service(files,storage).verifyUpload(command).descriptor().checksumSha256()).isEqualTo(expected);
        verify(files,never()).findAssetByIdForUpdate(any(),any());verify(files,never()).saveAsset(any());
    }

    @Test void uploadUrlIsBoundByTheAbsoluteNativeExecutionDeadline() {
        var files=mock(FileRepository.class);var storage=mock(ObjectStoragePort.class);var asset=pendingUpload();
        when(files.findAssetByCode(TENANT_ID,asset.fileCode())).thenReturn(Optional.of(asset));
        when(files.findAssetByIdForUpdate(TENANT_ID,asset.fileId())).thenReturn(Optional.of(asset));
        when(files.findBindingsByFileId(TENANT_ID,7L,asset.fileId())).thenReturn(List.of(uploadBinding(7L)));
        var cutoff=NOW.plusSeconds(5);
        when(storage.createPresignedUpload(any())).thenAnswer(call->{
            var request=call.getArgument(0,io.saasforge.file.port.PresignedUploadRequest.class);
            assertThat(request.expiresAt()).isEqualTo(cutoff);
            return new io.saasforge.file.port.PresignedUploadResponse(java.net.URI.create("https://storage.invalid/upload"),"PUT",java.util.Map.of(),request.expiresAt());
        });
        assertThat(service(files,storage).issueUploadUrl(new IssueInternalFileUploadUrlCommand(TENANT_ID,7L,asset.fileCode(),"application/json",Duration.ofSeconds(30),cutoff)).expiresAt()).isEqualTo(cutoff);
    }

    private static FileAsset pendingUpload() {
        return FileAsset.pendingPresigned(201L, TENANT_ID, "file-201", "reserved.bin", "application/octet-stream", "bin", 1024L, null,
                "local", "test", "internal/101/file-201.bin", NOW.plusSeconds(60), "native-upload", FileSensitivityLevel.RESTRICTED, FileActorType.SYSTEM, null, NOW).reserveUploadBudget(1024L);
    }
    private static FileBinding uploadBinding(Long app) {
        return new FileBinding(301L, TENANT_ID, app, 201L, TARGET.bizType(), TARGET.bizId(), TARGET.bizRole(), FileVisibility.COMPLIANCE,
                0, FileActorType.SYSTEM, null, NOW, null, EXECUTION_REF, null, null, null);
    }

    private static InternalArtifactApplicationService service(
            FileRepository files, ObjectStoragePort storage
    ) {
        return service(files,storage,Clock.fixed(NOW,ZoneOffset.UTC));
    }
    private static InternalArtifactApplicationService service(FileRepository files,ObjectStoragePort storage,Clock clock) {
        FileProperties properties = new FileProperties();
        properties.setObjectKeyPrefix("internal/{tenantCode}");
        return new InternalArtifactApplicationService(files, storage, () -> 901L,
                () -> "file-201", clock, properties, fileParsingArtifactPolicies(),
                appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L), List.of());
    }

    private static InternalArtifactBindingPolicyRegistry fileParsingArtifactPolicies() {
        return new InternalArtifactBindingPolicyRegistry(Set.of(policy(
                "FILE_PARSE_REQUEST",
                Set.of("ARCHIVE_MEMBER", "PREPROCESS_PAGE", "NATIVE_TEXT", "OCR_RAW", "AI_RAW", "EXTRACTED_JSON", "EVIDENCE"),
                Set.of("ARCHIVE_MEMBER", "PREPROCESS_PAGE", "NATIVE_TEXT", "OCR_RAW", "AI_RAW", "EXTRACTED_JSON", "EVIDENCE")
        )));
    }

    private static InternalArtifactBindingPolicy policy(
            String bizType,
            Set<String> creatableRoles,
            Set<String> deletableRoles
    ) {
        return new InternalArtifactBindingPolicy() {
            @Override
            public String bizType() {
                return bizType;
            }

            @Override
            public Set<String> creatableRoles() {
                return creatableRoles;
            }

            @Override
            public Set<String> deletableRoles() {
                return deletableRoles;
            }
        };
    }

    private static CreateInternalArtifactCommand directCommand(String idempotencyKey) {
        return new CreateInternalArtifactCommand(TENANT_ID, TARGET, "image/png", 3L, sha256(new byte[]{1, 2, 3}), new ByteArrayInputStream(new byte[]{1, 2, 3}), idempotencyKey, new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test:artifact:" + idempotencyKey);
    }

    private static String sha256(byte[] content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static FileAsset internalAsset() {
        return FileAsset.availableInternalPresigned(201L, TENANT_ID, "file-201", "application/pdf", 1024L,
                "b".repeat(64), "local", "test", "internal/101/file-201.artifact", "stage-1", NOW);
    }

    private static FileBinding binding(String role) {
        return new FileBinding(301L, TENANT_ID, 1L, 201L, "FILE_PARSE_REQUEST", "request-201", role, FileVisibility.COMPLIANCE, 0, FileActorType.SYSTEM, null, NOW, null, "test:binding:" + 301L, null, null, null);
    }
}
