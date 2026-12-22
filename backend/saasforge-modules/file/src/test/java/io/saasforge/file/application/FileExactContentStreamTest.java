package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileExactContentStreamTest {
    private final FileRepository repository = mock(FileRepository.class);
    private final ObjectStoragePort storage = mock(ObjectStoragePort.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-03T00:00:00Z"), ZoneOffset.UTC);
    private final SecurityContext context = new SecurityContext(new TenantContext(2L, "target", "ORGANIZATION", "Target", 0),
            new AppContext(3L, "saasforge", "SaaSForge", 0), new SecurityActor(PrincipalType.SYS_USER, 7L, "User", "ADMIN"),
            Set.of(), Set.of(), List.of(), "stream");
    private final byte[] bytes = new byte[] {1, 2, 3, 4};

    @Test
    void exactOwnerRoleAndOriginalCallerAreAuthorizedBeforeAndAfterStreaming() throws Exception {
        var service = service(bytes);
        var command = command(1L, "SOURCE");
        assertThat(service.describeOwnedContentAccess(command).fileId()).isEqualTo(8L);
        try (var stream = service.openOwnedContentForAccessBounded(command, 128 * 1024 * 1024)) {
            assertThat(stream.readAllBytes()).containsExactly(bytes);
        }
        verify(storage).openObjectBounded("object", 4);
        verify(storage, never()).getObject(any());
    }

    @Test
    void wrongRoleOwnedMetadataOptInAndRevocationFailWithoutAcceptingBytes() throws Exception {
        var service = service(bytes);
        assertThatThrownBy(() -> service.describeOwnedContentAccess(command(1L, "WRONG")))
                .isInstanceOf(FileAccessDeniedException.class);
        try (var stream = service.openOwnedContentForAccessBounded(command(1L, "SOURCE"), 4)) {
            when(repository.findBindingsByFileId(1L, 3L, 8L)).thenReturn(List.of());
            assertThatThrownBy(stream::readAllBytes).isInstanceOf(FileAccessDeniedException.class);
        }
    }

    @Test
    void truncationTrailingBytesChecksumMismatchAndOuterTransactionAreRejected() throws Exception {
        for (byte[] invalid : List.of(new byte[] {1, 2}, new byte[] {1, 2, 3, 4, 5}, new byte[] {4, 3, 2, 1})) {
            var service = service(invalid);
            try (var stream = service.openOwnedContentForAccessBounded(command(1L, "SOURCE"), 4)) {
                assertThatThrownBy(stream::readAllBytes).isInstanceOf(FileValidationException.class);
            }
        }
        var service = service(bytes);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.openOwnedContentForAccessBounded(command(1L, "SOURCE"), 4))
                    .isInstanceOf(FileValidationException.class).hasMessageContaining("outside transaction");
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    @Test
    void publicationLocksExactOwnedAssetAndBindingWithOriginalPermissionsAndNoStorageIo() throws Exception {
        var service = service(bytes);
        var asset = repository.findAssetByCode(1L, "FILE").orElseThrow();
        var binding = repository.findBindingsByFileId(1L, 3L, 8L).getFirst();
        when(repository.findOwnedMetadataBindings(3L, "FILE", "template", "20", "SOURCE")).thenReturn(List.of(binding));
        when(repository.findAssetByIdForUpdate(1L, 8L)).thenReturn(Optional.of(asset));
        when(repository.findBindingByIdForUpdate(1L, 3L, 9L)).thenReturn(Optional.of(binding));
        var command = command(1L, "SOURCE");
        assertThatThrownBy(() -> service.describeOwnedContentAccessForUpdate(command)).isInstanceOf(FileValidationException.class);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(service.describeOwnedContentAccessForUpdate(command).fileId()).isEqualTo(8L);
            when(repository.findBindingByIdForUpdate(1L, 3L, 9L)).thenReturn(Optional.empty());
            assertThatThrownBy(() -> service.describeOwnedContentAccessForUpdate(command)).isInstanceOf(FileAccessDeniedException.class);
            org.mockito.Mockito.verifyNoInteractions(storage);
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    @Test
    void localAdmissionDoesNotRequireAnOriginalStorageObligation() throws Exception {
        var storageOwner = org.mockito.Mockito.mock(FileStorageOwner.class);
        var service = service(bytes, storageOwner);
        var asset = repository.findAssetByCode(1L, "FILE").orElseThrow();
        var binding = repository.findBindingsByFileId(1L, 3L, 8L).getFirst();
        when(repository.findOwnedMetadataBindings(3L, "FILE", "template", "20", "SOURCE")).thenReturn(List.of(binding));
        when(repository.findAssetByIdForUpdate(1L, 8L)).thenReturn(Optional.of(asset));
        when(repository.findBindingByIdForUpdate(1L, 3L, 9L)).thenReturn(Optional.of(binding));
        org.mockito.Mockito.doThrow(new FileValidationException("Exact original storage obligation required"))
                .when(storageOwner).lockOwner(asset);

        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(service.lockOwnedContentMetadata(command(1L, "SOURCE")).fileId()).isEqualTo(8L);
            org.mockito.Mockito.verifyNoInteractions(storageOwner, storage);
            assertThatThrownBy(() -> service.describeOwnedContentAccessForUpdate(command(1L, "SOURCE")))
                    .isInstanceOf(FileValidationException.class).hasMessage("Exact original storage obligation required");
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    private ReadOwnedFileContentCommand command(Long owner, String role) {
        return new ReadOwnedFileContentCommand(context, owner, "FILE", FileAccessAction.PREVIEW,
                new ExpectedFileBinding("template", "20", role), Set.of("application/pdf"));
    }

    private FileApplicationService service(byte[] stored) throws Exception {
        return service(stored, null);
    }

    private FileApplicationService service(byte[] stored, FileStorageOwner owner) throws Exception {
        String checksum = HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        var asset = FileAsset.availableDirect(8L, 1L, "FILE", "test.pdf", "application/pdf", "pdf", 4L, checksum,
                "MINIO", "bucket", "object", "fixture", FileSensitivityLevel.INTERNAL, FileActorType.SYS_USER, 7L, clock.instant());
        when(repository.findAssetByCode(1L, "FILE")).thenReturn(Optional.of(asset));
        when(repository.findBindingsByFileId(1L, 3L, 8L)).thenReturn(List.of(new FileBinding(9L, 1L, 3L, 8L,
                "template", "20", "SOURCE", FileVisibility.INTERNAL, 0, FileActorType.SYS_USER, 7L,
                clock.instant(), null, null, null, null, null)));
        when(storage.openObjectBounded("object", 4)).thenReturn(new ByteArrayInputStream(stored));
        return new FileApplicationService(repository, storage, () -> 10L, () -> "NEW", clock,
                new FileProperties(), List.of(), owner);
    }
    private static io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort ownedFileAuthority() {
        var authority = org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
        org.mockito.Mockito.when(authority.requireAllowed(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> new io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), null, false));
        return authority;
    }

}
