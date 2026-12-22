package io.saasforge.sandbox.port;


import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;

import java.util.List;
import java.util.Optional;

public interface SandboxProviderRouteRepository {

    Optional<SandboxProviderRoute> findGlobalRouteByCodeVersion(String code, int version);

    Optional<SandboxProviderRoute> findAppRouteByCodeVersion(SandboxAppMetadataScope scope, String code, int version);

    List<SandboxProviderRoute> listEnabledGlobalRoutes();

    List<SandboxProviderRoute> listEnabledAppRoutes(SandboxAppMetadataScope scope);

    void insert(SandboxProviderRoute aggregate);
}
