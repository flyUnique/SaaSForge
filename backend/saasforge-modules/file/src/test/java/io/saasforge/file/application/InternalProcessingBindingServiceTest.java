package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InternalProcessingBindingServiceTest {

    private static final Long TENANT_ID = 101L;
    private static final Long FILE_ID = 201L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");
    private static final AppContext APP = new AppContext(2L, "app-two", "App Two", 1L);
    private static final ExpectedFileBinding SOURCE = new ExpectedFileBinding("CUSTOMER_DOCUMENT", "301", "PASSPORT");
    private static final ExpectedFileBinding TARGET = new ExpectedFileBinding("FILE_PARSE_REQUEST", "401", "INPUT");

    @Test
    void attachCreatesComplianceBindingForAvailableAssetWithExactSourceBinding() {
        FileRepository repository = mock(FileRepository.class);
        FileAsset asset = asset(FileAssetStatus.AVAILABLE);
        when(repository.findAssetByCode(TENANT_ID, "FILE-201")).thenReturn(Optional.of(asset));
        when(repository.findAssetByIdForUpdate(TENANT_ID, FILE_ID)).thenReturn(Optional.of(asset));
        when(repository.hasActiveBinding(TENANT_ID, APP.appId(), FILE_ID, SOURCE.bizType(), SOURCE.bizId(), SOURCE.bizRole()))
                .thenReturn(true);
        when(repository.findActiveBinding(TENANT_ID, APP.appId(), FILE_ID, TARGET.bizType(), TARGET.bizId(), TARGET.bizRole()))
                .thenReturn(Optional.empty());

        FileBinding attached = service(repository).attach(command());

        assertThat(attached).extracting(
                FileBinding::tenantId,
                FileBinding::fileId,
                FileBinding::bizType,
                FileBinding::bizId,
                FileBinding::bizRole,
                FileBinding::visibility,
                FileBinding::boundByType,
                FileBinding::boundById,
                FileBinding::boundAt
        ).containsExactly(TENANT_ID, FILE_ID, "FILE_PARSE_REQUEST", "401", "INPUT", FileVisibility.COMPLIANCE,
                FileActorType.SYSTEM, null, NOW);
        verify(repository).saveBinding(attached);
    }

    @Test
    void attachRejectsMissingOrWrongSourceRoleBeforeAddingProcessingBinding() {
        FileRepository repository = mock(FileRepository.class);
        FileAsset asset = asset(FileAssetStatus.AVAILABLE);
        when(repository.findAssetByCode(TENANT_ID, "FILE-201")).thenReturn(Optional.of(asset));
        when(repository.findAssetByIdForUpdate(TENANT_ID, FILE_ID)).thenReturn(Optional.of(asset));
        when(repository.hasActiveBinding(TENANT_ID, APP.appId(), FILE_ID, SOURCE.bizType(), SOURCE.bizId(), SOURCE.bizRole()))
                .thenReturn(false);

        assertThatThrownBy(() -> service(repository).attach(command()))
                .isInstanceOf(FileAccessDeniedException.class);

        verify(repository, never()).saveBinding(any());
    }

    @Test
    void attachTreatsCrossTenantAssetAsNotFound() {
        FileRepository repository = mock(FileRepository.class);
        when(repository.findAssetByCode(TENANT_ID, "FILE-201")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(repository).attach(command()))
                .isInstanceOf(FileNotFoundException.class);
    }

    @Test
    void attachRejectsBlockedAndDeletedAssets() {
        for (FileAssetStatus status : new FileAssetStatus[]{FileAssetStatus.BLOCKED, FileAssetStatus.DELETED}) {
            FileRepository repository = mock(FileRepository.class);
            FileAsset asset = asset(status);
            when(repository.findAssetByCode(TENANT_ID, "FILE-201")).thenReturn(Optional.of(asset));
            when(repository.findAssetByIdForUpdate(TENANT_ID, FILE_ID)).thenReturn(Optional.of(asset));

            assertThatThrownBy(() -> service(repository).attach(command()))
                    .isInstanceOf(FileValidationException.class);
        }
    }

    @Test
    void attachIsIdempotentWhenExactProcessingBindingAlreadyExists() {
        FileRepository repository = mock(FileRepository.class);
        FileBinding existing = targetBinding(null);
        FileAsset asset = asset(FileAssetStatus.AVAILABLE);
        when(repository.findAssetByCode(TENANT_ID, "FILE-201")).thenReturn(Optional.of(asset));
        when(repository.findAssetByIdForUpdate(TENANT_ID, FILE_ID)).thenReturn(Optional.of(asset));
        when(repository.hasActiveBinding(TENANT_ID, APP.appId(), FILE_ID, SOURCE.bizType(), SOURCE.bizId(), SOURCE.bizRole()))
                .thenReturn(true);
        when(repository.findActiveBinding(TENANT_ID, APP.appId(), FILE_ID, TARGET.bizType(), TARGET.bizId(), TARGET.bizRole()))
                .thenReturn(Optional.of(existing));

        assertThat(service(repository).attach(command())).isSameAs(existing);

        verify(repository, never()).saveBinding(any());
    }

    @Test
    void attachRejectsProcessingTargetOutsideFixedParseInputAllowlist() {
        FileRepository repository = mock(FileRepository.class);
        AttachExistingForProcessingCommand command = new AttachExistingForProcessingCommand(
                TENANT_ID, "FILE-201", SOURCE, new ExpectedFileBinding("FILE_PARSE_REQUEST", "401", "OCR_RAW"),
                "file-parse", APP, "FILE_PARSE_REQUEST:401:attach-input"
        );

        assertThatThrownBy(() -> service(repository).attach(command))
                .isInstanceOf(FileValidationException.class);
        verify(repository, never()).findAssetByIdForUpdate(any(), any());
    }

    @Test
    void detachUnbindsOnlyExactProcessingBindingAndLeavesAssetAndSourceActive() {
        FileRepository repository = mock(FileRepository.class);
        FileBinding source = sourceBinding();
        FileBinding target = targetBinding(null);
        FileAsset asset = asset(FileAssetStatus.AVAILABLE);
        when(repository.findAssetByCode(TENANT_ID, "FILE-201")).thenReturn(Optional.of(asset));
        when(repository.findAssetByIdForUpdate(TENANT_ID, FILE_ID)).thenReturn(Optional.of(asset));
        when(repository.findActiveBinding(TENANT_ID, APP.appId(), FILE_ID, TARGET.bizType(), TARGET.bizId(), TARGET.bizRole()))
                .thenReturn(Optional.of(target));

        when(repository.findBindingByIdForUpdate(TENANT_ID,APP.appId(),target.bindingId())).thenReturn(Optional.of(target));
        service(repository).detach(new DetachProcessingBindingCommand(TENANT_ID, "FILE-201", TARGET, "file-parse", APP, "test:processing-detach"));

        ArgumentCaptor<FileBinding> saved = ArgumentCaptor.forClass(FileBinding.class);
        verify(repository).saveBinding(saved.capture());
        assertThat(saved.getValue().bindingId()).isEqualTo(target.bindingId());
        assertThat(saved.getValue().unboundAt()).isEqualTo(NOW);
        assertThat(source.unboundAt()).isNull();
        assertThat(asset.status()).isEqualTo(FileAssetStatus.AVAILABLE);
        verify(repository, never()).saveAsset(any());
    }

    private static InternalProcessingBindingService service(FileRepository repository) {
        return new InternalProcessingBindingService(repository, () -> 701L, Clock.fixed(NOW, ZoneOffset.UTC), List.of());
    }

    private static AttachExistingForProcessingCommand command() {
        return new AttachExistingForProcessingCommand(
                TENANT_ID,
                "FILE-201",
                SOURCE,
                TARGET,
                "file-parse",
                APP,
                "FILE_PARSE_REQUEST:401:attach-input"
        );
    }

    private static FileBinding sourceBinding() {
        return binding(501L, SOURCE, FileVisibility.COMPLIANCE, null);
    }

    private static FileBinding targetBinding(Instant unboundAt) {
        return binding(601L, TARGET, FileVisibility.COMPLIANCE, unboundAt);
    }

    private static FileBinding binding(Long bindingId, ExpectedFileBinding expected, FileVisibility visibility, Instant unboundAt) {
        return new FileBinding(bindingId, TENANT_ID, APP.appId(), FILE_ID, expected.bizType(), expected.bizId(), expected.bizRole(), visibility, 0, FileActorType.SYSTEM, null, NOW, unboundAt, "test:binding:" + bindingId, unboundAt == null ? null : FileActorType.SYSTEM, null, unboundAt == null ? null : "test:unbind:" + bindingId);
    }

    private static FileAsset asset(FileAssetStatus status) {
        FileAsset available = FileAsset.availableDirect(FILE_ID, TENANT_ID, "FILE-201", "passport.png", "image/png", "png",
                512L, "a".repeat(64), "local", "test", "tenant/FILE-201.png", "idem-201",
                FileSensitivityLevel.RESTRICTED, FileActorType.CUSTOMER, 301L, NOW);
        return switch (status) {
            case DELETED -> available.delete(NOW);
            case AVAILABLE -> available;
            default -> new FileAsset(available.fileId(), available.tenantId(), available.fileCode(), available.originalFilename(),
                    available.contentType(), available.extension(), available.sizeBytes(), available.checksumSha256(),
                    available.storageProvider(), available.storageBucket(), available.objectKey(), available.objectVersion(),
                    available.uploadMode(), available.uploadExpiresAt(), null, available.idempotencyKey(), status, available.sensitivityLevel(), available.createdByType(), available.createdById(), available.createdAt(),
                    available.updatedAt(), available.deletedAt(), available.versionNo());
        };
    }
}
