package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.InternalArtifactBindingPolicy;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InternalFileUploadLifecycleTest {
    private static final Instant NOW = Instant.parse("2026-10-23T01:00:00Z");
    private static final String SHA = "a".repeat(64);
    private static final ExpectedFileBinding TARGET = new ExpectedFileBinding("TEST_RESULT", "request-1", "RESULT");
    private final FileRepository files = mock(FileRepository.class);
    private final ObjectStoragePort storage = mock(ObjectStoragePort.class);
    private final AtomicReference<FileAsset> stored = new AtomicReference<>();
    private final List<FileBinding> bindings = new ArrayList<>();
    private final AtomicLong sequence = new AtomicLong(100);

    InternalFileUploadLifecycleTest() {
        doAnswer(call -> { stored.set(call.getArgument(0)); return null; }).when(files).saveAsset(any());
        doAnswer(call -> { bindings.add(call.getArgument(0)); return null; }).when(files).saveBinding(any());
        when(files.findAssetByCode(anyLong(), anyString())).thenAnswer(call -> Optional.ofNullable(stored.get())
                .filter(a -> a.tenantId().equals(call.getArgument(0)) && a.fileCode().equals(call.getArgument(1))));
        when(files.findAssetByIdForUpdate(anyLong(), anyLong())).thenAnswer(call -> Optional.ofNullable(stored.get())
                .filter(a -> a.tenantId().equals(call.getArgument(0)) && a.fileId().equals(call.getArgument(1))));
        when(files.findBindingsByFileId(anyLong(), anyLong(), anyLong())).thenAnswer(call -> bindings.stream()
                .filter(b -> b.tenantId().equals(call.getArgument(0)) && b.sourceAppId().equals(call.getArgument(1))
                        && b.fileId().equals(call.getArgument(2)) && b.unboundAt() == null).toList());
        when(files.findAssetByIdempotencyKey(anyLong(), any(), any(), anyString())).thenAnswer(call -> Optional.ofNullable(stored.get())
                .filter(a -> a.tenantId().equals(call.getArgument(0)) && a.idempotencyKey().equals(call.getArgument(3))));
    }

    @Test
    void reservesOnePendingAssetAndOrdinaryExecutionBindingAndReplaysExactReservation() {
        var service = service(NOW);
        var result = service.createUpload(command(1L, 10L, 100));
        assertThat(result).isEqualTo(new InternalFileUploadResult("file-1", NOW.plusSeconds(60), 100));
        assertThat(stored.get().status()).isEqualTo(FileAssetStatus.PENDING_UPLOAD);
        assertThat(stored.get().createdByType()).isEqualTo(FileActorType.SYSTEM);
        assertThat(stored.get().createdById()).isNull();
        assertThat(bindings).singleElement().satisfies(b -> {
            assertThat(b.sourceAppId()).isEqualTo(10L);
            assertThat(b.matchesRole(TARGET.bizType(), TARGET.bizId(), TARGET.bizRole())).isTrue();
            assertThat(b.boundExecutionReference()).isEqualTo("job:1");
        });
        assertThat(service.createUpload(command(1L, 10L, 100))).isEqualTo(result);
        assertThatThrownBy(() -> service.createUpload(command(1L, 10L, 99))).isInstanceOf(FileValidationException.class);
        verify(files, times(1)).saveAsset(any());
        verify(files, times(1)).saveBinding(any());
    }

    @Test
    void appAndTenantIsolationProtectIssueFinalizeCancelAndIdempotentReservation() {
        var service = service(NOW);
        service.createUpload(command(1L, 10L, 100));
        for (Long app : List.of(11L)) {
            assertThatThrownBy(() -> service.createUpload(command(1L, app, 100))).isInstanceOf(FileValidationException.class);
            assertThatThrownBy(() -> service.issueUploadUrl(new IssueInternalFileUploadUrlCommand(1L, app, "file-1", "application/pdf", Duration.ofSeconds(20)))).isInstanceOf(FileValidationException.class);
            assertThatThrownBy(() -> service.finalizeUpload(finalizeCommand(1L, app, 3))).isInstanceOf(FileValidationException.class);
            assertThatThrownBy(() -> service.cancelUpload(new CancelInternalFileUploadCommand(1L, app, "file-1", "job:1"))).isInstanceOf(FileValidationException.class);
        }
        assertThatThrownBy(() -> service.issueUploadUrl(new IssueInternalFileUploadUrlCommand(2L, 10L, "file-1", "application/pdf", Duration.ofSeconds(20)))).isInstanceOf(FileNotFoundException.class);
        assertThatThrownBy(() -> service.finalizeUpload(finalizeCommand(2L, 10L, 3))).isInstanceOf(FileNotFoundException.class);
        assertThatThrownBy(() -> service.cancelUpload(new CancelInternalFileUploadCommand(2L, 10L, "file-1", "job:1"))).isInstanceOf(FileNotFoundException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void signedUrlCannotOutliveReservationAndCompletionKeepsBudgetAndCanonicalFilename() {
        var service = service(NOW);
        service.createUpload(command(1L, 10L, 100));
        when(storage.createPresignedUpload(any())).thenAnswer(call -> new PresignedUploadResponse(URI.create("https://storage.test/upload"), "PUT", Map.of(), NOW.plusSeconds(300)));
        assertThat(service.issueUploadUrl(new IssueInternalFileUploadUrlCommand(1L, 10L, "file-1", "application/pdf", Duration.ofSeconds(120))).expiresAt()).isEqualTo(NOW.plusSeconds(60));
        var request = org.mockito.ArgumentCaptor.forClass(io.saasforge.file.port.PresignedUploadRequest.class);
        verify(storage).createPresignedUpload(request.capture());
        assertThat(request.getValue().expiresAt()).isEqualTo(NOW.plusSeconds(60));
        when(storage.getObjectMetadata(anyString())).thenAnswer(call -> new ObjectMetadata(call.getArgument(0), "application/pdf", 3L, SHA));
        var descriptor = service.finalizeUpload(finalizeCommand(1L, 10L, 3));
        assertThat(descriptor.filename()).isEqualTo("internal-file-1.pdf");
        assertThat(stored.get().uploadMaximumBytes()).isEqualTo(100L);
        assertThat(stored.get().uploadExpiresAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(service.finalizeUpload(finalizeCommand(1L, 10L, 3))).isEqualTo(descriptor);
        assertThatThrownBy(() -> service.finalizeUpload(finalizeCommand(1L, 10L, 4))).isInstanceOf(FileValidationException.class);
        service.cancelUpload(new CancelInternalFileUploadCommand(1L, 10L, "file-1", "job:1"));
        assertThat(stored.get().isAvailable()).isTrue();
        verify(storage, never()).deleteObject(anyString());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "application/json+gzip,json.gz",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,xlsx"
    })
    void finalizesExistingStructuredArtifactMediaTypes(String contentType, String extension) {
        var service = service(NOW);
        service.createUpload(command(1L, 10L, 100));
        when(storage.getObjectMetadata(anyString())).thenAnswer(call -> new ObjectMetadata(call.getArgument(0), contentType, 3L, SHA));
        assertThat(service.finalizeUpload(new FinalizeInternalArtifactCommand(1L, 10L, "file-1", contentType, 3L, SHA)).filename())
                .isEqualTo("internal-file-1." + extension);
    }

    @Test
    void rejectsMissingWrongKeyMimeSizeAndChecksumWithoutPublishing() {
        var service = service(NOW);
        service.createUpload(command(1L, 10L, 100));
        var key = stored.get().objectKey();
        for (ObjectMetadata bad : List.of(new ObjectMetadata("wrong", "application/pdf", 3L, SHA),
                new ObjectMetadata(key, "image/png", 3L, SHA), new ObjectMetadata(key, "application/pdf", 4L, SHA),
                new ObjectMetadata(key, "application/pdf", 3L, "b".repeat(64)))) {
            when(storage.getObjectMetadata(key)).thenReturn(bad);
            assertThatThrownBy(() -> service.finalizeUpload(finalizeCommand(1L, 10L, 3))).isInstanceOf(FileValidationException.class);
        }
        when(storage.getObjectMetadata(key)).thenReturn(new ObjectMetadata(key, "application/pdf", 101L, SHA));
        assertThatThrownBy(() -> service.finalizeUpload(finalizeCommand(1L, 10L, 101))).isInstanceOf(FileValidationException.class);
        assertThat(stored.get().status()).isEqualTo(FileAssetStatus.PENDING_UPLOAD);
        verify(files, times(1)).saveAsset(any());
    }

    @Test
    void expiredAndCancelledUploadsNeverFinalizeAndCancellationRetriesObjectCleanup() {
        var service = service(NOW);
        service.createUpload(command(1L, 10L, 100));
        assertThatThrownBy(() -> service(NOW.plusSeconds(60)).finalizeUpload(finalizeCommand(1L, 10L, 3))).isInstanceOf(FileValidationException.class);
        assertThatThrownBy(() -> service(NOW.plusSeconds(60)).issueUploadUrl(new IssueInternalFileUploadUrlCommand(1L, 10L, "file-1", "application/pdf", Duration.ofSeconds(10)))).isInstanceOf(FileValidationException.class);
        assertThatThrownBy(() -> service.cancelUpload(new CancelInternalFileUploadCommand(1L, 10L, "file-1", "wrong-job"))).isInstanceOf(FileValidationException.class);
        doThrow(new IllegalStateException("object store unavailable")).doNothing().when(storage).deleteObject(anyString());
        service.cancelUpload(new CancelInternalFileUploadCommand(1L, 10L, "file-1", "job:1"));
        assertThat(stored.get().status()).isEqualTo(FileAssetStatus.BLOCKED);
        assertThatThrownBy(() -> service.finalizeUpload(finalizeCommand(1L, 10L, 3))).isInstanceOf(FileValidationException.class);
        service.cancelUpload(new CancelInternalFileUploadCommand(1L, 10L, "file-1", "job:1"));
        verify(storage, times(2)).deleteObject(anyString());
        verify(storage, never()).getObjectMetadata(anyString());
    }

    @Test
    void transactionRollbackDoesNotDeleteTheRemoteObjectAndCommitSchedulesCleanup() {
        var service = service(NOW);
        service.createUpload(command(1L, 10L, 100));
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.cancelUpload(new CancelInternalFileUploadCommand(1L, 10L, "file-1", "job:1"));
            verify(storage, never()).deleteObject(anyString());
            var callbacks = org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations();
            callbacks.forEach(callback -> callback.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK));
            verify(storage, never()).deleteObject(anyString());
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.cancelUpload(new CancelInternalFileUploadCommand(1L, 10L, "file-1", "job:1"));
            verify(storage, never()).deleteObject(anyString());
            org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations().forEach(
                    org.springframework.transaction.support.TransactionSynchronization::afterCommit);
            verify(storage).deleteObject(anyString());
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    private InternalArtifactApplicationService service(Instant now) {
        var policy = new InternalArtifactBindingPolicy() {
            public String bizType() { return TARGET.bizType(); }
            public Set<String> creatableRoles() { return Set.of(TARGET.bizRole()); }
            public Set<String> deletableRoles() { return Set.of(TARGET.bizRole()); }
        };
        return new InternalArtifactApplicationService(files, storage, sequence::incrementAndGet, () -> "file-1", Clock.fixed(now, ZoneOffset.UTC),
                new FileProperties(), new InternalArtifactBindingPolicyRegistry(List.of(policy)), id -> new AppContext(id, "app-" + id, "App", 1L), List.of());
    }
    private CreateInternalFileUploadCommand command(Long tenant, Long app, long max) {
        return new CreateInternalFileUploadCommand(tenant, app, TARGET, max, Duration.ofSeconds(60), "slot-1", "job:1");
    }
    private FinalizeInternalArtifactCommand finalizeCommand(Long tenant, Long app, long size) {
        return new FinalizeInternalArtifactCommand(tenant, app, "file-1", "application/pdf", size, SHA);
    }
}
