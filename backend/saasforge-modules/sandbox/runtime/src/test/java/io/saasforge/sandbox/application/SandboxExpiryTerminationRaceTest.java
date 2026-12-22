package io.saasforge.sandbox.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.ACTOR;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.NOW;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.SCOPE;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.gatewayFixture;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.runningInstance;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

class SandboxExpiryTerminationRaceTest {
    @Test
    void expiryCandidateRenewedBeforeAcquiringTheLockIsNotTerminated() {
        var fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        fixture.instances.insert(instance);
        Instant scanTime = instance.expiresAt().plusSeconds(1);
        assertThat(fixture.instances.findExpiredLive(scanTime, 20)).containsExactly(instance);
        SandboxInstanceRepository repository = spy(fixture.instances);
        AtomicBoolean renewalCommitted = new AtomicBoolean();
        doAnswer(invocation -> {
            if (renewalCommitted.compareAndSet(false, true)) {
                instance.extendExpiresAt(scanTime.plusSeconds(600), instance.fencingToken(), scanTime);
            }
            return invocation.callRealMethod();
        }).when(repository).findByIdForUpdate(SCOPE, instance.id());

        SandboxInstanceView result = gateway(fixture, repository, scanTime).requestTerminate(command("EXPIRED"));

        assertThat(result.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
        assertThat(result.expiresAt()).contains(scanTime.plusSeconds(600));
        assertThat(fixture.operations.operations).isEmpty();
        assertThat(fixture.jobs.submissions).isEmpty();
    }

    @Test
    void expiryAtTheExactCutoffStillSubmitsTermination() {
        var fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        fixture.instances.insert(instance);

        SandboxInstanceView result = gateway(fixture, fixture.instances, instance.expiresAt())
                .requestTerminate(command("EXPIRED"));

        assertThat(result.status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
        assertThat(fixture.operations.operations.values()).extracting(SandboxOperation::operationType)
                .containsExactly(SandboxOperationType.SANDBOX_KILL);
        assertThat(fixture.jobs.submissions).hasSize(1);
    }

    @Test
    void operatorCanTerminateAnUnexpiredInstance() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());

        SandboxInstanceView result = gateway(fixture, fixture.instances, NOW)
                .requestTerminate(command("任务已取消"));

        assertThat(result.status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
        assertThat(fixture.jobs.submissions).hasSize(1);
    }

    @Test
    void otherSystemSourcesAndRegisteredActorsCannotClaimTheExpiryRecheck() {
        for (var actor : java.util.List.of(new SandboxActorRef("SYSTEM", null, "other-maintenance"),
                new SandboxActorRef("SYSTEM", 7L, "sandbox-expiry-reconciler"), ACTOR)) {
            var fixture = gatewayFixture();
            fixture.instances.insert(runningInstance());
            var result = gateway(fixture, fixture.instances, NOW).requestTerminate(
                    new RequestSandboxTerminateCommand(SCOPE, actor, 7001L, "EXPIRED", "manual-expiry"));
            assertThat(result.status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
            assertThat(fixture.jobs.submissions).hasSize(1);
        }
    }

    private static RequestSandboxTerminateCommand command(String reason) {
        SandboxActorRef actor = "EXPIRED".equals(reason)
                ? new SandboxActorRef("SYSTEM", null, "sandbox-expiry-reconciler") : ACTOR;
        return new RequestSandboxTerminateCommand(SCOPE, actor, 7001L, reason, "expiry-race-7001");
    }

    private static SandboxGateway gateway(SandboxApplicationTestFixtures.GatewayFixture fixture,
            SandboxInstanceRepository instances, Instant now) {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        return new DefaultSandboxGateway(new SandboxRouteResolver(fixture.templates, fixture.profiles, fixture.routes),
                new SandboxOperationFactory(fixture.ids::incrementAndGet, new tools.jackson.databind.json.JsonMapper(), clock),
                instances, fixture.processes, fixture.operations, fixture.events, fixture.queryService(), fixture.jobs, clock);
    }
}
