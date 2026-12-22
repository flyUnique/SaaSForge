package io.saasforge.sandbox.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.sandbox.adapter.asynctask.SandboxOperationAsyncJobHandler;
import io.saasforge.sandbox.application.SandboxApplicationTestFixtures.GatewayFixture;
import io.saasforge.sandbox.application.SandboxApplicationTestFixtures.TestSandboxProvider;
import io.saasforge.sandbox.application.reconcile.SandboxOperationReconciler;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.CLOCK;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.SCOPE;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.createCommand;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.digest;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.preparedBinding;
import static org.assertj.core.api.Assertions.assertThat;

class SandboxProviderEffectRecoveryTest {

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reconciliationPreservesConfirmedControlPlaneEffectAndDoesNotCreateAgain(boolean interrupted) {
        GatewayFixture fixture = SandboxApplicationTestFixtures.gatewayFixture();
        TestSandboxProvider provider = new TestSandboxProvider(preparedBinding(digest('d'), "scope-tag-1"));
        if (interrupted) {
            provider.throwNextCreateAfterControlPlaneConfirmation();
        } else {
            provider.failNextCreateAfterControlPlaneConfirmation();
        }
        SandboxGateway gateway = fixture.gateway();
        SandboxOperationAsyncJobHandler handler = handler(fixture, provider);

        gateway.create(createCommand(SCOPE));
        SandboxAsyncJobSubmission firstSubmission = fixture.jobs.submissions.getFirst();
        AsyncJobResult firstDelivery = handler.handle(job(firstSubmission, 5001L));
        var operation = fixture.operations.findById(SCOPE, firstSubmission.operationId()).orElseThrow();

        assertThat(firstDelivery.succeeded()).isEqualTo(!interrupted);
        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.UNKNOWN);
        assertThat(operation.providerEffect().phase()).isEqualTo(SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED);
        assertThat(operation.providerEffect().providerReferenceDigest()).isEqualTo(digest('p'));

        assertThat(new SandboxOperationReconciler(fixture.operations, gateway).runOnce(10)).isEqualTo(1);
        SandboxAsyncJobSubmission reconciliation = fixture.jobs.submissions.getLast();
        assertThat(reconciliation.payload()).containsEntry("reconcile", true);
        assertThat(operation.providerEffect().phase()).isEqualTo(SandboxProviderEffectPhase.RECONCILING);
        assertThat(operation.providerEffect().providerReferenceDigest()).isEqualTo(digest('p'));

        assertThat(handler.handle(job(reconciliation, 5002L)).succeeded()).isTrue();
        assertThat(provider.createCalls).isEqualTo(1);
        assertThat(provider.reconcileCreateCalls).isEqualTo(1);
        assertThat(provider.lifecycleListCalls).isZero();
        assertThat(fixture.operations.findById(SCOPE, firstSubmission.operationId()).orElseThrow().status())
                .isEqualTo(SandboxOperationStatus.SUCCEEDED);
        var recovered = fixture.instances.findById(SCOPE, operation.sandboxId()).orElseThrow();
        assertThat(recovered.status()).isEqualTo(io.saasforge.sandbox.core.runtime.SandboxInstanceStatus.RUNNING);
        assertThat(recovered.hasProtectedProviderSession()).isTrue();
        assertThat(recovered.providerInstanceReference().orElseThrow().value()).isEqualTo("provider-sandbox-old");
    }

    private static SandboxOperationAsyncJobHandler handler(
            GatewayFixture fixture,
            TestSandboxProvider provider
    ) {
        return new SandboxOperationAsyncJobHandler(
                fixture.operations,
                fixture.instances,
                SandboxProviderRegistry.from(java.util.List.of(provider.binding())),
                fixture.bindingPreparationService(provider),
                fixture.acceptanceService(),
                new SandboxProviderRequestCodec(new tools.jackson.databind.json.JsonMapper()),
                fixture.bindingProtector,
                fixture.sessionProtector,
                CLOCK
        );
    }

    private static AsyncJob job(SandboxAsyncJobSubmission submission, Long jobId) {
        return AsyncJob.create(
                submission.scope().tenantId(),
                submission.scope().sourceAppId(),
                jobId,
                SandboxAsyncJobSubmission.JOB_TYPE,
                SandboxAsyncJobSubmission.BIZ_TYPE,
                submission.operationId().toString(),
                submission.payload(),
                3,
                submission.idempotencyKey(),
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofMinutes(5),
                "trace-provider-effect-recovery",
                CLOCK.instant()
        );
    }
}
