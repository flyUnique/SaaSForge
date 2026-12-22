package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamScopeChangeSource;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;


import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.core.access.IamAccessProfile;
import io.saasforge.iam.core.access.IamDataScopeGrant;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRolePermissionGrant;
import io.saasforge.iam.core.access.IamUserRoleGrant;
import io.saasforge.iam.core.apikey.IamApiKey;
import io.saasforge.iam.core.apikey.IamApiKeyStatus;
import io.saasforge.iam.core.apikey.IamApiKeyType;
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
import io.saasforge.iam.port.IamApiKeyRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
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

class ApiKeyApplicationServiceTest {

    private static final Long TENANT_ID = 1L;
    private static final Long APP_ID = 2L;
    private static final Long USER_ID = 1001L;
    private static final Long API_KEY_ID = 9001L;
    private static final Instant NOW = Instant.parse("2026-07-09T00:00:00Z");
    private static final AppContext APP_CONTEXT = new AppContext(APP_ID, "app-b", "Secondary App", 0L);

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private IamUser activeUser = new IamUser(
            USER_ID,
            IamUserType.INTERNAL,
            "api-user",
            null,
            "api-user@example.com",
            "hash",
            "API User",
            IamUserStatus.ACTIVE,
            false,
            null,
            NOW,
            NOW,
                MetadataMaintenanceActor.system("test:ApiKeyApplicationServiceTest"),
                MetadataMaintenanceActor.system("test:ApiKeyApplicationServiceTest"),
                0L);

    @Test
    void preservesExternalUserIdentityWhenAuthenticatingApiKey() {
        activeUser = new IamUser(USER_ID, IamUserType.EXTERNAL, "api-user", null,
                "api-user@example.com", "hash", "External User", IamUserStatus.ACTIVE,
                false, null, NOW, NOW,
                MetadataMaintenanceActor.system("test:ApiKeyApplicationServiceTest"),
                MetadataMaintenanceActor.system("test:ApiKeyApplicationServiceTest"),
                0L);
        ApiKeyApplicationService service = service(new RecordingApiKeyRepository(), tokenService("lex_key_external"));
        service.createApiKey(new CreateApiKeyCommand(APP_ID, TENANT_ID, USER_ID, "External integration",
                IamApiKeyType.SHORT_TERM, "INTEGRATION", null, Set.of("order:order:read"), Set.of(),
                NOW.plusSeconds(3600), USER_ID));

        SecurityContext context = service.authenticateApiKey(new AuthenticateApiKeyCommand("lex_key_external", "127.0.0.1"));

        assertThat(context.actor().userType()).isEqualTo("EXTERNAL");
    }

    @Test
    void createsShortTermKeyWithRawValueShownOnceAndRequestedPermissions() {
        RecordingApiKeyRepository apiKeyRepository = new RecordingApiKeyRepository();
        FixedAccessRepository accessRepository = new FixedAccessRepository();
        ApiKeyApplicationService service = service(apiKeyRepository, tokenService("lex_key_raw_1"), accessRepository);

        ApiKeyCreationResult result = service.createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Channel sync",
                IamApiKeyType.SHORT_TERM,
                "TEMPORARY_INTEGRATION",
                null,
                Set.of("order:order:read"),
                Set.of("203.0.113.10/32"),
                NOW.plusSeconds(3600),
                USER_ID
        ));

        assertThat(result.rawApiKey()).isEqualTo("lex_key_raw_1");
        assertThat(result.apiKey().keyHash()).isNotEqualTo("lex_key_raw_1");
        assertThat(result.apiKey().permissionCodes()).containsExactly("order:order:read");
        assertThat(result.apiKey().keyType()).isEqualTo(IamApiKeyType.SHORT_TERM);
        assertThat(result.apiKey().expiresAt()).isEqualTo(NOW.plusSeconds(3600));
        assertThat(result.apiKey().appId()).isEqualTo(APP_ID);
        assertThat(apiKeyRepository.saved).containsExactly(result.apiKey());
        assertThat(accessRepository.lastAccessProfileAppId).isEqualTo(APP_ID);
        assertThat(accessRepository.lastApiKeyPermissionAppId).isEqualTo(APP_ID);
    }

    @Test
    void keepsApiKeyPermissionWhenUserAndApiKeyEnabledWildcardsCoverRequestedPermission() {
        RecordingApiKeyRepository apiKeyRepository = new RecordingApiKeyRepository();
        ApiKeyApplicationService service = service(
                apiKeyRepository,
                tokenService("lex_key_raw_1"),
                new FixedAccessRepository(
                        Set.of("billing:payment-confirmation:*"),
                        Set.of("billing:payment-confirmation:*")
                )
        );

        ApiKeyCreationResult result = service.createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Receipt reader",
                IamApiKeyType.SHORT_TERM,
                "TEMPORARY_INTEGRATION",
                null,
                Set.of("billing:payment-confirmation:read"),
                Set.of(),
                NOW.plusSeconds(3600),
                USER_ID
        ));

        assertThat(result.apiKey().permissionCodes()).containsExactly("billing:payment-confirmation:read");
    }

    @Test
    void allowsSuperAdminToGrantAnyApiKeyEnabledPermissionWithoutExplicitPermissionGrants() {
        RecordingApiKeyRepository apiKeyRepository = new RecordingApiKeyRepository();
        ApiKeyApplicationService service = service(
                apiKeyRepository,
                tokenService("lex_key_raw_1"),
                new FixedAccessRepository(
                        Set.of(SecurityRoles.SUPER_ADMIN),
                        Set.of(),
                        Set.of("billing:coupon:publish")
                )
        );

        ApiKeyCreationResult result = service.createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Coupon publisher",
                IamApiKeyType.SHORT_TERM,
                "TEMPORARY_INTEGRATION",
                null,
                Set.of("billing:coupon:publish"),
                Set.of(),
                NOW.plusSeconds(3600),
                USER_ID
        ));

        assertThat(result.apiKey().permissionCodes()).containsExactly("billing:coupon:publish");
    }

    @Test
    void rejectsExplicitPermissionUpdateWhenPermissionIsNotEnabledForApiKeys() {
        RecordingApiKeyRepository apiKeyRepository = new RecordingApiKeyRepository();
        ApiKeyApplicationService service = service(
                apiKeyRepository,
                tokenService("lex_key_raw_1"),
                new FixedAccessRepository(
                        Set.of("order:order:read", "billing:payment-confirmation:*"),
                        Set.of("order:order:read")
                )
        );
        service.createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Order reader",
                IamApiKeyType.SHORT_TERM,
                "TEMPORARY_INTEGRATION",
                null,
                Set.of("order:order:read"),
                Set.of(),
                NOW.plusSeconds(3600),
                USER_ID
        ));

        assertThatThrownBy(() -> service.updateApiKey(new UpdateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                API_KEY_ID,
                USER_ID,
                null,
                Set.of("billing:payment-confirmation:*"),
                null,
                null
        ))).isInstanceOf(ApplicationException.class)
                .extracting(
                        exception -> ((ApplicationException) exception).errorCode(),
                        exception -> ((ApplicationException) exception).errorType()
                )
                .containsExactly("API_KEY_PERMISSION_NOT_ALLOWED", ErrorType.BAD_REQUEST);
        assertThat(apiKeyRepository.saved).hasSize(1);
        assertThat(apiKeyRepository.saved.getFirst().permissionCodes()).containsExactly("order:order:read");
    }

    @Test
    void rejectsApiKeyCreationWhenPermissionIsNotEnabledForApiKeys() {
        RecordingApiKeyRepository apiKeyRepository = new RecordingApiKeyRepository();
        ApiKeyApplicationService service = service(
                apiKeyRepository,
                tokenService("lex_key_raw_1"),
                new FixedAccessRepository(
                        Set.of("order:order:read", "billing:payment-confirmation:*"),
                        Set.of("order:order:read")
                )
        );

        assertThatThrownBy(() -> service.createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Receipt confirmer",
                IamApiKeyType.SHORT_TERM,
                "TEMPORARY_INTEGRATION",
                null,
                Set.of("billing:payment-confirmation:*"),
                Set.of(),
                NOW.plusSeconds(3600),
                USER_ID
        ))).isInstanceOf(ApplicationException.class)
                .extracting(
                        exception -> ((ApplicationException) exception).errorCode(),
                        exception -> ((ApplicationException) exception).errorType()
                )
                .containsExactly("API_KEY_PERMISSION_NOT_ALLOWED", ErrorType.BAD_REQUEST);
        assertThat(apiKeyRepository.saved).isEmpty();
    }

    @Test
    void createsNoExpiryKeyOnlyWhenScenarioAndReasonAreProvided() {
        ApiKeyApplicationService service = service(new RecordingApiKeyRepository(), tokenService("lex_key_raw_1"));

        assertThatThrownBy(() -> service.createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Long running sync",
                IamApiKeyType.NO_EXPIRY,
                "CHANNEL_SYNC",
                null,
                Set.of("order:order:read"),
                Set.of("203.0.113.10/32"),
                null,
                USER_ID
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("noExpiryReason must not be blank for no-expiry key");

        ApiKeyCreationResult result = service.createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Long running sync",
                IamApiKeyType.NO_EXPIRY,
                "CHANNEL_SYNC",
                "stable channel backend integration",
                Set.of("order:order:read"),
                Set.of("203.0.113.10/32"),
                null,
                USER_ID
        ));

        assertThat(result.apiKey().expiresAt()).isNull();
        assertThat(result.apiKey().noExpiryReason()).isEqualTo("stable channel backend integration");
    }

    @Test
    void authenticatesActiveKeyAndUsesIntersectionPermissions() {
        RecordingApiKeyRepository apiKeyRepository = new RecordingApiKeyRepository();
        FixedAccessRepository accessRepository = new FixedAccessRepository(
                Set.of("order:order:read", "workflow:node:approve"),
                Set.of("order:order:read", "workflow:node:approve")
        );
        ApiKeyApplicationService service = service(apiKeyRepository, tokenService("lex_key_raw_1"), accessRepository);
        service.createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Channel sync",
                IamApiKeyType.NO_EXPIRY,
                "CHANNEL_SYNC",
                "stable channel backend integration",
                Set.of("order:order:read", "workflow:node:approve"),
                Set.of("203.0.113.10/32"),
                null,
                USER_ID
        ));
        accessRepository.setPermissionCodes(Set.of("order:order:read"));

        SecurityContext context = service.authenticateApiKey(new AuthenticateApiKeyCommand(
                "lex_key_raw_1",
                "203.0.113.10"
        ));

        assertThat(context.actor().actorId()).isEqualTo(USER_ID);
        assertThat(context.appId()).isEqualTo(APP_ID);
        assertThat(context.permissionCodes()).containsExactly("order:order:read");
        assertThat(context.dataScopes()).containsExactly(
                new SecurityDataScope("order:order", DataScopeType.ASSIGNED, "channel-1"));
        assertThat(context.hasDataScope("order:order", DataScopeType.ALL)).isFalse();
        accessRepository.dataScopes = List.of(new IamDataScopeGrant("order:order", DataScopeType.ALL, null));
        assertThat(service.authenticateApiKey(new AuthenticateApiKeyCommand("lex_key_raw_1", "203.0.113.10"))
                .hasDataScope("order:order", DataScopeType.ALL)).isTrue();
        accessRepository.dataScopes = List.of();
        assertThat(service.authenticateApiKey(new AuthenticateApiKeyCommand("lex_key_raw_1", "203.0.113.10"))
                .dataScopes()).isEmpty();
        assertThat(apiKeyRepository.saved.getLast().lastUsedIp()).isEqualTo("203.0.113.10");
        assertThat(apiKeyRepository.saved.getLast().failureCount()).isZero();
        assertThat(accessRepository.lastAccessProfileAppId).isEqualTo(APP_ID);
        assertThat(accessRepository.lastApiKeyPermissionAppId).isEqualTo(APP_ID);
    }

    @Test
    void resetInvalidatesOldRawKeyAndKeepsTypeScenarioAndPermissions() {
        RecordingApiKeyRepository apiKeyRepository = new RecordingApiKeyRepository();
        ApiKeyApplicationService service = service(apiKeyRepository, tokenService("lex_key_raw_1", "lex_key_raw_2"));
        ApiKeyCreationResult created = service.createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Channel sync",
                IamApiKeyType.NO_EXPIRY,
                "CHANNEL_SYNC",
                "stable channel backend integration",
                Set.of("order:order:read"),
                Set.of("203.0.113.10/32"),
                null,
                USER_ID
        ));

        ApiKeyCreationResult reset = service.resetApiKey(new ResetApiKeyCommand(
                APP_ID,
                TENANT_ID,
                created.apiKey().apiKeyId(),
                USER_ID,
                null
        ));

        assertThat(reset.rawApiKey()).isEqualTo("lex_key_raw_2");
        assertThat(reset.apiKey().keyType()).isEqualTo(IamApiKeyType.NO_EXPIRY);
        assertThat(reset.apiKey().scenarioCode()).isEqualTo("CHANNEL_SYNC");
        assertThat(reset.apiKey().permissionCodes()).containsExactly("order:order:read");
        assertThat(reset.apiKey().resetCount()).isEqualTo(1);
        assertThatThrownBy(() -> service.authenticateApiKey(new AuthenticateApiKeyCommand(
                "lex_key_raw_1",
                "203.0.113.10"
        ))).isInstanceOf(ApiKeyAuthenticationException.class)
                .hasMessage("invalid api key");
    }

    @Test
    void deniesTenantScopedApiKeyCreationWithoutActiveMembership() {
        ApiKeyApplicationService service = service(
                new RecordingApiKeyRepository(),
                tokenService("lex_key_raw_1"),
                false
        );

        assertThatThrownBy(() -> service.createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Channel sync",
                IamApiKeyType.SHORT_TERM,
                "TEMPORARY_INTEGRATION",
                null,
                Set.of("order:order:read"),
                Set.of(),
                NOW.plusSeconds(3600),
                USER_ID
        ))).isInstanceOf(IamTenantAccessDeniedException.class);
    }

    @Test
    void hidesInactiveMembershipBehindGenericApiKeyAuthenticationFailure() {
        RecordingApiKeyRepository apiKeyRepository = new RecordingApiKeyRepository();
        service(apiKeyRepository, tokenService("lex_key_raw_1")).createApiKey(new CreateApiKeyCommand(
                APP_ID,
                TENANT_ID,
                USER_ID,
                "Channel sync",
                IamApiKeyType.NO_EXPIRY,
                "CHANNEL_SYNC",
                "stable channel backend integration",
                Set.of("order:order:read"),
                Set.of(),
                null,
                USER_ID
        ));

        ApiKeyApplicationService service = service(apiKeyRepository, tokenService("unused"), false);

        assertThatThrownBy(() -> service.authenticateApiKey(new AuthenticateApiKeyCommand(
                "lex_key_raw_1",
                "203.0.113.10"
        )))
                .isInstanceOf(ApiKeyAuthenticationException.class)
                .hasMessage("invalid api key")
                .extracting(exception -> ((ApiKeyAuthenticationException) exception).errorCode())
                .isEqualTo("API_KEY_AUTH_FAILED");
    }

    private ApiKeyApplicationService service(
            IamApiKeyRepository apiKeyRepository,
            ApiKeyTokenService tokenService
    ) {
        return service(apiKeyRepository, tokenService, true);
    }

    private ApiKeyApplicationService service(
            IamApiKeyRepository apiKeyRepository,
            ApiKeyTokenService tokenService,
            boolean activeMembership
    ) {
        return service(apiKeyRepository, tokenService, activeMembership, new FixedAccessRepository());
    }

    private ApiKeyApplicationService service(
            IamApiKeyRepository apiKeyRepository,
            ApiKeyTokenService tokenService,
            IamAccessRepository accessRepository
    ) {
        return service(apiKeyRepository, tokenService, true, accessRepository);
    }

    private ApiKeyApplicationService service(
            IamApiKeyRepository apiKeyRepository,
            ApiKeyTokenService tokenService,
            boolean activeMembership,
            IamAccessRepository accessRepository
    ) {
        return new ApiKeyApplicationService(
                new IamTenantService(new SingleTenantRepository(activeMembership)),
                new SingleUserRepository(activeUser),
                new SingleMembershipRepository(activeMembership),
                accessRepository,
                apiKeyRepository,
                tokenService,
                appId -> {
                    if (APP_ID.equals(appId)) {
                        return APP_CONTEXT;
                    }
                    throw new IllegalArgumentException("app not found: " + appId);
                },
                () -> API_KEY_ID,
                clock
        );
    }

    private static ApiKeyTokenService tokenService(String... rawValues) {
        return new ApiKeyTokenService("test-pepper", new SequentialRawKeySupplier(List.of(rawValues)));
    }

    private static final class RecordingApiKeyRepository implements IamApiKeyRepository {

        private final List<IamApiKey> saved = new ArrayList<>();

        @Override
        public void save(IamApiKey apiKey) {
            saved.removeIf(value -> value.apiKeyId().equals(apiKey.apiKeyId()));
            saved.add(apiKey);
        }

        @Override
        public boolean recordSuccessfulUse(IamApiKey used) {
            var current = findById(used.appId(), used.tenantId(), used.apiKeyId())
                    .filter(value -> value.keyHash().equals(used.keyHash()))
                    .filter(value -> value.status() == IamApiKeyStatus.ACTIVE)
                    .filter(value -> !value.isExpiredAt(used.lastUsedAt()));
            current.ifPresent(value -> save(value.withSuccessfulUse(used.lastUsedAt(), used.lastUsedIp())));
            return current.isPresent();
        }

        @Override
        public void recordFailedUse(IamApiKey failed) {
            findById(failed.appId(), failed.tenantId(), failed.apiKeyId())
                    .filter(value -> value.keyHash().equals(failed.keyHash()))
                    .ifPresent(value -> save(value.withFailedUse(failed.lastFailedAt(), null, failed.riskSummary())));
        }

        @Override
        public void markExpired(IamApiKey expired) {
            findById(expired.appId(), expired.tenantId(), expired.apiKeyId())
                    .filter(value -> value.keyHash().equals(expired.keyHash()))
                    .filter(value -> value.status() == IamApiKeyStatus.ACTIVE)
                    .filter(value -> value.isExpiredAt(expired.updatedAt()))
                    .ifPresent(value -> save(value.withStatus(
                            IamApiKeyStatus.EXPIRED, expired.updatedAt(), null)));
        }

        @Override
        public Optional<IamApiKey> findById(Long appId, Long tenantId, Long apiKeyId) {
            return saved.stream()
                    .filter(value -> value.appId().equals(appId))
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.apiKeyId().equals(apiKeyId))
                    .findFirst();
        }

        @Override
        public Optional<IamApiKey> findByIdForUpdate(Long appId, Long tenantId, Long apiKeyId) {
            return findById(appId, tenantId, apiKeyId);
        }

        @Override
        public List<IamApiKey> findByUser(Long appId, Long tenantId, Long userId) {
            return saved.stream()
                    .filter(value -> value.appId().equals(appId))
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.userId().equals(userId))
                    .toList();
        }

        @Override
        public Optional<IamApiKey> findByKeyPrefix(String keyPrefix) {
            return saved.stream()
                    .filter(value -> value.keyPrefix().equals(keyPrefix))
                    .findFirst();
        }
    }

    private static final class SingleTenantRepository implements IamTenantRepository {
        private final boolean activeMembership;

        private SingleTenantRepository(boolean activeMembership) {
            this.activeMembership = activeMembership;
        }

        @Override
        public java.util.List<IamTenant> findActiveForUserApp(Long userId, Long appId) {
            return activeMembership && USER_ID.equals(userId) && APP_ID.equals(appId)
                    ? findById(TENANT_ID).stream().toList() : List.of();
        }


        @Override
        public Optional<IamTenant> findById(Long tenantId) {
            if (!TENANT_ID.equals(tenantId)) {
                return Optional.empty();
            }
            return Optional.of(new IamTenant(
                    TENANT_ID,
                    "platform-default",
                    "Default Platform Tenant",
                    IamTenantType.PLATFORM,
                    IamTenantStatus.ACTIVE,
                    IamTenantIsolationMode.SHARED_SCHEMA,
                    NOW,
                    NOW
            ));
        }

        @Override
        public Optional<IamTenant> findByCode(String tenantCode) {
            return findById(TENANT_ID)
                    .filter(value -> value.tenantCode().equals(tenantCode));
        }

        @Override
        public void save(IamTenant tenant) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public List<IamTenant> findAll() {
            return findById(TENANT_ID).stream().toList();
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

    private static final class SingleUserRepository implements IamUserRepository {

        private final IamUser user;

        private SingleUserRepository(IamUser user) {
            this.user = user;
        }

        @Override
        public Optional<IamUser> findById(Long userId) {
            if (user.userId().equals(userId)) {
                return Optional.of(user);
            }
            return Optional.empty();
        }

        @Override
        public Optional<IamUser> findByAccount(String account) {
            return Optional.empty();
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
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public io.saasforge.iam.port.IamUserSearchPage pageActive(String keyword, long offset, int limit) {
                throw new UnsupportedOperationException("pageActive is not implemented");
            }
    }

    private static final class SingleMembershipRepository implements IamUserTenantRepository {

        private final boolean active;

        private SingleMembershipRepository(boolean active) {
            this.active = active;
        }

        @Override
        public void save(IamUserTenant membership) {
            throw new UnsupportedOperationException("not used");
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
            if (!active || !USER_ID.equals(userId) || !TENANT_ID.equals(tenantId)) {
                return Optional.empty();
            }
            return Optional.of(new IamUserTenant(
                    5001L, userId, tenantId, IamUserTenantStatus.ACTIVE, NOW, NOW
            ));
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

    private final class FixedAccessRepository implements IamAccessRepository {
        @Override
        public io.saasforge.iam.core.access.IamAccessProfile findAccessProfile(
                Long tenantId, io.saasforge.iam.core.user.IamUser user, Long appId) {
            return findAccessProfile(tenantId, user.userId(), appId);
        }


        private Set<String> permissionCodes;
        private Set<String> roleCodes;
        private Set<String> apiKeyEnabledPermissionCodes;
        private List<IamDataScopeGrant> dataScopes = List.of(
                new IamDataScopeGrant("order:order", DataScopeType.ASSIGNED, "channel-1"));
        private Long lastAccessProfileAppId;
        private Long lastApiKeyPermissionAppId;

        private FixedAccessRepository() {
            this(
                    Set.of("EXTERNAL"),
                    Set.of("order:order:read", "billing:bill:confirm"),
                    Set.of("order:order:read", "workflow:node:approve")
            );
        }

        private FixedAccessRepository(Set<String> permissionCodes, Set<String> apiKeyEnabledPermissionCodes) {
            this(Set.of("EXTERNAL"), permissionCodes, apiKeyEnabledPermissionCodes);
        }

        private FixedAccessRepository(
                Set<String> roleCodes,
                Set<String> permissionCodes,
                Set<String> apiKeyEnabledPermissionCodes
        ) {
            this.roleCodes = roleCodes;
            this.permissionCodes = permissionCodes;
            this.apiKeyEnabledPermissionCodes = apiKeyEnabledPermissionCodes;
        }

        private void setPermissionCodes(Set<String> permissionCodes) {
            this.permissionCodes = permissionCodes;
        }

        @Override
        public IamAccessProfile findAccessProfile(Long tenantId, Long userId, Long appId) {
            lastAccessProfileAppId = appId;
            return new IamAccessProfile(
                    activeUser,
                    roleCodes,
                    permissionCodes,
                    dataScopes,
                    null,
                    Set.of(),
                    Set.of()
            );
        }

        @Override
        public Set<String> findApiKeyEnabledPermissionCodes(Long tenantId, Long appId) {
            lastApiKeyPermissionAppId = appId;
            return apiKeyEnabledPermissionCodes;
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
            return Optional.empty();
        }

        @Override
        public Optional<IamPermission> findPermissionById(Long tenantId, Long appId, Long permissionId) {
            return Optional.empty();
        }

        @Override
        public List<IamRole> findRoles(Long tenantId) {
            return List.of();
        }

        private List<IamPermission> permissionsForTenant(Long tenantId) {
            return List.of();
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

    private static final class SequentialRawKeySupplier implements java.util.function.Supplier<String> {

        private final List<String> rawValues;
        private int index;

        private SequentialRawKeySupplier(List<String> rawValues) {
            this.rawValues = rawValues;
        }

        @Override
        public String get() {
            return rawValues.get(index++);
        }
    }
}
