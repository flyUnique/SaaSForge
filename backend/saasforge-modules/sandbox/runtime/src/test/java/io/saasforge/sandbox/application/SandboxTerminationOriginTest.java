package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import org.junit.jupiter.api.Test;

import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.ACTOR;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.SCOPE;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.gatewayFixture;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.runningInstance;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxTerminationOriginTest {
    @Test
    void manualReasonDoesNotBecomeATrustedExpiryIntent() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());
        fixture.gateway().requestTerminate(new RequestSandboxTerminateCommand(SCOPE, ACTOR, 7001L, "EXPIRED", "manual"));
        assertThat(fixture.instances.instances.get(7001L).status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
        assertThat(fixture.jobs.submissions).hasSize(1);
    }

    @Test
    void preservesOriginalTrustedRequestAcrossDuplicateSubmissionAndReadback() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());
        var gateway = fixture.gateway();
        gateway.requestTerminate(new RequestSandboxTerminateCommand(SCOPE, ACTOR, 7001L, "任务已取消", "stop"));
        gateway.requestTerminate(new RequestSandboxTerminateCommand(SCOPE, SandboxActorRef.sysUser(123L),
                7001L, "different reason", "stop"));
        var operation = fixture.operations.operations.values().iterator().next();
        assertThat(operation.origin().actorType()).isEqualTo(ACTOR.actorType());
        assertThat(operation.origin().actorId()).isEqualTo(ACTOR.actorId());
        assertThat(operation.origin().reason()).isEqualTo("任务已取消");
        assertThat(SandboxQueryService.toView(operation).origin()).contains(operation.origin());
        assertThat(fixture.operations.operations).hasSize(1);
        assertThat(fixture.jobs.submissions).hasSize(1);
        assertThat(fixture.operations.requestJsonByOperationId.get(operation.id())).doesNotContain("任务已取消", "actor");
        assertThatThrownBy(() -> operation.recordOrigin(operation.origin())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void preservesNamedSystemSourceWithoutInventingAnActorId() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());
        fixture.gateway().requestTerminate(new RequestSandboxTerminateCommand(SCOPE,
                new SandboxActorRef("SYSTEM", null, "maintenance-run-42"), 7001L, "cleanup", "system-stop"));
        var origin = fixture.operations.operations.values().iterator().next().origin();
        assertThat(origin.actorType()).isEqualTo("SYSTEM");
        assertThat(origin.actorId()).isNull();
        assertThat(origin.executionReference()).isEqualTo("maintenance-run-42");
    }

    @Test
    void rejectsAnOversizedReasonBeforeChangingStateOrSubmittingWork() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());

        assertThatThrownBy(() -> fixture.gateway().requestTerminate(new RequestSandboxTerminateCommand(
                SCOPE, ACTOR, 7001L, "x".repeat(501), "too-long")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reason");

        assertThat(fixture.instances.instances.get(7001L).status()).isEqualTo(SandboxInstanceStatus.RUNNING);
        assertThat(fixture.operations.operations).isEmpty();
        assertThat(fixture.jobs.submissions).isEmpty();
    }
}
