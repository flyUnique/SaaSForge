package io.saasforge.verification.application;

import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.verification.application.command.CreateGrantCommand;
import io.saasforge.verification.application.command.DeriveGrantCommand;
import io.saasforge.verification.application.result.DerivedGrantResult;
import io.saasforge.verification.application.result.GrantCreationResult;
import io.saasforge.verification.domain.VerificationGrant;
import io.saasforge.verification.domain.VerificationGrantType;
import io.saasforge.verification.domain.VerificationPurpose;
import io.saasforge.verification.port.VerificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

public class GrantApplicationService {

    private static final Logger log = LoggerFactory.getLogger(GrantApplicationService.class);

    public static final String DERIVE_GRANT_SCOPE = "verification:grant:derive";
    private final VerificationRepository repository;
    private final VerificationPurposePolicyRegistry policyRegistry;
    private final Supplier<Long> idSupplier;
    private final Supplier<String> grantCodeSupplier;
    private final Function<String, String> grantCodeHasher;
    private final Clock clock;

    public GrantApplicationService(
            VerificationRepository repository,
            VerificationPurposePolicyRegistry policyRegistry,
            Supplier<Long> idSupplier,
            Supplier<String> grantCodeSupplier,
            Function<String, String> grantCodeHasher,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.policyRegistry = Objects.requireNonNull(policyRegistry, "policyRegistry must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.grantCodeSupplier = Objects.requireNonNull(grantCodeSupplier, "grantCodeSupplier must not be null");
        this.grantCodeHasher = Objects.requireNonNull(grantCodeHasher, "grantCodeHasher must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public GrantCreationResult createGrant(CreateGrantCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireSysUser(command.context());
        VerificationPurpose purpose = Objects.requireNonNull(command.purpose(), "purpose must not be null");
        Set<String> scopes = command.scopes();
        if (scopes.isEmpty()) {
            throw new VerificationException(
                    io.saasforge.error.ErrorType.BAD_REQUEST,
                    "VERIFICATION_GRANT_SCOPE_REQUIRED",
                    "verification grant scope is required"
            );
        }
        Duration ttl = command.ttl();
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new VerificationException(
                    io.saasforge.error.ErrorType.BAD_REQUEST,
                    "VERIFICATION_GRANT_TTL_INVALID",
                "verification grant ttl is invalid"
            );
        }
        VerificationPurposePolicy policy = policyRegistry.requirePolicy(context.appId(), purpose);
        Instant now = clock.instant();
        String grantCode = requireGrantCode(grantCodeSupplier.get());
        VerificationGrant grant = createInitialGrant(context, purpose, scopes, ttl, policy, grantCode, now);
        repository.saveGrant(grant);
        log.info(
                "verificationGrantCreated tenantId={} sourceAppId={} grantId={} purpose={} grantType={} scopeCount={} expiresAt={} operatorId={} traceId={}",
                grant.tenantId(),
                grant.sourceAppId(),
                grant.id(),
                grant.purpose(),
                grant.grantType(),
                grant.scopes().size(),
                grant.expiresAt(),
                context.actor().actorId(),
                context.traceId()
        );
        return new GrantCreationResult(grant.id(), grantCode, grant.expiresAt(), grant.purpose(), grant.scopes());
    }

    @Transactional
    public DerivedGrantResult deriveSessionGrant(DeriveGrantCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireGrant(command.context());
        Instant now = clock.instant();
        VerificationGrant parentGrant = repository.findGrantById(context.tenantId(), context.actor().actorId())
                .orElseThrow(VerificationException::grantForbidden);
        VerificationPurpose purpose = parentGrant.purpose();
        if (!command.purpose().equals(purpose)) {
            throw VerificationException.grantForbidden();
        }
        VerificationPurposePolicy policy = requireGrantPolicy(context.appId(), purpose);
        Set<String> sessionScopes = policy.sessionGrantScopes();
        Duration sessionTtl = policy.sessionGrantTtl();
        if (parentGrant.grantType() != VerificationGrantType.ENTRY
                || !parentGrant.activeAt(now)
                || parentGrant.sourceAppId() == null
                || !parentGrant.sourceAppId().equals(context.appId())
                || !parentGrant.allows(purpose, DERIVE_GRANT_SCOPE, now)
                || sessionScopes.isEmpty()
                || sessionTtl == null
                || sessionTtl.isZero()
                || sessionTtl.isNegative()) {
            throw VerificationException.grantForbidden();
        }
        String grantCode = requireGrantCode(grantCodeSupplier.get());
        VerificationGrant sessionGrant = VerificationGrant.session(
                idSupplier.get(),
                context.tenantId(),
                context.appId(),
                parentGrant.id(),
                purpose,
                grantCodeHasher.apply(grantCode),
                sessionScopes,
                now.plus(sessionTtl),
                context.actor().actorType().name(),
                String.valueOf(context.actor().actorId()),
                now
        );
        repository.saveGrant(sessionGrant);
        log.info(
                "verificationSessionGrantDerived tenantId={} sourceAppId={} parentGrantId={} grantId={} purpose={} scopeCount={} expiresAt={} traceId={}",
                sessionGrant.tenantId(),
                sessionGrant.sourceAppId(),
                parentGrant.id(),
                sessionGrant.id(),
                sessionGrant.purpose(),
                sessionGrant.scopes().size(),
                sessionGrant.expiresAt(),
                context.traceId()
        );
        return new DerivedGrantResult(
                sessionGrant.id(),
                grantCode,
                sessionGrant.expiresAt(),
                sessionGrant.purpose(),
                sessionGrant.scopes()
        );
    }

    @Transactional
    public void revokeGrant(SecurityContext context, Long grantId) {
        SecurityContext trusted = requireSysUser(context);
        if (grantId == null) {
            throw new VerificationException(
                    io.saasforge.error.ErrorType.BAD_REQUEST,
                    "VERIFICATION_GRANT_ID_REQUIRED",
                    "verification grant id is required"
            );
        }
        Instant now = clock.instant();
        VerificationGrant grant = repository.findGrantById(trusted.tenantId(), grantId)
                .orElseThrow(VerificationException::invalidGrant);
        try {
            VerificationGrant revoked = grant.markRevoked(now);
            repository.saveGrant(revoked);
            log.info(
                    "verificationGrantRevoked tenantId={} sourceAppId={} grantId={} purpose={} grantType={} operatorId={} traceId={}",
                    revoked.tenantId(),
                    revoked.sourceAppId(),
                    revoked.id(),
                    revoked.purpose(),
                    revoked.grantType(),
                    trusted.actor().actorId(),
                    trusted.traceId()
            );
        } catch (IllegalStateException exception) {
            throw new VerificationException(
                    io.saasforge.error.ErrorType.CONFLICT,
                    "VERIFICATION_GRANT_NOT_ACTIVE",
                    "verification grant is not active",
                    exception
            );
        }
    }

    @Transactional
    public void markCurrentGrantUsed(SecurityContext context) {
        SecurityContext trusted = requireGrant(context);
        Instant now = clock.instant();
        VerificationGrant grant = repository.findGrantById(trusted.tenantId(), trusted.actor().actorId())
                .orElseThrow(VerificationException::invalidGrant);
        VerificationPurposePolicy policy = requireGrantPolicy(trusted.appId(), grant.purpose());
        Set<String> currentGrantUseScopes = policy.currentGrantUseScopes();
        if (grant.grantType() != VerificationGrantType.SESSION
                || currentGrantUseScopes.isEmpty()
                || Collections.disjoint(grant.scopes(), currentGrantUseScopes)
                || grant.sourceAppId() == null
                || !grant.sourceAppId().equals(trusted.appId())
                || !grant.activeAt(now)) {
            throw VerificationException.grantForbidden();
        }
        try {
            VerificationGrant used = grant.markUsed(now);
            repository.saveGrant(used);
            log.info(
                    "verificationGrantUsed tenantId={} sourceAppId={} grantId={} purpose={} grantType={} traceId={}",
                    used.tenantId(),
                    used.sourceAppId(),
                    used.id(),
                    used.purpose(),
                    used.grantType(),
                    trusted.traceId()
            );
        } catch (IllegalStateException exception) {
            throw VerificationException.grantForbidden();
        }
    }

    private static SecurityContext requireSysUser(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.actor().actorType() != PrincipalType.SYS_USER) {
            throw VerificationException.forbidden();
        }
        return context;
    }

    private VerificationGrant createInitialGrant(
            SecurityContext context,
            VerificationPurpose purpose,
            Set<String> scopes,
            Duration ttl,
            VerificationPurposePolicy policy,
            String grantCode,
            Instant now
    ) {
        return switch (policy.initialGrantType()) {
            case ENTRY -> VerificationGrant.entry(
                    idSupplier.get(),
                    context.tenantId(),
                    context.appId(),
                    purpose,
                    grantCodeHasher.apply(grantCode),
                    scopes,
                    now.plus(ttl),
                    context.actor().actorType().name(),
                    String.valueOf(context.actor().actorId()),
                    now
            );
            case DIRECT -> VerificationGrant.direct(
                    idSupplier.get(),
                    context.tenantId(),
                    context.appId(),
                    purpose,
                    grantCodeHasher.apply(grantCode),
                    scopes,
                    now.plus(ttl),
                    context.actor().actorType().name(),
                    String.valueOf(context.actor().actorId()),
                    now
            );
            case SESSION -> throw VerificationException.purposePolicyInvalid(
                    "verification purpose policy cannot issue SESSION grants directly"
            );
        };
    }

    private VerificationPurposePolicy requireGrantPolicy(Long sourceAppId, VerificationPurpose purpose) {
        try {
            return policyRegistry.requirePolicy(sourceAppId, purpose);
        } catch (VerificationException exception) {
            throw VerificationException.grantForbidden();
        }
    }

    private static SecurityContext requireGrant(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.actor().actorType() != PrincipalType.GRANT) {
            throw VerificationException.grantForbidden();
        }
        return context;
    }

    private static String requireGrantCode(String grantCode) {
        if (grantCode == null || grantCode.isBlank()) {
            throw VerificationException.invalidGrant();
        }
        return grantCode.trim();
    }
}
