package io.saasforge.metadatarelease.core;

import io.saasforge.error.ApplicationException;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.BundleHistoryRecord;
import io.saasforge.metadatarelease.port.ReleaseTransportPort;
import io.saasforge.metadatarelease.port.ReleaseTargetRegistrationPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReleasePromotionServiceTest {

    private final ReleasePromotionRepository repository = mock(ReleasePromotionRepository.class);
    private final ReleaseTransportPort transport = mock(ReleaseTransportPort.class);
    private final TransactionOperations transactions = mock(TransactionOperations.class);
    private final ReleasePromotionService service = new ReleasePromotionService(
            new ReleaseBundleService(List.of()), mock(ReleaseInstallationRepository.class),
            repository, transport, transactions, "source-test", mock(ReleaseTargetRegistrationPort.class));

    @Test
    void resourceCatalogRequiresTrustedSystemUserAndReadPermission() {
        assertThatThrownBy(() -> service.resourceTypes(accessWithPermissions(Set.of())))
                .hasMessage("METADATA_RELEASE_PERMISSION_DENIED");
        assertThatThrownBy(() -> service.resourceTypes(receiverAccess(11L, "app-a", Set.of(ReleasePromotionService.BUNDLE_READ))))
                .hasMessage("METADATA_RELEASE_PERMISSION_DENIED");
        org.assertj.core.api.Assertions.assertThat(service.resourceTypes(accessWithPermissions(Set.of(ReleasePromotionService.BUNDLE_READ)))).isEmpty();
    }

    @Test
    void resourceCatalogReflectsOnlyActualRegisteredContributors() {
        var contributor = mock(io.saasforge.metadatarelease.port.MetadataContributor.class);
        var descriptor = new io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor("WORKFLOW_TEMPLATE", "WORKFLOW_TEMPLATE", Set.of("APP"), 2,
                "workflow-v2", io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
        when(contributor.descriptor()).thenReturn(descriptor);
        when(contributor.resourceType()).thenReturn(descriptor.resourceType());
        var catalog = new ReleasePromotionService(new ReleaseBundleService(List.of(contributor)),
                mock(ReleaseInstallationRepository.class), repository, transport, transactions, "source-test", mock(ReleaseTargetRegistrationPort.class));
        org.assertj.core.api.Assertions.assertThat(catalog.resourceTypes(accessWithPermissions(Set.of(ReleasePromotionService.BUNDLE_READ))))
                .containsExactly(descriptor);
        verifyNoInteractions(repository, transport, transactions);
    }

    @Test
    void receiverStillRequiresApiKeyAndExplicitReceivePermission() {
        assertThatThrownBy(() -> service.receive(accessWithPermissions(
                Set.of(ReleasePromotionService.RECEIVER_RECEIVE)), bundle(), "receive-1"))
                .hasMessage("METADATA_RELEASE_RECEIVER_AUTH_REQUIRED");
        assertThatThrownBy(() -> service.receive(receiverAccess(11L, "app-a", Set.of()),
                bundle(), "receive-1"))
                .hasMessage("METADATA_RELEASE_PERMISSION_DENIED");
        verifyNoInteractions(repository, transactions, transport);
    }

    @Test
    void receiverRejectsAnotherAppsBundleBeforePersistingOrigin() {
        assertThatThrownBy(() -> service.receive(receiverAccess(12L, "app-b",
                Set.of(ReleasePromotionService.RECEIVER_RECEIVE)), bundle(), "receive-1"))
                .hasMessage("RELEASE_APP_SCOPE_MISMATCH");
        verifyNoInteractions(repository, transactions, transport);
    }

    @Test
    void pagesSavedBundlesWithinTrustedAppAndRejectsInvalidCursor() {
        ReleaseAccess access = accessWithPermissions(Set.of(ReleasePromotionService.BUNDLE_READ));
        List<BundleHistoryRecord> rows = List.of(
                new BundleHistoryRecord(103L, List.of(), "a".repeat(64), 2, Instant.EPOCH, 0L, 0L),
                new BundleHistoryRecord(102L, List.of(), "b".repeat(64), 1, Instant.EPOCH, 1L, 1L),
                new BundleHistoryRecord(101L, List.of(), "c".repeat(64), 1, Instant.EPOCH, 0L, 0L));
        when(repository.findBundleHistory(11L, 3, null)).thenReturn(rows);

        ReleasePromotionService.BundleHistoryPage page = service.bundleHistory(access, 2, null);

        assertThat(page.items()).extracting(BundleHistoryRecord::id).containsExactly(103L, 102L);
        assertThat(page.nextBeforeId()).isEqualTo(102L);
        verify(repository).findBundleHistory(11L, 3, null);
        assertThatThrownBy(() -> service.bundleHistory(access, 2, 0L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void registrationDelegatesOnlyTheExactVaultSelectionAndTrustedApp() {
        var address = URI.create("https://target.example.test");
        var registration = mock(ReleaseTargetRegistrationPort.class);
        var directService = new ReleasePromotionService(mock(ReleaseBundleService.class), mock(ReleaseInstallationRepository.class),
                repository, transport, transactions, "source-test", registration);
        var stored = new TargetRecord(71L, 11L, "target", "target-test", "app-a", address, "ACTIVE", 0);
        var access = access();
        when(registration.create(access, "target", "target-test", address, 81L)).thenReturn(stored);
        assertThat(directService.createTarget(access, "target", "target-test", address, 81L)).isEqualTo(stored);
        verifyNoInteractions(repository, transport, transactions);
    }

    @Test
    void staleTargetRevisionNeverStartsVerification() {
        var target = new TargetRecord(71L, 11L, "target", "target-test", "app-a",
                URI.create("https://target.example.test"), "ACTIVE", 1);
        var registration = mock(ReleaseTargetRegistrationPort.class);
        var directService = new ReleasePromotionService(mock(ReleaseBundleService.class), mock(ReleaseInstallationRepository.class),
                repository, transport, transactions, "source-test", registration);
        when(repository.findTarget(11L, 71L)).thenReturn(Optional.of(target));
        assertThatThrownBy(() -> directService.replaceTargetCredential(access(), 71L, 0, 81L))
                .isInstanceOfSatisfying(ApplicationException.class, error ->
                        assertThat(error.errorCode()).isEqualTo("METADATA_RELEASE_TARGET_VERSION_CONFLICT"));
        verifyNoInteractions(registration, transport, transactions);
    }

    private static ReleaseAccess access() {
        return accessWithPermissions(Set.of(ReleasePromotionService.TARGET_WRITE));
    }

    private static ReleaseAccess receiverAccess(Long appId, String appCode, Set<String> permissions) {
        SecurityContext context = new SecurityContext(
                new TenantContext(7L, "tenant-7", "INTERNAL", "Tenant 7", 1L),
                new AppContext(appId, appCode, "App", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "receiver", "INTERNAL"),
                Set.of(), permissions, List.of(), null, Set.of(), Set.of(), "trace-receive",
                AuthenticationMethod.API_KEY);
        return new ReleaseAccess(appId, appCode, 7L,
                new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }

    private static ReleaseBundle bundle() {
        PortableArtifactJson json = new PortableArtifactJson();
        ArtifactKey key = new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "sales");
        String digest = json.artifactDigest(key, "reporting", "1", 1, "{}",
                List.of(), List.of(), List.of(), java.util.List.of());
        PortableArtifact artifact = new PortableArtifact(
                new ArtifactRef(key, "reporting", "1", digest), 1, "{}",
                List.of(), List.of(), List.of(), java.util.List.of());
        List<ArtifactRef> roots = List.of(artifact.ref());
        String originKey = json.digestValue(roots);
        List<PortableArtifact> artifacts = List.of(artifact);
        String bundleDigest = json.digestValue(Map.of(
                "schemaVersion", 2, "originBundleKey", originKey, "roots", roots, "artifacts", artifacts));
        return new ReleaseBundle(2, originKey, roots, artifacts, bundleDigest);
    }

    private static ReleaseAccess accessWithPermissions(Set<String> permissions) {
        SecurityContext context = new SecurityContext(
                new TenantContext(7L, "tenant-7", "INTERNAL", "Tenant 7", 1L),
                new AppContext(11L, "app-a", "App A", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), permissions, List.of(), "trace-target");
        return new ReleaseAccess(11L, "app-a", 7L,
                new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
