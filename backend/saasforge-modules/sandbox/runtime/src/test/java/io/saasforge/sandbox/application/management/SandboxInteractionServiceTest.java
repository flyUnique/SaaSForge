package io.saasforge.sandbox.application.management;

import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityPrincipal;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.AuthenticationMethod;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SandboxInteractionServiceTest {
    private final SandboxInstanceRepository instances = mock(SandboxInstanceRepository.class);
    private final SandboxProcessRepository processes = mock(SandboxProcessRepository.class);
    private final SandboxOperationRepository operations = mock(SandboxOperationRepository.class);
    private final SandboxGateway gateway = mock(SandboxGateway.class);

    @Test
    void scopeAndActorComeFromTrustedContextAndCrossAppReadsAreDenied() {
        var context = context(21L);
        var instance = mock(SandboxInstance.class);
        when(instance.status()).thenReturn(SandboxInstanceStatus.RUNNING);
        when(instance.providerInstanceReference()).thenReturn(Optional.of(new SandboxProviderRequests.SandboxProviderInstanceReference("bound-provider")));
        when(instances.findById(new SandboxRuntimeScope(11L, 21L), 101L)).thenReturn(Optional.of(instance));
        when(instances.findByIdForUpdate(new SandboxRuntimeScope(11L, 21L), 101L)).thenReturn(Optional.of(instance));
        var service = service();
        service.file(context, 101L, file());
        var command = ArgumentCaptor.forClass(SandboxOperationCommand.class);
        verify(gateway).operate(command.capture());
        assertThat(command.getValue().scope()).isEqualTo(new SandboxRuntimeScope(11L, 21L));
        assertThat(command.getValue().actor().actorId()).isEqualTo(51L);
        assertThatThrownBy(() -> service.file(context(22L), 101L, file()))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxException.class);
        verify(instances).findById(new SandboxRuntimeScope(11L, 22L), 101L);
    }

    @Test
    void rejectsMissingPermissionBeforeRepositoryOrProviderAccess() {
        var context = context(21L);
        when(context.hasPermission("sandbox:instance:operate")).thenReturn(false);
        var service = service();
        assertThatThrownBy(() -> service.file(context, 101L, file()))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        verify(instances, never()).findById(any(), any());
        verify(gateway, never()).operate(any());
    }

    @Test
    void nonRunningSandboxRejectsNewFileAndProcessActionsBeforeGatewaySubmission() {
        var instance = mock(SandboxInstance.class);
        when(instance.status()).thenReturn(SandboxInstanceStatus.PAUSED);
        when(instance.providerInstanceReference()).thenReturn(Optional.of(new SandboxProviderRequests.SandboxProviderInstanceReference("bound-provider")));
        when(instances.findById(any(), eq(101L))).thenReturn(Optional.of(instance));
        when(instances.findByIdForUpdate(any(), eq(101L))).thenReturn(Optional.of(instance));
        var service = service();
        assertThatThrownBy(() -> service.file(context(21L), 101L, file()))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxException.class)
                .hasMessageContaining("running");
        assertThatThrownBy(() -> service.startProcess(context(21L), 101L,
                new SandboxInteractionRequests.StartProcess("echo", java.util.List.of("hello"), ".", false,
                        10, 65536, 128, 1, "process-start")))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxException.class);
        verify(gateway, never()).operate(any());
        verify(gateway, never()).startProcess(any());
    }

    @Test
    void locksTheLatestInstanceStateBeforeNewInteractiveSubmission() {
        var before = mock(SandboxInstance.class);
        when(before.status()).thenReturn(SandboxInstanceStatus.RUNNING);
        when(before.providerInstanceReference()).thenReturn(Optional.of(new SandboxProviderRequests.SandboxProviderInstanceReference("bound-provider")));
        var locked = mock(SandboxInstance.class);
        when(locked.status()).thenReturn(SandboxInstanceStatus.PAUSED);
        when(instances.findById(any(), eq(101L))).thenReturn(Optional.of(before));
        when(instances.findByIdForUpdate(any(), eq(101L))).thenReturn(Optional.of(locked));
        assertThatThrownBy(() -> service().file(context(21L), 101L, file()))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxException.class);
        verify(gateway, never()).operate(any());
    }

    @Test
    void knownIdempotentOperationCanStillBeReadBackWhenPaused() {
        var instance = mock(SandboxInstance.class);
        when(instance.status()).thenReturn(SandboxInstanceStatus.PAUSED);
        when(instance.providerInstanceReference()).thenReturn(Optional.of(new SandboxProviderRequests.SandboxProviderInstanceReference("bound-provider")));
        when(instances.findById(any(), eq(101L))).thenReturn(Optional.of(instance));
        when(instances.findByIdForUpdate(any(), eq(101L))).thenReturn(Optional.of(instance));
        when(operations.findByIdempotencyKey(any(), eq(101L), eq("file-list")))
                .thenReturn(Optional.of(mock(io.saasforge.sandbox.core.runtime.SandboxOperation.class)));
        service().file(context(21L), 101L, file());
        // Gateway still compares type and complete request digest; it never blindly trusts this lookup.
        verify(gateway).operate(any());
    }

    @Test
    void rejectsCrossInstanceOperationIdsWithoutExposingTheirPayloads() {
        var instance = mock(SandboxInstance.class);
        when(instance.status()).thenReturn(SandboxInstanceStatus.RUNNING);
        when(instances.findById(any(), eq(101L))).thenReturn(Optional.of(instance));
        var operation = mock(io.saasforge.sandbox.core.runtime.SandboxOperation.class);
        when(operation.sandboxId()).thenReturn(102L);
        when(operations.findById(any(), eq(301L))).thenReturn(Optional.of(operation));
        assertThatThrownBy(() -> service().result(context(21L), 101L, 301L))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxException.class);
        verify(gateway, never()).operationResult(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {21, 22})
    void completedResultsRemainReadableAfterPauseWithoutAnAuditDependency(long app) {
        var scope = new SandboxRuntimeScope(11L, app);
        var context = context(app);
        var instance = mock(SandboxInstance.class);
        when(instance.status()).thenReturn(SandboxInstanceStatus.PAUSED);
        when(instances.findById(scope, 101L)).thenReturn(Optional.of(instance));
        var operation = mock(io.saasforge.sandbox.core.runtime.SandboxOperation.class);
        when(operation.id()).thenReturn(301L);
        when(operation.sandboxId()).thenReturn(101L);
        when(operation.operationType()).thenReturn(io.saasforge.sandbox.core.runtime.SandboxOperationType.FILE_READ);
        when(operation.status()).thenReturn(io.saasforge.sandbox.core.runtime.SandboxOperationStatus.SUCCEEDED);
        when(operation.idempotencyKey()).thenReturn("read-file");
        when(operation.canonicalRequestDigest()).thenReturn("sha256:" + "a".repeat(64));
        when(operation.createdAt()).thenReturn(java.time.Instant.EPOCH);
        when(operation.updatedAt()).thenReturn(java.time.Instant.EPOCH);
        when(operations.findById(scope, 301L)).thenReturn(Optional.of(operation));
        var result = new io.saasforge.sandbox.application.SandboxOperationResultView(301L, scope, 101L, Optional.empty(),
                io.saasforge.sandbox.core.runtime.SandboxOperationType.FILE_READ, "FILE_READ",
                java.util.Map.of("bytesBase64", "sensitive-output"), "sha256:" + "a".repeat(64), java.time.Instant.EPOCH);
        when(gateway.operationResult(any())).thenReturn(result);

        assertThat(service().result(context, 101L, 301L).result()).isEqualTo(result);

        var command = ArgumentCaptor.forClass(io.saasforge.sandbox.application.QuerySandboxOperationResultCommand.class);
        verify(gateway).operationResult(command.capture());
        assertThat(command.getValue().scope()).isEqualTo(scope);
        assertThat(command.getValue().actor().actorId()).isEqualTo(51L);
        assertThat(command.getValue().operationId()).isEqualTo(301L);
        assertThat(service().result(context, 101L, 301L).result().payload()).containsEntry("bytesBase64", "sensitive-output");
    }

    @Test void resultRequiresTheCurrentSessionAndOperatePermissionBeforeAnyRead() {
        var missingSession = context(21L);
        when(missingSession.sessionId()).thenReturn(null);
        assertThatThrownBy(() -> service().result(missingSession, 101L, 301L))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        var missingPermission = context(21L);
        when(missingPermission.hasPermission("sandbox:instance:operate")).thenReturn(false);
        assertThatThrownBy(() -> service().result(missingPermission, 101L, 301L))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        org.mockito.Mockito.verifyNoInteractions(instances, operations, gateway);
    }

    private SandboxInteractionService service() {
        return new SandboxInteractionService(instances, processes, operations, gateway,
                new SandboxProviderRequestCodec(new tools.jackson.databind.json.JsonMapper()));
    }

    private static SandboxInteractionRequests.File file() {
        return new SandboxInteractionRequests.File(SandboxInteractionRequests.FileAction.LIST, "file-list", ".",
                null, false, null, null, null, null, null);
    }

    private static SecurityContext context(Long appId) {
        var context = mock(SecurityContext.class);
        when(context.tenantId()).thenReturn(11L);
        when(context.appId()).thenReturn(appId);
        when(context.sessionId()).thenReturn(41L);
        when(context.authMethod()).thenReturn(AuthenticationMethod.BEARER);
        var principal = mock(io.saasforge.security.SecurityActor.class);
        when(principal.actorType()).thenReturn(PrincipalType.SYS_USER);
        when(principal.actorId()).thenReturn(51L);
        when(context.actor()).thenReturn(principal);
        when(context.actorEventAttributes()).thenReturn(java.util.Map.of(
                "executionScope", "APP", "tenantId", "11", "sourceAppId", appId.toString(),
                "actorType", "SYS_USER", "actorId", "51"));
        when(context.hasPermission(any())).thenReturn(true);
        when(context.hasDataScope(eq("sandbox:instance"), any())).thenReturn(true);
        return context;
    }
}
