package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.port.SandboxInlineInputAdmission;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.NOW;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.ACTOR;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.completedCreateWithDynamicTokens;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.completedReplacementRestore;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.completedWithSession;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.completion;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.gatewayFixture;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.inFlightOperation;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.receipt;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.runningInstance;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.sessionMaterial;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.statusInstance;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.unknownOperation;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxOperationAcceptanceServiceTest {

    @Test
    void providerUsagePersistsOnlyReportedCountersAndDimensions() {
        var fixture = gatewayFixture();
        var instance = runningInstance();
        var operation = inFlightOperation(SandboxOperationType.USAGE_READ);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        var usage = new java.util.ArrayList<io.saasforge.usage.UsageRecord>();
        var service = new SandboxOperationAcceptanceService(fixture.instances, fixture.processes, fixture.operations,
                fixture.operationResults, fixture.events, fixture.portLeases, fixture.sessionProtector,
                new SandboxOperationResultCodec(new tools.jackson.databind.json.JsonMapper()), fixture.ids::incrementAndGet,
                SandboxApplicationTestFixtures.CLOCK, new io.saasforge.sandbox.adapter.metrics.NoopSandboxMetrics(), new RecordingUsageRecorder(usage));
        var result = new SandboxProviderOperationResult.Completed(new io.saasforge.sandbox.provider.SandboxProviderUsage(
                java.util.Map.of("cpuMillis", 17L), java.util.Map.of("source", "provider-metrics")), receipt("usage"),
                new SandboxProviderSessionUpdate.Unchanged());
        service.accept(completion(instance, operation, result));
        assertThat(usage).singleElement().satisfies(row -> {
            assertThat(row.purpose()).isEqualTo("PROVIDER_MEASUREMENT");
            assertThat(row.measurements()).containsExactly(new io.saasforge.usage.UsageMeasurement("cpuMillis", 17L, "PROVIDER_COUNTER"));
            assertThat(row.dimensions()).containsEntry("source", "provider-metrics");
        });
    }

    @Test
    void duplicateCompletionRecordsMeasuredUsageAndMetricsOnce() {
        var fixture = gatewayFixture();
        var instance = runningInstance();
        var operation = inFlightOperation(SandboxOperationType.FILE_READ);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var usage = new java.util.ArrayList<io.saasforge.usage.UsageRecord>();
        var service = new SandboxOperationAcceptanceService(fixture.instances, fixture.processes, fixture.operations,
                fixture.operationResults, fixture.events, fixture.portLeases, fixture.sessionProtector,
                new SandboxOperationResultCodec(new tools.jackson.databind.json.JsonMapper()), fixture.ids::incrementAndGet,
                SandboxApplicationTestFixtures.CLOCK,
                new io.saasforge.sandbox.adapter.metrics.MicrometerSandboxMetrics(registry), new RecordingUsageRecorder(usage));
        var result = new SandboxProviderOperationResult.Completed(
                new io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult(
                        new byte[]{1, 2, 3}, 0, true, "sha256:" + "a".repeat(64)), receipt("read"),
                new SandboxProviderSessionUpdate.Unchanged());
        var completed = completion(instance, operation, result);
        service.accept(completed);
        service.accept(completed);
        assertThat(usage).singleElement().satisfies(row -> {
            assertThat(row.sourceAppId()).isEqualTo(instance.scope().sourceAppId());
            assertThat(row.tenantId()).isEqualTo(instance.scope().tenantId());
            assertThat(row.executionReferenceId()).isEqualTo(operation.id().toString());
            assertThat(row.measurements()).contains(new io.saasforge.usage.UsageMeasurement("fileReadBytes", 3L, "BYTE"));
            assertThat(row.measurements()).extracting(io.saasforge.usage.UsageMeasurement::metricCode).containsExactly("elapsedMillis", "fileReadBytes");
            assertThat(row.requestedById()).isEqualTo(101L);
            assertThat(row.sessionId()).isNull();
        });
        assertThat(registry.get("saasforge.sandbox.operations").counter().count()).isEqualTo(1);
        assertThat(registry.get("saasforge.sandbox.instances.active").tag("status", "RUNNING").gauge().value()).isEqualTo(1);
    }

    @Test
    void unknownPauseOutcomeRetainsIntentForReconciliation() {
        var fixture = gatewayFixture();
        var instance = statusInstance(SandboxInstanceStatus.PAUSING, "provider-sandbox-old");
        var operation = inFlightOperation(SandboxOperationType.SANDBOX_PAUSE);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        fixture.acceptanceService().accept(completion(instance, operation,
                new SandboxProviderOperationResult.AcceptanceUnknown(new io.saasforge.sandbox.core.runtime.SandboxError(
                        "SANDBOX_TIMEOUT", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.ACCEPTANCE_UNKNOWN, "unknown", false))));
        assertThat(instance.status()).isEqualTo(SandboxInstanceStatus.PAUSING);
        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.UNKNOWN);
        assertThat(fixture.jobs.submissions).isEmpty();
    }

    @Test
    void managedPrewireDenialPersistsTerminalFailureWithoutProviderEffect() {
        var fixture = gatewayFixture();
        var instance = runningInstance();
        var operation = SandboxOperation.pending(9001L, instance.scope(), instance.id(), SandboxOperationType.FILE_WRITE,
                "sha256:" + "a".repeat(64), "input", NOW);
        operation.recordOrigin(new SandboxInlineInputOrigin(30, 40, 50, 1, NOW.plusSeconds(10)).forActor("SYS_USER", 60L));
        operation.markInFlight(NOW, operation.fencingToken());
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");

        var denied = new SandboxProviderOperationResult.Rejected(SandboxInlineInputAdmission.denied().error());
        var result = fixture.acceptanceService().acceptManagedInlinePrewireDenial(completion(instance, operation, denied));

        assertThat(result.status()).isEqualTo(SandboxOperationStatus.FAILED);
        assertThat(result.error()).contains(denied.error());
        assertThat(operation.providerEffect().phase()).isEqualTo(SandboxProviderEffectPhase.NOT_STARTED);
        assertThat(fixture.jobs.submissions).isEmpty();
    }

    @Test
    void managedPrewireDenialCannotOverwriteAnAlreadyStartedEffect() {
        var fixture = gatewayFixture();
        var instance = runningInstance();
        var operation = SandboxOperation.pending(9001L, instance.scope(), instance.id(), SandboxOperationType.FILE_WRITE,
                "sha256:" + "a".repeat(64), "input", NOW);
        operation.recordOrigin(new SandboxInlineInputOrigin(30, 40, 50, 1, NOW.plusSeconds(10)).forActor("SYS_USER", 60L));
        operation.markInFlight(NOW, operation.fencingToken());
        operation.advanceProviderEffect(0, SandboxProviderEffectPhase.NOT_STARTED, SandboxProviderEffectPhase.DATA_PLANE_PENDING,
                "sha256:" + "b".repeat(64), NOW);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");

        var denied = new SandboxProviderOperationResult.Rejected(SandboxInlineInputAdmission.denied().error());
        var completion = completion(instance, operation, denied);
        var result = fixture.acceptanceService().acceptManagedInlinePrewireDenial(completion);

        assertThat(result.status()).isEqualTo(SandboxOperationStatus.IN_FLIGHT);
        assertThat(operation.providerEffect().phase()).isEqualTo(SandboxProviderEffectPhase.DATA_PLANE_PENDING);
        assertThat(fixture.acceptanceService().accept(completion).status()).isEqualTo(SandboxOperationStatus.FAILED);
    }

    @Test
    void definitiveLifecycleRejectionsRestoreStableStates() {
        assertRejectedState(SandboxOperationType.SANDBOX_CREATE, SandboxInstanceStatus.REQUESTED, SandboxInstanceStatus.FAILED);
        assertRejectedState(SandboxOperationType.SANDBOX_PAUSE, SandboxInstanceStatus.PAUSING, SandboxInstanceStatus.RUNNING);
        assertRejectedState(SandboxOperationType.SANDBOX_RESUME, SandboxInstanceStatus.RESUMING, SandboxInstanceStatus.PAUSED);
    }

    private void assertRejectedState(SandboxOperationType type, SandboxInstanceStatus before, SandboxInstanceStatus after) {
        var fixture = gatewayFixture();
        var instance = statusInstance(before, before == SandboxInstanceStatus.REQUESTED ? null : "provider-sandbox-old");
        var operation = inFlightOperation(type);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        fixture.acceptanceService().accept(completion(instance, operation,
                new SandboxProviderOperationResult.Rejected(new io.saasforge.sandbox.core.runtime.SandboxError(
                        "SANDBOX_REFUSED", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.PERMANENT, "refused", false))));
        assertThat(fixture.instances.instances.get(instance.id()).status()).isEqualTo(after);
        assertThat(fixture.operations.operations.get(operation.id()).status()).isEqualTo(SandboxOperationStatus.FAILED);
    }

    @Test
    void oldFenceAndLateProviderResultCannotAdvanceTerminalOperation() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        SandboxOperation operation = unknownOperation(SandboxOperationType.SANDBOX_CONNECT);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        SandboxProviderOperationCompletion stale = completion(
                instance,
                operation,
                new SandboxProviderOperationResult.Accepted(
                        SandboxApplicationTestFixtures.receipt("late"),
                        new io.saasforge.sandbox.provider.SandboxProviderSessionUpdate.Unchanged()
                )
        ).withFencingToken(instance.fencingToken() - 1);

        assertThatThrownBy(() -> fixture.acceptanceService().accept(stale))
                .isInstanceOf(SandboxLeaseLostException.class);
        assertThat(fixture.operations.operations.get(operation.id()).status()).isEqualTo(SandboxOperationStatus.UNKNOWN);
    }

    @Test
    void protectsSessionReplacementBeforeAcceptanceAndNeverRedispatchesAfterProtectionLoss() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SANDBOX_CONNECT);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");

        fixture.acceptanceService().accept(completion(instance, operation, completedCreateWithDynamicTokens()));

        SandboxInstance updated = fixture.instances.instances.get(instance.id());
        assertThat(updated.hasProtectedProviderSession()).isTrue();
        assertThat(fixture.sessionProtector.protectedMaterials).hasSize(1);
        assertThat(fixture.sessionProtector.protectedMaterials.getFirst().toString())
                .doesNotContain("envd-token", "traffic-token");
        assertThat(fixture.operations.operations.get(operation.id()).status()).isEqualTo(SandboxOperationStatus.SUCCEEDED);
        assertThat(fixture.jobs.submissions).isEmpty();
    }

    @Test
    void createCompletionStoresProviderReferenceAndMovesInstanceToRunning() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = statusInstance(SandboxInstanceStatus.PROVISIONING, null);
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SANDBOX_CREATE);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");

        fixture.acceptanceService().accept(completion(
                instance,
                operation,
                completedInstance("provider-sandbox-created", SandboxInstanceStatus.RUNNING)
        ));

        SandboxInstance updated = fixture.instances.instances.get(instance.id());
        assertThat(updated.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
        assertThat(updated.providerInstanceReference()).hasValueSatisfying(reference ->
                assertThat(reference.value()).isEqualTo("provider-sandbox-created"));
        assertThat(fixture.operations.operations.get(operation.id()).status()).isEqualTo(SandboxOperationStatus.SUCCEEDED);
    }

    @Test
    void createCompletionRejectsPhysicalExpiryWithoutProviderSessionMaterial() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = statusInstance(SandboxInstanceStatus.PROVISIONING, null);
        instance.clearProtectedProviderSession(instance.fencingToken(), NOW.plusSeconds(1));
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SANDBOX_CREATE);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        var result = new SandboxProviderOperationResult.Completed(
                new SandboxProviderInstanceView(
                        instance.id(),
                        new SandboxProviderInstanceReference("provider-sandbox-created"),
                        "scope-tag-1",
                        SandboxInstanceStatus.RUNNING,
                        Optional.empty(),
                        Optional.of(NOW.plusSeconds(1800)),
                        Optional.empty()),
                receipt("create-without-session"),
                new SandboxProviderSessionUpdate.Unchanged());

        assertThatThrownBy(() -> fixture.acceptanceService().accept(completion(instance, operation, result)))
                .isInstanceOf(SandboxProtocolException.class)
                .hasMessage("provider physical expiry requires protected session material");
    }

    @Test
    void emptyKillCompletionTerminatesInstanceAndClearsItsSession() {
        var fixture = gatewayFixture();
        var instance = statusInstance(SandboxInstanceStatus.TERMINATING, "provider-sandbox-old");
        var operation = inFlightOperation(SandboxOperationType.SANDBOX_KILL);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        long sessionVersion = instance.providerSessionVersion();

        fixture.acceptanceService().accept(completion(instance, operation,
                new SandboxProviderOperationResult.Completed(
                        new io.saasforge.sandbox.provider.SandboxProviderResultPayload.Empty(),
                        receipt("empty-kill"), new SandboxProviderSessionUpdate.Clear())));

        assertThat(fixture.instances.instances.get(instance.id()).status()).isEqualTo(SandboxInstanceStatus.TERMINATED);
        assertThat(instance.hasProtectedProviderSession()).isFalse();
        assertThat(fixture.portLeases.revokedSessionVersions).contains(sessionVersion);
        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.SUCCEEDED);
    }

    @Test
    void unknownKillAndUnrelatedEmptyCompletionDoNotTerminateInstance() {
        var fixture = gatewayFixture();
        var instance = statusInstance(SandboxInstanceStatus.TERMINATING, "provider-sandbox-old");
        var operation = inFlightOperation(SandboxOperationType.SANDBOX_KILL);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        fixture.acceptanceService().accept(completion(instance, operation,
                new SandboxProviderOperationResult.AcceptanceUnknown(new io.saasforge.sandbox.core.runtime.SandboxError(
                        "SANDBOX_UNKNOWN", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                        "unknown", false))));
        assertThat(instance.status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
        assertThat(instance.hasProtectedProviderSession()).isTrue();

        var other = gatewayFixture();
        var running = runningInstance();
        var fileWrite = inFlightOperation(SandboxOperationType.FILE_WRITE);
        other.instances.insert(running);
        other.operations.insert(fileWrite, "{}");
        other.acceptanceService().accept(completion(running, fileWrite,
                new SandboxProviderOperationResult.Completed(
                        new io.saasforge.sandbox.provider.SandboxProviderResultPayload.Empty(),
                        receipt("empty-file-write"), new SandboxProviderSessionUpdate.Unchanged())));
        assertThat(running.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
    }

    @Test
    void pauseResumeAndKillCompletionsPersistInstanceLifecycleStatus() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance pausing = statusInstance(SandboxInstanceStatus.PAUSING, "provider-sandbox-old");
        SandboxOperation pause = inFlightOperation(SandboxOperationType.SANDBOX_PAUSE);
        fixture.instances.insert(pausing);
        fixture.operations.insert(pause, "{}");

        fixture.acceptanceService().accept(completion(
                pausing,
                pause,
                completedInstance("provider-sandbox-old", SandboxInstanceStatus.PAUSED)
        ));

        SandboxInstance paused = fixture.instances.instances.get(pausing.id());
        assertThat(paused.status()).isEqualTo(SandboxInstanceStatus.PAUSED);

        SandboxOperation resume = inFlightOperation(SandboxOperationType.SANDBOX_RESUME);
        fixture.operations.operations.put(resume.id(), resume);
        fixture.operations.versions.put(resume.id(), resume.versionNo());
        fixture.acceptanceService().accept(completion(
                paused,
                resume,
                completedInstance("provider-sandbox-old", SandboxInstanceStatus.RUNNING)
        ));

        SandboxInstance running = fixture.instances.instances.get(pausing.id());
        assertThat(running.status()).isEqualTo(SandboxInstanceStatus.RUNNING);

        SandboxOperation kill = inFlightOperation(SandboxOperationType.SANDBOX_KILL);
        running.transitionTo(SandboxInstanceStatus.TERMINATING, NOW.plusSeconds(3), running.fencingToken());
        assertThat(fixture.instances.updateIfVersionMatches(running, running.versionNo())).isTrue();
        fixture.operations.operations.put(kill.id(), kill);
        fixture.operations.versions.put(kill.id(), kill.versionNo());
        long sessionVersionBeforeKill = running.providerSessionVersion();

        fixture.acceptanceService().accept(completion(
                running,
                kill,
                new SandboxProviderOperationResult.Completed(
                        new SandboxProviderInstanceView(
                                running.id(),
                                new SandboxProviderInstanceReference("provider-sandbox-old"),
                                "scope-tag-1",
                                SandboxInstanceStatus.TERMINATED
                        ),
                        receipt("kill"),
                        new SandboxProviderSessionUpdate.Clear()
                )
        ));

        SandboxInstance terminated = fixture.instances.instances.get(pausing.id());
        assertThat(terminated.status()).isEqualTo(SandboxInstanceStatus.TERMINATED);
        assertThat(terminated.hasProtectedProviderSession()).isFalse();
        assertThat(fixture.portLeases.revokedSessionVersions).contains(sessionVersionBeforeKill);
    }

    @Test
    void renewCompletionExtendsPersistedInstanceExpiry() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SANDBOX_RENEW);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");

        fixture.acceptanceService().accept(completion(
                instance,
                operation,
                new SandboxProviderOperationResult.Completed(
                        new SandboxProviderInstanceView(
                                instance.id(),
                                new SandboxProviderInstanceReference("provider-sandbox-old"),
                                "scope-tag-1",
                                SandboxInstanceStatus.RUNNING,
                                Optional.of(NOW.plusSeconds(7200)),
                                Optional.of(NOW.plusSeconds(1800)),
                                Optional.<SandboxProviderResourceAttempt>empty()
                        ),
                        receipt("renew"),
                        new SandboxProviderSessionUpdate.Unchanged()
                )
        ));

        SandboxInstance renewed = fixture.instances.instances.get(instance.id());
        assertThat(renewed.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
        assertThat(renewed.expiresAt()).isEqualTo(NOW.plusSeconds(7200));
        assertThat(renewed.providerSessionExpiresAt()).contains(NOW.plusSeconds(1800));
    }

    @Test
    void renewReplacementAtomicallyChangesReferenceSessionAndReturnsFromRotation() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        long oldSessionVersion = instance.providerSessionVersion();
        instance.beginSessionRotation(NOW.plusSeconds(1), instance.fencingToken());
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SANDBOX_RENEW);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        var result = new SandboxProviderOperationResult.Completed(
                new SandboxProviderInstanceView(
                        instance.id(),
                        new SandboxProviderInstanceReference("provider-sandbox-new"),
                        "scope-tag-1",
                        SandboxInstanceStatus.RUNNING,
                        Optional.of(NOW.plusSeconds(7200)),
                        Optional.empty()),
                receipt("renew-replacement"),
                new SandboxProviderSessionUpdate.Replace(sessionMaterial("replacement-session", 'r')));
        var completion = new SandboxProviderOperationCompletion(
                instance.scope(),
                instance.providerCode(),
                instance.providerBindingDigest(),
                instance.id(),
                operation.id(),
                operation.operationType(),
                operation.canonicalRequestDigest(),
                instance.fencingToken(),
                result,
                NOW.plusSeconds(2),
                true);

        fixture.acceptanceService().accept(completion);

        SandboxInstance renewed = fixture.instances.instances.get(instance.id());
        assertThat(renewed.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
        assertThat(renewed.rotationReturnStatus()).isEmpty();
        assertThat(renewed.providerInstanceReference()).hasValueSatisfying(reference ->
                assertThat(reference.value()).isEqualTo("provider-sandbox-new"));
        assertThat(renewed.providerSessionVersion()).isEqualTo(oldSessionVersion + 1);
        assertThat(fixture.portLeases.revokedSessionVersions).contains(oldSessionVersion);
    }

    @Test
    void identicalSessionReplacementIsIdempotentButChangedMaterialRevokesOldLeases() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SANDBOX_CONNECT);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");

        fixture.acceptanceService().accept(completion(instance, operation, completedWithSession("same-canonical-material", 's')));
        long version = fixture.instances.instances.get(instance.id()).providerSessionVersion();
        fixture.operations.operations.put(operation.id(), inFlightOperation(SandboxOperationType.SANDBOX_CONNECT));
        fixture.acceptanceService().accept(completion(
                fixture.instances.instances.get(instance.id()),
                fixture.operations.operations.get(operation.id()),
                completedWithSession("same-canonical-material", 's')
        ));
        assertThat(fixture.instances.instances.get(instance.id()).providerSessionVersion()).isEqualTo(version);

        fixture.operations.operations.put(operation.id(), inFlightOperation(SandboxOperationType.SANDBOX_CONNECT));
        fixture.acceptanceService().accept(completion(
                fixture.instances.instances.get(instance.id()),
                fixture.operations.operations.get(operation.id()),
                completedWithSession("rotated-material", 'u')
        ));

        assertThat(fixture.instances.instances.get(instance.id()).providerSessionVersion()).isEqualTo(version + 1);
        assertThat(fixture.portLeases.revokedSessionVersions).contains(version);
    }

    @Test
    void failedSessionCasDoesNotRevokeOldPortLeases() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SANDBOX_CONNECT);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        fixture.instances.rejectNextProviderSessionUpdate = true;

        assertThatThrownBy(() -> fixture.acceptanceService().accept(completion(
                instance,
                operation,
                completedWithSession("rotated-material", 'u')
        ))).isInstanceOf(SandboxLeaseLostException.class);

        assertThat(fixture.portLeases.revokedSessionVersions).isEmpty();
    }

    @Test
    void lateOldSessionResponseCannotCrossRotationFence() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SANDBOX_CONNECT);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        SandboxProviderOperationCompletion staleCompletion = completion(
                instance,
                operation,
                completedWithSession("late-old-session", 'u')
        );
        long previousSessionVersion = instance.providerSessionVersion();
        instance.beginSessionRotation(NOW.plusSeconds(1), instance.fencingToken());
        assertThat(fixture.instances.updateIfVersionMatches(instance, 0L)).isTrue();

        assertThatThrownBy(() -> fixture.acceptanceService().accept(staleCompletion))
                .isInstanceOf(SandboxLeaseLostException.class);
        assertThat(instance.providerSessionVersion()).isEqualTo(previousSessionVersion);
    }

    @Test
    void snapshotReplacementAtomicallyChangesOnlyProviderReference() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SNAPSHOT_RESTORE);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");

        fixture.acceptanceService().accept(completion(
                instance,
                operation,
                completedReplacementRestore("provider-sandbox-new")
        ).asReplacementRestore());

        SandboxInstance updated = fixture.instances.instances.get(instance.id());
        assertThat(updated.id()).isEqualTo(instance.id());
        assertThat(updated.providerInstanceReference()).hasValueSatisfying(reference ->
                assertThat(reference.value()).isEqualTo("provider-sandbox-new"));
        assertThat(updated.acceptsProviderReference("provider-sandbox-old")).isFalse();
    }

    @Test
    void processStartCompletionStoresProviderProcessReferenceAndStatus() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        SandboxOperation operation = inFlightOperation(SandboxOperationType.PROCESS_START);
        SandboxProcess process = new SandboxProcess(
                8001L,
                instance.scope(),
                instance.id(),
                operation.id(),
                instance.providerBindingDigest(),
                SandboxProcessStatus.QUEUED,
                NOW
        );
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        fixture.processes.insert(process);

        fixture.acceptanceService().accept(completion(
                instance,
                operation,
                new SandboxProviderOperationResult.Completed(
                        new SandboxProviderProcessView(8001L, "provider-process-1", "RUNNING"),
                        receipt("process-start"),
                        new SandboxProviderSessionUpdate.Unchanged()
                )
        ));

        SandboxProcess updated = fixture.processes.findById(instance.scope(), 8001L).orElseThrow();
        assertThat(updated.providerProcessId()).hasValue("provider-process-1");
        assertThat(updated.status()).isEqualTo(SandboxProcessStatus.RUNNING);
        assertThat(updated.exitCode()).isEmpty();
        assertThat(fixture.operations.operations.get(operation.id()).status()).isEqualTo(SandboxOperationStatus.SUCCEEDED);
    }

    @Test
    void completedProviderResultIsPersistedAndQueryReturnsSafePayload() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SANDBOX_CONNECT);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");

        fixture.acceptanceService().accept(completion(instance, operation, completedWithSession("same-canonical-material", 's')));

        SandboxOperationResultView result = fixture.gateway().operationResult(new QuerySandboxOperationResultCommand(
                instance.scope(),
                ACTOR,
                operation.id()
        ));
        assertThat(result.operationId()).isEqualTo(operation.id());
        assertThat(result.sandboxId()).isEqualTo(instance.id());
        assertThat(result.operationType()).isEqualTo(SandboxOperationType.SANDBOX_CONNECT);
        assertThat(result.payloadKind()).isEqualTo("SANDBOX_INSTANCE");
        assertThat(result.payloadDigest()).matches("^sha256:[0-9a-f]{64}$");
        assertThat(result.payload())
                .containsEntry("logicalSandboxId", "7001")
                .containsEntry("providerInstanceRef", "provider-sandbox-old")
                .containsEntry("providerScopeTag", "scope-tag-1")
                .containsEntry("status", "RUNNING");
    }

    private static SandboxProviderOperationResult.Completed completedInstance(
            String providerReference,
            SandboxInstanceStatus status
    ) {
        return new SandboxProviderOperationResult.Completed(
                new SandboxProviderInstanceView(
                        7001L,
                        new SandboxProviderInstanceReference(providerReference),
                        "scope-tag-1",
                        status
                ),
                receipt("instance-" + status.name().toLowerCase()),
                new SandboxProviderSessionUpdate.Unchanged()
        );
    }
}
