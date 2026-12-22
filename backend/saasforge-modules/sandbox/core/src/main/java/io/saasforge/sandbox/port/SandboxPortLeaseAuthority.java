package io.saasforge.sandbox.port;

import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortLeaseReference;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortPolicy;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;

public interface SandboxPortLeaseAuthority {

    SandboxPortLeaseView expose(
            SandboxProviderRequestContext context,
            SandboxProviderPortTarget target,
            SandboxPortPolicy policy);

    SandboxPortLeaseView resolve(
            SandboxProviderRequestContext context,
            SandboxPortLeaseReference lease);

    SandboxProviderOperationResult revoke(
            SandboxProviderRequestContext context,
            SandboxPortLeaseReference lease);
}
