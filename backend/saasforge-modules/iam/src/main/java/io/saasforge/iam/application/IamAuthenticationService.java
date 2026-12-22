package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamAccessProfile;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.iam.port.PasswordHasher;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.SecurityPrincipal;
import io.saasforge.security.TenantContext;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public class IamAuthenticationService {

    private static final String INVALID_CREDENTIALS_MESSAGE = "invalid credentials";
    private static final Logger log = LoggerFactory.getLogger(IamAuthenticationService.class);

    private final IamTenantService tenantService;
    private final IamUserRepository userRepository;
    private final IamUserTenantRepository membershipRepository;
    private final IamAccessRepository accessRepository;
    private final PasswordHasher passwordHasher;
    private final Clock clock;

    public IamAuthenticationService(
            IamTenantService tenantService,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            IamAccessRepository accessRepository,
            PasswordHasher passwordHasher
    ) {
        this(
                tenantService,
                userRepository,
                membershipRepository,
                accessRepository,
                passwordHasher,
                Clock.systemUTC()
        );
    }

    public IamAuthenticationService(
            IamTenantService tenantService,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            IamAccessRepository accessRepository,
            PasswordHasher passwordHasher,
            Clock clock
    ) {
        this.tenantService = Objects.requireNonNull(tenantService, "tenantService must not be null");
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.membershipRepository = Objects.requireNonNull(
                membershipRepository,
                "membershipRepository must not be null"
        );
        this.accessRepository = Objects.requireNonNull(accessRepository, "accessRepository must not be null");
        this.passwordHasher = Objects.requireNonNull(passwordHasher, "passwordHasher must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public AuthenticatedIamIdentity authenticateCredentials(LoginCommand command, Long appId) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        IamUser user;
        try {
            user = requireAuthenticatedUser(command);
        } catch (IamAuthenticationException exception) {
            log.warn(
                    "iamCredentialAuthenticationFailed reason={} traceId={}",
                    exception.getClass().getSimpleName(),
                    TraceContext.currentTraceId()
            );
            throw new IamAuthenticationException(INVALID_CREDENTIALS_MESSAGE, exception);
        }

        List<TenantContext> tenants = activeTenantContexts(user.userId(), appId);
        if (tenants.isEmpty()) {
            throw new IamTenantAccessDeniedException();
        }
        log.info(
                "iamCredentialAuthenticationSucceeded userId={} tenantCount={} traceId={}",
                user.userId(),
                tenants.size(),
                TraceContext.currentTraceId()
        );
        return new AuthenticatedIamIdentity(user.userId(), user.displayName(), tenants);
    }

    public Optional<IamOtpLoginCandidate> findOtpLoginCandidate(IamOtpLoginChannel channel, String account) {
        Objects.requireNonNull(channel, "channel must not be null");
        if (account == null || account.isBlank()) {
            return Optional.empty();
        }
        return userRepository.findByAccount(account.trim())
                .filter(user -> user.status() == IamUserStatus.ACTIVE)
                .flatMap(user -> otpRecipient(user, channel)
                        .map(address -> new IamOtpLoginCandidate(user.userId(), channel, address)));
    }

    public Optional<IamOtpLoginCandidate> findOtpLoginCandidateById(Long userId, IamOtpLoginChannel channel) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        return userRepository.findById(userId)
                .filter(user -> user.status() == IamUserStatus.ACTIVE)
                .flatMap(user -> otpRecipient(user, channel)
                        .map(address -> new IamOtpLoginCandidate(user.userId(), channel, address)));
    }

    private IamUser requireAuthenticatedUser(LoginCommand command) {
        IamUser user = userRepository.findByAccount(command.account())
                .orElseThrow(() -> new IamAuthenticationException(INVALID_CREDENTIALS_MESSAGE));
        if (user.passwordHash() == null || !passwordHasher.matches(command.password(), user.passwordHash())) {
            throw new IamAuthenticationException(INVALID_CREDENTIALS_MESSAGE);
        }
        if (user.status() != IamUserStatus.ACTIVE) {
            throw new IamAuthenticationException("account is not active");
        }
        return user;
    }

    private static Optional<String> otpRecipient(IamUser user, IamOtpLoginChannel channel) {
        String address = switch (channel) {
            case SMS -> user.mobile();
            case EMAIL -> user.email();
        };
        if (address == null || address.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(address.trim());
    }

    public SecurityContext createSecurityContext(Long userId, Long tenantId, AppContext appContext) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(appContext, "appContext must not be null");
        IamUser user = userRepository.findById(userId)
                .filter(value -> value.status() == IamUserStatus.ACTIVE)
                .orElseThrow(IamTenantAccessDeniedException::new);
        List<TenantContext> tenants = activeTenantContexts(userId, appContext.appId());
        TenantContext tenantContext = tenants.stream().filter(tenant -> tenant.tenantId().equals(tenantId))
                .findFirst().orElseThrow(IamTenantAccessDeniedException::new);
        Set<Long> tenantIds = tenants.stream().map(TenantContext::tenantId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        IamAccessProfile accessProfile = accessRepository.findAccessProfile(tenantId, user, appContext.appId());
        SecurityContext context = toSecurityContext(
                tenantContext,
                appContext,
                manageableTenantIds(tenantContext, tenantIds),
                user,
                accessProfile
        );
        log.info(
                "iamSecurityContextCreated tenantId={} userId={} roleCount={} permissionCount={} traceId={}",
                context.tenantId(),
                user.userId(),
                accessProfile.roleCodes().size(),
                accessProfile.permissionCodes().size(),
                context.traceId()
        );
        return context;
    }

    public void requireActiveTenantMembership(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.actor().actorType() != PrincipalType.SYS_USER) {
            throw new IamTenantAccessDeniedException();
        }
        Long userId = context.actor().actorId();
        Long tenantId = context.tenantId();
        userRepository.findById(userId)
                .filter(user -> user.status() == IamUserStatus.ACTIVE)
                .orElseThrow(IamTenantAccessDeniedException::new);
        membershipRepository.findActive(userId, tenantId)
                .orElseThrow(IamTenantAccessDeniedException::new);
        tenantService.requireActiveTenantContext(tenantId);
    }

    public List<TenantContext> availableTenants(Long userId, Long appId) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        userRepository.findById(userId)
                .filter(value -> value.status() == IamUserStatus.ACTIVE)
                .orElseThrow(IamTenantAccessDeniedException::new);
        List<TenantContext> tenants = activeTenantContexts(userId, appId);
        if (tenants.isEmpty()) {
            throw new IamTenantAccessDeniedException();
        }
        return tenants;
    }

    public void changeOwnPassword(ChangeOwnPasswordCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = SecurityContextHolder.requireContext();
        if (!context.actor().actorId().equals(command.userId())) {
            throw new IamTenantAccessDeniedException();
        }
        tenantService.requireActiveTenantContext(context.tenantId());
        membershipRepository.findActive(command.userId(), context.tenantId())
                .orElseThrow(IamTenantAccessDeniedException::new);
        IamUser user = userRepository.findById(command.userId())
                .orElseThrow(() -> new IamAuthenticationException("account not found"));
        if (user.status() != IamUserStatus.ACTIVE) {
            throw new IamAuthenticationException("account is not active");
        }
        if (user.passwordHash() == null || !passwordHasher.matches(command.currentPassword(), user.passwordHash())) {
            throw new IamInvalidCurrentPasswordException();
        }

        IamUserMaintenanceSupport.update(userRepository, user, user.withPasswordHash(
                passwordHasher.hash(command.newPassword()), IamUserMaintenanceSupport.actor(context), clock.instant()));
        log.info(
                "iamOwnPasswordChanged tenantId={} userId={} traceId={}",
                context.tenantId(),
                command.userId(),
                context.traceId()
        );
    }

    private SecurityContext toSecurityContext(
            TenantContext tenantContext,
            AppContext appContext,
            Set<Long> tenantIds,
            IamUser user,
            IamAccessProfile accessProfile
    ) {
        return new SecurityContext(
                tenantContext,
                appContext,
                tenantIds,
                io.saasforge.security.SecurityActor.authenticated(new SecurityPrincipal(PrincipalType.SYS_USER, user.userId(), user.displayName(), user.userType().name())),
                accessProfile.roleCodes(),
                accessProfile.permissionCodes(),
                IamSecurityDataScopes.from(accessProfile.dataScopes()),
                accessProfile.primaryOrgId(),
                accessProfile.orgIds(),
                accessProfile.positionIds(),
                TraceContext.currentTraceId()
        );
    }

    private List<TenantContext> activeTenantContexts(Long userId, Long appId) {
        return tenantService.findActiveTenantContexts(userId, appId);
    }

    private Set<Long> manageableTenantIds(TenantContext tenantContext, Set<Long> activeTenantIds) {
        if (canManageMultipleTenants(tenantContext)) {
            return activeTenantIds;
        }
        return Set.of(tenantContext.tenantId());
    }

    private boolean canManageMultipleTenants(TenantContext tenantContext) {
        try {
            return IamTenantType.valueOf(tenantContext.tenantType()).canManageMultipleTenants();
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

}
