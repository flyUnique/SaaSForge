package io.saasforge.metadatarelease.core.routing;

import io.saasforge.error.ApplicationException;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.List;

public final class RouteChecks {
    private RouteChecks() { }
    public static String text(String value, int maximum, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > maximum) {
            throw bad("Invalid " + name);
        }
        return value;
    }
    public static Long positive(Long value, String name) {
        if (value == null || value <= 0) throw bad("Invalid " + name);
        return value;
    }
    public static <T> List<T> list(List<T> value, int maximum, String name) {
        if (value == null || value.size() > maximum || value.stream().anyMatch(java.util.Objects::isNull)) throw bad("Invalid " + name);
        return List.copyOf(value);
    }
    public static String digest(String value) {
        if (value == null || !value.matches("[a-f0-9]{64}")) throw bad("A SHA-256 digest is required");
        return value;
    }
    public static void context(SecurityContext context, MetadataIdentity identity) {
        if (context == null || identity == null) throw forbidden("CONTEXT_REQUIRED");
        positive(context.appId(), "sourceAppId");
        if (identity.scope() != MetadataScope.GLOBAL && !identity.appId().equals(context.appId())) throw forbidden("APP_MISMATCH");
        if (identity.scope() == MetadataScope.TENANT && !identity.tenantId().equals(context.tenantId())) throw forbidden("TENANT_MISMATCH");
        positive(context.tenantId(), "tenantId");
        positive(context.actor().actorId(), "principalId");
        if (context.actor().actorType() == PrincipalType.ANONYMOUS) throw forbidden("AUTHENTICATION_REQUIRED");
    }
    public static Long manager(SecurityContext context, MetadataIdentity identity) {
        context(context, identity);
        if (context.actor().actorType() != PrincipalType.SYS_USER || context.authMethod() != AuthenticationMethod.BEARER) throw forbidden("MANAGER_REQUIRED");
        return context.actor().actorId();
    }
    public static void writableTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("METADATA_ROUTE_WRITABLE_TRANSACTION_REQUIRED");
        }
    }
    public static ApplicationException bad(String message) { return new ApplicationException(ErrorType.BAD_REQUEST, "METADATA_ROUTE_INVALID", message); }
    public static ApplicationException forbidden(String code) { return new ApplicationException(ErrorType.FORBIDDEN, "METADATA_ROUTE_" + code, "Metadata routing access is denied"); }
    public static ApplicationException conflict() { return new ApplicationException(ErrorType.CONFLICT, "METADATA_ROUTE_CONFLICT", "Metadata routing state has changed; reload and retry"); }
    public static ApplicationException unavailable(String code) { return new ApplicationException(ErrorType.BUSINESS, "METADATA_ROUTE_" + code, "Metadata route is unavailable"); }
}
