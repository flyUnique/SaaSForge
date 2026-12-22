package io.saasforge.authsession.application;

import io.saasforge.authsession.port.RefreshPrincipalContextResolver;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class RefreshPrincipalContextRegistry {

    private final Map<PrincipalType, RefreshPrincipalContextResolver> resolvers;

    public RefreshPrincipalContextRegistry(List<RefreshPrincipalContextResolver> resolvers) {
        Map<PrincipalType, RefreshPrincipalContextResolver> registered = new EnumMap<>(PrincipalType.class);
        for (RefreshPrincipalContextResolver resolver : Objects.requireNonNull(resolvers, "resolvers must not be null")) {
            PrincipalType type = Objects.requireNonNull(resolver.principalType(), "resolver principal type must not be null");
            if (type != PrincipalType.SYS_USER && type != PrincipalType.CUSTOMER) {
                throw new IllegalArgumentException("refresh authentication only supports registered interactive identities");
            }
            if (registered.putIfAbsent(type, resolver) != null) {
                throw new IllegalArgumentException("duplicate refresh context resolver: " + type);
            }
        }
        this.resolvers = Map.copyOf(registered);
    }

    public SecurityContext resolve(RefreshSessionPrincipal principal, AppContext appContext) {
        Objects.requireNonNull(principal, "principal must not be null");
        Objects.requireNonNull(appContext, "appContext must not be null");
        RefreshPrincipalContextResolver resolver = resolvers.get(principal.principalType());
        if (resolver == null || !principal.appId().equals(appContext.appId())) {
            throw new RefreshSessionException(RefreshSessionFailure.INVALID, "authentication context resolver is unavailable");
        }
        SecurityContext context = Objects.requireNonNull(resolver.resolve(principal, appContext), "resolver returned null");
        if (!context.appId().equals(principal.appId()) || !context.appCode().equals(appContext.appCode())
                || !context.tenantId().equals(principal.tenantId())
                || context.actor().actorType() != principal.principalType()
                || !Objects.equals(context.actor().actorId(), principal.principalId())
                || context.authMethod() != AuthenticationMethod.BEARER) {
            throw new RefreshSessionException(RefreshSessionFailure.INVALID, "rebuilt authentication context does not match session");
        }
        return context;
    }
}
