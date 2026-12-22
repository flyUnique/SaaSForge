package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortExposeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortResolveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortRevokeRequest;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;

public interface SandboxNetworkProvider {

    default SandboxProviderOperationResult request(SandboxProviderRequestContext context, SandboxPortHttpRequest request) {
        throw new io.saasforge.sandbox.core.runtime.SandboxProtocolException("provider does not support HTTP port requests");
    }

    SandboxProviderOperationResult expose(SandboxProviderRequestContext context, SandboxPortExposeRequest request);

    SandboxPortLeaseView resolve(SandboxProviderRequestContext context, SandboxPortResolveRequest request);

    SandboxProviderOperationResult revoke(SandboxProviderRequestContext context, SandboxPortRevokeRequest request);
}
