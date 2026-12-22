package io.saasforge.iam.application;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.core.access.IamAccessProfile;
import io.saasforge.iam.core.apikey.IamApiKey;
import io.saasforge.iam.core.apikey.IamApiKeyStatus;
import io.saasforge.iam.core.apikey.IamApiKeyType;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamApiKeyRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public class ApiKeyApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyApplicationService.class);

    private final IamTenantService tenantService;
    private final IamUserRepository userRepository;
    private final IamUserTenantRepository membershipRepository;
    private final IamAccessRepository accessRepository;
    private final IamApiKeyRepository apiKeyRepository;
    private final ApiKeyTokenService tokenService;
    private final AppContextResolver appContextResolver;
    private final Supplier<Long> apiKeyIdSupplier;
    private final Clock clock;

    public ApiKeyApplicationService(
            IamTenantService tenantService,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            IamAccessRepository accessRepository,
            IamApiKeyRepository apiKeyRepository,
            ApiKeyTokenService tokenService,
            AppContextResolver appContextResolver
    ) {
        this(
                tenantService,
                userRepository,
                membershipRepository,
                accessRepository,
                apiKeyRepository,
                tokenService,
                appContextResolver,
                MybatisPlusIdGenerator::nextId,
                Clock.systemUTC()
        );
    }

    public ApiKeyApplicationService(
            IamTenantService tenantService,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            IamAccessRepository accessRepository,
            IamApiKeyRepository apiKeyRepository,
            ApiKeyTokenService tokenService,
            AppContextResolver appContextResolver,
            Supplier<Long> apiKeyIdSupplier,
            Clock clock
    ) {
        this.tenantService = Objects.requireNonNull(tenantService, "tenantService must not be null");
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.membershipRepository = Objects.requireNonNull(
                membershipRepository,
                "membershipRepository must not be null"
        );
        this.accessRepository = Objects.requireNonNull(accessRepository, "accessRepository must not be null");
        this.apiKeyRepository = Objects.requireNonNull(apiKeyRepository, "apiKeyRepository must not be null");
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
        this.apiKeyIdSupplier = Objects.requireNonNull(apiKeyIdSupplier, "apiKeyIdSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public ApiKeyCreationResult createApiKey(CreateApiKeyCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        TenantContext tenantContext = tenantService.requireActiveTenantContext(command.tenantId());
        IamUser user = requireActiveUser(command.tenantId(), command.userId());
        Long appId = requirePositive(command.appId(), "appId");
        IamAccessProfile accessProfile = accessRepository.findAccessProfile(command.tenantId(), user, appId);
        Set<String> apiKeyEnabledPermissionCodes = accessRepository.findApiKeyEnabledPermissionCodes(
                command.tenantId(),
                appId
        );
        validateRequestedPermissions(
                command.permissionCodes(),
                accessProfile.permissionCodes(),
                apiKeyEnabledPermissionCodes
        );
        Set<String> permissions = effectiveRequestedPermissions(
                command.permissionCodes(),
                accessProfile.permissionCodes(),
                apiKeyEnabledPermissionCodes
        );
        validateLifecycle(command.keyType(), command.scenarioCode(), command.noExpiryReason(), command.expiresAt());

        Instant now = clock.instant();
        String rawApiKey = tokenService.generateRawApiKey();
        IamApiKey apiKey = new IamApiKey(
                tenantContext.tenantId(),
                appId,
                Objects.requireNonNull(apiKeyIdSupplier.get(), "generated apiKeyId must not be null"),
                user.userId(),
                command.keyName(),
                tokenService.keyPrefix(rawApiKey),
                tokenService.keyLast4(rawApiKey),
                tokenService.hash(rawApiKey),
                command.keyType(),
                command.scenarioCode(),
                command.noExpiryReason(),
                IamApiKeyStatus.ACTIVE,
                permissions,
                ordered(command.allowedIpCidrs()),
                command.expiresAt(),
                null,
                null,
                null,
                null,
                null,
                null,
                0,
                0,
                null,
                command.createdBy(),
                now,
                now,
                null,
                null
        );
        apiKeyRepository.save(apiKey);
        log.info(
                "apiKeyCreated tenantId={} appId={} apiKeyId={} userId={} keyType={} scenarioCode={} status={} permissionCount={} allowedIpCidrCount={} traceId={}",
                apiKey.tenantId(),
                apiKey.appId(),
                apiKey.apiKeyId(),
                apiKey.userId(),
                apiKey.keyType(),
                apiKey.scenarioCode(),
                apiKey.status(),
                apiKey.permissionCodes().size(),
                apiKey.allowedIpCidrs().size(),
                TraceContext.currentTraceId()
        );
        return new ApiKeyCreationResult(apiKey, rawApiKey);
    }

    @Transactional
    public ApiKeyCreationResult resetApiKey(ResetApiKeyCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireActiveMembership(command.operatorUserId(), command.tenantId());
        IamApiKey existing = requireApiKeyForUpdate(command.appId(), command.tenantId(), command.apiKeyId());
        ensureOwnedBy(existing, command.operatorUserId());
        if (existing.status() == IamApiKeyStatus.REVOKED) {
            throw ApiKeyAuthenticationException.disabled();
        }
        Instant now = clock.instant();
        String rawApiKey = tokenService.generateRawApiKey();
        Instant nextExpiresAt = existing.keyType() == IamApiKeyType.NO_EXPIRY
                ? null
                : command.expiresAt() == null ? existing.expiresAt() : command.expiresAt();
        IamApiKey reset = existing.withResetSecret(
                tokenService.keyPrefix(rawApiKey),
                tokenService.keyLast4(rawApiKey),
                tokenService.hash(rawApiKey),
                now,
                nextExpiresAt
        );
        apiKeyRepository.save(reset);
        log.info(
                "apiKeyReset tenantId={} apiKeyId={} userId={} keyType={} status={} expiresAt={} operatorUserId={} traceId={}",
                reset.tenantId(),
                reset.apiKeyId(),
                reset.userId(),
                reset.keyType(),
                reset.status(),
                reset.expiresAt(),
                command.operatorUserId(),
                TraceContext.currentTraceId()
        );
        return new ApiKeyCreationResult(reset, rawApiKey);
    }

    public SecurityContext authenticateApiKey(AuthenticateApiKeyCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        String rawApiKey = command.rawApiKey();
        if (rawApiKey == null || rawApiKey.isBlank()) {
            log.warn("apiKeyAuthenticationFailed reason={} traceId={}", "EMPTY_KEY", TraceContext.currentTraceId());
            throw ApiKeyAuthenticationException.failed();
        }
        String keyPrefix = tokenService.keyPrefix(rawApiKey);
        IamApiKey apiKey = apiKeyRepository.findByKeyPrefix(keyPrefix)
                .orElseThrow(() -> {
                    log.warn(
                            "apiKeyAuthenticationFailed reason={} traceId={}",
                            "KEY_NOT_FOUND",
                            TraceContext.currentTraceId()
                    );
                    return ApiKeyAuthenticationException.failed();
                });
        Instant now = clock.instant();
        if (!tokenService.matches(rawApiKey, apiKey.keyHash())) {
            apiKeyRepository.recordFailedUse(apiKey.withFailedUse(now, command.sourceIp(), "hash mismatch"));
            log.warn(
                    "apiKeyAuthenticationFailed tenantId={} apiKeyId={} userId={} reason={} traceId={}",
                    apiKey.tenantId(),
                    apiKey.apiKeyId(),
                    apiKey.userId(),
                    "HASH_MISMATCH",
                    TraceContext.currentTraceId()
            );
            throw ApiKeyAuthenticationException.failed();
        }
        if (apiKey.status() != IamApiKeyStatus.ACTIVE) {
            apiKeyRepository.recordFailedUse(apiKey.withFailedUse(now, command.sourceIp(), "inactive status"));
            log.warn(
                    "apiKeyAuthenticationFailed tenantId={} apiKeyId={} userId={} reason={} status={} traceId={}",
                    apiKey.tenantId(),
                    apiKey.apiKeyId(),
                    apiKey.userId(),
                    "INACTIVE_STATUS",
                    apiKey.status(),
                    TraceContext.currentTraceId()
            );
            throw ApiKeyAuthenticationException.disabled();
        }
        if (apiKey.isExpiredAt(now)) {
            IamApiKey expired = apiKey.withStatus(IamApiKeyStatus.EXPIRED, now, null);
            apiKeyRepository.markExpired(expired);
            log.warn(
                    "apiKeyAuthenticationFailed tenantId={} apiKeyId={} userId={} reason={} traceId={}",
                    apiKey.tenantId(),
                    apiKey.apiKeyId(),
                    apiKey.userId(),
                    "EXPIRED",
                    TraceContext.currentTraceId()
            );
            throw ApiKeyAuthenticationException.expired();
        }
        if (!apiKey.allowsSourceIp(command.sourceIp())) {
            apiKeyRepository.recordFailedUse(apiKey.withFailedUse(now, command.sourceIp(), "ip denied"));
            log.warn(
                    "apiKeyAuthenticationFailed tenantId={} apiKeyId={} userId={} reason={} traceId={}",
                    apiKey.tenantId(),
                    apiKey.apiKeyId(),
                    apiKey.userId(),
                    "IP_DENIED",
                    TraceContext.currentTraceId()
            );
            throw new ApiKeyAuthenticationException("API_KEY_IP_DENIED", "api key source ip is denied");
        }

        TenantContext tenantContext = tenantService.findActiveTenantContexts(apiKey.userId(), apiKey.appId()).stream()
                .filter(tenant -> apiKey.tenantId().equals(tenant.tenantId()))
                .findFirst().orElseThrow(ApiKeyAuthenticationException::failed);
        IamUser user = userRepository.findById(apiKey.userId())
                .filter(value -> value.status() == IamUserStatus.ACTIVE)
                .orElseThrow(ApiKeyAuthenticationException::failed);
        AppContext appContext;
        try {
            appContext = appContextResolver.requireAppContext(apiKey.appId());
        } catch (IllegalArgumentException exception) {
            throw ApiKeyAuthenticationException.failed();
        }
        IamAccessProfile accessProfile = accessRepository.findAccessProfile(
                apiKey.tenantId(),
                user,
                apiKey.appId()
        );
        Set<String> permissions = effectiveRequestedPermissions(
                apiKey.permissionCodes(),
                accessProfile.permissionCodes(),
                accessRepository.findApiKeyEnabledPermissionCodes(apiKey.tenantId(), apiKey.appId())
        );
        IamApiKey used = apiKey.withSuccessfulUse(now, command.sourceIp());
        if (!apiKeyRepository.recordSuccessfulUse(used)) {
            throw ApiKeyAuthenticationException.failed();
        }
        log.info(
                "apiKeyAuthenticated tenantId={} apiKeyId={} userId={} permissionCount={} traceId={}",
                used.tenantId(),
                used.apiKeyId(),
                used.userId(),
                permissions.size(),
                TraceContext.currentTraceId()
        );
        return toSecurityContext(tenantContext, appContext, accessProfile, user, permissions);
    }

    public List<IamApiKey> listUserApiKeys(Long appId, Long tenantId, Long userId) {
        requireActiveMembership(userId, tenantId);
        return apiKeyRepository.findByUser(requirePositive(appId, "appId"), tenantId, userId);
    }

    public IamApiKey getUserApiKey(Long appId, Long tenantId, Long userId, Long apiKeyId) {
        requireActiveMembership(userId, tenantId);
        IamApiKey apiKey = requireApiKey(appId, tenantId, apiKeyId);
        ensureOwnedBy(apiKey, userId);
        return apiKey;
    }

    @Transactional
    public IamApiKey updateApiKey(UpdateApiKeyCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireActiveMembership(command.operatorUserId(), command.tenantId());
        IamApiKey existing = requireApiKeyForUpdate(command.appId(), command.tenantId(), command.apiKeyId());
        ensureOwnedBy(existing, command.operatorUserId());
        if (existing.status() == IamApiKeyStatus.REVOKED) {
            throw ApiKeyAuthenticationException.disabled();
        }

        IamAccessProfile accessProfile = accessRepository.findAccessProfile(
                existing.tenantId(),
                existing.userId(),
                existing.appId()
        );
        Set<String> apiKeyEnabledPermissionCodes = accessRepository.findApiKeyEnabledPermissionCodes(
                existing.tenantId(),
                existing.appId()
        );
        if (command.permissionCodes() != null) {
            validateRequestedPermissions(
                    command.permissionCodes(),
                    accessProfile.permissionCodes(),
                    apiKeyEnabledPermissionCodes
            );
        }
        Set<String> requestedPermissions = command.permissionCodes() == null
                ? existing.permissionCodes()
                : command.permissionCodes();
        Set<String> permissions = effectiveRequestedPermissions(
                requestedPermissions,
                accessProfile.permissionCodes(),
                apiKeyEnabledPermissionCodes
        );
        Instant expiresAt = command.expiresAt() == null ? existing.expiresAt() : command.expiresAt();
        validateLifecycle(existing.keyType(), existing.scenarioCode(), existing.noExpiryReason(), expiresAt);
        IamApiKey updated = existing.withSettings(
                hasText(command.keyName()) ? command.keyName().trim() : existing.keyName(),
                permissions,
                command.allowedIpCidrs() == null ? existing.allowedIpCidrs() : ordered(command.allowedIpCidrs()),
                expiresAt,
                clock.instant()
        );
        apiKeyRepository.save(updated);
        log.info(
                "apiKeyUpdated tenantId={} apiKeyId={} userId={} keyType={} status={} permissionCount={} allowedIpCidrCount={} operatorUserId={} traceId={}",
                updated.tenantId(),
                updated.apiKeyId(),
                updated.userId(),
                updated.keyType(),
                updated.status(),
                updated.permissionCodes().size(),
                updated.allowedIpCidrs().size(),
                command.operatorUserId(),
                TraceContext.currentTraceId()
        );
        return updated;
    }

    @Transactional
    public void disableApiKey(Long appId, Long tenantId, Long apiKeyId, Long operatorUserId) {
        updateStatus(appId, tenantId, apiKeyId, IamApiKeyStatus.DISABLED, operatorUserId);
    }

    @Transactional
    public void enableApiKey(Long appId, Long tenantId, Long apiKeyId, Long operatorUserId) {
        updateStatus(appId, tenantId, apiKeyId, IamApiKeyStatus.ACTIVE, operatorUserId);
    }

    @Transactional
    public void revokeApiKey(Long appId, Long tenantId, Long apiKeyId, Long operatorUserId) {
        updateStatus(appId, tenantId, apiKeyId, IamApiKeyStatus.REVOKED, operatorUserId);
    }

    private void updateStatus(Long appId, Long tenantId, Long apiKeyId, IamApiKeyStatus status, Long operatorUserId) {
        requireActiveMembership(operatorUserId, tenantId);
        IamApiKey apiKey = requireApiKeyForUpdate(appId, tenantId, apiKeyId);
        ensureOwnedBy(apiKey, operatorUserId);
        IamApiKey updated = apiKey.withStatus(status, clock.instant(), operatorUserId);
        apiKeyRepository.save(updated);
        log.info(
                "apiKeyStatusChanged tenantId={} apiKeyId={} userId={} fromStatus={} toStatus={} operatorUserId={} traceId={}",
                updated.tenantId(),
                updated.apiKeyId(),
                updated.userId(),
                apiKey.status(),
                updated.status(),
                operatorUserId,
                TraceContext.currentTraceId()
        );
    }

    private IamApiKey requireApiKey(Long appId, Long tenantId, Long apiKeyId) {
        return apiKeyRepository.findById(requirePositive(appId, "appId"), tenantId, apiKeyId)
                .orElseThrow(() -> new ApplicationException(ErrorType.NOT_FOUND, "API_KEY_NOT_FOUND", "api key not found"));
    }

    private IamApiKey requireApiKeyForUpdate(Long appId, Long tenantId, Long apiKeyId) {
        return apiKeyRepository.findByIdForUpdate(requirePositive(appId, "appId"), tenantId, apiKeyId)
                .orElseThrow(() -> new ApplicationException(ErrorType.NOT_FOUND, "API_KEY_NOT_FOUND", "api key not found"));
    }

    private static void ensureOwnedBy(IamApiKey apiKey, Long userId) {
        if (userId != null && !apiKey.userId().equals(userId)) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "API_KEY_FORBIDDEN", "api key is not owned by current user");
        }
    }

    private IamUser requireActiveUser(Long tenantId, Long userId) {
        requireActiveMembership(userId, tenantId);
        IamUser user = userRepository.findById(userId)
                .orElseThrow(ApiKeyAuthenticationException::failed);
        if (user.status() != IamUserStatus.ACTIVE) {
            throw ApiKeyAuthenticationException.disabled();
        }
        return user;
    }

    private void requireActiveMembership(Long userId, Long tenantId) {
        membershipRepository.findActive(userId, tenantId)
                .orElseThrow(IamTenantAccessDeniedException::new);
    }

    private SecurityContext toSecurityContext(
            TenantContext tenantContext,
            AppContext appContext,
            IamAccessProfile accessProfile,
            IamUser user,
            Set<String> permissionCodes
    ) {
        return new SecurityContext(
                tenantContext,
                appContext,
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, user.userId(), user.displayName(), user.userType().name()),
                accessProfile.roleCodes(),
                permissionCodes,
                IamSecurityDataScopes.from(accessProfile.dataScopes()),
                accessProfile.primaryOrgId(),
                accessProfile.orgIds(),
                accessProfile.positionIds(),
                TraceContext.currentTraceId(),
                AuthenticationMethod.API_KEY
        );
    }

    private static Long requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static void validateLifecycle(
            IamApiKeyType keyType,
            String scenarioCode,
            String noExpiryReason,
            Instant expiresAt
    ) {
        Objects.requireNonNull(keyType, "keyType must not be null");
        if (keyType == IamApiKeyType.SHORT_TERM && expiresAt == null) {
            throw new IllegalArgumentException("expiresAt must not be null for short-term key");
        }
        if (keyType == IamApiKeyType.SCENARIO) {
            requireText(scenarioCode, "scenarioCode must not be blank for scenario key");
        }
        if (keyType == IamApiKeyType.NO_EXPIRY) {
            requireText(scenarioCode, "scenarioCode must not be blank for no-expiry key");
            requireText(noExpiryReason, "noExpiryReason must not be blank for no-expiry key");
            if (expiresAt != null) {
                throw new IllegalArgumentException("expiresAt must be null for no-expiry key");
            }
        }
    }

    private static Set<String> effectiveRequestedPermissions(
            Set<String> requested,
            Set<String> userPermissions,
            Set<String> apiKeyEnabledPermissions
    ) {
        LinkedHashSet<String> effective = new LinkedHashSet<>();
        for (String permissionCode : ordered(requested)) {
            if (containsMatchingPermission(userPermissions, permissionCode)
                    && containsMatchingPermission(apiKeyEnabledPermissions, permissionCode)) {
                effective.add(permissionCode);
            }
        }
        return Collections.unmodifiableSet(effective);
    }

    private static void validateRequestedPermissions(
            Set<String> requested,
            Set<String> userPermissions,
            Set<String> apiKeyEnabledPermissions
    ) {
        for (String permissionCode : ordered(requested)) {
            if (!containsMatchingPermission(userPermissions, permissionCode)
                    || !containsMatchingPermission(apiKeyEnabledPermissions, permissionCode)) {
                throw new ApplicationException(
                        ErrorType.BAD_REQUEST,
                        "API_KEY_PERMISSION_NOT_ALLOWED",
                        "api key permission is not allowed: " + permissionCode
                );
            }
        }
    }

    private static boolean containsMatchingPermission(Set<String> grantedPermissions, String requiredPermission) {
        return ordered(grantedPermissions).stream()
                .anyMatch(grantedPermission -> matchesPermission(grantedPermission, requiredPermission));
    }

    private static boolean matchesPermission(String grantedPermission, String requiredPermission) {
        if ("*".equals(grantedPermission) || Objects.equals(grantedPermission, requiredPermission)) {
            return true;
        }
        if (grantedPermission == null || !grantedPermission.endsWith(":*")) {
            return false;
        }
        String prefix = grantedPermission.substring(0, grantedPermission.length() - 1);
        return requiredPermission != null && requiredPermission.startsWith(prefix);
    }

    private static Set<String> ordered(Set<String> values) {
        if (values == null) {
            return Set.of();
        }
        LinkedHashSet<String> ordered = new LinkedHashSet<>(values);
        ordered.removeIf(value -> value == null || value.isBlank());
        return Collections.unmodifiableSet(ordered);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
