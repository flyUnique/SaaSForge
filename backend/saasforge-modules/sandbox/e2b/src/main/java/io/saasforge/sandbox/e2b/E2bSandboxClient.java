package io.saasforge.sandbox.e2b;

import java.util.Set;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxRouteConfiguration;
import io.saasforge.sandbox.provider.SandboxFilesystemProvider;
import io.saasforge.sandbox.provider.SandboxLifecycleProvider;
import io.saasforge.sandbox.provider.SandboxNetworkProvider;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProcessProvider;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxUsageReadRequest;
import io.saasforge.sandbox.provider.SandboxSnapshotProvider;

public interface E2bSandboxClient extends SandboxLifecycleProvider,
        SandboxProcessProvider,
        SandboxFilesystemProvider,
        SandboxNetworkProvider,
        SandboxSnapshotProvider {

    SandboxPreparedProviderBinding prepareCreateBinding(
            SandboxProviderPreparationContext context,
            SandboxCreateProviderRequest request);

    SandboxProviderHealth health(SandboxProviderRequestContext context);

    default void validateRouteConfiguration(String snapshot) {
        SandboxRouteConfiguration.parse(snapshot, Set.of(), false);
    }

    default String initialRouteSnapshot() { return "{}"; }

    default SandboxProviderHealth testConnection(SandboxRuntimeScope scope, String snapshot) {
        return new SandboxProviderHealth(false, "此客户端未实现连接探测");
    }

    default SandboxProviderHealth testConnection(
            io.saasforge.sandbox.port.SandboxProviderCredentialPort.Candidate candidate) {
        var manager = candidate.manager();
        return testConnection(new SandboxRuntimeScope(manager.tenantId(), manager.appId()), candidate.snapshot());
    }

    SandboxProviderOperationResult usage(
            SandboxProviderRequestContext context,
            SandboxUsageReadRequest request);
}
