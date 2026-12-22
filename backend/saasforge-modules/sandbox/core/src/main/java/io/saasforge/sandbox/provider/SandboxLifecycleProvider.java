package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxConnectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxInspectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPauseProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxResumeProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SandboxLifecycleProvider {

    SandboxProviderOperationResult create(SandboxProviderRequestContext context, SandboxCreateProviderRequest request);

    /** Recover this exact create attempt, including usable session material, without creating a resource. */
    default SandboxProviderOperationResult reconcileCreate(
            SandboxProviderRequestContext context, SandboxCreateProviderRequest request) {
        return new SandboxProviderOperationResult.AcceptanceUnknown(new SandboxError(
                "SANDBOX_CREATE_RECOVERY_UNCONFIRMED",
                SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                "provider has not proven the original create and recovered its session", false));
    }

    /** An empty result leaves recovery to the provider's existing dispatch contract. */
    default Optional<SandboxProviderOperationResult> reconcileControl(
            SandboxProviderRequestContext context, SandboxProviderRequest request, Instant originalRequestedAt) {
        return Optional.empty();
    }

    SandboxProviderOperationResult inspect(SandboxProviderRequestContext context, SandboxInspectProviderRequest request);

    SandboxProviderOperationResult connect(SandboxProviderRequestContext context, SandboxConnectProviderRequest request);

    SandboxProviderOperationResult renew(SandboxProviderRequestContext context, SandboxRenewProviderRequest request);

    SandboxProviderOperationResult pause(SandboxProviderRequestContext context, SandboxPauseProviderRequest request);

    SandboxProviderOperationResult resume(SandboxProviderRequestContext context, SandboxResumeProviderRequest request);

    SandboxProviderOperationResult kill(SandboxProviderRequestContext context, SandboxKillProviderRequest request);

    List<SandboxProviderInstanceView> list(SandboxProviderRequestContext context, SandboxProviderListRequest request);
}
