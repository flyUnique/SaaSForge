package io.saasforge.sandbox.provider;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxUsageReadRequest;

import java.util.Objects;
import java.util.Set;

public interface SandboxProvider {

    String providerCode();

    String protocolVersion();

    SandboxProviderConformanceDeclaration conformanceDeclaration();

    default java.util.List<RouteField> routeFields() {
        return java.util.List.of();
    }

    default Set<MetadataScope> allowedRouteScopes() {
        return Set.of(MetadataScope.APP, MetadataScope.GLOBAL);
    }

    default String initialRouteSnapshot() {
        return "{}";
    }

    default void validateRouteConfiguration(
            SandboxProviderRouteValidationContext context,
            String routeSnapshot
    ) {
        Objects.requireNonNull(context, "context must not be null");
        requireAllowedRouteScope(context.routeScope());
        SandboxRouteConfiguration.parse(routeSnapshot, java.util.Set.of(), false);
    }

    default void requireAllowedRouteScope(MetadataScope routeScope) {
        Objects.requireNonNull(routeScope, "routeScope must not be null");
        if (!allowedRouteScopes().contains(routeScope)) {
            throw new IllegalArgumentException(
                    providerCode() + " Provider 不允许 " + routeScope + " 执行路由"
            );
        }
    }

    default SandboxProviderHealth testConnection(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope,
            String routeSnapshot) {
        return new SandboxProviderHealth(false, "此 Provider 未实现连接探测");
    }

    default SandboxProviderHealth testConnection(
            io.saasforge.sandbox.port.SandboxProviderCredentialPort.Candidate candidate) {
        var manager = candidate.manager();
        return testConnection(new io.saasforge.sandbox.core.scope.SandboxRuntimeScope(
                manager.tenantId(), manager.appId()), candidate.snapshot());
    }

    record RouteField(String name, String label, boolean required, java.util.List<String> options) {

        public RouteField {
            java.util.Objects.requireNonNull(name, "name must not be null");
            java.util.Objects.requireNonNull(label, "label must not be null");
            options = java.util.List.copyOf(java.util.Objects.requireNonNull(options, "options must not be null"));
        }

        public RouteField(String name, String label, boolean required) {
            this(name, label, required, java.util.List.of());
        }
    }

    SandboxPreparedProviderBinding prepareCreateBinding(
            SandboxProviderPreparationContext context,
            SandboxCreateProviderRequest request);

    SandboxProviderHealth health(SandboxProviderRequestContext context);

    SandboxProviderOperationResult usage(SandboxProviderRequestContext context, SandboxUsageReadRequest request);
}
