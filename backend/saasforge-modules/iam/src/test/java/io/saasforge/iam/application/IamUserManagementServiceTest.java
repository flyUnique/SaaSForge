package io.saasforge.iam.application;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import io.saasforge.error.ApplicationException;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.IamUserAccountConflictException;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.iam.port.PasswordHasher;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IamUserManagementServiceTest {

    private static final Long TENANT_ID = 1L;
    private static final Long ACTOR_ID = 1001L;
    private static final Long NEW_USER_ID = 1003L;
    private static final Long NEW_MEMBERSHIP_ID = 5001L;
    private static final Instant NOW = Instant.parse("2026-07-10T00:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void createsActiveUserInSecurityContextTenantWithHashedPassword() {
        RecordingUserRepository userRepository = new RecordingUserRepository();
        RecordingMembershipRepository membershipRepository = new RecordingMembershipRepository(true);
        IamUserManagementService service = service(userRepository, membershipRepository);

        IamUser created = service.createUser(new CreateIamUserCommand(
                securityContext(),
                IamUserType.INTERNAL,
                "ops",
                "13900000000",
                "ops@example.com",
                "secret",
                "Ops User"
        ));

        assertThat(created.userId()).isEqualTo(NEW_USER_ID);
        assertThat(created.userType()).isEqualTo(IamUserType.INTERNAL);
        assertThat(created.username()).isEqualTo("ops");
        assertThat(created.mobile()).isEqualTo("13900000000");
        assertThat(created.email()).isEqualTo("ops@example.com");
        assertThat(created.passwordHash()).isEqualTo("hashed-secret");
        assertThat(created.displayName()).isEqualTo("Ops User");
        assertThat(created.status()).isEqualTo(IamUserStatus.ACTIVE);
        assertThat(created.mfaEnabled()).isFalse();
        assertThat(created.createdAt()).isEqualTo(NOW);
        assertThat(created.updatedAt()).isEqualTo(NOW);
        assertThat(userRepository.saved).containsExactly(created);
        assertThat(membershipRepository.saved).containsExactly(new IamUserTenant(
                NEW_MEMBERSHIP_ID,
                NEW_USER_ID,
                TENANT_ID,
                IamUserTenantStatus.ACTIVE,
                NOW,
                NOW
        ));
    }

    @Test
    void systemPrincipalCreatesChannelUserWithoutActorMembership() {
        RecordingUserRepository userRepository = new RecordingUserRepository();
        RecordingMembershipRepository membershipRepository = new RecordingMembershipRepository(false);
        IamUserManagementService service = service(userRepository, membershipRepository);

        IamUser created = service.createUser(new CreateIamUserCommand(
                systemContext(),
                IamUserType.EXTERNAL,
                "agent@example.com",
                "85260000000",
                "agent@example.com",
                "AGT001",
                "渠道代理"
        ));

        assertThat(created.userId()).isEqualTo(NEW_USER_ID);
        assertThat(created.userType()).isEqualTo(IamUserType.EXTERNAL);
        assertThat(created.username()).isEqualTo("agent@example.com");
        assertThat(created.mobile()).isEqualTo("85260000000");
        assertThat(created.email()).isEqualTo("agent@example.com");
        assertThat(created.passwordHash()).isEqualTo("hashed-AGT001");
        assertThat(membershipRepository.saved).containsExactly(new IamUserTenant(
                NEW_MEMBERSHIP_ID,
                NEW_USER_ID,
                TENANT_ID,
                IamUserTenantStatus.ACTIVE,
                NOW,
                NOW
        ));
    }

    @Test
    void trimsAccountIdentifiersAndUsesFirstAvailableDisplayName() {
        RecordingUserRepository userRepository = new RecordingUserRepository();
        IamUserManagementService service = service(userRepository, new RecordingMembershipRepository(true));

        IamUser created = service.createUser(new CreateIamUserCommand(
                securityContext(),
                IamUserType.INTERNAL,
                "  ops  ",
                "  ",
                null,
                "secret",
                "  "
        ));

        assertThat(created.username()).isEqualTo("ops");
        assertThat(created.mobile()).isNull();
        assertThat(created.email()).isNull();
        assertThat(created.displayName()).isEqualTo("ops");
    }

    @Test
    void rejectsAccountIdentifierAlreadyUsedByAnyTenant() {
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.saved.add(existingUser());
        IamUserManagementService service = service(userRepository, new RecordingMembershipRepository(true));

        assertConflict(service, "finance", null, null);
        assertConflict(service, null, "13800000000", null);
        assertConflict(service, null, null, "finance@example.com");
    }

    @Test
    void mapsAtomicRepositoryConflictToAccountConflictResponse() {
        IamUserManagementService service = service(
                new ConflictingUserRepository(),
                new RecordingMembershipRepository(true)
        );

        assertConflict(service, "ops", null, null);
    }

    @Test
    void updatesOnlyProfileFieldsAndAllowsExistingUsersOwnIdentifiers() {
        RecordingUserRepository userRepository = new RecordingUserRepository();
        IamUser existing = existingUser();
        userRepository.saved.add(existing);
        IamUserManagementService service = service(userRepository, new RecordingMembershipRepository(true));

        IamUser updated = service.updateUserProfile(
                securityContext(),
                existing.userId(),
                " 13900000001 ",
                existing.email(),
                " Updated Finance "
        );

        assertThat(updated.username()).isEqualTo(existing.username());
        assertThat(updated.userType()).isEqualTo(existing.userType());
        assertThat(updated.passwordHash()).isEqualTo(existing.passwordHash());
        assertThat(updated.mobile()).isEqualTo("13900000001");
        assertThat(updated.email()).isEqualTo(existing.email());
        assertThat(updated.displayName()).isEqualTo("Updated Finance");
        assertThat(updated.updatedAt()).isEqualTo(NOW);
        assertThat(userRepository.findById(existing.userId())).contains(updated);
    }

    @Test
    void rejectsProfileIdentifierUsedByAnotherUser() {
        RecordingUserRepository userRepository = new RecordingUserRepository();
        IamUser existing = existingUser();
        userRepository.saved.add(existing);
        userRepository.saved.add(new IamUser(
                2002L,
                IamUserType.INTERNAL,
                "legal",
                "13800000001",
                "legal@example.com",
                "hashed-secret",
                "Legal",
                IamUserStatus.ACTIVE,
                false,
                null,
                NOW,
                NOW,
                MetadataMaintenanceActor.system("test:IamUserManagementServiceTest"),
                MetadataMaintenanceActor.system("test:IamUserManagementServiceTest"),
                0L));
        IamUserManagementService service = service(userRepository, new RecordingMembershipRepository(true));

        assertThatThrownBy(() -> service.updateUserProfile(
                securityContext(), existing.userId(), "13800000001", existing.email(), "Finance"
        ))
                .isInstanceOf(IamAccountConflictException.class)
                .extracting(ex -> ((ApplicationException) ex).errorCode())
                .isEqualTo("IAM_ACCOUNT_ALREADY_EXISTS");
    }

    @Test
    void systemPrincipalMaintainsUserStatusAndPasswordWithoutActorMembership() {
        RecordingUserRepository userRepository = new RecordingUserRepository();
        IamUser existing = existingChannelUser();
        userRepository.saved.add(existing);
        IamUserManagementService service = service(userRepository, new RecordingMembershipRepository(false));

        IamUser profile = service.updateUserProfile(
                systemContext(),
                existing.userId(),
                "85260000001",
                "agent-new@example.com",
                "渠道代理更新"
        );
        IamUser disabled = service.updateUserStatus(systemContext(), existing.userId(), IamUserStatus.DISABLED);
        IamUser reset = service.resetPassword(systemContext(), existing.userId(), "AGT999");

        assertThat(profile.mobile()).isEqualTo("85260000001");
        assertThat(profile.email()).isEqualTo("agent-new@example.com");
        assertThat(profile.displayName()).isEqualTo("渠道代理更新");
        assertThat(disabled.status()).isEqualTo(IamUserStatus.DISABLED);
        assertThat(reset.passwordHash()).isEqualTo("hashed-AGT999");
        assertThat(userRepository.findById(existing.userId())).get()
                .satisfies(user -> {
                    assertThat(user.status()).isEqualTo(IamUserStatus.DISABLED);
                    assertThat(user.passwordHash()).isEqualTo("hashed-AGT999");
                    assertThat(user.updatedAt()).isEqualTo(NOW);
                });
    }

    private void assertConflict(
            IamUserManagementService service,
            String username,
            String mobile,
            String email
    ) {
        assertThatThrownBy(() -> service.createUser(new CreateIamUserCommand(
                securityContext(),
                IamUserType.INTERNAL,
                username,
                mobile,
                email,
                "secret",
                "Duplicate"
        )))
                .isInstanceOf(IamAccountConflictException.class)
                .extracting(ex -> ((ApplicationException) ex).errorCode())
                .isEqualTo("IAM_ACCOUNT_ALREADY_EXISTS");
    }

    @Test
    void deniesCreateWhenActorHasNoActiveMembershipInCurrentTenant() {
        RecordingUserRepository userRepository = new RecordingUserRepository();
        IamUserManagementService service = service(userRepository, new RecordingMembershipRepository(false));

        assertThatThrownBy(() -> service.createUser(new CreateIamUserCommand(
                securityContext(),
                IamUserType.INTERNAL,
                "ops",
                null,
                null,
                "secret",
                "Ops"
        )))
                .isInstanceOf(IamTenantAccessDeniedException.class)
                .extracting(ex -> ((ApplicationException) ex).errorCode())
                .isEqualTo("AUTH_TENANT_DENIED");
        assertThat(userRepository.saved).isEmpty();
    }

    private IamUserManagementService service(
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository
    ) {
        return new IamUserManagementService(
                new IamTenantService(new ActiveTenantRepository()),
                userRepository,
                membershipRepository,
                new TestPasswordHasher(),
                new SequentialIdSupplier(NEW_USER_ID, NEW_MEMBERSHIP_ID),
                clock
        );
    }

    private static final class ConflictingUserRepository implements IamUserRepository {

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
            throw new IamUserAccountConflictException(new IllegalStateException("duplicate identifier"));
        }

        @Override
        public Optional<IamUser> findById(Long userId) {
            return Optional.empty();
        }

        @Override
        public Optional<IamUser> findByAccount(String account) {
            return Optional.empty();
        }

        @Override
        public io.saasforge.iam.port.IamUserSearchPage pageActive(String keyword, long offset, int limit) {
                throw new UnsupportedOperationException("pageActive is not implemented");
            }
    }

    private SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "platform", "PLATFORM", "Platform", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, ACTOR_ID, "Administrator", "INTERNAL"),
                Set.of("SUPER_ADMIN"),
                Set.of(),
                List.of(),
                "trace-1"
        );
    }

    private SecurityContext systemContext() {
        return SecurityContext.systemExecution(
                new TenantContext(TENANT_ID, "platform", "PLATFORM", "Platform", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                "trace-system", "event:channel-user-created:test", Set.of());
    }

    private IamUser existingUser() {
        return new IamUser(
                2001L,
                IamUserType.INTERNAL,
                "finance",
                "13800000000",
                "finance@example.com",
                "hashed-secret",
                "Finance",
                IamUserStatus.ACTIVE,
                false,
                null,
                NOW,
                NOW,
                MetadataMaintenanceActor.system("test:IamUserManagementServiceTest"),
                MetadataMaintenanceActor.system("test:IamUserManagementServiceTest"),
                0L);
    }

    private IamUser existingChannelUser() {
        return new IamUser(
                3001L,
                IamUserType.EXTERNAL,
                "agent@example.com",
                "85260000000",
                "agent@example.com",
                "hashed-AGT001",
                "渠道代理",
                IamUserStatus.ACTIVE,
                false,
                null,
                NOW,
                NOW,
                MetadataMaintenanceActor.system("test:IamUserManagementServiceTest"),
                MetadataMaintenanceActor.system("test:IamUserManagementServiceTest"),
                0L);
    }

    private static final class ActiveTenantRepository implements IamTenantRepository {
        @Override
        public java.util.List<IamTenant> findActiveForUserApp(Long userId, Long appId) {
            throw new UnsupportedOperationException("Authentication audience is not used by this fixture");
        }


        private final IamTenant tenant = new IamTenant(
                TENANT_ID,
                "platform",
                "Platform",
                IamTenantType.PLATFORM,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        );

        @Override
        public void save(IamTenant tenant) {
        }

        @Override
        public Optional<IamTenant> findById(Long tenantId) {
            return Optional.of(tenant).filter(value -> value.tenantId().equals(tenantId));
        }

        @Override
        public Optional<IamTenant> findByCode(String tenantCode) {
            return Optional.of(tenant).filter(value -> value.tenantCode().equals(tenantCode));
        }

        @Override
        public List<IamTenant> findAll() {
            return List.of(tenant);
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

    private static final class RecordingUserRepository implements IamUserRepository {

        private final List<IamUser> saved = new ArrayList<>();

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
            saved.removeIf(existing -> existing.userId().equals(user.userId()));
            saved.add(user);
        }

        @Override
        public Optional<IamUser> findById(Long userId) {
            return saved.stream()
                    .filter(user -> user.userId().equals(userId))
                    .findFirst();
        }

        @Override
        public Optional<IamUser> findByAccount(String account) {
            return saved.stream()
                    .filter(user -> account.equals(user.username())
                            || account.equals(user.mobile())
                            || account.equals(user.email()))
                    .findFirst();
        }

        @Override
        public io.saasforge.iam.port.IamUserSearchPage pageActive(String keyword, long offset, int limit) {
                throw new UnsupportedOperationException("pageActive is not implemented");
            }
    }

    private static final class RecordingMembershipRepository implements IamUserTenantRepository {

        private final boolean actorActive;
        private final List<IamUserTenant> saved = new ArrayList<>();

        private RecordingMembershipRepository(boolean actorActive) {
            this.actorActive = actorActive;
        }

        @Override
        public void save(IamUserTenant membership) {
            saved.add(membership);
        }

        @Override
        public List<IamUserTenant> findByUserId(Long userId) {
            return List.of();
        }

        @Override
        public List<IamUserTenant> findActiveByUserId(Long userId) {
            return findActive(userId, TENANT_ID).stream().toList();
        }

        @Override
        public Optional<IamUserTenant> findActive(Long userId, Long tenantId) {
            if (!actorActive || !ACTOR_ID.equals(userId) || !TENANT_ID.equals(tenantId)) {
                return Optional.empty();
            }
            return Optional.of(new IamUserTenant(9001L, ACTOR_ID, TENANT_ID,
                    IamUserTenantStatus.ACTIVE, NOW, NOW));
        }

        @Override
        public List<IamUserTenant> findByTenantId(Long tenantId) {
            return List.of();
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

    private static final class SequentialIdSupplier implements java.util.function.Supplier<Long> {

        private final List<Long> ids;
        private int index;

        private SequentialIdSupplier(Long... ids) {
            this.ids = List.of(ids);
        }

        @Override
        public Long get() {
            return ids.get(index++);
        }
    }

    private static final class TestPasswordHasher implements PasswordHasher {

        @Override
        public String hash(String rawPassword) {
            return "hashed-" + rawPassword;
        }

        @Override
        public boolean matches(String rawPassword, String passwordHash) {
            return ("hashed-" + rawPassword).equals(passwordHash);
        }
    }
}
