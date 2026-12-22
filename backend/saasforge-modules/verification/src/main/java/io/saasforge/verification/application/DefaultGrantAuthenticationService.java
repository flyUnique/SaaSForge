package io.saasforge.verification.application;

import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityPrincipal;
import io.saasforge.security.TenantContext;
import io.saasforge.security.TraceContext;
import io.saasforge.verification.domain.VerificationGrant;
import io.saasforge.verification.port.VerificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

public class DefaultGrantAuthenticationService implements GrantAuthenticationService {

    private static final Logger log = LoggerFactory.getLogger(DefaultGrantAuthenticationService.class);

    private final VerificationRepository repository;
    private final Function<String, String> grantCodeHasher;
    private final Function<Long, AppContext> appContextResolver;
    private final Clock clock;

    public DefaultGrantAuthenticationService(
            VerificationRepository repository,
            Function<String, String> grantCodeHasher,
            Clock clock
    ) {
        this(
                repository,
                grantCodeHasher,
                appId -> {
                    throw VerificationException.invalidGrant();
                },
                clock
        );
    }

    public DefaultGrantAuthenticationService(
            VerificationRepository repository,
            Function<String, String> grantCodeHasher,
            Function<Long, AppContext> appContextResolver,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.grantCodeHasher = Objects.requireNonNull(grantCodeHasher, "grantCodeHasher must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public boolean supports(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        String grantCodeHash = grantCodeHasher.apply(token);
        return repository.findGrantByCodeHash(grantCodeHash)
                .filter(grant -> grant.activeAt(clock.instant()))
                .flatMap(this::resolveAppContext)
                .isPresent();
    }

    @Override
    public SecurityContext authenticate(String token) {
        return tryAuthenticate(token).orElseThrow(VerificationException::invalidGrant);
    }

    @Override
    public Optional<SecurityContext> tryAuthenticate(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return repository.findGrantByCodeHash(grantCodeHasher.apply(token))
                .filter(grant -> grant.activeAt(clock.instant()))
                .flatMap(grant -> resolveAppContext(grant).map(app -> authenticatedContext(grant, app)));
    }

    private SecurityContext authenticatedContext(VerificationGrant grant, AppContext appContext) {
        SecurityContext context = toSecurityContext(grant, appContext);
        log.info(
                "verificationGrantAuthenticated tenantId={} sourceAppId={} grantId={} purpose={} scopeCount={} traceId={}",
                grant.tenantId(), grant.sourceAppId(), grant.id(), grant.purpose(), grant.scopes().size(), TraceContext.currentTraceId());
        return context;
    }

    private Optional<AppContext> resolveAppContext(VerificationGrant grant) {
        try {
            return Optional.of(appContextResolver.apply(grant.sourceAppId()));
        } catch (RuntimeException exception) {
            log.warn(
                    "verificationGrantAuthenticationFailed reason={} sourceAppId={} grantId={} traceId={}",
                    "APP_UNAVAILABLE",
                    grant.sourceAppId(),
                    grant.id(),
                    TraceContext.currentTraceId()
            );
            return Optional.empty();
        }
    }

    private static SecurityContext toSecurityContext(VerificationGrant grant, AppContext appContext) {
        Set<String> permissions = new LinkedHashSet<>(grant.scopes());
        permissions.add(GrantAuthenticationService.purposeScope(grant.purpose()));
        return new SecurityContext(
                new TenantContext(grant.tenantId(), "grant", "GRANT", "Grant", 0L),
                appContext,
                io.saasforge.security.SecurityActor.authenticated(new SecurityPrincipal(PrincipalType.GRANT, grant.id(), "Grant", null)),
                Set.of(),
                Set.copyOf(permissions),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                TraceContext.currentTraceId(),
                AuthenticationMethod.BEARER
        );
    }
}
