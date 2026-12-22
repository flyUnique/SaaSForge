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
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileOwnerApiVisibilityTest {
    private final FileRepository repository = mock(FileRepository.class);
    private final ObjectStoragePort storage = mock(ObjectStoragePort.class);
    private final Instant now = Instant.parse("2026-11-06T00:00:00Z");
    private final SecurityContext actor = new SecurityContext(new TenantContext(2L, "tenant", "ORGANIZATION", "Tenant", 0),
            new AppContext(3L, "app-a", "App A", 0), new SecurityActor(PrincipalType.SYS_USER, 7L, "User", "ADMIN"),
            Set.of(), Set.of(), List.of(), "owner-api-test");

    @Test
    void registeredOwnerApiVisibilityIsAnExplicitTransportBoundary() {
        assertThat(Arrays.stream(FileVisibility.values()).map(Enum::name)).contains("OWNER_API");
    }

    @Test
    void genericFileLookupAndListingDoNotExposeOwnerApiAssets() {
        var service = service();
        assertThatThrownBy(() -> service.getByCode(actor, "PRIVATE")).isInstanceOf(FileAccessDeniedException.class);
        assertThat(service.listByBizRef(actor, "OWNER", "20")).isEmpty();
        assertThat(service.listByBizRefAndRole(actor, "OWNER", "20", "INPUT")).isEmpty();
        verifyNoInteractions(storage);
    }

    @Test
    void genericDownloadAndPresignedAccessCannotBypassTheOwningApi() {
        var service = service();
        assertThatThrownBy(() -> service.describeContentAccess(new ReadFileContentForAccessCommand(actor,
                "PRIVATE", FileAccessAction.DOWNLOAD, "OWNER", "20", Set.of("application/json"))))
                .isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> service.createAccessUrl(new CreateFileAccessUrlCommand(actor,
                "PRIVATE", FileAccessAction.DOWNLOAD, "OWNER", "20")))
                .isInstanceOf(FileAccessDeniedException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void owningServiceCanDescribeExactBoundContentAfterItsOwnAuthorization() {
        var service = service();
        assertThat(service.describeOwnedContentAccess(new ReadOwnedFileContentCommand(actor, 2L, "PRIVATE",
                FileAccessAction.DOWNLOAD, new ExpectedFileBinding("OWNER", "20", "INPUT"), Set.of("application/json")))
                .fileId()).isEqualTo(8L);
        verifyNoInteractions(storage);
    }

    private FileApplicationService service() {
        var asset = FileAsset.availableDirect(8L, 2L, "PRIVATE", "input.json", "application/json", "json", 2L,
                "44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a", "MINIO", "bucket", "object", "owner-input",
                FileSensitivityLevel.RESTRICTED, FileActorType.SYSTEM, null, now);
        var binding = new FileBinding(9L, 2L, 3L, 8L, "OWNER", "20", "INPUT", FileVisibility.OWNER_API, 0,
                FileActorType.SYSTEM, null, now, null, "owner-api:20", null, null, null);
        when(repository.findAssetByCode(2L, "PRIVATE")).thenReturn(Optional.of(asset));
        when(repository.findAssetById(2L, 8L)).thenReturn(Optional.of(asset));
        when(repository.findBindingsByFileId(2L, 3L, 8L)).thenReturn(List.of(binding));
        when(repository.findActiveBindingsByBizRef(2L, 3L, "OWNER", "20")).thenReturn(List.of(binding));
        when(repository.findAssetsByBizRef(2L, 3L, "OWNER", "20")).thenReturn(List.of(asset));
        when(repository.findAllActiveBindingsByFileIdForInternalExecution(2L, 8L)).thenReturn(List.of(binding));
        return new FileApplicationService(repository, storage, () -> 10L, () -> "NEW", Clock.fixed(now, ZoneOffset.UTC),
                new FileProperties(), List.of());
    }
}
