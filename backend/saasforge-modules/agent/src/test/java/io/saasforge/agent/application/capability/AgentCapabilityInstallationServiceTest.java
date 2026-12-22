package io.saasforge.agent.application.capability;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentCapabilityInstallationServiceTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> cases() {
        return java.util.stream.Stream.of(new NativeMetadataOwner(MetadataScope.APP, 21L, null), new NativeMetadataOwner(MetadataScope.TENANT, 21L, 12L),
                new NativeMetadataOwner(MetadataScope.APP, 22L, null), new NativeMetadataOwner(MetadataScope.TENANT, 22L, 12L))
                .flatMap(owner -> java.util.Arrays.stream(AgentCapabilityExecutionTarget.values()).map(target -> org.junit.jupiter.params.provider.Arguments.of(owner, target)));
    }
    @org.junit.jupiter.api.Test
    void resourceAdmissionRefreshesManagementAuthorityBeforeCallingTheDeploymentPort() throws Exception {
        var owner = new NativeMetadataOwner(MetadataScope.APP, 21L, null);
        var deployment = mock(AgentCapabilityDeploymentPort.class); var authority = mock(MetadataOwnerAuthorizationPort.class);
        var service = new AgentCapabilityInstallationService(mock(AgentCapabilityRepository.class), deployment, authority, mock(NativeInstallationJournal.class), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class));
        var original = new SecurityContext(new TenantContext(11L, "operations", "PLATFORM", "Operations", 1L),
                new AppContext(21L, "app21", "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 1L, "operator", "PLATFORM"),
                Set.of("SUPER_ADMIN"), Set.of("agent:capability:manage"), List.of(), "resource-admission").withSessionId(77L);
        var declaration = new io.saasforge.agent.core.capability.AgentCapabilityDeclaration("portable_resource", "Resource", AgentCapabilityKind.TOOL,
                specification(AgentCapabilityExecutionTarget.LOCAL_TRUSTED));
        when(authority.requireAllowed(original, owner, "agent:capability:manage")).thenThrow(new IllegalStateException("MANAGEMENT_PERMISSION_REVOKED"));
        assertThatThrownBy(() -> service.inspectResources(original, owner, declaration, TEST_EXECUTION_FENCE)).hasMessage("MANAGEMENT_PERMISSION_REVOKED");
        assertThatThrownBy(() -> service.lockResources(original, owner, declaration)).hasMessage("MANAGEMENT_PERMISSION_REVOKED");
        org.mockito.Mockito.verifyNoInteractions(deployment);
    }
    @ParameterizedTest @MethodSource("cases")
    void preparationPreservesAllGovernanceAndRequiresActualTargetAdmissionWithoutWrites(NativeMetadataOwner owner, AgentCapabilityExecutionTarget target) {
        var repository = mock(AgentCapabilityRepository.class); var deployment = mock(AgentCapabilityDeploymentPort.class);
        var authority = mock(MetadataOwnerAuthorizationPort.class); var journal = mock(NativeInstallationJournal.class);
        when(repository.findExactByCode(any(), anyString())).thenReturn(Optional.empty());
        when(authority.requireAllowed(any(), any(), anyString())).thenAnswer(call -> new MetadataOwnerAuthorizationPort.Authorization(
                call.getArgument(1), owner.tenantId() == null ? null : "target", true));
        when(deployment.inspect(any(), any(), any(), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class))).thenReturn(new AgentCapabilityDeploymentPort.Evidence("b".repeat(64)));
        var service = new AgentCapabilityInstallationService(repository, deployment, authority, journal,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class));
        var definition = new AgentCapabilityInstallationService.Definition("portable_capability", "Portable capability", AgentCapabilityKind.TOOL, specification(target));
        var original = new SecurityContext(new TenantContext(11L, "operations", "PLATFORM", "Operations", 1L),
                new AppContext(owner.appId(), "app" + owner.appId(), "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 1L, "operator", "PLATFORM"),
                Set.of("SUPER_ADMIN"), Set.of("agent:capability:read", "agent:capability:manage", "agent:capability:publish"), List.of(), "capability-installation").withSessionId(77L);
        var prepared = service.prepare(original, owner, new NativeInstallationReference(900L, 1, "a".repeat(64)), definition, TEST_EXECUTION_FENCE);
        assertThat(prepared.definition()).isEqualTo(definition);
        assertThat(prepared.owner()).isEqualTo(owner);
        assertThat(prepared.operationTenantId()).isEqualTo(11L);
        assertThat(prepared.baselineDigest()).matches("[0-9a-f]{64}");
        verify(deployment).inspect(original, owner, definition.declaration(), TEST_EXECUTION_FENCE);
        when(deployment.lock(any(), any(), any())).thenReturn(prepared.deployment());
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var resumed = service.resume(original, owner, prepared.reference(), definition, prepared.deployment());
            assertThat(resumed).isEqualTo(prepared);
            verify(deployment, org.mockito.Mockito.times(1)).inspect(original, owner, definition.declaration(), TEST_EXECUTION_FENCE);
            when(deployment.lock(any(), any(), any())).thenReturn(new AgentCapabilityDeploymentPort.Evidence("c".repeat(64)));
            assertThatThrownBy(() -> service.resume(original, owner, prepared.reference(), definition, prepared.deployment()))
                    .hasMessage("AGENT_CAPABILITY_INSTALLATION_CHANGED");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }

        verify(repository, never()).insert(any()); verify(repository, never()).insertVersion(any()); verify(journal, never()).append(any(), any());
        when(deployment.inspect(any(), any(), any(), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class))).thenThrow(new IllegalStateException("NATIVE_EXECUTOR_UNAVAILABLE"));
        assertThatThrownBy(() -> service.prepare(original, owner, new NativeInstallationReference(901L, 1, "a".repeat(64)), definition, TEST_EXECUTION_FENCE))
                .isInstanceOf(IllegalStateException.class).hasMessage("NATIVE_EXECUTOR_UNAVAILABLE");
    }
    @ParameterizedTest @MethodSource("cases")
    void nativePublicationAndRestorationKeepExactHistoryAndNeverRevive(NativeMetadataOwner owner, AgentCapabilityExecutionTarget target) {
        var repository = mock(AgentCapabilityRepository.class); var deployment = mock(AgentCapabilityDeploymentPort.class);
        var authority = mock(MetadataOwnerAuthorizationPort.class); var journal = mock(NativeInstallationJournal.class);

        var roots = new java.util.concurrent.atomic.AtomicReference<io.saasforge.agent.core.capability.AgentCapability>();
        var rows = new java.util.LinkedHashMap<Long, io.saasforge.agent.core.capability.AgentCapabilityVersion>();
        var actions = new java.util.ArrayList<NativeInstallationJournal.Fact>();
        var selections = new io.saasforge.agent.support.TestAgentPublicationSelectionPort();
        var selectionKey = new NativeInstallationJournal.Key("AGENT_CAPABILITY", owner, "portable_capability");
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId());
        when(authority.requireAllowed(any(), any(), anyString())).thenAnswer(call -> new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), owner.tenantId() == null ? null : "target", true));
        when(repository.findExactByCode(any(), anyString())).thenAnswer(call -> Optional.ofNullable(roots.get()));
        org.mockito.Mockito.doAnswer(call -> { roots.set(call.getArgument(0)); return null; }).when(repository).insert(any());
        when(repository.updateIfVersionMatches(any(), org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call -> { roots.set(call.getArgument(0)); return true; });
        when(repository.findPublicationHistory(any(), any())).thenAnswer(call -> new io.saasforge.metadata.installation.NativePublicationHistory(
                rows.size(), rows.values().stream().mapToInt(row -> row.ref().capabilityVersion()).max().orElse(0),
                selections.selectedId(selectionKey),
                AgentCapabilityInstallationService.digest(rows.values())));
        when(repository.findExactHistory(any(), any(), any())).thenAnswer(call -> Optional.ofNullable(rows.get(call.getArgument(2))));
        when(repository.findVisibleVersionByRef(any(io.saasforge.agent.core.scope.AgentMetadataLookup.class), any())).thenAnswer(call -> rows.values().stream().filter(row -> row.ref().equals(call.getArgument(1))).findFirst());
        org.mockito.Mockito.doAnswer(call -> { var row = (io.saasforge.agent.core.capability.AgentCapabilityVersion) call.getArgument(0); rows.put(row.id(), row); return null; }).when(repository).insertVersion(any());
        when(repository.updateVersionStatusIfVersionMatches(any(), org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call -> { var row = (io.saasforge.agent.core.capability.AgentCapabilityVersion) call.getArgument(0); rows.put(row.id(), row); return true; });
        when(deployment.inspect(any(), any(), any(), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class))).thenReturn(new AgentCapabilityDeploymentPort.Evidence("b".repeat(64)));
        when(deployment.lock(any(), any(), any())).thenReturn(new AgentCapabilityDeploymentPort.Evidence("b".repeat(64)));
        when(deployment.materialize(any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            var declaration = (io.saasforge.agent.core.capability.AgentCapabilityDeclaration) call.getArgument(2);
            var spec = declaration.specification(); var now = (Instant) call.getArgument(6);
            return new io.saasforge.agent.core.capability.AgentCapabilityVersion(call.getArgument(4), scope, call.getArgument(3), call.getArgument(5), declaration.kind(), spec.executionTarget(),
                    io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.STAGED, spec.inputSchema(), spec.outputSchema(), spec.dataClassification(), spec.requiredPermissions(),
                    spec.allowedPrincipalTypes(), spec.allowedAuthenticationMethods(), spec.audiences(), spec.riskLevel(), spec.minimumApprovalMode(), spec.idempotencyMode(),
                    spec.retryPolicyPayload(), spec.costModelPayload(), spec.timeoutMillis(), spec.maxInputBytes(), spec.maxOutputBytes(), spec.compensationCapabilityVersionId(),
                    AgentCapabilityInstallationService.digest(spec), 1L, null, null, null, now, now, 0L);
        });
        when(journal.append(any(), any())).thenAnswer(call -> { actions.add(call.getArgument(1)); return (long) actions.size(); });
        when(journal.findInstallation(any(), any(), any())).thenAnswer(call -> actions.stream().filter(fact -> fact.action() == NativeInstallationJournal.Action.INSTALL
                && fact.versionId().equals(call.getArgument(2)) && actions.stream().noneMatch(action -> action.action() == NativeInstallationJournal.Action.RESTORE && action.versionId().equals(fact.versionId()))).findFirst());
        var service = new AgentCapabilityInstallationService(repository, deployment, authority, journal,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), selections);
        var original = new SecurityContext(new TenantContext(11L, "operations", "PLATFORM", "Operations", 1L), new AppContext(owner.appId(), "app", "App", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 1L, "operator", "PLATFORM"), Set.of("SUPER_ADMIN"), Set.of(), List.of(), "native-capability").withSessionId(77L);
        var definition = new AgentCapabilityInstallationService.Definition("portable_capability", "Portable capability", AgentCapabilityKind.TOOL, specification(target));
        var prepared = service.prepare(original, owner, new NativeInstallationReference(900L, 1, "a".repeat(64)), definition, TEST_EXECUTION_FENCE);
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        when(deployment.lock(any(), any(), any())).thenReturn(new AgentCapabilityDeploymentPort.Evidence("c".repeat(64)));
        assertThatThrownBy(() -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT))
                .isInstanceOf(IllegalStateException.class);
        verify(repository, never()).insert(any()); verify(repository, never()).insertVersion(any());
        when(deployment.lock(any(), any(), any())).thenReturn(new AgentCapabilityDeploymentPort.Evidence("b".repeat(64)));
        var applied = service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT);
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        var source = service.export(original, owner, definition.code(), applied.version().id());
        assertThat(source.definition()).isEqualTo(definition);
        assertThat(source.version().id()).isNotEqualTo((long) source.version().ref().capabilityVersion());
        assertThat(source.version().status()).isEqualTo(io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE);
        var restoration = service.prepareRestoration(original, prepared, applied.version().id(), applied.after(), null, TEST_EXECUTION_FENCE);
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var restored = service.restore(original, prepared, applied.version().id(), applied.after(), restoration);
            assertThat(service.projection(restored)).isNull();
            assertThat(rows.get(applied.version().id()).status()).isEqualTo(io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.RETIRED);
            assertThat(rows).hasSize(1);
            assertThatThrownBy(() -> service.restore(original, prepared, applied.version().id(), restored, restoration)).isInstanceOf(IllegalStateException.class);
        } finally { org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false); }
        var second = service.prepare(original, owner, new NativeInstallationReference(901L, 1, "a".repeat(64)), definition, TEST_EXECUTION_FENCE);
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var recreated = service.publish(original, second, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT);
            assertThat(recreated.version().ref().capabilityVersion()).isEqualTo(2);
            assertThat(recreated.version().id()).isNotEqualTo(applied.version().id());
            assertThat(rows.get(applied.version().id()).status()).isEqualTo(io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.RETIRED);
        } finally { org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false); }
    }
    static io.saasforge.agent.core.capability.AgentCapabilitySpecification specification(AgentCapabilityExecutionTarget target) {
        var mapper = new tools.jackson.databind.json.JsonMapper();
        return new io.saasforge.agent.core.capability.AgentCapabilitySpecification(target,
                mapper.createObjectNode().put("type", "object"), mapper.createObjectNode().put("type", "object"),
                io.saasforge.agent.core.thread.AgentDataClassification.CONFIDENTIAL, Set.of("native:permission"), Set.of(PrincipalType.SYS_USER),
                Set.of(io.saasforge.security.AuthenticationMethod.BEARER), Set.of("agent-runtime"),
                io.saasforge.agent.core.capability.AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                io.saasforge.agent.core.approval.AgentApprovalMode.DUAL,
                io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                mapper.createObjectNode().put("maxAttempts", 2), mapper.createObjectNode().put("units", new java.math.BigDecimal("0.123456789123456789")),
                12000L, 65536L, 131072L, null);
    }
}
