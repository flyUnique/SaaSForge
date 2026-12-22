package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileProcessingSourceBindingTest {
    private static final Instant NOW = Instant.parse("2026-10-22T00:00:00Z");
    private static final Set<String> CONTENT_TYPES = Set.of("image/png");
    private final FileRepository repository = mock(FileRepository.class);
    private final ObjectStoragePort storage = mock(ObjectStoragePort.class);
    private final FileAsset asset = FileAsset.availableDirect(8L, 10L, "FILE", "input.png", "image/png", "png", 4L,
            "a".repeat(64), "MINIO", "private", "private-object", "upload-key", FileSensitivityLevel.INTERNAL,
            FileActorType.SYS_USER, 7001L, NOW);
    private final AtomicReference<FileBinding> binding = new AtomicReference<>(binding(9L));
    private final SecurityContext caller = context(1L, 7001L, Set.of());
    private final FileApplicationService files = new FileApplicationService(repository, storage, () -> 100L, () -> "UNUSED",
            Clock.fixed(NOW, ZoneOffset.UTC), new FileProperties(), List.of());

    @BeforeEach
    void setup() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        when(repository.findAssetByCode(10L, "FILE")).thenReturn(Optional.of(asset));
        when(repository.findAssetByIdForUpdate(10L, 8L)).thenReturn(Optional.of(asset));
        when(repository.findBindingsByFileId(10L, 1L, 8L)).thenAnswer(call -> List.of(binding.get()));
        when(repository.findBindingByIdForUpdate(10L, 1L, 9L)).thenAnswer(call ->
                binding.get().bindingId().equals(9L) ? Optional.of(binding.get()) : Optional.empty());
        when(repository.findBindingsByIds(eq(10L), eq(1L), any())).thenAnswer(call ->
                ((Set<Long>) call.getArgument(2)).contains(binding.get().bindingId()) ? List.of(binding.get()) : List.of());
    }

    @AfterEach
    void cleanup() { TransactionSynchronizationManager.setActualTransactionActive(false); }

    @Test
    void resolvesExactSourceAndLocksWithoutCreatingBindingsOrStorageIo() {
        var source = files.describeProcessingSource(caller, "FILE", CONTENT_TYPES);
        assertThat(source.bindingId()).isEqualTo(9L);
        assertThat(source.binding()).isEqualTo(new ExpectedFileBinding("SOURCE", "owner-7001", "INPUT"));
        assertThat(source.descriptor().fileCode()).isEqualTo("FILE");
        var order = inOrder(repository);
        order.verify(repository).findAssetByCode(10L, "FILE");
        order.verify(repository).findAssetByIdForUpdate(10L, 8L);
        order.verify(repository).findBindingsByFileId(10L, 1L, 8L);
        order.verify(repository).findBindingByIdForUpdate(10L, 1L, 9L);
        verify(repository, never()).saveBinding(any());
        verifyNoInteractions(storage);
    }

    @Test
    void rejectsOtherAppAndAllowsAnotherUserWithoutFilePermissions() {
        assertThatThrownBy(() -> files.describeProcessingSource(context(2L,7001L,Set.of()), "FILE",CONTENT_TYPES)).isInstanceOf(FileAccessDeniedException.class);
        assertThat(files.describeProcessingSource(context(1L,7002L,Set.of()), "FILE",CONTENT_TYPES).bindingId()).isEqualTo(9L);
        verifyNoInteractions(storage);
    }

    @Test
    void requiresTransactionAndAllowedContentType() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
        assertThatThrownBy(() -> files.describeProcessingSource(caller, "FILE", CONTENT_TYPES))
                .isInstanceOf(FileValidationException.class);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThatThrownBy(() -> files.describeProcessingSource(caller, "FILE", Set.of("application/pdf")))
                .isInstanceOf(FileValidationException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void revokedOriginalBindingCannotReplaceDuplicateOrWorker() {
        var source = files.describeProcessingSource(caller, "FILE", CONTENT_TYPES);
        binding.set(binding.get().unbind(FileActorType.SYS_USER, 7001L, null, NOW.plusSeconds(1)));
        assertThatThrownBy(() -> files.describeProcessingSource(caller, "FILE", CONTENT_TYPES, source.bindingId()))
                .isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> files.createInternalProcessingUrl(command(source), execution(1L), source.bindingId()))
                .isInstanceOf(FileAccessDeniedException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void replacementWithSameCoordinatesCannotReplaceOriginalTask() {
        var source = files.describeProcessingSource(caller, "FILE", CONTENT_TYPES);
        binding.set(binding(10L));
        assertThatThrownBy(() -> files.createInternalProcessingUrl(command(source), execution(1L), source.bindingId()))
                .isInstanceOf(FileAccessDeniedException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void workerUsesExactAppBindingAndFileBeforeGeneratingUrl() {
        var source = files.describeProcessingSource(caller, "FILE", CONTENT_TYPES);
        when(storage.createPresignedAccess(any())).thenReturn(new PresignedAccessResponse(URI.create("https://files.test/input"), "GET", java.util.Map.of(), NOW.plusSeconds(60)));
        assertThat(files.createInternalProcessingUrl(command(source), execution(1L), source.bindingId()).url())
                .isEqualTo(URI.create("https://files.test/input"));
        assertThatThrownBy(() -> files.createInternalProcessingUrl(command(source), execution(2L), source.bindingId()))
                .isInstanceOf(FileAccessDeniedException.class);
        var wrong = new CreateInternalFileProcessingUrlCommand(10L, "FILE", "ocr", CONTENT_TYPES,
                new ExpectedFileBinding("SOURCE", "another-object", "INPUT"));
        assertThatThrownBy(() -> files.createInternalProcessingUrl(wrong, execution(1L), source.bindingId()))
                .isInstanceOf(FileAccessDeniedException.class);
        verify(storage).createPresignedAccess(any());
    }

    @Test void sourceUrlCannotOutliveTheAbsoluteOriginalExecutionDeadline() {
        var source=files.describeProcessingSource(caller,"FILE",CONTENT_TYPES);var cutoff=NOW.plusSeconds(5);
        when(storage.createPresignedAccess(any())).thenAnswer(call->{
            var request=call.getArgument(0,io.saasforge.file.port.PresignedAccessRequest.class);
            assertThat(request.expiresAt()).isEqualTo(cutoff);
            return new PresignedAccessResponse(URI.create("https://files.test/input"),"GET",java.util.Map.of(),request.expiresAt());
        });
        var command=new CreateInternalFileProcessingUrlCommand(10L,"FILE","tool",CONTENT_TYPES,source.binding(),cutoff);
        assertThat(files.createInternalProcessingUrl(command,execution(1L),source.bindingId()).expiresAt()).isEqualTo(cutoff);
    }

    private static FileBinding binding(Long id) {
        return new FileBinding(id, 10L, 1L, 8L, "SOURCE", "owner-7001", "INPUT", FileVisibility.INTERNAL,
                0, FileActorType.SYS_USER, 7001L, NOW, null, null, null, null, null);
    }

    private static SecurityContext context(Long appId, Long ownerId, Set<String> permissions) {
        return new SecurityContext(new TenantContext(10L, "tenant", "INTERNAL", "Tenant", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L), new SecurityActor(PrincipalType.SYS_USER, ownerId, "User", "INTERNAL"),
                Set.of(), permissions, List.of(), "trace");
    }

    private static CreateInternalFileProcessingUrlCommand command(FileProcessingSource source) {
        return new CreateInternalFileProcessingUrlCommand(10L, "FILE", "ocr", CONTENT_TYPES, source.binding());
    }

    private static InternalFileExecutionContext execution(Long appId) {
        return new InternalFileExecutionContext(new AppContext(appId, "app-" + appId, "App", 0L), "ocr:100");
    }
}
