package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnvironmentBindingServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-22T05:30:00Z");

    @Test
    void updatesMutableInstallationAndReturnsImmutableRevision() {
        FakeRepository repository = new FakeRepository();
        repository.installations.put(key(11L, 101L),
                new EnvironmentBindingRepository.InstallationBindingState(
                        101L, InstallationState.BINDING_REQUIRED, false, 3L, "a".repeat(64)
                ));
        EnvironmentBindingService service = service(repository);

        EnvironmentBindingService.BindingUpdate update = service.bind(
                access(11L), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(201L, 301L), 0L
        );

        assertThat(update.installationId()).isEqualTo(101L);
        assertThat(update.newVariant()).isFalse();
        assertThat(update.binding().revision()).isEqualTo(1L);
        assertThat(update.binding().dataSource().configRevisionId().toString()).isEqualTo("301");
    }

    @Test
    void readyOrPartiallyInstalledInputCreatesFreshVariant() {
        FakeRepository repository = new FakeRepository();
        repository.installations.put(key(11L, 101L),
                new EnvironmentBindingRepository.InstallationBindingState(
                        101L, InstallationState.READY, true, 3L, "a".repeat(64)
                ));
        EnvironmentBindingService service = service(repository);

        EnvironmentBindingService.BindingUpdate update = service.bind(
                access(11L), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(201L, 301L), 0L
        );

        assertThat(update.newVariant()).isTrue();
        assertThat(update.installationId()).isNotEqualTo(101L);
        assertThat(repository.installations.get(key(11L, update.installationId())).state())
                .isEqualTo(InstallationState.BINDING_REQUIRED);
    }

    @Test
    void readsOnlyCurrentAppBindingsWithDedicatedPermission() {
        FakeRepository repository = new FakeRepository();
        repository.installations.put(key(11L, 101L),
                new EnvironmentBindingRepository.InstallationBindingState(
                        101L, InstallationState.BINDING_REQUIRED, false, 1L, "a".repeat(64)
                ));
        EnvironmentBindingService service = service(repository);
        service.bind(access(11L), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(201L, 301L), 0L);

        assertThat(service.bindings(readAccess(11L), 101L))
                .extracting(BindingSnapshot::logicalKey)
                .containsExactly("reporting-main");
        assertThatThrownBy(() -> service.bindings(readAccess(12L), 101L)).hasMessage("METADATA_RELEASE_BINDING_SCOPE_DENIED");
        assertThatThrownBy(() -> service.bindings(accessWithoutPermission(), 101L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("READ_DENIED");
    }

    @Test
    void rejectsStaleRevisionMissingPermissionAndCrossAppInstallation() {
        FakeRepository repository = new FakeRepository();
        repository.installations.put(key(11L, 101L),
                new EnvironmentBindingRepository.InstallationBindingState(
                        101L, InstallationState.BINDING_REQUIRED, false, 1L, "a".repeat(64)
                ));
        EnvironmentBindingService service = service(repository);
        service.bind(access(11L), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(201L, 301L), 0L);

        assertThatThrownBy(() -> service.bind(
                access(11L), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(202L, 302L), 0L
        )).isInstanceOf(IllegalStateException.class).hasMessageContaining("REVISION_CONFLICT");
        assertThatThrownBy(() -> service.bind(
                access(12L), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(202L, 302L), 0L
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.bind(
                accessWithoutPermission(), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(202L, 302L), 1L
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("DENIED");
    }

    @Test void anotherOperationTenantCannotReadResolveOrMutateAnInstallation() {
        var repository = new FakeRepository();
        repository.installations.put(key(11L, 101L), new EnvironmentBindingRepository.InstallationBindingState(
                101L, InstallationState.BINDING_REQUIRED, false, 1L, "a".repeat(64)));
        var service = service(repository);
        service.bind(access(11L), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(201L, 301L), 0);
        var original = access(11L, Set.of(EnvironmentBindingService.READ_PERMISSION, EnvironmentBindingService.BIND_PERMISSION));
        var context = original.securityContext();
        var other = new SecurityContext(new TenantContext(8L, "tenant-8", "INTERNAL", "Tenant 8", 1), context.appContext(), context.actor(),
                context.roleCodes(), Set.of(EnvironmentBindingService.READ_PERMISSION, EnvironmentBindingService.BIND_PERMISSION), context.dataScopes(), context.traceId());
        var foreign = new ReleaseAccess(11L, "app-11", 8L, original.actor(), other);
        assertThatThrownBy(() -> service.bindings(foreign, 101L)).hasMessage("METADATA_RELEASE_BINDING_SCOPE_DENIED");
        assertThatThrownBy(() -> service.candidates(foreign, 101L, "reporting-main",
                new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0, 20, "")))
                .hasMessage("METADATA_RELEASE_BINDING_SCOPE_DENIED");
        assertThatThrownBy(() -> service.bind(foreign, 101L, "reporting-main",
                new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(202L, 302L), 1))
                .hasMessage("METADATA_RELEASE_BINDING_SCOPE_DENIED");
        assertThat(service.bindings(readAccess(11L), 101L).getFirst().dataSource().versionId()).isEqualTo(201L);
    }

    private static EnvironmentBindingService service(FakeRepository repository) {
        return new EnvironmentBindingService(
                repository,
                Clock.fixed(NOW, ZoneOffset.UTC), FixtureEnvironmentBindings.registry(), new io.saasforge.metadatarelease.core.InstallationOwnerResolver(org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class), FixtureEnvironmentBindings.registry()), new EnvironmentBindingAuthorizationTest.TestTransactions()
        , org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS));
    }

    private static ReleaseAccess access(Long appId) {
        return access(appId, Set.of(EnvironmentBindingService.BIND_PERMISSION));
    }

    private static ReleaseAccess readAccess(Long appId) {
        return access(appId, Set.of(EnvironmentBindingService.READ_PERMISSION));
    }

    private static ReleaseAccess access(Long appId, Set<String> permissions) {
        SecurityContext context = new SecurityContext(
                new TenantContext(7L, "tenant-7", "INTERNAL", "Tenant 7", 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), permissions, List.of(), "trace-binding"
        );
        return new ReleaseAccess(
                appId, "app-" + appId, 7L,
                new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context
        );
    }

    private static ReleaseAccess accessWithoutPermission() {
        SecurityContext context = new SecurityContext(
                new TenantContext(7L, "tenant-7", "INTERNAL", "Tenant 7", 1L),
                new AppContext(11L, "app-11", "App 11", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "trace-binding"
        );
        return new ReleaseAccess(
                11L, "app-11", 7L,
                new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context
        );
    }

    private static String key(Long appId, Long id) {
        return appId + ":" + id;
    }

    private static final class FakeRepository implements EnvironmentBindingRepository {

        private final Map<String, InstallationBindingState> installations = new ConcurrentHashMap<>();
        private final Map<String, BindingSnapshot> bindings = new ConcurrentHashMap<>();

        @Override public List<RequirementOwner> requirementOwners(Long appId, Long installationId, String logicalKey) {
            return List.of(new RequirementOwner(new io.saasforge.metadatarelease.core.model.ArtifactKey("EXCHANGE_QUERY_VERSION", "APP", "app-" + appId, null, "query"), requirements(appId, installationId, logicalKey)));
        }

        @Override public java.util.Optional<Long> operationTenantId(Long appId, Long installationId) {
            return installations.containsKey(key(appId, installationId)) ? java.util.Optional.of(7L) : java.util.Optional.empty();
        }

        @Override
        public List<io.saasforge.metadatarelease.core.model.EnvironmentRequirement> requirements(Long appId, Long installationId, String logicalKey) {
            if (!installations.containsKey(key(appId, installationId))) throw new IllegalArgumentException("INSTALLATION_NOT_FOUND");
            return List.of(FixtureEnvironmentBindings.requirement(logicalKey));
        }

        @Override
        public InstallationBindingState lockInstallation(Long appId, Long installationId) {
            InstallationBindingState state = installations.get(key(appId, installationId));
            if (state == null) {
                throw new IllegalArgumentException("INSTALLATION_NOT_FOUND");
            }
            return state;
        }

        @Override
        public List<BindingSnapshot> currentBindings(Long appId, Long installationId) {
            String prefix = key(appId, installationId) + ":";
            return bindings.entrySet().stream()
                    .filter(entry -> entry.getKey().startsWith(prefix))
                    .map(Map.Entry::getValue)
                    .toList();
        }

        @Override
        public Long createVariant(
                ReleaseAccess access,
                Long sourceInstallationId,
                String bindingSetDigest,
                String contentDigest,
                List<BindingSnapshot> copiedBindings,
                Instant createdAt
        ) {
            Long id = sourceInstallationId + 1000;
            InstallationBindingState source = lockInstallation(access.appId(), sourceInstallationId);
            installations.put(key(access.appId(), id), new InstallationBindingState(
                    id, InstallationState.BINDING_REQUIRED, false, source.planRevision() + 1,
                    source.bundleDigest()
            ));
            copiedBindings.forEach(binding -> bindings.put(
                    key(access.appId(), id) + ":" + binding.logicalKey(),
                    binding
            ));
            return id;
        }

        @Override
        public BindingSnapshot append(
                ReleaseAccess access,
                Long installationId,
                String logicalKey,
                io.saasforge.metadatarelease.core.model.ResolvedBinding target,
                String bindingDigest,
                String bindingSetDigest,
                String contentDigest,
                long expectedRevision,
                Instant createdAt
        ) {
            String key = key(access.appId(), installationId) + ":" + logicalKey;
            BindingSnapshot current = bindings.get(key);
            long actual = current == null ? 0 : current.revision();
            if (actual != expectedRevision) {
                throw new IllegalStateException("ENVIRONMENT_BINDING_REVISION_CONFLICT");
            }
            BindingSnapshot next = new BindingSnapshot(900L + expectedRevision, expectedRevision + 1, logicalKey, target, bindingDigest);
            bindings.put(key, next);
            return next;
        }

        @Override
        public java.util.Optional<io.saasforge.metadatarelease.port.EnvironmentBindingRepository.CurrentBindingAccess> findCurrentBinding(Long appId, Long bindingRevisionId) {
                return java.util.Optional.empty();
            }
    }
}
