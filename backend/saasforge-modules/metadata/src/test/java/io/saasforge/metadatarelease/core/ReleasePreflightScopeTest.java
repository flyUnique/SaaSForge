package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReleasePreflightScopeTest {
    private final ReleaseInstallationRepository repository = mock(ReleaseInstallationRepository.class);
    private final ReleaseInstallationRepository.InstallationRecord installation = new ReleaseInstallationRepository.InstallationRecord(
            101L, 11L, 201L, InstallationState.RECEIVED, 0, null, "a".repeat(64), "b".repeat(64), 0, 7L);
    private final ReleasePreflightService service = new ReleasePreflightService(List.of(), repository, mock(EnvironmentBindingRepository.class),
            new PortableArtifactJson(), TransactionOperations.withoutTransaction(),new ReleaseBundleService(List.of()), org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS));
    @BeforeEach void seed() { when(repository.findInstallation(11L, 101L)).thenReturn(Optional.of(installation)); }
    @Test void sameAppDifferentOperationTenantCannotReadInstallation() {
        assertThat(service.installation(access(7L), 101L)).isSameAs(installation);
        assertThatThrownBy(() -> service.installation(access(8L), 101L)).hasMessage("METADATA_RELEASE_INSTALLATION_SCOPE_DENIED");
    }
    @Test void preflightRejectsAnotherOperationTenantBeforeReadingBundleOrTargetBindings() {
        assertThatThrownBy(() -> service.preflight(access(8L), 101L)).hasMessage("METADATA_RELEASE_INSTALLATION_SCOPE_DENIED");
        verify(repository, never()).loadBundle(11L, 201L);
    }
    private static ReleaseAccess access(Long tenant) {
        var context = new SecurityContext(new TenantContext(tenant, "tenant-" + tenant, "INTERNAL", "Tenant", 0),
                new AppContext(11L, "app-11", "App", 0), new SecurityActor(PrincipalType.SYS_USER, 31L, "Operator", "INTERNAL"),
                Set.of(), Set.of(ReleasePreflightService.READ_PERMISSION, ReleasePreflightService.INSTALL_PERMISSION), List.of(), "scope-test");
        return new ReleaseAccess(11L, "app-11", tenant, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
