package io.saasforge.file.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileOwnedMetadataBindingTest {
    private final FileRepository repository = mock(FileRepository.class);
    private final ObjectStoragePort storage = mock(ObjectStoragePort.class);
    private final io.saasforge.file.port.FileMutationGuard guard = mock(io.saasforge.file.port.FileMutationGuard.class);
    private final Instant now = Instant.parse("2026-10-05T00:00:00Z");
    private final SecurityContext original = new SecurityContext(new TenantContext(2L, "entry", "ORGANIZATION", "Entry", 1L),
            new AppContext(3L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 7L, "Publisher", "INTERNAL"),
            Set.of(), Set.of(), List.of(), "qualified-file-binding");
    private final FileApplicationService files = new FileApplicationService(repository, storage, () -> 10L, () -> "UNUSED",
            Clock.fixed(now, ZoneOffset.UTC), new FileProperties(), List.of(guard));
    private final ExpectedFileBinding privateInput = new ExpectedFileBinding("metadata_attachment", "99", "MATERIALIZED");
    private final FileAsset asset = FileAsset.availableDirect(8L, 1L, "FILE", "guide.pdf", "application/pdf", "pdf", 4L, "a".repeat(64),
            "MINIO", "private", "private-object", "private-transfer", FileSensitivityLevel.RESTRICTED, FileActorType.SYSTEM, null, now);
    private final FileBinding inputBinding = new FileBinding(9L, 1L, 3L, 8L, privateInput.bizType(), privateInput.bizId(), privateInput.bizRole(),
            FileVisibility.INTERNAL, 0, FileActorType.SYSTEM, null, now, null, "transfer:99", null, null, null);

    @Test
    void addsTheExactNativeRoleInPublicationTransactionAndPreservesPhysicalAndEntryIdentityWithoutStorageIo() {
        var bindings = new ArrayList<FileBinding>(List.of(inputBinding));
        when(repository.findAssetByIdForUpdate(1L, 8L)).thenReturn(Optional.of(asset));
        when(repository.findBindingsByFileId(1L, 3L, 8L)).thenAnswer(call -> List.copyOf(bindings));
        when(repository.findBindingByIdForUpdate(1L, 3L, 9L)).thenReturn(Optional.of(inputBinding));
        doAnswer(call -> { bindings.add(call.getArgument(0)); return null; }).when(repository).saveBinding(any());
        var command = command("a".repeat(64));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var bound = files.bindOwnedMetadataFile(command);
            assertThat(bound.tenantId()).isEqualTo(1L); assertThat(bound.sourceAppId()).isEqualTo(3L);
            assertThat(bound.bizId()).isEqualTo("77"); assertThat(bound.bizRole()).isEqualTo("email_attachment");
            assertThat(bound.boundByType()).isEqualTo(FileActorType.SYS_USER); assertThat(bound.boundById()).isEqualTo(7L);
            assertThat(files.bindOwnedMetadataFile(command)).isEqualTo(bound);
            verify(repository).saveBinding(bound);
            verifyNoInteractions(storage);
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    @Test
    void rejectsMissingOuterTransactionAlteredDescriptorAndMissingPrivateBindingBeforeCreatingAnyRole() {
        assertThatThrownBy(() -> files.bindOwnedMetadataFile(command("a".repeat(64)))).isInstanceOf(FileValidationException.class);
        when(repository.findAssetByIdForUpdate(1L, 8L)).thenReturn(Optional.of(asset));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> files.bindOwnedMetadataFile(command("b".repeat(64)))).isInstanceOf(FileValidationException.class);
            when(repository.findBindingsByFileId(1L, 3L, 8L)).thenReturn(List.of());
            assertThatThrownBy(() -> files.bindOwnedMetadataFile(command("a".repeat(64)))).isInstanceOf(FileAccessDeniedException.class);
            verify(repository, never()).saveBinding(any()); verifyNoInteractions(storage);
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    @Test
    void refusesReadOnlyTransactionsAndRevokedMaterialBindingWithoutNativeWrites() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
            assertThatThrownBy(() -> files.bindOwnedMetadataFile(command("a".repeat(64)))).isInstanceOf(FileValidationException.class);
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            when(repository.findAssetByIdForUpdate(1L, 8L)).thenReturn(Optional.of(asset));
            when(repository.findBindingsByFileId(1L, 3L, 8L)).thenReturn(List.of(inputBinding));
            when(repository.findBindingByIdForUpdate(1L, 3L, 9L)).thenReturn(Optional.of(inputBinding.unbind(FileActorType.SYS_USER, 7L, null, now)));
            assertThatThrownBy(() -> files.bindOwnedMetadataFile(command("a".repeat(64)))).isInstanceOf(FileAccessDeniedException.class);
            verify(repository, never()).saveBinding(any()); verifyNoInteractions(storage);
        } finally {
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void publicRoleUnbindingCannotBypassTheOwningModulePolicy() {
        var ownedAsset = FileAsset.availableDirect(8L, 2L, "FILE", "guide.pdf", "application/pdf", "pdf", 4L, "a".repeat(64),
                "MINIO", "private", "private-object", "private-transfer", FileSensitivityLevel.INTERNAL, FileActorType.SYS_USER, 7L, now);
        var protectedBinding = new FileBinding(9L, 2L, 3L, 8L, "message_template", "20", "email_attachment", FileVisibility.INTERNAL, 0,
                FileActorType.SYS_USER, 7L, now, null, null, null, null, null);
        when(repository.findActiveBindingsByBizRef(2L, 3L, "message_template", "20")).thenReturn(List.of(protectedBinding));
        when(repository.findAssetByIdForUpdate(2L, 8L)).thenReturn(Optional.of(ownedAsset));
        when(repository.findAssetById(2L, 8L)).thenReturn(Optional.of(ownedAsset));
        when(repository.findBindingByIdForUpdate(2L, 3L, 9L)).thenReturn(Optional.of(protectedBinding));
        org.mockito.Mockito.doCallRealMethod().when(guard).requireUnbind(any(),any());
        org.mockito.Mockito.doThrow(new FileAccessDeniedException("Published template is immutable")).when(guard).requireMutable(any(), any(), any());
        assertThatThrownBy(() -> files.unbindActiveRole(original, "message_template", "20", "email_attachment"))
                .isInstanceOf(FileAccessDeniedException.class);
        verify(repository, never()).saveBinding(any()); verifyNoInteractions(storage);
    }

    private BindOwnedMetadataFileCommand command(String checksum) {
        return new BindOwnedMetadataFileCommand(original, new NativeMetadataOwner(MetadataScope.APP, 3L, null),
                new NativeInstallationReference(11L, 1, "e".repeat(64)), "message_template", 20L, 77L, "email_attachment",
                1L, 8L, "FILE", "guide.pdf", "application/pdf", 4L, checksum, privateInput);
    }
}
