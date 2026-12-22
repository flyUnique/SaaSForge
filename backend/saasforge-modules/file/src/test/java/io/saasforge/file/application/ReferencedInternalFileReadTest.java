package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileUploadMode;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReferencedInternalFileReadTest {
    private static final byte[] BYTES = {1, 2, 3, 4};
    private static final String SHA = "9f64a747e1b97f131fabb6b447296c9b6f0201e79fb3c5356e6c77e89b6a806a";
    private final FileRepository repository = mock(FileRepository.class);
    private final ObjectStoragePort storage = mock(ObjectStoragePort.class);

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void executionReadsExactPhysicalOwnerWithoutChangingRuntimeScope(long appId) throws Exception {
        setup(appId);
        var service = service();
        var command = command(appId);
        assertThat(service.describeReferencedInternalFile(command).fileCode()).isEqualTo("FILE_1");
        verifyNoInteractions(storage);
        when(storage.openObjectBounded("object", 4)).thenReturn(new ByteArrayInputStream(BYTES));
        var content = service.readReferencedInternalFile(command, 4);
        assertThat(content.bytes()).isEqualTo(BYTES);
    }

    @org.junit.jupiter.api.Test
    void bindingRemovalDuringReadRejectsTheContentBeforeReturningIt() {
        setup(1L);
        when(storage.openObjectBounded("object", 4)).thenAnswer(call -> {
            when(repository.findBindingsByFileId(11L, 1L, 101L))
                    .thenReturn(List.of());
            return new ByteArrayInputStream(BYTES);
        });
        assertThatThrownBy(() -> service().readReferencedInternalFile(command(1L), 4))
                .isInstanceOf(FileAccessDeniedException.class);
    }

    @Test
    void fileCodeCannotReadAnotherRuntimeTenantOrApp() {
        setup(1L);
        var own = command(1L);
        var otherTenant = new ReadReferencedInternalFileCommand(own.context(), 22L, own.reference(),
                own.expectedBinding(), own.purpose(), own.allowedContentTypes());
        assertThatThrownBy(() -> service().describeReferencedInternalFile(otherTenant)).isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> service().describeReferencedInternalFile(command(2L))).isInstanceOf(FileAccessDeniedException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void explicitPhysicalOwnerReadsSharedMetadataWithoutChangingRuntimeTenant() {
        setup(1L);
        var runtime = command(1L);
        var owned = new ReadOwnedInternalFileCommand(runtime.context(), 22L, 11L, "FILE_1", runtime.expectedBinding(), runtime.allowedContentTypes());
        assertThat(service().describeOwnedInternalFile(owned).fileCode()).isEqualTo("FILE_1");
        when(storage.openObjectBounded("object", 4)).thenReturn(new ByteArrayInputStream(BYTES));
        assertThat(service().readOwnedInternalFile(owned, 4).bytes()).isEqualTo(BYTES);
        assertThat(owned.runtimeTenantId()).isEqualTo(22L);
        assertThatThrownBy(() -> service().describeOwnedInternalFile(new ReadOwnedInternalFileCommand(runtime.context(), 22L, 12L,
                "FILE_1", runtime.expectedBinding(), runtime.allowedContentTypes()))).isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> service().describeOwnedInternalFile(new ReadOwnedInternalFileCommand(command(2L).context(), 22L, 11L,
                "FILE_1", runtime.expectedBinding(), runtime.allowedContentTypes()))).isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> service().readOwnedInternalFile(owned, 3)).isInstanceOf(FileValidationException.class);
    }

    private void setup(long appId) {
        var now = Instant.parse("2026-10-05T00:00:00Z");
        var asset = new FileAsset(101L, 11L, "FILE_1", "a.pdf", "application/pdf", "pdf", 4L, SHA,
                "TEST", "bucket", "object", null, FileUploadMode.DIRECT, null, null, "upload", FileAssetStatus.AVAILABLE,
                FileSensitivityLevel.INTERNAL, FileActorType.SYS_USER, 1001L, now, now, null, 0L);
        var binding = new FileBinding(102L, 11L, appId, 101L, "message_template", "2001", "email_attachment",
                FileVisibility.INTERNAL, 0, FileActorType.SYS_USER, 1001L, now, null, null, null, null, null);
        when(repository.findBindingsByFileId(11L, appId, 101L))
                .thenReturn(List.of(binding));
        when(repository.findAssetById(11L, 101L)).thenReturn(Optional.of(asset));
        when(repository.findAssetByCode(11L, "FILE_1")).thenReturn(Optional.of(asset));
    }

    private ReadReferencedInternalFileCommand command(long appId) {
        return new ReadReferencedInternalFileCommand(new InternalFileExecutionContext(new AppContext(appId, "app", "App", 0L),
                "notification.delivery.3001"), 11L, InternalFileReference.fileCode("FILE_1"),
                new ExpectedFileBinding("message_template", "2001", "email_attachment"), "notification_email_attachment",
                Set.of("application/pdf"));
    }

    private FileApplicationService service() {
        return new FileApplicationService(repository, storage, () -> 1L, () -> "unused", Clock.systemUTC(), new FileProperties(), List.of());
    }
}
