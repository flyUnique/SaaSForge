package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;

public final class TestSandboxProviderEffectRecorder implements SandboxProviderEffectRecorder {

    private SandboxProviderEffectState state = SandboxProviderEffectState.initial();

    public TestSandboxProviderEffectRecorder() {
    }

    @Override
    public SandboxProviderEffectState current() {
        return state;
    }

    @Override
    public SandboxProviderEffectState advance(
            long expectedVersion,
            SandboxProviderEffectPhase nextPhase,
            String providerReferenceDigest
    ) {
        if (state.version() != expectedVersion) {
            throw new IllegalStateException("effect version mismatch");
        }
        state = state.advance(nextPhase, providerReferenceDigest);
        return state;
    }
}
