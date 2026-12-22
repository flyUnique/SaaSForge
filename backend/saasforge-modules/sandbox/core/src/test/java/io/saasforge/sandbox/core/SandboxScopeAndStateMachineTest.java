package io.saasforge.sandbox.core;

import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxGlobalMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxScopeAndStateMachineTest {

    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);

    @Test
    void appAndGlobalScopesAreDifferentAndInstanceNeverFallsBackToSaaSForge() {
        assertThatThrownBy(() -> new SandboxAppMetadataScope(null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new SandboxGlobalMetadataScope()).isNotEqualTo(new SandboxAppMetadataScope(1L));
        assertThatThrownBy(() -> new SandboxRuntimeScope(null, 1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SandboxInstance.provisioning(null, 9L, fixedBinding(), NOW))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void operationUnknownCannotBeBlindlyRetried() {
        SandboxOperation operation = pendingOperation();
        operation.markInFlight(NOW, operation.fencingToken());
        operation.markUnknown(NOW.plusSeconds(1), operation.fencingToken(), unknownError());

        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.UNKNOWN);
        assertThatThrownBy(() -> operation.markInFlight(NOW.plusSeconds(2), operation.fencingToken()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void instanceCreationStartsRequestedAndOnlyClaimedDeliveryMayProvision() {
        SandboxInstance instance = requestedInstance();

        assertThat(instance.status()).isEqualTo(SandboxInstanceStatus.REQUESTED);
        assertThatThrownBy(() -> instance.transitionTo(
                SandboxInstanceStatus.RUNNING,
                NOW.plusSeconds(1),
                instance.fencingToken()
        )).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void staleFenceCannotAdvanceInstance() {
        SandboxInstance instance = requestedInstance();
        long originalFence = instance.fencingToken();

        instance.transitionTo(SandboxInstanceStatus.PROVISIONING, NOW.plusSeconds(1), originalFence);

        assertThatThrownBy(() -> instance.transitionTo(
                SandboxInstanceStatus.RUNNING,
                NOW.plusSeconds(2),
                originalFence
        )).isInstanceOf(SandboxLeaseLostException.class);
    }

    @Test
    void runningSessionRotationRemembersAndRestoresRunningState() {
        SandboxInstance instance = runningInstance();

        instance.beginSessionRotation(NOW.plusSeconds(3), instance.fencingToken());

        assertThat(instance.status()).isEqualTo(SandboxInstanceStatus.ROTATING);
        assertThat(instance.rotationReturnStatus()).hasValue(SandboxInstanceStatus.RUNNING);

        instance.completeSessionRotation(NOW.plusSeconds(4), instance.fencingToken());

        assertThat(instance.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
        assertThat(instance.rotationReturnStatus()).isEmpty();
    }

    @Test
    void pausedSessionRotationRestoresPausedState() {
        SandboxInstance instance = pausedInstance();

        instance.beginSessionRotation(NOW.plusSeconds(5), instance.fencingToken());
        instance.completeSessionRotation(NOW.plusSeconds(6), instance.fencingToken());

        assertThat(instance.status()).isEqualTo(SandboxInstanceStatus.PAUSED);
        assertThat(instance.rotationReturnStatus()).isEmpty();
    }

    @Test
    void abortedSessionRotationRestoresPreviousState() {
        SandboxInstance instance = runningInstance();

        instance.beginSessionRotation(NOW.plusSeconds(3), instance.fencingToken());
        instance.abortSessionRotation(NOW.plusSeconds(4), instance.fencingToken());

        assertThat(instance.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
        assertThat(instance.rotationReturnStatus()).isEmpty();
    }

    @Test
    void rotationRejectsStaleFenceAndCanBeInterruptedByTermination() {
        SandboxInstance instance = runningInstance();
        long staleFence = instance.fencingToken();

        instance.beginSessionRotation(NOW.plusSeconds(3), staleFence);

        assertThatThrownBy(() -> instance.completeSessionRotation(NOW.plusSeconds(4), staleFence))
                .isInstanceOf(SandboxLeaseLostException.class);

        instance.transitionTo(
                SandboxInstanceStatus.TERMINATING,
                NOW.plusSeconds(5),
                instance.fencingToken()
        );

        assertThat(instance.status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
        assertThat(instance.rotationReturnStatus()).isEmpty();
    }

    @Test
    void processProviderReferenceCannotDriftAfterAssignment() {
        SandboxProcess process = process();

        assertThat(process.acceptProviderState("provider-process-1", SandboxProcessStatus.RUNNING, null, NOW.plusSeconds(1)))
                .isTrue();
        assertThat(process.providerProcessId()).hasValue("provider-process-1");

        assertThatThrownBy(() -> process.acceptProviderState(
                "provider-process-2",
                SandboxProcessStatus.RUNNING,
                null,
                NOW.plusSeconds(2)
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("provider reference");
    }

    @Test
    void exitedProcessRequiresExitCode() {
        SandboxProcess process = process();

        assertThatThrownBy(() -> process.acceptProviderState(
                "provider-process-1",
                SandboxProcessStatus.EXITED,
                null,
                NOW.plusSeconds(1)
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exitCode");

        assertThat(process.acceptProviderState(
                "provider-process-1",
                SandboxProcessStatus.EXITED,
                0,
                NOW.plusSeconds(1)
        )).isTrue();
        assertThat(process.exitCode()).hasValue(0);
    }

    private SandboxInstance requestedInstance() {
        return SandboxInstance.requested(
                7001L,
                SCOPE,
                "template-code",
                1,
                digest('a'),
                "profile-code",
                1,
                digest('b'),
                "fake-sandbox",
                "v1",
                digest('c'),
                NOW
        );
    }

    private SandboxInstance runningInstance() {
        SandboxInstance instance = requestedInstance();
        instance.transitionTo(SandboxInstanceStatus.PROVISIONING, NOW.plusSeconds(1), instance.fencingToken());
        instance.transitionTo(SandboxInstanceStatus.RUNNING, NOW.plusSeconds(2), instance.fencingToken());
        return instance;
    }

    private SandboxInstance pausedInstance() {
        SandboxInstance instance = runningInstance();
        instance.transitionTo(SandboxInstanceStatus.PAUSING, NOW.plusSeconds(3), instance.fencingToken());
        instance.transitionTo(SandboxInstanceStatus.PAUSED, NOW.plusSeconds(4), instance.fencingToken());
        return instance;
    }

    private SandboxOperation pendingOperation() {
        return SandboxOperation.pending(
                9001L,
                SCOPE,
                7001L,
                SandboxOperationType.PROCESS_START,
                digest('d'),
                "idem-9001",
                NOW
        );
    }

    private SandboxProcess process() {
        return new SandboxProcess(
                8001L,
                SCOPE,
                7001L,
                9001L,
                digest('d'),
                SandboxProcessStatus.QUEUED,
                NOW
        );
    }

    private SandboxError unknownError() {
        return new SandboxError(
                "SANDBOX_ACCEPTANCE_UNKNOWN",
                SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                "provider acceptance is unknown",
                false
        );
    }

    private SandboxPreparedProviderBinding fixedBinding() {
        return new SandboxPreparedProviderBinding(
                "fake-sandbox",
                "v1",
                "json",
                "{\"provider\":\"fake-sandbox\"}".getBytes(StandardCharsets.UTF_8),
                digest('e'),
                "scope-tag-7001"
        , java.util.Set.of());
    }

    private static String digest(char character) {
        return "sha256:" + String.valueOf(character).repeat(64);
    }
}
