package io.saasforge.sandbox.sessionruntime;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxTraceParent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;

final class SandboxFunctionRuntimeTestFixtures {

    static final Instant NOW = Instant.parse("2026-09-11T12:00:00Z");
    static final String REQUEST_DIGEST = digest('a');
    static final String TEMPLATE_DIGEST = digest('b');
    static final String PROFILE_DIGEST = digest('c');
    static final String BINDING_DIGEST = digest('d');

    private SandboxFunctionRuntimeTestFixtures() {
    }

    static SandboxProviderRequestContext context(SandboxOperationType operationType) {
        return new SandboxProviderRequestContext(
                new SandboxRuntimeScope(10L, 2L),
                new SandboxProviderOperationIdentity(
                        9001L,
                        operationType,
                        7001L,
                        "runtime-operation-9001",
                        REQUEST_DIGEST),
                TEMPLATE_DIGEST,
                PROFILE_DIGEST,
                new SandboxPreparedProviderBinding(
                        "test-provider",
                        "sandbox-function-v1",
                        "json",
                        "{}".getBytes(StandardCharsets.UTF_8),
                        BINDING_DIGEST,
                        "provider-scope-tag-7001", java.util.Set.of()),
                new InMemoryEffectRecorder(),
                Optional.empty(),
                Optional.of(new SandboxTraceParent(
                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")),
                "lease-7001-9001",
                7L,
                NOW,
                NOW.plusSeconds(300));
    }

    static String digest(char value) {
        return "sha256:" + String.valueOf(value).repeat(64);
    }

    static final class InMemoryEffectRecorder implements SandboxProviderEffectRecorder {

        private SandboxProviderEffectState state = SandboxProviderEffectState.initial();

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
}
