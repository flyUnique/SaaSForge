package io.saasforge.agent.application.definition;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseValidator;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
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
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.Optional;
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

class AgentReleaseInstallationServiceTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    private static io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort controlledFiles() {
        var port = mock(io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.class);
        when(port.inspect(any(), any())).thenReturn("f".repeat(64));
        when(port.lock(any(), any())).thenReturn("f".repeat(64));
        return port;
    }
    private static io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Request fileRequest(NativeMetadataOwner owner, AgentReleaseContent content) {
        return new io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Request(owner,
                new NativeInstallationReference(900L, 1, "a".repeat(64)), "portable_agent", content,
                io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Operation.INSTALL);
    }

    static java.util.stream.Stream<NativeMetadataOwner> owners() {
        return java.util.stream.Stream.of(new NativeMetadataOwner(MetadataScope.APP, 21L, null), new NativeMetadataOwner(MetadataScope.TENANT, 21L, 12L),
                new NativeMetadataOwner(MetadataScope.APP, 22L, null), new NativeMetadataOwner(MetadataScope.TENANT, 22L, 12L));
    }

    @ParameterizedTest @MethodSource("owners")
    void resourceAdmissionValidatesNativeLimitsAndCurrentManagerBeforeTargetProbe(NativeMetadataOwner owner) {
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        var resources = mock(AgentReleaseResourcePort.class);
        var models = mock(AgentModelProfileCompatibilityPort.class);
        var validator = mock(AgentReleaseValidator.class);
        when(authority.requireAllowed(any(), any(), anyString())).thenAnswer(call ->
                new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), owner.tenantId() == null ? null : "target", true));
        when(resources.inspect(any(), any(), any())).thenReturn(new AgentReleaseResourcePort.Evidence("a".repeat(64)));
        when(resources.lock(any(), any(), any())).thenReturn(new AgentReleaseResourcePort.Evidence("a".repeat(64)));
        var service = new AgentReleaseInstallationService(mock(AgentDefinitionRepository.class), mock(AgentReleaseRepository.class), validator,
                new AgentReleaseDependencyValidator(mock(AgentCapabilityRepository.class), mock(AgentSkillReleaseRepository.class), List.of()),
                models, resources, controlledFiles(), authority, mock(NativeInstallationJournal.class), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class));
        var original = context(owner.appId()); var content = content();
        assertThat(service.inspectResources(original, fileRequest(owner, content), TEST_EXECUTION_FENCE)).isEqualTo(service.lockResources(original, fileRequest(owner, content)));
        verify(validator, org.mockito.Mockito.times(2)).validate(content);
        verify(models, org.mockito.Mockito.times(2)).requireCompatible(original, content);
        org.mockito.Mockito.clearInvocations(resources);
        org.mockito.Mockito.doThrow(new IllegalArgumentException("NATIVE_LIMIT_EXCEEDED")).when(validator).validate(content);
        assertThatThrownBy(() -> service.inspectResources(original, fileRequest(owner, content), TEST_EXECUTION_FENCE)).hasMessage("NATIVE_LIMIT_EXCEEDED");
        assertThatThrownBy(() -> service.lockResources(original, fileRequest(owner, content))).hasMessage("NATIVE_LIMIT_EXCEEDED");
        org.mockito.Mockito.verifyNoInteractions(resources);
        when(authority.requireAllowed(original, owner, "agent:definition:manage")).thenThrow(new IllegalArgumentException("MANAGEMENT_PERMISSION_REVOKED"));
        assertThatThrownBy(() -> service.inspectResources(original, fileRequest(owner, content), TEST_EXECUTION_FENCE)).hasMessage("MANAGEMENT_PERMISSION_REVOKED");
        assertThatThrownBy(() -> service.lockResources(original, fileRequest(owner, content))).hasMessage("MANAGEMENT_PERMISSION_REVOKED");
        org.mockito.Mockito.verifyNoInteractions(resources);
    }

    @ParameterizedTest @MethodSource("owners")
    void preparePreservesCompleteContentAndOriginalCallerWithoutPublishing(NativeMetadataOwner owner) {
        var definitions = mock(AgentDefinitionRepository.class);
        var releases = mock(AgentReleaseRepository.class);
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        var resources = mock(AgentReleaseResourcePort.class);
        var models = mock(AgentModelProfileCompatibilityPort.class);
        var validator = mock(AgentReleaseValidator.class);
        var journal = mock(NativeInstallationJournal.class);
        when(definitions.findExactByCode(any(), anyString())).thenReturn(Optional.empty());
        when(authority.requireAllowed(any(), any(), anyString())).thenAnswer(call ->
                new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), owner.tenantId() == null ? null : "target", true));
        when(resources.inspect(any(), any(), any())).thenReturn(new AgentReleaseResourcePort.Evidence("b".repeat(64)));
        var service = new AgentReleaseInstallationService(definitions, releases, validator,
                new AgentReleaseDependencyValidator(mock(AgentCapabilityRepository.class), mock(AgentSkillReleaseRepository.class), List.of()),
                models, resources, controlledFiles(), authority, journal, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class));
        var original = context(owner.appId());
        var definition = new AgentReleaseInstallationService.Definition("portable_agent", "Portable Agent", "description",
                content(), List.of(), List.of());
        var prepared = service.prepare(original, owner, new NativeInstallationReference(900L, 1, "a".repeat(64)), definition, TEST_EXECUTION_FENCE);
        assertThat(prepared.owner()).isEqualTo(owner);
        assertThat(prepared.definition()).isEqualTo(definition);
        assertThat(prepared.operationTenantId()).isEqualTo(11L);
        assertThat(prepared.entryAppId()).isEqualTo(owner.appId());
        assertThat(prepared.resources()).isEqualTo(new AgentReleaseResourcePort.Evidence(AgentReleaseInstallationService.digest(List.of(new AgentReleaseResourcePort.Evidence("b".repeat(64)), "f".repeat(64)))));
        assertThat(prepared.baselineDigest()).matches("[0-9a-f]{64}");
        assertThat(prepared.dependenciesDigest()).matches("[0-9a-f]{64}");
        verify(validator).validate(definition.content());
        verify(models).requireCompatible(original, definition.content());
        verify(definitions, never()).insert(any());
        verify(releases, never()).insert(any());
        verify(journal, never()).append(any(), any());
        org.mockito.Mockito.clearInvocations(resources);
        when(resources.lock(any(), any(), any())).thenReturn(new AgentReleaseResourcePort.Evidence("b".repeat(64)));
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var resumed = service.resume(original, owner, prepared.reference(), definition, prepared.resources());
            assertThat(resumed).isEqualTo(prepared);
            var head = service.lockHead(original, owner, definition.code());
            assertThat(head).isEqualTo(service.inspect(original, owner, definition.code()));
            assertThat(head.root()).isNull();
            verify(journal).lock(new NativeInstallationJournal.Key("AGENT_RELEASE", owner, definition.code()));

            assertThatThrownBy(() -> service.resume(original, owner, prepared.reference(), definition,
                    new AgentReleaseResourcePort.Evidence("c".repeat(64)))).isInstanceOf(RuntimeException.class);
        } finally { org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false); }
        verify(resources, never()).inspect(any(), any(), any());
        assertThatThrownBy(() -> service.prepare(original, new NativeMetadataOwner(owner.scope(), owner.appId() + 1, owner.tenantId()),
                new NativeInstallationReference(901L, 1, "c".repeat(64)), definition, TEST_EXECUTION_FENCE)).isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest @MethodSource("owners")
    void publishWritesActualNewReleaseAndRestorationNeverRevivesHistory(NativeMetadataOwner owner) {
        var definitions = mock(AgentDefinitionRepository.class);
        var releases = mock(AgentReleaseRepository.class);
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        var resources = mock(AgentReleaseResourcePort.class);
        var journal = mock(NativeInstallationJournal.class);

        var root = new java.util.concurrent.atomic.AtomicReference<io.saasforge.agent.core.definition.AgentDefinition>();
        var history = new java.util.ArrayList<io.saasforge.agent.core.definition.AgentRelease>();
        when(definitions.findExactByCode(any(), anyString())).thenAnswer(call -> Optional.ofNullable(root.get()));
        org.mockito.Mockito.doAnswer(call -> {root.set(call.getArgument(0)); return null;}).when(definitions).insert(any());
        when(definitions.updateIfVersionMatches(any(), org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call -> {
            if (root.get().versionNo() != call.<Long>getArgument(1)) return false;
            root.set(call.getArgument(0)); return true;
        });
        var selections = new io.saasforge.agent.support.TestAgentPublicationSelectionPort();
        var selectionKey = new NativeInstallationJournal.Key("AGENT_RELEASE", owner, "native_agent");
        var publicationFact = new java.util.concurrent.atomic.AtomicReference<NativeInstallationJournal.Fact>();
        when(journal.append(any(), any())).thenAnswer(call -> { publicationFact.set(call.getArgument(1)); return 1L; });
        when(releases.findPublicationHistory(any(), any())).thenAnswer(call -> {
            return new io.saasforge.metadata.installation.NativePublicationHistory(history.size(),
                    history.stream().mapToInt(io.saasforge.agent.core.definition.AgentRelease::releaseNo).max().orElse(0),
                    selections.selectedId(selectionKey), AgentReleaseInstallationService.digest(history.stream()
                        .map(io.saasforge.agent.core.definition.AgentReleaseSnapshot::from).toList()));
        });
        org.mockito.Mockito.doAnswer(call -> {history.add(call.getArgument(0)); return null;}).when(releases).insert(any());
        when(releases.findExactHistory(any(), any(), any())).thenAnswer(call -> history.stream()
                .filter(row -> row.id().equals(call.getArgument(2))).findFirst());
        when(releases.findByIdForUpdate(any(), any())).thenAnswer(call -> history.stream().filter(row -> row.id().equals(call.getArgument(1))).findFirst());
        when(releases.updateStatusIfVersionMatches(any(), org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call -> {
            var next = call.<io.saasforge.agent.core.definition.AgentRelease>getArgument(0);
            for (int i = 0; i < history.size(); i++) if (history.get(i).id().equals(next.id())) {
                if (history.get(i).versionNo() != call.<Long>getArgument(1)) return false;
                history.set(i, next); return true;
            }
            return false;
        });
        when(authority.requireAllowed(any(), any(), anyString())).thenAnswer(call ->
                new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), owner.tenantId() == null ? null : "target", true));
        var evidence = new AgentReleaseResourcePort.Evidence("b".repeat(64));
        when(resources.inspect(any(), any(), any())).thenReturn(evidence);
        when(resources.lock(any(), any(), any())).thenReturn(evidence);
        var service = new AgentReleaseInstallationService(definitions, releases, mock(AgentReleaseValidator.class),
                new AgentReleaseDependencyValidator(mock(AgentCapabilityRepository.class), mock(AgentSkillReleaseRepository.class), List.of()),
                mock(AgentModelProfileCompatibilityPort.class), resources, controlledFiles(), authority, journal, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), selections);
        var original = context(owner.appId());
        var definition = new AgentReleaseInstallationService.Definition("native_agent", "Native Agent", "description", content(), List.of(), List.of());
        var prepared = service.prepare(original, owner, new NativeInstallationReference(900L, 1, "a".repeat(64)), definition, TEST_EXECUTION_FENCE);
        var before = service.inspect(original, owner, definition.code());
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var applied = service.publish(original, prepared, before, io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT);
            assertThat(applied.release().releaseNo()).isEqualTo(1);
            assertThat(applied.release().content()).isEqualTo(definition.content());
            assertThat(applied.release().status()).isEqualTo(io.saasforge.agent.core.definition.AgentReleaseStatus.ACTIVE);
            assertThat(applied.release().scope().tenantId()).isEqualTo(owner.tenantId());
            assertThat(applied.release().publishedBy()).isEqualTo(original.actor().actorId());
            var fact = publicationFact.get();
            when(journal.findInstallation(any(), any(), any())).thenReturn(Optional.of(fact));
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
            var restoration = service.prepareRestoration(original, prepared, applied.release().id(), applied.after(), null, TEST_EXECUTION_FENCE);
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
            var after = service.restore(original, prepared, applied.release().id(), applied.after(), restoration);
            assertThat(service.projection(after)).isNull();
            assertThat(history).hasSize(1);
            assertThat(history.getFirst().status()).isEqualTo(io.saasforge.agent.core.definition.AgentReleaseStatus.RETIRED);
            assertThat(root.get().lastReleaseNo()).isEqualTo(1);
            assertThatThrownBy(() -> service.publish(original, prepared, before, io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT)).isInstanceOf(RuntimeException.class);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @org.junit.jupiter.api.Test
    void publicationClosureRejectsForeignOwnerReturnedByRepository() {
        var owner = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(21L, 12L);
        var repository = mock(AgentCapabilityRepository.class);
        var foreign = mock(io.saasforge.agent.core.capability.AgentCapabilityVersion.class);
        var ref = new io.saasforge.agent.core.capability.AgentCapabilityRef("foreign", 1);
        when(foreign.id()).thenReturn(300L);
        when(foreign.scope()).thenReturn(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(22L, 12L));
        when(foreign.ref()).thenReturn(ref);
        when(foreign.status()).thenReturn(io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE);
        when(foreign.riskLevel()).thenReturn(io.saasforge.agent.core.capability.AgentCapabilityRiskLevel.READ_ONLY);
        when(foreign.minimumApprovalMode()).thenReturn(io.saasforge.agent.core.approval.AgentApprovalMode.NONE);
        when(foreign.executionTarget()).thenReturn(io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        when(repository.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(owner), 300L)).thenReturn(Optional.of(foreign));
        var executor = mock(io.saasforge.agent.port.runtime.CapabilityExecutor.class);
        when(executor.executionTarget()).thenReturn(io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        when(executor.supports(foreign)).thenReturn(true);
        var validator = new AgentReleaseDependencyValidator(repository, mock(AgentSkillReleaseRepository.class), List.of(executor));
        var binding = new io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding(300L, ref,
                io.saasforge.agent.core.capability.AgentCapabilityRiskLevel.READ_ONLY,
                io.saasforge.agent.core.approval.AgentApprovalMode.NONE);
        assertThatThrownBy(() -> validator.validateContent(context(21L), owner, content(), List.of(binding), List.of(),
                mock(AgentModelProfileCompatibilityPort.class))).isInstanceOf(RuntimeException.class);
    }

    @org.junit.jupiter.api.Test
    void preparationLoadsBoundedNativeHistoryFactsInsteadOfEveryBody() {
        var definitions = mock(AgentDefinitionRepository.class); var releases = mock(AgentReleaseRepository.class);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, 21L, 12L);
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(21L, 12L);
        var root = new io.saasforge.agent.core.definition.AgentDefinition(101L, scope, "large_history", "Native Agent", "description",
                io.saasforge.agent.core.definition.AgentDefinitionStatus.ACTIVE, 4096, 1L, Instant.EPOCH, 1L, Instant.EPOCH, 4096L);
        when(definitions.findExactByCode(scope, root.code())).thenReturn(Optional.of(root));
        when(releases.findPublicationHistory(scope, root.id())).thenReturn(new io.saasforge.metadata.installation.NativePublicationHistory(4096L, 4096, null, "d".repeat(64)));
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(), any(), anyString())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, "target", true));
        var resources = mock(AgentReleaseResourcePort.class);
        when(resources.inspect(any(), any(), any())).thenReturn(new AgentReleaseResourcePort.Evidence("b".repeat(64)));
        var service = new AgentReleaseInstallationService(definitions, releases, mock(AgentReleaseValidator.class),
                new AgentReleaseDependencyValidator(mock(AgentCapabilityRepository.class), mock(AgentSkillReleaseRepository.class), List.of()),
                mock(AgentModelProfileCompatibilityPort.class), resources, controlledFiles(), authority, mock(NativeInstallationJournal.class),
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class));
        var definition = new AgentReleaseInstallationService.Definition(root.code(), root.name(), root.description(), content(), List.of(), List.of());
        var prepared = service.prepare(context(21L), owner, new NativeInstallationReference(900L, 1, "a".repeat(64)), definition, TEST_EXECUTION_FENCE);
        assertThat(prepared.baselineDigest()).matches("[0-9a-f]{64}");
        assertThat(service.inspect(context(21L), owner, root.code()).history().retainedCount()).isEqualTo(4096);
        verify(releases, never()).pageExactHistory(any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
    }

    static SecurityContext context(long app) {
        return new SecurityContext(new TenantContext(11L, "operations", "PLATFORM", "Operations", 1L),
                new AppContext(app, "app" + app, "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 1L, "operator", "PLATFORM"),
                Set.of("SUPER_ADMIN"), Set.of("agent:definition:read", "agent:definition:manage"), List.of(), "installation").withSessionId(77L);
    }

    static AgentReleaseContent content() {
        return new io.saasforge.agent.core.definition.AgentReleaseContent(
                io.saasforge.agent.core.definition.AgentExecutionMode.AGENT_LOOP, "planner-safe",
                Set.of("MULTI_MESSAGE"), "Full instruction",
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL,
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL,
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                new io.saasforge.agent.core.policy.AgentRetentionPolicy(Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7)),
                new io.saasforge.agent.core.policy.AgentTimingPolicy(Duration.ofMinutes(5)), Set.of("agent-runtime"), Set.of(PrincipalType.SYS_USER),
                Set.of(io.saasforge.security.AuthenticationMethod.BEARER), 4, 8, 1, 300_000L, 16_000L, 2_000L,
                65_536L, io.saasforge.agent.core.capability.AgentCapabilityRiskLevel.READ_ONLY, io.saasforge.agent.core.approval.AgentApprovalMode.NONE,
                java.util.Map.of("temperature", new java.math.BigDecimal("0.123456789123456789")),
                new io.saasforge.agent.core.definition.AgentConversationExperience(901L, "Welcome", List.of("First question"), true));
    }
}
