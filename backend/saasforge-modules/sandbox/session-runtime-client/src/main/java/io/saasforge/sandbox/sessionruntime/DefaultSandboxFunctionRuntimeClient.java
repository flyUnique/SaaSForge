package io.saasforge.sandbox.sessionruntime;

import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;

import java.time.Clock;
import java.util.Objects;

public final class DefaultSandboxFunctionRuntimeClient implements SandboxFunctionRuntimeClient {

    private final SandboxFunctionRuntimeCodec codec;
    private final Clock clock;

    public DefaultSandboxFunctionRuntimeClient(SandboxFunctionRuntimeCodec codec) {
        this(codec, Clock.systemUTC());
    }

    public DefaultSandboxFunctionRuntimeClient(SandboxFunctionRuntimeCodec codec, Clock clock) {
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public SandboxProviderOperationResult execute(
            SandboxProviderRequestContext context,
            SandboxProviderRequest request,
            SandboxFunctionRuntimeTransport transport
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(transport, "transport must not be null");
        SandboxProviderEffectState current = context.effectRecorder().current();
        boolean pendingAlready = current.phase() == SandboxProviderEffectPhase.DATA_PLANE_PENDING;
        if (pendingAlready && !transport.canObservePending()) {
            return new SandboxProviderOperationResult.AcceptanceUnknown(new SandboxError(
                    "SANDBOX_RUNTIME_ACCEPTANCE_UNKNOWN",
                    SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                    "sandbox runtime request was already sent and requires reconciliation",
                    false));
        }
        if (!pendingAlready && !current.phase().canAdvanceTo(SandboxProviderEffectPhase.DATA_PLANE_PENDING)) {
            throw new SandboxProtocolException(
                    "sandbox runtime call is not allowed from provider effect phase " + current.phase());
        }
        SandboxFunctionRuntimeCall call = codec.encode(context, request);
        SandboxProviderEffectState pending = pendingAlready ? current : context.effectRecorder().advance(
                current.version(),
                SandboxProviderEffectPhase.DATA_PLANE_PENDING,
                transport.endpointBindingDigest());
        SandboxProviderOperationResult result = codec.decode(context, request, transport.exchange(call));
        if (transport.canObservePending() && result instanceof SandboxProviderOperationResult.AcceptanceUnknown) return result;
        context.effectRecorder().advance(
                pending.version(),
                SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED,
                transport.endpointBindingDigest());
        return result;
    }

    @Override
    public SandboxProviderHealth health(
            SandboxRuntimeScope scope,
            SandboxPreparedProviderBinding binding,
            SandboxFunctionRuntimeTransport transport
    ) {
        Objects.requireNonNull(transport, "transport must not be null");
        try {
            return codec.decodeHealth(
                    binding,
                    transport.exchange(codec.encodeHealth(scope, binding, clock.instant().plusSeconds(10))));
        } catch (RuntimeException exception) {
            return new SandboxProviderHealth(false, "sandbox session runtime is not healthy");
        }
    }
}
