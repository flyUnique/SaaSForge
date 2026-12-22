package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamScopeChangeSource;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;


import io.saasforge.iam.core.access.IamAccessProfile;
import io.saasforge.iam.core.access.IamDataScopeGrant;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRolePermissionGrant;
import io.saasforge.iam.core.access.IamUserRoleGrant;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.iam.port.PasswordHasher;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IamAuthenticationServiceTest {

    private static final Long PLATFORM_TENANT_ID = 1L;
    private static final Long ORGANIZATION_TENANT_ID = 2L;
    private static final Long DISABLED_TENANT_ID = 3L;
    private static final Long SECONDARY_APP_ID = 2L;
    private static final Long USER_ID = 1001L;
    private static final Instant NOW = Instant.parse("2026-07-07T00:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final IamUser user = user(IamUserStatus.ACTIVE);

    @Test
    void rejectsDirectoryOnlyPasswordLoginBeforeHashComparison() {
        var directoryUser = new IamUser(USER_ID, IamUserType.INTERNAL, "directory-test", null, null, null,
                "Directory employee", IamUserStatus.ACTIVE, false, null, NOW, NOW,
                MetadataMaintenanceActor.system("test:directory-user"),
                MetadataMaintenanceActor.system("test:directory-user"), 0L);
        var service = service(new FixedUserRepository(directoryUser), memberships(), tenants(),
                new RecordingAccessRepository(directoryUser));
        assertThatThrownBy(() -> service.authenticateCredentials(new LoginCommand("directory-test", "secret"), 1L))
                .isInstanceOf(IamAuthenticationException.class).hasMessage("invalid credentials");
    }

    @Test
    void loginCommandHasNoTenantComponent() {
        assertThat(Arrays.stream(LoginCommand.class.getRecordComponents())
                .map(component -> component.getName()))
                .containsExactly("account", "password");
    }

    @Test
    void authenticatesCredentialsAndReturnsOneActiveTenant() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );

        AuthenticatedIamIdentity identity = service.authenticateCredentials(
                new LoginCommand("finance", "secret"),
                1L
        );

        assertThat(identity.userId()).isEqualTo(USER_ID);
        assertThat(identity.displayName()).isEqualTo("Finance User");
        assertThat(identity.tenants()).extracting(TenantContext::tenantId)
                .containsExactly(PLATFORM_TENANT_ID);
    }

    @Test
    void returnsAllActiveTenantsOrderedAndExcludesDisabledMembershipsAndTenants() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(
                        activeMembership(ORGANIZATION_TENANT_ID),
                        disabledMembership(99L),
                        activeMembership(DISABLED_TENANT_ID),
                        activeMembership(PLATFORM_TENANT_ID)
                ),
                tenants(
                        channelTenant(IamTenantStatus.ACTIVE),
                        disabledTenant(),
                        platformTenant(IamTenantStatus.ACTIVE)
                ),
                new RecordingAccessRepository(user)
        );

        AuthenticatedIamIdentity identity = service.authenticateCredentials(
                new LoginCommand("finance@example.com", "secret"),
                1L
        );

        assertThat(identity.tenants()).extracting(TenantContext::tenantId)
                .containsExactly(PLATFORM_TENANT_ID, ORGANIZATION_TENANT_ID);
    }

    @Test
    void authenticatesCredentialsOnlyForTenantsActiveInRequestedApp() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID), activeMembership(ORGANIZATION_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE), channelTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user),
                appRepository(SECONDARY_APP_ID, ORGANIZATION_TENANT_ID)
        );

        AuthenticatedIamIdentity identity = service.authenticateCredentials(
                new LoginCommand("finance", "secret"),
                SECONDARY_APP_ID
        );

        assertThat(identity.tenants()).extracting(TenantContext::tenantId).containsExactly(ORGANIZATION_TENANT_ID);
    }

    @Test
    void rejectsValidCredentialsWithoutAnyAvailableTenant() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(disabledMembership(PLATFORM_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );

        assertThatThrownBy(() -> service.authenticateCredentials(new LoginCommand("finance", "secret"), 1L))
                .isInstanceOf(IamTenantAccessDeniedException.class)
                .hasMessage("tenant is not available")
                .satisfies(error -> assertThat(((IamTenantAccessDeniedException) error).errorCode())
                        .isEqualTo("AUTH_TENANT_DENIED"));
    }

    @Test
    void credentialFailuresUseOneAmbiguousResponse() {
        IamAuthenticationService missing = service(
                new FixedUserRepository(null),
                memberships(),
                tenants(),
                new RecordingAccessRepository(user)
        );
        IamAuthenticationService disabled = service(
                new FixedUserRepository(user(IamUserStatus.DISABLED)),
                memberships(activeMembership(PLATFORM_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );
        IamAuthenticationService wrongPassword = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );

        Stream.of(
                        org.assertj.core.api.Assertions.catchThrowable(
                                () -> missing.authenticateCredentials(new LoginCommand("finance", "secret"), 1L)
                        ),
                        org.assertj.core.api.Assertions.catchThrowable(
                                () -> disabled.authenticateCredentials(new LoginCommand("finance", "secret"), 1L)
                        ),
                        org.assertj.core.api.Assertions.catchThrowable(
                                () -> wrongPassword.authenticateCredentials(new LoginCommand("finance", "wrong"), 1L)
                        )
                )
                .forEach(error -> assertThat(error)
                        .isInstanceOf(IamAuthenticationException.class)
                        .hasMessage("invalid credentials")
                        .satisfies(value -> assertThat(((IamAuthenticationException) value).errorCode())
                                .isEqualTo("AUTH_UNAUTHORIZED")));
    }

    @Test
    void findsActiveOtpLoginCandidateWithRequestedRecipientChannel() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );

        IamOtpLoginCandidate candidate = service.findOtpLoginCandidate(IamOtpLoginChannel.EMAIL, "finance")
                .orElseThrow();

        assertThat(candidate.userId()).isEqualTo(USER_ID);
        assertThat(candidate.channel()).isEqualTo(IamOtpLoginChannel.EMAIL);
        assertThat(candidate.recipientAddress()).isEqualTo("finance@example.com");
    }

    @Test
    void createsContextForChosenTenantFromFreshMembershipAndAccessData() {
        RecordingAccessRepository accessRepository = new RecordingAccessRepository(user);
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(
                        activeMembership(ORGANIZATION_TENANT_ID),
                        activeMembership(DISABLED_TENANT_ID),
                        activeMembership(PLATFORM_TENANT_ID)
                ),
                tenants(
                        channelTenant(IamTenantStatus.ACTIVE),
                        disabledTenant(),
                        platformTenant(IamTenantStatus.ACTIVE)
                ),
                accessRepository
        );

        SecurityContext context = service.createSecurityContext(USER_ID, ORGANIZATION_TENANT_ID, new AppContext(1L, "app-one", "App One", 0L));

        assertThat(context.tenantId()).isEqualTo(ORGANIZATION_TENANT_ID);
        assertThat(context.tenantIds()).containsExactly(ORGANIZATION_TENANT_ID);
        assertThat(context.actor().actorId()).isEqualTo(USER_ID);
        assertThat(accessRepository.lookups()).containsExactly(
                new AccessLookup(ORGANIZATION_TENANT_ID, USER_ID, 1L)
        );
    }

    @Test
    void createsAppAwareContextOnlyForActiveTenantAppAndLoadsItsPermissions() {
        RecordingAccessRepository accessRepository = new RecordingAccessRepository(user);
        AppContext secondaryApp = new AppContext(SECONDARY_APP_ID, "app-b", "Secondary App", 0L);
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID), activeMembership(ORGANIZATION_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE), channelTenant(IamTenantStatus.ACTIVE)),
                accessRepository,
                appRepository(SECONDARY_APP_ID, ORGANIZATION_TENANT_ID)
        );

        assertThatThrownBy(() -> service.createSecurityContext(USER_ID, PLATFORM_TENANT_ID, secondaryApp))
                .isInstanceOf(IamTenantAccessDeniedException.class);

        SecurityContext context = service.createSecurityContext(USER_ID, ORGANIZATION_TENANT_ID, secondaryApp);

        assertThat(context.appContext()).isEqualTo(secondaryApp);
        assertThat(accessRepository.lookups())
                .containsExactly(new AccessLookup(ORGANIZATION_TENANT_ID, USER_ID, SECONDARY_APP_ID));
    }

    @Test
    void adminTenantContextCanCarryAvailableTenantIdsForMultiTenantManagement() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID), activeMembership(ORGANIZATION_TENANT_ID)),
                tenants(adminTenant(IamTenantStatus.ACTIVE), channelTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );

        SecurityContext context = service.createSecurityContext(USER_ID, PLATFORM_TENANT_ID, new AppContext(1L, "app-one", "App One", 0L));

        assertThat(context.tenantContext().tenantType()).isEqualTo("ADMIN");
        assertThat(context.tenantIds()).containsExactlyInAnyOrder(PLATFORM_TENANT_ID, ORGANIZATION_TENANT_ID);
        assertThat(IamTenantType.ADMIN.canManageMultipleTenants()).isTrue();
    }

    @Test
    void nonAdminTenantContextCannotCarryOtherTenantIdsForMultiTenantManagement() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID), activeMembership(ORGANIZATION_TENANT_ID)),
                tenants(adminTenant(IamTenantStatus.ACTIVE), channelTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );

        SecurityContext context = service.createSecurityContext(USER_ID, ORGANIZATION_TENANT_ID, new AppContext(1L, "app-one", "App One", 0L));

        assertThat(context.tenantContext().tenantType()).isEqualTo("ORGANIZATION");
        assertThat(context.tenantIds()).containsExactly(ORGANIZATION_TENANT_ID);
        assertThat(IamTenantType.ORGANIZATION.canManageMultipleTenants()).isFalse();
    }

    @Test
    void createsContextWithRoleDataScopes() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user, List.of(
                        new IamDataScopeGrant("order:order", DataScopeType.ALL, null)
                ))
        );

        SecurityContext context = service.createSecurityContext(USER_ID, PLATFORM_TENANT_ID, new AppContext(1L, "app-one", "App One", 0L));

        assertThat(context.dataScopes())
                .containsExactly(new io.saasforge.security.SecurityDataScope(
                        "order:order",
                        DataScopeType.ALL,
                        null
                ));
    }

    @Test
    void contextPrincipalUsesFreshGlobalUserInsteadOfAccessProfileSnapshot() {
        IamUser staleAccessUser = new IamUser(
                9999L,
                IamUserType.INTERNAL,
                "stale",
                null,
                null,
                "hashed-secret",
                "Stale User",
                IamUserStatus.ACTIVE,
                false,
                null,
                NOW,
                NOW,
                MetadataMaintenanceActor.system("test:IamAuthenticationServiceTest"),
                MetadataMaintenanceActor.system("test:IamAuthenticationServiceTest"),
                0L);
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(staleAccessUser)
        );

        SecurityContext context = service.createSecurityContext(USER_ID, PLATFORM_TENANT_ID, new AppContext(1L, "app-one", "App One", 0L));

        assertThat(context.actor().actorId()).isEqualTo(USER_ID);
        assertThat(context.actor().displayName()).isEqualTo("Finance User");
    }

    @Test
    void rejectsContextCreationForUnavailableMembershipOrTenant() {
        IamAuthenticationService missingMembership = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE), channelTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );
        IamAuthenticationService disabledTenant = service(
                new FixedUserRepository(user),
                memberships(activeMembership(DISABLED_TENANT_ID)),
                tenants(disabledTenant()),
                new RecordingAccessRepository(user)
        );

        assertThatThrownBy(() -> missingMembership.createSecurityContext(USER_ID, ORGANIZATION_TENANT_ID, new AppContext(1L, "app-one", "App One", 0L)))
                .isInstanceOf(IamTenantAccessDeniedException.class);
        assertThatThrownBy(() -> disabledTenant.createSecurityContext(USER_ID, DISABLED_TENANT_ID, new AppContext(1L, "app-one", "App One", 0L)))
                .isInstanceOf(IamTenantAccessDeniedException.class);
    }

    @Test
    void rejectsAPreviouslyIssuedContextAfterCurrentTenantMembershipIsDisabled() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(disabledMembership(PLATFORM_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );
        SecurityContext previouslyIssuedContext = new SecurityContext(
                platformTenant(IamTenantStatus.ACTIVE).toTenantContext(1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, USER_ID, "Finance User", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-id"
        );

        assertThatThrownBy(() -> service.requireActiveTenantMembership(previouslyIssuedContext))
                .isInstanceOf(IamTenantAccessDeniedException.class)
                .extracting(error -> ((IamTenantAccessDeniedException) error).errorCode())
                .isEqualTo("AUTH_TENANT_DENIED");
    }

    @Test
    void listsAvailableTenantsFromFreshGlobalUserState() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(
                        activeMembership(ORGANIZATION_TENANT_ID),
                        activeMembership(DISABLED_TENANT_ID),
                        activeMembership(PLATFORM_TENANT_ID)
                ),
                tenants(
                        channelTenant(IamTenantStatus.ACTIVE),
                        disabledTenant(),
                        platformTenant(IamTenantStatus.ACTIVE)
                ),
                new RecordingAccessRepository(user)
        );

        assertThat(service.availableTenants(USER_ID, 1L)).extracting(TenantContext::tenantId)
                .containsExactly(PLATFORM_TENANT_ID, ORGANIZATION_TENANT_ID);
    }

    @Test
    void listsAvailableTenantsOnlyForRequestedApp() {
        IamAuthenticationService service = service(
                new FixedUserRepository(user),
                memberships(activeMembership(PLATFORM_TENANT_ID), activeMembership(ORGANIZATION_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE), channelTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user),
                appRepository(SECONDARY_APP_ID, PLATFORM_TENANT_ID)
        );

        assertThat(service.availableTenants(USER_ID, SECONDARY_APP_ID))
                .extracting(TenantContext::tenantId)
                .containsExactly(PLATFORM_TENANT_ID);
    }

    @Test
    void changesOwnPasswordInCurrentSecurityContextTenant() {
        RecordingUserRepository userRepository = new RecordingUserRepository(user);
        IamAuthenticationService service = service(
                userRepository,
                memberships(activeMembership(PLATFORM_TENANT_ID)),
                tenants(platformTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );
        SecurityContextHolder.setContext(new SecurityContext(
                platformTenant(IamTenantStatus.ACTIVE).toTenantContext(1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, USER_ID, "Finance User", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-id"
        ));

        try {
            service.changeOwnPassword(new ChangeOwnPasswordCommand(USER_ID, "secret", "new-secret"));
        } finally {
            SecurityContextHolder.clear();
        }

        assertThat(userRepository.findById(USER_ID).orElseThrow().passwordHash())
                .isEqualTo("hashed-new-secret");
        assertThat(userRepository.findById(USER_ID).orElseThrow().updatedAt()).isEqualTo(NOW);
    }

    @Test
    void rejectsPasswordChangeWithoutCurrentTenantMembership() {
        RecordingUserRepository userRepository = new RecordingUserRepository(user);
        IamAuthenticationService service = service(
                userRepository,
                memberships(),
                tenants(platformTenant(IamTenantStatus.ACTIVE)),
                new RecordingAccessRepository(user)
        );
        SecurityContextHolder.setContext(new SecurityContext(
                platformTenant(IamTenantStatus.ACTIVE).toTenantContext(1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, USER_ID, "Finance User", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-id"
        ));

        try {
            assertThatThrownBy(() -> service.changeOwnPassword(
                    new ChangeOwnPasswordCommand(USER_ID, "secret", "new-secret")
            )).isInstanceOf(IamTenantAccessDeniedException.class);
        } finally {
            SecurityContextHolder.clear();
        }

        assertThat(userRepository.findById(USER_ID).orElseThrow().passwordHash()).isEqualTo("hashed-secret");
    }

    private IamAuthenticationService service(
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            IamTenantRepository tenantRepository,
            IamAccessRepository accessRepository
    ) {
        return service(
                userRepository,
                membershipRepository,
                tenantRepository,
                accessRepository,
                appRepository(1L, PLATFORM_TENANT_ID, ORGANIZATION_TENANT_ID, DISABLED_TENANT_ID)
        );
    }

    private IamAuthenticationService service(
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            IamTenantRepository tenantRepository,
            IamAccessRepository accessRepository,
            IamAppClientRepository appClientRepository
    ) {
        if (tenantRepository instanceof FixedTenantRepository fixed) {
            fixed.memberships = membershipRepository;
            fixed.apps = appClientRepository;
        }
        return new IamAuthenticationService(
                new IamTenantService(tenantRepository),
                userRepository,
                membershipRepository,
                accessRepository,
                new PlainTextPasswordHasher(),
                clock
        );
    }

    private static IamUser user(IamUserStatus status) {
        return new IamUser(
                USER_ID,
                IamUserType.INTERNAL,
                "finance",
                "13800000000",
                "finance@example.com",
                "hashed-secret",
                "Finance User",
                status,
                true,
                null,
                NOW,
                NOW,
                MetadataMaintenanceActor.system("test:IamAuthenticationServiceTest"),
                MetadataMaintenanceActor.system("test:IamAuthenticationServiceTest"),
                0L);
    }

    private static IamTenant platformTenant(IamTenantStatus status) {
        return tenant(PLATFORM_TENANT_ID, "platform-default", IamTenantType.PLATFORM, status);
    }

    private static IamTenant adminTenant(IamTenantStatus status) {
        return tenant(PLATFORM_TENANT_ID, "admin", IamTenantType.ADMIN, status);
    }

    private static IamTenant channelTenant(IamTenantStatus status) {
        return tenant(ORGANIZATION_TENANT_ID, "organization-default", IamTenantType.ORGANIZATION, status);
    }

    private static IamTenant disabledTenant() {
        return tenant(DISABLED_TENANT_ID, "disabled", IamTenantType.ORGANIZATION, IamTenantStatus.DISABLED);
    }

    private static IamTenant tenant(Long tenantId, String code, IamTenantType type, IamTenantStatus status) {
        return new IamTenant(
                tenantId,
                code,
                code,
                type,
                status,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        );
    }

    private static IamUserTenant activeMembership(Long tenantId) {
        return membership(tenantId, IamUserTenantStatus.ACTIVE);
    }

    private static IamUserTenant disabledMembership(Long tenantId) {
        return membership(tenantId, IamUserTenantStatus.DISABLED);
    }

    private static IamUserTenant membership(Long tenantId, IamUserTenantStatus status) {
        return new IamUserTenant(5000L + tenantId, USER_ID, tenantId, status, NOW, NOW);
    }

    private static final class FixedTenantRepository implements IamTenantRepository {
        private final List<IamTenant> values;
        private IamUserTenantRepository memberships;
        private IamAppClientRepository apps;

        private FixedTenantRepository(List<IamTenant> values) { this.values = values; }

        @Override
        public List<IamTenant> findActiveForUserApp(Long userId, Long appId) {
            Set<Long> ids = memberships.findActiveByUserId(userId).stream()
                    .map(IamUserTenant::tenantId).collect(java.util.stream.Collectors.toSet());
            return values.stream().filter(tenant -> ids.contains(tenant.tenantId()))
                    .filter(tenant -> tenant.status() == IamTenantStatus.ACTIVE)
                    .filter(tenant -> apps.isTenantAppActive(tenant.tenantId(), appId))
                    .sorted(java.util.Comparator.comparing(IamTenant::tenantId)).toList();
        }

        @Override
        public void save(IamTenant tenant) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public Optional<IamTenant> findById(Long tenantId) {
            return values.stream().filter(value -> value.tenantId().equals(tenantId)).findFirst();
        }

        @Override
        public Optional<IamTenant> findByCode(String tenantCode) {
            return values.stream().filter(value -> value.tenantCode().equals(tenantCode)).findFirst();
        }

        @Override
        public List<IamTenant> findAll() {
            return values;
        }

        @Override
        public void delete(Long tenantId) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public io.saasforge.iam.port.IamTenantCandidatePage pageCandidates(Long appId, String keyword, java.util.List<Long> ids, long offset, int limit) {
                throw new UnsupportedOperationException("pageCandidates is not implemented");
            }

        @Override
        public java.util.Set<Long> findActiveTenantIdsByAppId(Long appId) {
                throw new UnsupportedOperationException("findActiveTenantIdsByAppId is not implemented");
            }
    }

    private static IamTenantRepository tenants(IamTenant... values) {
        return new FixedTenantRepository(List.of(values));
    }

    private record FixedUserRepository(IamUser value) implements IamUserRepository {
        @Override
        public boolean update(IamUser user, long expectedVersion) {
            var previous = findById(user.userId());
            if (previous.isEmpty() || previous.get().versionNo() != expectedVersion) {
                return false;
            }
            if (user.versionNo() == expectedVersion) {
                return true;
            }
            insert(user);
            return true;
        }

        @Override
        public void insert(IamUser user) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public Optional<IamUser> findById(Long userId) {
            return Optional.ofNullable(value).filter(user -> user.userId().equals(userId));
        }

        @Override
        public Optional<IamUser> findByAccount(String account) {
            return Optional.ofNullable(value).filter(user -> accountMatches(user, account));
        }

        @Override
        public io.saasforge.iam.port.IamUserSearchPage pageActive(String keyword, long offset, int limit) {
                throw new UnsupportedOperationException("pageActive is not implemented");
            }
    }

    private static final class RecordingUserRepository implements IamUserRepository {
        private IamUser value;

        private RecordingUserRepository(IamUser value) {
            this.value = value;
        }

        @Override
        public boolean update(IamUser user, long expectedVersion) {
            var previous = findById(user.userId());
            if (previous.isEmpty() || previous.get().versionNo() != expectedVersion) {
                return false;
            }
            if (user.versionNo() == expectedVersion) {
                return true;
            }
            insert(user);
            return true;
        }

        @Override
        public void insert(IamUser user) {
            value = user;
        }

        @Override
        public Optional<IamUser> findById(Long userId) {
            return Optional.ofNullable(value).filter(user -> user.userId().equals(userId));
        }

        @Override
        public Optional<IamUser> findByAccount(String account) {
            return Optional.ofNullable(value).filter(user -> accountMatches(user, account));
        }

        @Override
        public io.saasforge.iam.port.IamUserSearchPage pageActive(String keyword, long offset, int limit) {
                throw new UnsupportedOperationException("pageActive is not implemented");
            }
    }

    private record FixedMembershipRepository(List<IamUserTenant> values) implements IamUserTenantRepository {
        @Override
        public void save(IamUserTenant membership) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public List<IamUserTenant> findByUserId(Long userId) {
            return values.stream().filter(value -> value.userId().equals(userId)).toList();
        }

        @Override
        public List<IamUserTenant> findActiveByUserId(Long userId) {
            return findByUserId(userId).stream().filter(IamUserTenant::active).toList();
        }

        @Override
        public Optional<IamUserTenant> findActive(Long userId, Long tenantId) {
            return findActiveByUserId(userId).stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .findFirst();
        }

        @Override
        public List<IamUserTenant> findByTenantId(Long tenantId) {
            return values.stream().filter(value -> value.tenantId().equals(tenantId)).toList();
        }

        @Override
        public void deleteByTenantId(Long tenantId) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public java.util.Optional<io.saasforge.iam.core.tenant.IamUserTenant> find(Long userId, Long tenantId) {
                throw new UnsupportedOperationException("find is not implemented");
            }
    }

    private static IamUserTenantRepository memberships(IamUserTenant... values) {
        return new FixedMembershipRepository(List.of(values));
    }

    private static IamAppClientRepository appRepository(Long appId, Long... activeTenantIds) {
        return new IamAppClientRepository() {
            private final Set<Long> activeTenants = Set.of(activeTenantIds);

            @Override
            public Optional<io.saasforge.iam.core.app.IamAppClient> findByClientCode(String clientCode) {
                return Optional.empty();
            }

            @Override
            public boolean isTenantAppActive(Long tenantId, Long requestedAppId) {
                return appId.equals(requestedAppId) && activeTenants.contains(tenantId);
            }

            @Override
            public List<TenantContext> filterTenantsWithActiveApp(List<TenantContext> tenants, Long requestedAppId) {
                if (!appId.equals(requestedAppId)) {
                    return List.of();
                }
                return tenants.stream().filter(tenant -> activeTenants.contains(tenant.tenantId())).toList();
            }
        };
    }

    private static final class RecordingAccessRepository implements IamAccessRepository {
        @Override
        public io.saasforge.iam.core.access.IamAccessProfile findAccessProfile(
                Long tenantId, io.saasforge.iam.core.user.IamUser user, Long appId) {
            return findAccessProfile(tenantId, user.userId(), appId);
        }

        private final IamUser user;
        private final List<IamDataScopeGrant> dataScopes;
        private final List<AccessLookup> lookups = new ArrayList<>();

        private RecordingAccessRepository(IamUser user) {
            this(user, List.of());
        }

        private RecordingAccessRepository(IamUser user, List<IamDataScopeGrant> dataScopes) {
            this.user = user;
            this.dataScopes = dataScopes;
        }

        @Override
        public IamAccessProfile findAccessProfile(Long tenantId, Long userId, Long appId) {
            lookups.add(new AccessLookup(tenantId, userId, appId));
            return new IamAccessProfile(user, Set.of(), Set.of(), dataScopes, null, Set.of(), Set.of());
        }

        private List<AccessLookup> lookups() {
            return List.copyOf(lookups);
        }

        @Override
        public void saveRole(IamRole role) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public boolean updatePermission(IamPermission permission, long expectedVersionNo) {
            throw new UnsupportedOperationException("permission maintenance is not used in this fixture");
        }

        @Override
        public void insertPermission(IamPermission permission) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public Optional<IamRole> findRoleById(Long tenantId, Long roleId) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public Optional<IamPermission> findPermissionById(Long tenantId, Long appId, Long permissionId) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public List<IamRole> findRoles(Long tenantId) {
            throw new UnsupportedOperationException("not used");
        }

        private List<IamPermission> permissionsForTenant(Long tenantId) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public void removeRolePermissions(Long tenantId, Long roleId, List<Long> permissionIds) {
            throw new UnsupportedOperationException("unused by this fixture");
        }

        @Override
        public void replaceRolePermissions(Long tenantId, Long roleId, List<IamRolePermissionGrant> grants) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public void replaceUserRoles(Long tenantId, Long userId, List<IamUserRoleGrant> grants) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamRole> findRoleByCode(Long tenantId, String roleCode) {
                throw new UnsupportedOperationException("findRoleByCode is not implemented");
            }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamRole> lockRoleById(Long tenantId, Long roleId) {
                throw new UnsupportedOperationException("lockRoleById is not implemented");
            }

        @Override
        public java.util.Optional<io.saasforge.iam.core.user.IamUser> findUserById(Long tenantId, Long userId) {
                throw new UnsupportedOperationException("findUserById is not implemented");
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamRole> findRolesByUserId(Long tenantId, Long userId) {
                throw new UnsupportedOperationException("findRolesByUserId is not implemented");
            }

        @Override
        public io.saasforge.iam.application.IamRoleUserPage findRoleUsers(io.saasforge.iam.application.IamRoleUserQuery query) {
                throw new UnsupportedOperationException("findRoleUsers is not implemented");
            }

        @Override
        public boolean userHasRole(Long tenantId, Long userId, Long roleId) {
                throw new UnsupportedOperationException("userHasRole is not implemented");
            }

        @Override
        public long countActiveUsersByRoleCode(Long tenantId, String roleCode) {
                throw new UnsupportedOperationException("countActiveUsersByRoleCode is not implemented");
            }

        @Override
        public long countUserRoles(Long tenantId, Long roleId) {
                throw new UnsupportedOperationException("countUserRoles is not implemented");
            }

        @Override
        public void deleteRole(Long tenantId, Long roleId, IamScopeChangeSource source) {
                throw new UnsupportedOperationException("deleteRole is not implemented");
            }

        @Override
        public void deleteUserRolesByTenantId(Long tenantId) {
                throw new UnsupportedOperationException("deleteUserRolesByTenantId is not implemented");
            }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamPermission> findPermissionForMetadataOwner(
                io.saasforge.metadata.MetadataScope scope, Long appId, Long tenantId, String code) {
            return findPermissions(tenantId, appId, null).stream()
                    .filter(permission -> permission.permissionCode().equals(code))
                    .filter(permission -> permission.metadataScope() == io.saasforge.metadata.MetadataScope.GLOBAL
                            || scope != io.saasforge.metadata.MetadataScope.GLOBAL
                            && permission.metadataScope() == io.saasforge.metadata.MetadataScope.APP
                            && java.util.Objects.equals(permission.appId(), appId)
                            || scope == io.saasforge.metadata.MetadataScope.TENANT
                            && java.util.Objects.equals(permission.appId(), appId) && java.util.Objects.equals(permission.tenantId(), tenantId))
                    .sorted(java.util.Comparator.comparingInt(permission -> -permission.metadataScope().ordinal())).findFirst();
        }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamPermission> findPermissionByCode(Long tenantId, Long appId, String permissionCode) {
                throw new UnsupportedOperationException("findPermissionByCode is not implemented");
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamPermission> findPermissions(Long tenantId, Long appId, io.saasforge.iam.core.access.IamPermissionType permissionType) {
                throw new UnsupportedOperationException("permission queries require an app-scoped implementation");
            }

        @Override
        public java.util.List<Long> findRolePermissionIds(Long tenantId, Long roleId) {
                return java.util.List.of();
            }

        @Override
        public java.util.Set<String> findApiKeyEnabledPermissionCodes(Long tenantId, Long appId) {
                return java.util.Set.of();
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamUserRoleGrant> addUserRoles(java.util.List<io.saasforge.iam.core.access.IamUserRoleGrant> grants) {
                throw new UnsupportedOperationException("addUserRoles is not implemented");
            }

        @Override
        public void removeUserRole(Long tenantId, Long userId, Long roleId) {
                throw new UnsupportedOperationException("removeUserRole is not implemented");
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamDataScope> findDataScopes(Long tenantId) {
                throw new UnsupportedOperationException("findDataScopes is not implemented");
            }

        @Override
        public void saveDataScope(io.saasforge.iam.core.access.IamDataScope dataScope) {
                throw new UnsupportedOperationException("saveDataScope is not implemented");
            }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamDataScope> findDataScope(
                    Long tenantId,
                    String resourceCode,
                    io.saasforge.security.DataScopeType scopeType,
                    String bindingType,
                    String bindingId
            ) {
                throw new UnsupportedOperationException("findDataScope is not implemented");
            }

        @Override
        public java.util.List<Long> findRoleDataScopeIds(Long tenantId, Long roleId) {
                throw new UnsupportedOperationException("findRoleDataScopeIds is not implemented");
            }

        @Override
        public void changeRoleDataScopes(Long tenantId, Long roleId, java.util.List<Long> removedScopeIds,
                java.util.List<io.saasforge.iam.core.access.IamRoleDataScopeGrant> grants, IamScopeChangeSource source) {
                throw new UnsupportedOperationException("changeRoleDataScopes is not implemented");
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamRolePermissionGrant> addRolePermissions(java.util.List<io.saasforge.iam.core.access.IamRolePermissionGrant> grants) {
                throw new UnsupportedOperationException("addRolePermissions is not implemented");
            }
    }

    private record AccessLookup(Long tenantId, Long userId, Long appId) {
    }

    private static boolean accountMatches(IamUser user, String account) {
        return Stream.of(user.username(), user.mobile(), user.email())
                .anyMatch(identifier -> identifier != null && identifier.equals(account));
    }

    private static final class PlainTextPasswordHasher implements PasswordHasher {
        @Override
        public String hash(String rawPassword) {
            return "hashed-" + rawPassword;
        }

        @Override
        public boolean matches(String rawPassword, String passwordHash) {
            if (passwordHash == null) {
                throw new AssertionError("Directory-only password login must reject before invoking the hasher");
            }
            return hash(rawPassword).equals(passwordHash);
        }
    }
}
