package io.saasforge.sandbox.e2b;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.application.SandboxOperationAcceptanceService;
import io.saasforge.sandbox.application.SandboxOperationResultCodec;
import io.saasforge.sandbox.application.SandboxProviderOperationCompletion;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxMetrics;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.usage.port.UsageRecorder;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class E2bRuntimeAcceptanceTestSupport {
    private E2bRuntimeAcceptanceTestSupport() { }

    static void assertRecoveredCreateSucceeds(SandboxPreparedProviderBinding binding, SandboxProviderOperationResult result,
                                             SandboxRuntimeScope scope, Instant now, String digest) {
        SandboxInstance instance = SandboxInstance.provisioning(scope, 7001L, binding, now);
        instance.protectProviderBinding("application/json", "binding-cipher",
                binding.digest(), now, binding.providerScopeTag(), instance.fencingToken());
        SandboxOperation operation = SandboxOperation.pending(9001L, scope, 7001L,
                SandboxOperationType.SANDBOX_CREATE, digest, "original-create", now);
        operation.recordOrigin(new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin("SYSTEM", null, "fixture:provider-completion", "PROVIDER_REQUEST"));
        operation.markInFlight(now, operation.fencingToken());
        operation.markUnknown(now, operation.fencingToken(), new io.saasforge.sandbox.core.runtime.SandboxError(
                "SANDBOX_DELIVERY_UNKNOWN", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                "acceptance unavailable", false));
        operation.requestReconciliation(now);
        operation.markInFlight(now, operation.fencingToken());
        var instances = mock(SandboxInstanceRepository.class);
        var operations = mock(SandboxOperationRepository.class);
        var results = mock(SandboxOperationResultRepository.class);
        var protector = mock(SandboxProviderSessionProtector.class);
        when(instances.findByIdForUpdate(scope, instance.id())).thenReturn(Optional.of(instance));
        when(operations.findByIdForUpdate(scope, operation.id())).thenReturn(Optional.of(operation));
        when(operations.updateIfVersionMatches(any(), anyLong())).thenReturn(true);
        when(instances.updateProviderSessionIfMatches(any(), anyLong(), anyLong(), anyLong(), any())).thenReturn(true);
        when(protector.protect(any(), any(), any(), anyLong(), any())).thenAnswer(invocation -> {
            io.saasforge.sandbox.provider.SandboxProviderSessionMaterial material = invocation.getArgument(4);
            return new io.saasforge.sandbox.port.SandboxProtectedProviderSession("cipher",
                    binding.digest(), material.format(), material.digest(), invocation.getArgument(3));
        });
        var service = new SandboxOperationAcceptanceService(instances, mock(SandboxProcessRepository.class), operations,
                results, mock(SandboxEventRepository.class), mock(SandboxPortLeaseRepository.class), protector,
                new SandboxOperationResultCodec(new tools.jackson.databind.json.JsonMapper()), new AtomicLong(10000)::incrementAndGet,
                Clock.fixed(now, ZoneOffset.UTC), mock(SandboxMetrics.class), mock(UsageRecorder.class));

        service.accept(new SandboxProviderOperationCompletion(scope, binding.providerCode(), binding.digest(),
                instance.id(), operation.id(), SandboxOperationType.SANDBOX_CREATE, digest,
                instance.fencingToken(), result, now, false));

        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.SUCCEEDED);
        assertThat(instance.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
        assertThat(instance.providerInstanceReference()).hasValueSatisfying(reference ->
                assertThat(reference.value()).isEqualTo("sandbox-recovered"));
        assertThat(instance.hasProtectedProviderSession()).isTrue();
        verify(results).insertIfAbsent(any());
    }

    static void assertFileWriteSucceeds(SandboxPreparedProviderBinding binding, SandboxProviderOperationResult result,
                                       SandboxRuntimeScope scope, Instant now, String digest) {
        SandboxInstance instance = SandboxInstance.reconstitute(7001L, scope, "TEST", "write-file", "template", 1,
                digest, "profile", 1, digest, binding.providerCode(), binding.protocolVersion(), digest, "{}",
                "application/json", "binding-cipher", binding.digest(), now,
                binding.providerScopeTag(), "sandbox-remote", digest, "application/json", digest,
                "session-cipher", 1L, SandboxInstanceStatus.RUNNING,
                1L, now.plusSeconds(3600), now, now);
        SandboxOperation operation = SandboxOperation.pending(9001L, scope, 7001L,
                SandboxOperationType.FILE_WRITE, digest, "write-idem", now);
        operation.recordOrigin(new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin("SYSTEM", null, "fixture:provider-completion", "PROVIDER_REQUEST"));
        operation.markInFlight(now, operation.fencingToken());
        var instances = mock(SandboxInstanceRepository.class);
        var operations = mock(SandboxOperationRepository.class);
        var results = mock(SandboxOperationResultRepository.class);
        when(instances.findByIdForUpdate(scope, instance.id())).thenReturn(Optional.of(instance));
        when(operations.findByIdForUpdate(scope, operation.id())).thenReturn(Optional.of(operation));
        when(operations.updateIfVersionMatches(any(), anyLong())).thenReturn(true);
        var service = new SandboxOperationAcceptanceService(instances, mock(SandboxProcessRepository.class), operations,
                results, mock(SandboxEventRepository.class), mock(SandboxPortLeaseRepository.class),
                mock(SandboxProviderSessionProtector.class), new SandboxOperationResultCodec(new tools.jackson.databind.json.JsonMapper()),
                new AtomicLong(10000)::incrementAndGet, Clock.fixed(now, ZoneOffset.UTC), mock(SandboxMetrics.class),
                mock(UsageRecorder.class));
        service.accept(new SandboxProviderOperationCompletion(scope, binding.providerCode(), binding.digest(),
                instance.id(), operation.id(), SandboxOperationType.FILE_WRITE, digest, instance.fencingToken(), result, now, false));
        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.SUCCEEDED);
        verify(results).insertIfAbsent(any());
    }
}
