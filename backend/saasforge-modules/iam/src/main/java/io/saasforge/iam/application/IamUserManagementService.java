package io.saasforge.iam.application;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.port.IamUserAccountConflictException;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.iam.port.PasswordHasher;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

public class IamUserManagementService {

    private static final Logger log = LoggerFactory.getLogger(IamUserManagementService.class);

    private final IamTenantService tenantService;
    private final IamUserRepository userRepository;
    private final IamUserTenantRepository membershipRepository;
    private final PasswordHasher passwordHasher;
    private final Supplier<Long> idSupplier;
    private final Clock clock;

    public IamUserManagementService(
            IamTenantService tenantService,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            PasswordHasher passwordHasher
    ) {
        this(
                tenantService,
                userRepository,
                membershipRepository,
                passwordHasher,
                MybatisPlusIdGenerator::nextId,
                Clock.systemUTC()
        );
    }

    public IamUserManagementService(
            IamTenantService tenantService,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            PasswordHasher passwordHasher,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this.tenantService = Objects.requireNonNull(tenantService, "tenantService must not be null");
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.membershipRepository = Objects.requireNonNull(
                membershipRepository,
                "membershipRepository must not be null"
        );
        this.passwordHasher = Objects.requireNonNull(passwordHasher, "passwordHasher must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public IamUser createUser(CreateIamUserCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Long tenantId = command.context().tenantId();
        tenantService.requireActiveTenantContext(tenantId);
        requireActorTenantAccess(command.context());
        ensureAccountAvailable(command.username());
        ensureAccountAvailable(command.mobile());
        ensureAccountAvailable(command.email());

        MetadataMaintenanceActor actor = IamUserMaintenanceSupport.actor(command.context());
        Instant now = clock.instant();
        Long userId = nextId("generated userId must not be null");
        IamUser user = new IamUser(
                userId,
                command.userType(),
                command.username(),
                command.mobile(),
                command.email(),
                passwordHasher.hash(command.password()),
                displayName(command),
                IamUserStatus.ACTIVE,
                false,
                null,
                now,
                now,
                actor,
                actor,
                0L
        );
        try {
            userRepository.insert(user);
        } catch (IamUserAccountConflictException exception) {
            throw new IamAccountConflictException(exception);
        }
        Long membershipId = nextId("generated membershipId must not be null");
        membershipRepository.save(new IamUserTenant(
                membershipId,
                userId,
                tenantId,
                IamUserTenantStatus.ACTIVE,
                now,
                now
        ));
        log.info(
                "iamUserCreated tenantId={} userId={} userType={} membershipId={} status={} traceId={}",
                tenantId,
                user.userId(),
                user.userType(),
                membershipId,
                user.status(),
                command.context().traceId()
        );
        return user;
    }

    @Transactional
    public IamUser updateUserProfile(
            SecurityContext context,
            Long userId,
            String mobile,
            String email,
            String displayName
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        requireActorTenantAccess(context);
        IamUser existing = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("user not found: " + userId));
        String normalizedMobile = trimToNull(mobile);
        String normalizedEmail = trimToNull(email);
        String normalizedDisplayName = trimToNull(displayName);
        if (normalizedDisplayName == null) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
        ensureAccountAvailable(normalizedMobile, userId);
        ensureAccountAvailable(normalizedEmail, userId);
        IamUser updated = existing.withProfile(normalizedMobile, normalizedEmail, normalizedDisplayName, IamUserMaintenanceSupport.actor(context), clock.instant());
        try {
            IamUserMaintenanceSupport.update(userRepository, existing, updated);
        } catch (IamUserAccountConflictException exception) {
            throw new IamAccountConflictException(exception);
        }
        log.info(
                "iamUserProfileUpdated tenantId={} userId={} operatorId={} status={} traceId={}",
                context.tenantId(),
                updated.userId(),
                context.actor().actorId(),
                updated.status(),
                context.traceId()
        );
        return updated;
    }

    @Transactional
    public IamUser updateUserStatus(SecurityContext context, Long userId, IamUserStatus status) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(status, "status must not be null");
        requireActorTenantAccess(context);
        IamUser existing = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("user not found: " + userId));
        IamUser updated = existing.withStatus(status, IamUserMaintenanceSupport.actor(context), clock.instant());
        IamUserMaintenanceSupport.update(userRepository, existing, updated);
        log.info(
                "iamUserStatusUpdated tenantId={} userId={} operatorId={} status={} traceId={}",
                context.tenantId(),
                updated.userId(),
                context.actor().actorId(),
                updated.status(),
                context.traceId()
        );
        return updated;
    }

    @Transactional
    public IamUser resetPassword(SecurityContext context, Long userId, String password) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("password must not be blank");
        }
        requireActorTenantAccess(context);
        IamUser existing = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("user not found: " + userId));
        IamUser updated = existing.withPasswordHash(passwordHasher.hash(password), IamUserMaintenanceSupport.actor(context), clock.instant());
        IamUserMaintenanceSupport.update(userRepository, existing, updated);
        log.info(
                "iamUserPasswordReset tenantId={} userId={} operatorId={} status={} traceId={}",
                context.tenantId(),
                updated.userId(),
                context.actor().actorId(),
                updated.status(),
                context.traceId()
        );
        return updated;
    }

    private void requireActorTenantAccess(SecurityContext context) {
        if (context.actor().actorType() == PrincipalType.SYSTEM) {
            return;
        }
        membershipRepository.findActive(context.actor().actorId(), context.tenantId())
                .orElseThrow(IamTenantAccessDeniedException::new);
    }

    private void ensureAccountAvailable(String account) {
        ensureAccountAvailable(account, null);
    }

    private void ensureAccountAvailable(String account, Long excludedUserId) {
        if (account != null && userRepository.findByAccount(account)
                .filter(user -> excludedUserId == null || !user.userId().equals(excludedUserId))
                .isPresent()) {
            throw new IamAccountConflictException();
        }
    }

    private Long nextId(String message) {
        return Objects.requireNonNull(idSupplier.get(), message);
    }

    private static String displayName(CreateIamUserCommand command) {
        if (command.displayName() != null) {
            return command.displayName();
        }
        if (command.username() != null) {
            return command.username();
        }
        if (command.mobile() != null) {
            return command.mobile();
        }
        return command.email();
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

}
