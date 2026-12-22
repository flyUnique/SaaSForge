package io.saasforge.sandbox.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;

import org.junit.jupiter.api.Test;

import java.util.List;

import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.ACTOR;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.NOW;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.SCOPE;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.allBaselineOperationCommands;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.createCommand;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.gatewayFixture;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.mismatchedCommand;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.runningInstance;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.statusInstance;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxGatewayTest {

    @Test
    void selectedMetadataMismatchDoesNotCreateOrQueueAnySandboxOperation() {
        var fixture = gatewayFixture();
        var gateway = fixture.gateway();
        assertThat(gateway.supportsSelectedCreation()).isTrue();
        for (int changed = 0; changed < 3; changed++) {
            var digests = new String[]{SandboxApplicationTestFixtures.digest('a'),
                    SandboxApplicationTestFixtures.digest('b'), SandboxApplicationTestFixtures.digest('c')};
            digests[changed] = SandboxApplicationTestFixtures.digest('e');
            var expected = new SandboxMetadataSelection(digests[0], digests[1], digests[2]);
            assertThatThrownBy(() -> gateway.createSelected(createCommand(SCOPE), expected))
                    .isInstanceOf(SandboxProtocolException.class).hasMessageContaining("selected metadata");
            assertThat(fixture.instances.instances).isEmpty();
            assertThat(fixture.operations.operations).isEmpty();
            assertThat(fixture.jobs.submissions).isEmpty();
        }
        var expected = new SandboxMetadataSelection(SandboxApplicationTestFixtures.digest('a'),
                SandboxApplicationTestFixtures.digest('b'), SandboxApplicationTestFixtures.digest('c'));
        var first = gateway.createSelected(createCommand(SCOPE), expected);
        assertThat(gateway.createSelected(createCommand(SCOPE), expected).sandboxId()).isEqualTo(first.sandboxId());
        assertThat(fixture.jobs.submissions).hasSize(1);
    }


    @Test
    void pauseAndResumeDoNotSubmitAnotherKeyWhileTheOriginalOutcomeIsUnresolved() {
        for (SandboxOperationType type : List.of(SandboxOperationType.SANDBOX_PAUSE, SandboxOperationType.SANDBOX_RESUME)) {
            for (SandboxOperationStatus status : List.of(SandboxOperationStatus.PENDING, SandboxOperationStatus.IN_FLIGHT,
                    SandboxOperationStatus.ACCEPTED, SandboxOperationStatus.UNKNOWN)) {
                var fixture = gatewayFixture();
                fixture.instances.insert(statusInstance(type == SandboxOperationType.SANDBOX_PAUSE
                        ? SandboxInstanceStatus.RUNNING : SandboxInstanceStatus.PAUSED, "provider-sandbox-old"));
                var gateway = fixture.gateway();
                requestLifecycle(gateway, type, "original");
                var operation = fixture.operations.operations.values().iterator().next();
                if (status != SandboxOperationStatus.PENDING) {
                    operation.markInFlight(NOW, operation.fencingToken());
                }
                if (status == SandboxOperationStatus.ACCEPTED) {
                    operation.accept(NOW, operation.fencingToken());
                } else if (status == SandboxOperationStatus.UNKNOWN) {
                    operation.markUnknown(NOW, operation.fencingToken(), new io.saasforge.sandbox.core.runtime.SandboxError(
                            "SANDBOX_TIMEOUT", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                            "unknown", false));
                }
                long fence = fixture.instances.instances.get(7001L).fencingToken();
                requestLifecycle(gateway, type, "original");
                assertThatThrownBy(() -> requestLifecycle(gateway, type, "different"))
                        .as("%s must keep the original %s request", type, status)
                        .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxException.class);
                assertThat(fixture.operations.operations).hasSize(1);
                assertThat(fixture.jobs.submissions).hasSize(1);
                assertThat(fixture.instances.instances.get(7001L).fencingToken()).isEqualTo(fence);
            }
        }
    }

    @Test
    void pauseAndResumeAllowANewKeyOnlyAfterDefinitiveRefusalRestoresState() {
        for (SandboxOperationType type : List.of(SandboxOperationType.SANDBOX_PAUSE, SandboxOperationType.SANDBOX_RESUME)) {
            var fixture = gatewayFixture();
            var instance = statusInstance(type == SandboxOperationType.SANDBOX_PAUSE
                    ? SandboxInstanceStatus.RUNNING : SandboxInstanceStatus.PAUSED, "provider-sandbox-old");
            fixture.instances.insert(instance);
            var gateway = fixture.gateway();
            requestLifecycle(gateway, type, "refused");
            var operation = fixture.operations.operations.values().iterator().next();
            operation.fail(NOW, operation.fencingToken(), new io.saasforge.sandbox.core.runtime.SandboxError(
                    "SANDBOX_REFUSED", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.PERMANENT, "refused", false));
            instance.rejectLifecycleOperation(type, NOW, instance.fencingToken());
            requestLifecycle(gateway, type, "retry-after-refusal");
            assertThat(fixture.operations.operations).hasSize(2);
            assertThat(fixture.jobs.submissions).hasSize(2);
        }
    }

    @Test
    void lowerIdPendingTerminationStillBlocksAnotherRetry() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());
        var gateway = fixture.gateway();
        fixture.ids.set(9000L);
        gateway.requestTerminate(new RequestSandboxTerminateCommand(SCOPE, ACTOR, 7001L, "USER_REQUESTED", "high-id-refused"));
        var original = fixture.operations.operations.values().iterator().next();
        original.fail(NOW, original.fencingToken(), new io.saasforge.sandbox.core.runtime.SandboxError(
                "SANDBOX_REFUSED", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.PERMANENT, "refused", false));
        fixture.ids.set(8000L);
        gateway.requestTerminate(new RequestSandboxTerminateCommand(SCOPE, ACTOR, 7001L, "USER_REQUESTED", "lower-id-pending"));
        assertThatThrownBy(() -> gateway.requestTerminate(new RequestSandboxTerminateCommand(
                SCOPE, ACTOR, 7001L, "USER_REQUESTED", "must-not-submit")))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxException.class);
        assertThat(fixture.operations.operations).hasSize(2);
        assertThat(fixture.jobs.submissions).hasSize(2);
    }

    private static void requestLifecycle(SandboxGateway gateway, SandboxOperationType type, String key) {
        if (type == SandboxOperationType.SANDBOX_PAUSE) {
            gateway.pause(new PauseSandboxCommand(SCOPE, ACTOR, 7001L, key));
        } else {
            gateway.resume(new ResumeSandboxCommand(SCOPE, ACTOR, 7001L, key));
        }
    }

    @Test
    void pausedSandboxCannotReceivePortRequests() {
        var fixture = gatewayFixture();
        fixture.instances.insert(statusInstance(SandboxInstanceStatus.PAUSED, "provider-sandbox-old"));
        var command = allBaselineOperationCommands(SCOPE).stream().filter(value -> value.operationType() == SandboxOperationType.PORT_REQUEST)
                .findFirst().orElseThrow();
        assertThatThrownBy(() -> fixture.gateway().operate(command)).isInstanceOf(SandboxLeaseLostException.class);
    }

    @Test
    void processStartPreservesExplicitPtyAndLegacyDefault() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());
        var base = (io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest)
                allBaselineOperationCommands(SCOPE).stream().filter(value -> value.operationType() == SandboxOperationType.PROCESS_START)
                        .findFirst().orElseThrow().request();
        var command = new StartSandboxProcessCommand(SCOPE, ACTOR, 7001L, base.executable(), base.args(), base.cwd(),
                base.environmentLiterals(), base.limits(), "pty-start", true);
        fixture.gateway().startProcess(command);
        var operation = fixture.operations.operations.values().iterator().next();
        var stored = (io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest)
                new SandboxProviderRequestCodec(new tools.jackson.databind.json.JsonMapper()).decode(operation.operationType(),
                        fixture.operations.requestJsonByOperationId.get(operation.id()));
        assertThat(stored.pty()).isTrue();
        assertThat(new StartSandboxProcessCommand(SCOPE, ACTOR, 7001L, base.executable(), base.args(), base.cwd(),
                base.environmentLiterals(), base.limits(), "legacy").pty()).isFalse();
    }

    @Test
    void sameOperationKeyWithChangedFileBytesConflictsAndRetainsRequester() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());
        var command = allBaselineOperationCommands(SCOPE).stream().filter(value -> value.operationType() == SandboxOperationType.FILE_WRITE)
                .findFirst().orElseThrow();
        fixture.gateway().operate(command);
        var original = (io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest) command.request();
        var changed = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest(original.instance(),
                original.path(), new byte[]{8, 9}, original.offset(), original.chunkDigest(), original.finalChunk(), original.wholeFileDigest());
        assertThatThrownBy(() -> fixture.gateway().operate(new SandboxOperationCommand(SCOPE, ACTOR, command.sandboxId(),
                command.operationType(), changed, command.idempotencyKey()))).isInstanceOf(SandboxProtocolException.class);
        assertThat(fixture.operations.operations.values()).singleElement().satisfies(operation ->
                assertThat(operation.origin().actorId()).isEqualTo(ACTOR.actorId()));
    }

    @Test
    void startProcessIsIdempotentAndConflictsOnChangedArguments() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());
        var base = (io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest)
                allBaselineOperationCommands(SCOPE).stream().filter(value -> value.operationType() == SandboxOperationType.PROCESS_START)
                        .findFirst().orElseThrow().request();
        var command = new StartSandboxProcessCommand(SCOPE, ACTOR, 7001L, base.executable(), base.args(), base.cwd(),
                base.environmentLiterals(), base.limits(), "start-once");
        var first = fixture.gateway().startProcess(command);
        assertThat(fixture.gateway().startProcess(command).processId()).isEqualTo(first.processId());
        var changed = new StartSandboxProcessCommand(SCOPE, ACTOR, 7001L, base.executable(), List.of("changed"), base.cwd(),
                base.environmentLiterals(), base.limits(), "start-once");
        assertThatThrownBy(() -> fixture.gateway().startProcess(changed)).isInstanceOf(SandboxProtocolException.class);
        assertThat(fixture.jobs.submissions).hasSize(1);
    }

    @Test
    void renewSameKeyRejectsDifferentTtlAndPauseKeyCannotBecomeResume() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());
        fixture.gateway().renew(new RenewSandboxCommand(SCOPE, ACTOR, 7001L, 900L, "same-renew"));
        fixture.gateway(java.time.Clock.offset(SandboxApplicationTestFixtures.CLOCK, java.time.Duration.ofMinutes(1)))
                .renew(new RenewSandboxCommand(SCOPE, ACTOR, 7001L, 900L, "same-renew"));
        assertThat(fixture.jobs.submissions).hasSize(1);
        assertThatThrownBy(() -> fixture.gateway().renew(new RenewSandboxCommand(SCOPE, ACTOR, 7001L, 901L, "same-renew")))
                .isInstanceOf(SandboxProtocolException.class);
        var paused = gatewayFixture();
        paused.instances.insert(runningInstance());
        paused.gateway().pause(new PauseSandboxCommand(SCOPE, ACTOR, 7001L, "lifecycle-key"));
        assertThatThrownBy(() -> paused.gateway().resume(new ResumeSandboxCommand(SCOPE, ACTOR, 7001L, "lifecycle-key")))
                .isInstanceOf(SandboxProtocolException.class);
    }

    @Test
    void terminationRetryRequiresDefinitiveFailureAndNeverReplaysPendingOrUnknownKill() {
        var fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());
        var gateway = fixture.gateway();
        gateway.requestTerminate(new RequestSandboxTerminateCommand(SCOPE, ACTOR, 7001L, "USER_REQUESTED", "kill-1"));
        assertThatThrownBy(() -> gateway.requestTerminate(new RequestSandboxTerminateCommand(
                SCOPE, ACTOR, 7001L, "USER_REQUESTED", "kill-2")))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxException.class);
        var operation = fixture.operations.operations.values().iterator().next();
        operation.fail(NOW, operation.fencingToken(), new io.saasforge.sandbox.core.runtime.SandboxError(
                "SANDBOX_REFUSED", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.PERMANENT, "refused", false));
        gateway.requestTerminate(new RequestSandboxTerminateCommand(SCOPE, ACTOR, 7001L, "USER_REQUESTED", "kill-3"));
        assertThat(fixture.operations.operations).hasSize(2);
    }

    @Test
    void repeatedCreationReturnsOriginalIdentityWithoutAnotherSubmission() {
        var fixture = gatewayFixture();
        var command = createCommand(SCOPE);
        var first = fixture.gateway().create(command);
        var second = fixture.gateway().create(command);
        assertThat(second.sandboxId()).isEqualTo(first.sandboxId());
        assertThat(fixture.instances.instances).hasSize(1);
        assertThat(fixture.operations.operations).hasSize(1);
        assertThat(fixture.jobs.submissions).hasSize(1);
    }

    @Test
    void creationKeyCannotBeReusedForDifferentOwner() {
        var fixture = gatewayFixture();
        var command = createCommand(SCOPE);
        fixture.gateway().create(command);
        var changed = new CreateSandboxCommand(command.scope(), command.actor(), command.ownerType(), "other-owner",
                command.templateCode(), command.templateVersion(), command.profileCode(), command.profileVersion(),
                command.providerRouteCode(), command.providerRouteVersion(), command.idempotencyKey());
        assertThatThrownBy(() -> fixture.gateway().create(changed))
                .isInstanceOf(SandboxProtocolException.class).hasMessageContaining("idempotency");
    }

    @Test
    void reconciliationCreatesNewDeliveryIdentityWithoutChangingProviderIdentity() {
        var fixture = gatewayFixture();
        fixture.gateway().create(createCommand(SCOPE));
        SandboxOperation operation = fixture.operations.operations.values().iterator().next();
        operation.markInFlight(NOW, operation.fencingToken());
        operation.markUnknown(NOW, operation.fencingToken(), new io.saasforge.sandbox.core.runtime.SandboxError(
                "SANDBOX_TIMEOUT", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.ACCEPTANCE_UNKNOWN, "unknown", true));
        String providerKey = operation.idempotencyKey();

        fixture.gateway().reconcile(new ReconcileSandboxOperationCommand(SCOPE, ACTOR, operation.id()));

        assertThat(fixture.jobs.submissions).hasSize(2);
        assertThat(fixture.jobs.submissions.get(1).idempotencyKey())
                .isNotEqualTo(fixture.jobs.submissions.get(0).idempotencyKey());
        assertThat(operation.idempotencyKey()).isEqualTo(providerKey);
        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.PENDING);
        assertThat(operation.providerEffect().phase())
                .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.RECONCILING);
        assertThat(fixture.jobs.submissions.get(1).payload()).containsEntry("reconcile", true);
        operation.markInFlight(NOW, operation.fencingToken());
        operation.complete(NOW, operation.fencingToken());
        assertThat(operation.error()).isNull();
    }

    @Test
    void managedWriteReconciliationPreservesOriginalEffectPhase() {
        var fixture = gatewayFixture();
        var operation = SandboxOperation.pending(9001L, SCOPE, 7001L, SandboxOperationType.FILE_WRITE,
                SandboxApplicationTestFixtures.digest('a'), "input", NOW);
        operation.recordOrigin(new SandboxInlineInputOrigin(30, 40, 50, 1, NOW.plusSeconds(10)).forActor("SYS_USER", 60L));
        operation.markInFlight(NOW, operation.fencingToken());
        operation.advanceProviderEffect(0, SandboxProviderEffectPhase.NOT_STARTED, SandboxProviderEffectPhase.DATA_PLANE_PENDING,
                SandboxApplicationTestFixtures.digest('b'), NOW);
        operation.advanceProviderEffect(1, SandboxProviderEffectPhase.DATA_PLANE_PENDING, SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED,
                SandboxApplicationTestFixtures.digest('b'), NOW);
        operation.markUnknown(NOW, operation.fencingToken(), new io.saasforge.sandbox.core.runtime.SandboxError(
                "SANDBOX_TIMEOUT", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.ACCEPTANCE_UNKNOWN, "unknown", false));
        fixture.operations.insert(operation, "{}");
        var original = operation.providerEffect();

        fixture.gateway().reconcile(new ReconcileSandboxOperationCommand(SCOPE, ACTOR, operation.id()));

        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.PENDING);
        assertThat(operation.providerEffect()).isEqualTo(original);
        assertThat(fixture.jobs.submissions).singleElement().satisfies(job -> assertThat(job.payload()).containsEntry("reconcile", true));
    }

    @Test
    void createPersistsRequestedInstanceCreateOperationInitialEventAndOneTechnicalJob() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();

        SandboxInstanceView view = fixture.gateway().create(createCommand(SCOPE));

        assertThat(view.status()).isEqualTo(SandboxInstanceStatus.REQUESTED);
        assertThat(view.scope()).isEqualTo(SCOPE);
        assertThat(view.ownerType()).isEqualTo("ORDER");
        assertThat(view.ownerRef()).isEqualTo("order-1001");
        SandboxInstance instance = fixture.instances.instances.get(view.sandboxId());
        assertThat(instance.providerRouteSnapshot()).contains("\"safe\":\"route\"");
        assertThat(fixture.operations.operations.values())
                .extracting(SandboxOperation::operationType)
                .containsExactly(SandboxOperationType.SANDBOX_CREATE);
        assertThat(fixture.events.events).hasSize(1);
        assertThat(fixture.jobs.submissions).singleElement().satisfies(submission -> {
            assertThat(submission.scope()).isEqualTo(SCOPE);
            assertThat(submission.operationType()).isEqualTo(SandboxOperationType.SANDBOX_CREATE);
            assertThat(submission.idempotencyKey()).isEqualTo("sandbox-delivery-" + submission.operationId());
        });
    }

    @Test
    void typedOperateCoversEveryBaselineAndRejectsMismatchedPayloadBeforePersistence() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        fixture.instances.insert(runningInstance());
        SandboxGateway gateway = fixture.gateway();

        List<SandboxOperationCommand> commands = allBaselineOperationCommands(SCOPE);
        commands.forEach(command -> {
            SandboxOperationView view = gateway.operate(command);
            assertThat(view.operationType()).isEqualTo(command.operationType());
            assertThat(view.status()).isEqualTo(SandboxOperationStatus.PENDING);
        });
        int persistedOperations = fixture.operations.operations.size();
        int submittedJobs = fixture.jobs.submissions.size();

        assertThatThrownBy(() -> mismatchedCommand(SCOPE))
                .isInstanceOf(SandboxProtocolException.class)
                .hasMessageContaining("operationType does not match typed provider request");
        assertThat(fixture.operations.operations).hasSize(persistedOperations);
        assertThat(fixture.jobs.submissions).hasSize(submittedJobs);
    }

    @Test
    void lifecycleRequestsPersistIntermediateStatusBeforeProviderDelivery() {
        SandboxApplicationTestFixtures.GatewayFixture pauseFixture = gatewayFixture();
        pauseFixture.instances.insert(runningInstance());
        SandboxInstanceView pausing = pauseFixture.gateway().pause(new PauseSandboxCommand(
                SCOPE,
                ACTOR,
                7001L,
                "pause-7001"
        ));

        assertThat(pausing.status()).isEqualTo(SandboxInstanceStatus.PAUSING);
        assertThat(pauseFixture.instances.instances.get(7001L).status()).isEqualTo(SandboxInstanceStatus.PAUSING);

        SandboxApplicationTestFixtures.GatewayFixture resumeFixture = gatewayFixture();
        resumeFixture.instances.insert(statusInstance(SandboxInstanceStatus.PAUSED, "provider-sandbox-old"));
        SandboxInstanceView resuming = resumeFixture.gateway().resume(new ResumeSandboxCommand(
                SCOPE,
                ACTOR,
                7001L,
                "resume-7001"
        ));

        assertThat(resuming.status()).isEqualTo(SandboxInstanceStatus.RESUMING);
        assertThat(resumeFixture.instances.instances.get(7001L).status()).isEqualTo(SandboxInstanceStatus.RESUMING);

        SandboxApplicationTestFixtures.GatewayFixture terminateFixture = gatewayFixture();
        terminateFixture.instances.insert(runningInstance());
        SandboxInstanceView terminating = terminateFixture.gateway().requestTerminate(new RequestSandboxTerminateCommand(
                SCOPE,
                ACTOR,
                7001L,
                "USER_REQUESTED",
                "terminate-7001"
        ));

        assertThat(terminating.status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
        assertThat(terminateFixture.instances.instances.get(7001L).status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
    }

    @Test
    void renewUsesCommandTtlAsProviderRequestedExpiry() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        long oldFence = instance.fencingToken();
        fixture.instances.insert(instance);

        SandboxInstanceView view = fixture.gateway().renew(
                new RenewSandboxCommand(SCOPE, ACTOR, 7001L, 900L, "renew-900"));

        SandboxOperation operation = fixture.operations.operations.values().iterator().next();
        SandboxRenewProviderRequest request = (SandboxRenewProviderRequest) new SandboxProviderRequestCodec(new tools.jackson.databind.json.JsonMapper())
                .decode(operation.operationType(), fixture.operations.requestJsonByOperationId.get(operation.id()));
        assertThat(request.expiresAt()).isEqualTo(NOW.plusSeconds(900));
        assertThat(operation.origin()).isNotNull();
        assertThat(operation.origin().actorType()).isEqualTo(ACTOR.actorType());
        assertThat(operation.origin().actorId()).isEqualTo(ACTOR.actorId());
        assertThat(operation.origin().reason()).isEqualTo("SANDBOX_RENEW");
        assertThat(view.status()).isEqualTo(SandboxInstanceStatus.ROTATING);
        assertThat(fixture.instances.instances.get(7001L).rotationReturnStatus())
                .contains(SandboxInstanceStatus.RUNNING);
        assertThat(fixture.instances.instances.get(7001L).fencingToken()).isEqualTo(oldFence + 1);
    }

    @Test
    void rotatingInstanceRejectsNewWorkButStillAllowsInspectAndKill() {
        SandboxApplicationTestFixtures.GatewayFixture blockedFixture = gatewayFixture();
        SandboxInstance rotating = runningInstance();
        rotating.beginSessionRotation(NOW.plusSeconds(1), rotating.fencingToken());
        blockedFixture.instances.insert(rotating);
        SandboxGateway blockedGateway = blockedFixture.gateway();
        SandboxOperationCommand fileRead = allBaselineOperationCommands(SCOPE).stream()
                .filter(command -> command.operationType() == SandboxOperationType.FILE_READ)
                .findFirst()
                .orElseThrow();

        assertThatThrownBy(() -> blockedGateway.operate(fileRead))
                .isInstanceOf(SandboxLeaseLostException.class)
                .hasMessageContaining("rotation");
        assertThat(blockedGateway.inspect(new InspectSandboxCommand(SCOPE, ACTOR, rotating.id())).status())
                .isEqualTo(SandboxInstanceStatus.ROTATING);

        SandboxApplicationTestFixtures.GatewayFixture killFixture = gatewayFixture();
        SandboxInstance killRotating = runningInstance();
        killRotating.beginSessionRotation(NOW.plusSeconds(1), killRotating.fencingToken());
        killFixture.instances.insert(killRotating);
        assertThat(killFixture.gateway().requestTerminate(new RequestSandboxTerminateCommand(
                SCOPE,
                ACTOR,
                killRotating.id(),
                "USER_REQUESTED",
                "kill-rotating-7001"
        )).status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
    }
}
