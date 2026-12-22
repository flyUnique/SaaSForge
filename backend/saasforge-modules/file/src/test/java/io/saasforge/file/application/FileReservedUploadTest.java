package io.saasforge.file.application;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileReservedUploadTest {
    private final FileRepository repository = mock(FileRepository.class);
    private final ObjectStoragePort storage = mock(ObjectStoragePort.class);
    private final HashMap<String, FileAsset> assets = new HashMap<>();
    private final HashMap<String, FileBinding> bindings = new HashMap<>();
    private boolean replacementAllowed = true;
    private final byte[] bytes = new byte[] {1, 2, 3, 4};
    private final ExpectedFileBinding binding = new ExpectedFileBinding("transfer", "20", "CONTENT");
    private final SecurityContext context = context("metadata-attachment:20");

    @AfterEach
    void resetTransaction() { TransactionSynchronizationManager.setActualTransactionActive(false); }

    @Test
    void reservedIdentityCannotDowngradeOwnerApiTransport() {
        var service = service();
        var input = command();
        var privateInput = new ReserveFileUploadCommand(input.context(), input.filename(), input.contentType(), input.sizeBytes(),
                input.checksumSha256(), input.purpose(), input.binding(), FileVisibility.OWNER_API, input.sensitivity(), input.idempotencyKey());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var asset = service.reserveInternalDirectUpload(privateInput);
        assertThat(bindings.get(asset.fileCode()).visibility()).isEqualTo(FileVisibility.OWNER_API);
        assertThatThrownBy(() -> service.reserveInternalDirectUpload(input))
                .isInstanceOf(FileValidationException.class).hasMessageContaining("identity conflict");
    }

    @Test
    void reservesNativeIdentityInTransactionWritesOutsideThenCompletesWithoutStorageIo() {
        var service = service();
        assertThatThrownBy(() -> service.reserveInternalDirectUpload(command())).hasMessageContaining("transaction");
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var reserved = service.reserveInternalDirectUpload(command());
        assertThat(reserved.status()).isEqualTo(FileAssetStatus.PENDING_UPLOAD);
        assertThat(reserved.createdByType()).isEqualTo(FileActorType.SYSTEM);
        assertThat(reserved.createdById()).isNull();
        assertThat(bindings.get(reserved.fileCode()).boundExecutionReference()).isEqualTo(context.executionReference());
        assertThat(service.reserveInternalDirectUpload(command()).fileId()).isEqualTo(reserved.fileId());
        verify(storage, never()).putObject(any());
        assertThatThrownBy(() -> service.writeReservedInternalUpload(context, reserved.fileCode(), binding, bytes))
                .hasMessageContaining("outside transaction");
        TransactionSynchronizationManager.setActualTransactionActive(false);
        service.writeReservedInternalUpload(context, reserved.fileCode(), binding, bytes);
        verify(storage).putObject(org.mockito.ArgumentMatchers.argThat(request -> request.objectKey().equals(reserved.objectKey())
                && request.checksumSha256().equals(Sha256Digests.bytes(bytes))));
        verify(repository, never()).lockActiveRole(anyLong(), anyLong(), anyString(), anyString(), anyString());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThat(service.completeReservedInternalUpload(context, reserved.fileCode(), binding).isAvailable()).isTrue();
        verify(storage, never()).getObjectMetadata(any());
    }

    @Test
    void explicitSystemExecutionUploadsWithoutUserPermissions() {
        var nativeExecutor=SecurityContext.systemExecution(context.tenantContext(),context.appContext(),"trace",context.executionReference());
        assertThat(nativeExecutor.permissionCodes()).isEmpty();var service=service();var input=command();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var reserved=service.reserveInternalDirectUpload(new ReserveFileUploadCommand(nativeExecutor,input.filename(),input.contentType(),input.sizeBytes(),input.checksumSha256(),
                input.purpose(),input.binding(),input.visibility(),input.sensitivity(),input.idempotencyKey()));
        TransactionSynchronizationManager.setActualTransactionActive(false);
        service.writeReservedInternalUpload(nativeExecutor,reserved.fileCode(),binding,bytes);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThat(service.completeReservedInternalUpload(nativeExecutor,reserved.fileCode(),binding).isAvailable()).isTrue();
    }

    @Test
    void anotherSystemExecutionCannotWriteOrDiscardAndInvalidBytesNeverReachStorage() {
        var service = service();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var reserved = service.reserveInternalDirectUpload(command());
        TransactionSynchronizationManager.setActualTransactionActive(false);
        assertThatThrownBy(() -> service.writeReservedInternalUpload(context("other-execution"), reserved.fileCode(), binding, bytes))
                .isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> service.writeReservedInternalUpload(context, reserved.fileCode(), binding, new byte[] {4, 3, 2, 1}))
                .isInstanceOf(FileValidationException.class);
        verify(storage, never()).putObject(any());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThatThrownBy(() -> service.discardOwnUpload(new DiscardFileUploadCommand(context("other-execution"),
                reserved.fileCode(), "transfer", "20"))).isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> service.discardOwnUpload(new DiscardFileUploadCommand(context,
                reserved.fileCode(), "transfer", "20"))).isInstanceOf(FileAccessDeniedException.class).hasMessageContaining("exclusively");
    }

    @Test
    void completionReplacesOnlyItsAuthorizedRoleAndRetainsOtherRoles() {
        var service = service();
        seedExisting("OLD", 401L, "CONTENT");
        seedExisting("SIGNED", 402L, "SIGNED");
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var reserved = service.reserveInternalDirectUpload(command());
        var completed = service.completeReservedInternalUploadReplacingActiveRole(context, reserved.fileCode(), binding);
        assertThat(completed.isAvailable()).isTrue();
        assertThat(bindings.get("OLD").unboundAt()).isNotNull();
        assertThat(bindings.get("OLD").unboundByType()).isEqualTo(FileActorType.SYSTEM);
        assertThat(bindings.get("OLD").unboundById()).isNull();
        assertThat(bindings.get("OLD").unboundExecutionReference()).isEqualTo(context.executionReference());
        assertThat(bindings.get("SIGNED").unboundAt()).isNull();
        assertThat(bindings.get(reserved.fileCode()).unboundAt()).isNull();
        verify(storage, never()).putObject(any());
    }

    @Test
    void deniedReplacementLeavesPendingIdentityAndAllOldBindingsUntouched() {
        var service = service();
        seedExisting("OLD", 401L, "CONTENT");
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var reserved = service.reserveInternalDirectUpload(command());
        replacementAllowed = false;
        assertThatThrownBy(() -> service.completeReservedInternalUploadReplacingActiveRole(context, reserved.fileCode(), binding))
                .isInstanceOf(FileAccessDeniedException.class);
        assertThat(assets.get(reserved.fileCode()).status()).isEqualTo(FileAssetStatus.PENDING_UPLOAD);
        assertThat(bindings.get("OLD").unboundAt()).isNull();
    }

    @Test
    void completionPreservesAnotherExecutionsPendingRoleBinding() {
        var service = service();
        seedPending("OTHER_PENDING", 403L);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var reserved = service.reserveInternalDirectUpload(command());
        assertThat(service.completeReservedInternalUploadReplacingActiveRole(context, reserved.fileCode(), binding).isAvailable()).isTrue();
        assertThat(assets.get("OTHER_PENDING").status()).isEqualTo(FileAssetStatus.PENDING_UPLOAD);
        assertThat(bindings.get("OTHER_PENDING").unboundAt()).isNull();
    }

    @Test
    void availableCompletionRetryDoesNotReplaceANewerPendingOutput() {
        var service = service();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var reserved = service.reserveInternalDirectUpload(command());
        var completed = service.completeReservedInternalUploadReplacingActiveRole(context, reserved.fileCode(), binding);
        seedPending("NEXT_PENDING", 404L);
        clearInvocations(repository);
        assertThat(service.completeReservedInternalUploadReplacingActiveRole(context, reserved.fileCode(), binding)).isEqualTo(completed);
        assertThat(bindings.get("NEXT_PENDING").unboundAt()).isNull();
        assertThat(bindings.get(reserved.fileCode()).unboundAt()).isNull();
        verify(repository, never()).findActiveBindingsByBizRef(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void completionLocksTheExactRoleBeforeTakingItsAssetLock() {
        var service = service();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var reserved = service.reserveInternalDirectUpload(command());
        clearInvocations(repository);
        service.completeReservedInternalUploadReplacingActiveRole(context, reserved.fileCode(), binding);
        var order = inOrder(repository);
        order.verify(repository).lockActiveRole(context.tenantId(), context.appId(), binding.bizType(), binding.bizId(), binding.bizRole());
        order.verify(repository).findAssetByCode(context.tenantId(), reserved.fileCode());
        order.verify(repository).findAssetByIdForUpdate(context.tenantId(), reserved.fileId());
    }

    private void seedPending(String code, Long id) {
        var now = java.time.Instant.parse("2026-10-08T01:00:00Z");
        assets.put(code, FileAsset.pendingDirect(id, context.tenantId(), code, code + ".pdf", "application/pdf", "pdf", 4L,
                Sha256Digests.bytes(bytes), "memory", "bucket", code, code, FileSensitivityLevel.RESTRICTED, FileActorType.SYSTEM, null, now));
        bindings.put(code, new FileBinding(id + 1000L, context.tenantId(), context.appId(), id, "transfer", "20", "CONTENT",
                FileVisibility.INTERNAL, 0, FileActorType.SYSTEM, null, now, null, "another-job", null, null, null));
    }

    private void seedExisting(String code, Long id, String role) {
        var now = java.time.Instant.parse("2026-10-08T01:00:00Z");
        assets.put(code, FileAsset.availableDirect(id, context.tenantId(), code, code + ".pdf", "application/pdf", "pdf", 4L,
                Sha256Digests.bytes(bytes), "memory", "bucket", code, code, FileSensitivityLevel.RESTRICTED, FileActorType.SYSTEM, null, now));
        bindings.put(code, new FileBinding(id + 1000L, context.tenantId(), context.appId(), id, "transfer", "20", role,
                FileVisibility.INTERNAL, 0, FileActorType.SYSTEM, null, now, null, "earlier-job", null, null, null));
    }

    private ReserveFileUploadCommand command() {
        return new ReserveFileUploadCommand(context, "test.pdf", "application/pdf", 4L, Sha256Digests.bytes(bytes),
                "METADATA_ATTACHMENT", binding, FileVisibility.INTERNAL, FileSensitivityLevel.RESTRICTED, "transfer:20");
    }
    private FileApplicationService service() {

        doAnswer(call -> { var asset = (FileAsset) call.getArgument(0); assets.put(asset.fileCode(), asset); return null; }).when(repository).saveAsset(any());
        doAnswer(call -> { var saved = (FileBinding) call.getArgument(0); var asset = assets.values().stream().filter(a -> a.fileId().equals(saved.fileId())).findFirst().orElseThrow();
            bindings.put(asset.fileCode(), saved); return null; }).when(repository).saveBinding(any());
        when(repository.findAssetByCode(anyLong(), anyString())).thenAnswer(call -> Optional.ofNullable(assets.get(call.getArgument(1))));
        when(repository.findBindingByIdForUpdate(anyLong(),anyLong(),anyLong())).thenAnswer(call -> bindings.values().stream().filter(b -> b.bindingId().equals(call.getArgument(2))).findFirst());
        when(repository.findAssetByIdForUpdate(anyLong(), anyLong())).thenAnswer(call -> assets.values().stream().filter(a -> a.fileId().equals(call.getArgument(1))).findFirst());
        when(repository.findAssetByIdempotencyKey(anyLong(), any(), org.mockito.ArgumentMatchers.isNull(), anyString()))
                .thenAnswer(call -> assets.values().stream().filter(a -> a.idempotencyKey().equals(call.getArgument(3))).findFirst());
        when(repository.findAssetById(anyLong(), anyLong())).thenAnswer(call -> assets.values().stream().filter(a -> a.fileId().equals(call.getArgument(1))).findFirst());
        when(repository.findActiveBindingsByBizRef(anyLong(), anyLong(), anyString(), anyString())).thenAnswer(call -> bindings.values().stream().filter(b -> b.unboundAt() == null && b.bizType().equals(call.getArgument(2)) && b.bizId().equals(call.getArgument(3))).toList());
        when(repository.findBindingsByFileId(anyLong(), anyLong(), anyLong())).thenAnswer(call -> bindings.values().stream().filter(b -> b.fileId().equals(call.getArgument(2))).toList());
        when(repository.findUploadForDiscard(anyLong(), anyString())).thenAnswer(call -> Optional.ofNullable(assets.get(call.getArgument(1))));
        when(repository.findUploadBindingForDiscard(anyLong(), anyLong(), anyLong(), anyString(), anyString()))
                .thenAnswer(call -> bindings.values().stream().filter(b -> b.fileId().equals(call.getArgument(2))).findFirst());
        var ids = new AtomicLong(100);
        return new FileApplicationService(repository, storage, ids::incrementAndGet, () -> "FILE", Clock.systemUTC(),
                new FileProperties(), List.of((asset, bound, action) -> { if (action == FileAccessAction.REPLACE && !replacementAllowed) throw new FileAccessDeniedException("Published reference prevents replacement"); }));
    }
    private static SecurityContext context(String execution) {
        return new SecurityContext(new TenantContext(2L, "target", "ORGANIZATION", "Target", 0), new AppContext(3L, "saasforge", "SaaSForge", 0),
                Set.of(2L), SecurityActor.system(), Set.of(), Set.of(), List.of(), null, Set.of(), Set.of(),
                "transfer", AuthenticationMethod.SYSTEM_EXECUTION, null, execution);
    }
}
