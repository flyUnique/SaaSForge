package io.saasforge.sandbox.application.reconcile;

import io.saasforge.sandbox.application.RenewSandboxCommand;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SandboxPhysicalSessionReconcilerTest {

    private static final Instant NOW = Instant.parse("2026-09-11T00:00:00Z");
    private static final Duration RENEW_AHEAD = Duration.ofHours(1);

    @Test
    void renewsDuePhysicalSessionToItsExistingLogicalExpiry() {
        SandboxInstance instance = SandboxInstance.requested(
                101L,
                new SandboxRuntimeScope(10L, 2L),
                "node-java",
                1,
                "sha256:" + "a".repeat(64),
                "default-runtime",
                1,
                "sha256:" + "b".repeat(64),
                "e2b",
                "e2b-official-v1",
                "sha256:" + "c".repeat(64),
                NOW.plus(Duration.ofDays(30)),
                NOW.minus(Duration.ofHours(1)));
        instance.recordProviderSessionExpiresAt(NOW.plus(Duration.ofMinutes(30)), instance.fencingToken(), NOW);
        SandboxInstanceRepository instances = mock(SandboxInstanceRepository.class);
        when(instances.findPhysicalSessionsDue(NOW, NOW.plus(RENEW_AHEAD), 10)).thenReturn(List.of(instance));
        SandboxGateway gateway = mock(SandboxGateway.class);
        SandboxPhysicalSessionReconciler reconciler = new SandboxPhysicalSessionReconciler(
                instances, gateway, Clock.fixed(NOW, ZoneOffset.UTC), RENEW_AHEAD);

        assertThat(reconciler.runOnce(10)).isEqualTo(1);

        verify(gateway).renew(any(RenewSandboxCommand.class));
        verify(gateway).renew(org.mockito.ArgumentMatchers.argThat(command ->
                command.scope().equals(instance.scope())
                        && command.sandboxId().equals(instance.id())
                        && command.ttlSeconds() == Duration.ofDays(30).toSeconds()
                        && command.actor().actorType().equals("SYSTEM")
                        && command.actor().actorId() == null
                        && command.idempotencyKey().equals("sandbox-physical-renew-101-0")));
    }

    @Test
    void oneRenewalFailureDoesNotBlockTheRemainingBatch() {
        SandboxInstance first = dueInstance(101L);
        SandboxInstance second = dueInstance(102L);
        SandboxInstanceRepository instances = mock(SandboxInstanceRepository.class);
        when(instances.findPhysicalSessionsDue(NOW, NOW.plus(RENEW_AHEAD), 10)).thenReturn(List.of(first, second));
        SandboxGateway gateway = mock(SandboxGateway.class);
        when(gateway.renew(org.mockito.ArgumentMatchers.argThat(command -> command.sandboxId().equals(101L))))
                .thenThrow(new IllegalStateException("fixture"));
        SandboxPhysicalSessionReconciler reconciler = new SandboxPhysicalSessionReconciler(
                instances, gateway, Clock.fixed(NOW, ZoneOffset.UTC), RENEW_AHEAD);

        assertThat(reconciler.runOnce(10)).isEqualTo(1);
        verify(gateway).renew(org.mockito.ArgumentMatchers.argThat(command -> command.sandboxId().equals(102L)));
    }

    private static SandboxInstance dueInstance(Long id) {
        SandboxInstance instance = SandboxInstance.requested(
                id,
                new SandboxRuntimeScope(10L, 2L),
                "node-java",
                1,
                "sha256:" + "a".repeat(64),
                "default-runtime",
                1,
                "sha256:" + "b".repeat(64),
                "e2b",
                "e2b-official-v1",
                "sha256:" + "c".repeat(64),
                NOW.plus(Duration.ofDays(30)),
                NOW.minus(Duration.ofHours(1)));
        instance.recordProviderSessionExpiresAt(NOW.plus(Duration.ofMinutes(30)), instance.fencingToken(), NOW);
        return instance;
    }
}
