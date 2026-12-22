package io.saasforge.agent.application.capability;

import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.security.PermissionDecision;
import io.saasforge.agent.core.scope.AgentMetadataLookup;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentCapabilityPublicationServiceTest {
    private final AgentCapabilityRepository repository = mock(AgentCapabilityRepository.class);
    private final LocalTrustedCapabilityHandler handler = mock(LocalTrustedCapabilityHandler.class);
    private final io.saasforge.agent.port.metadata.AgentCapabilityPublicationValidator sandboxValidator =
            mock(io.saasforge.agent.port.metadata.AgentCapabilityPublicationValidator.class);
    private final AtomicReference<AgentCapabilityVersion> stored = new AtomicReference<>();
    private final AtomicReference<SecurityContext> current = new AtomicReference<>(context(1L, true));
    private final AgentCapabilityPublicationService service = new AgentCapabilityPublicationService(repository,
            List.of(handler), List.of(sandboxValidator), new tools.jackson.databind.json.JsonMapper(), new TransactionOperations() {
                @Override public <T> T execute(TransactionCallback<T> callback) {
                    return callback.doInTransaction(new SimpleTransactionStatus());
                }
            }, new AtomicLong(100L)::incrementAndGet, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class),
            new AgentManagementAccess(snapshot -> current.get(), (caller, request) -> PermissionDecision.allowed()));

    @BeforeEach
    void persistence() {
        when(sandboxValidator.executionTarget()).thenReturn(AgentCapabilityExecutionTarget.SANDBOX);
        var parent = new AgentCapability(10L, io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(1L, null), "test.tool", "Tool",
                AgentCapabilityKind.TOOL, AgentCapabilityStatus.ACTIVE, 30L, Instant.EPOCH, null, Instant.EPOCH, 0L);
        when(repository.findExactByCode(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(1L, null), "test.tool")).thenReturn(Optional.of(parent));
        when(handler.supports(any())).thenReturn(true);
        doAnswer(call -> { stored.set(call.getArgument(0)); return null; }).when(repository).insertVersion(any());
        when(repository.findVisibleVersionById(any(io.saasforge.agent.core.scope.AgentMetadataLookup.class), anyLong())).thenAnswer(call -> Optional.ofNullable(stored.get()));
        when(repository.updateVersionStatusIfVersionMatches(any(), anyLong())).thenAnswer(call -> {
            AgentCapabilityVersion next = call.getArgument(0);
            long expected = call.getArgument(1);
            if (stored.get().versionNo() != expected) return false;
            stored.set(next);
            return true;
        });
    }

    @Test
    void sandboxPublicationUsesRegisteredAdmissionAtStageAndPublishWithoutLocalHandler() {
        when(handler.supports(any())).thenReturn(false);
        assertThat(service.supportedStageTargets(context(1L, true))).contains(AgentCapabilityExecutionTarget.SANDBOX);
        var staged = service.stage(context(1L, true), command("SANDBOX"));
        var published = service.publish(context(1L, true), io.saasforge.metadata.MetadataScope.APP,
                staged.id(), staged.versionNo());
        assertThat(published.status().name()).isEqualTo("ACTIVE");
        org.mockito.Mockito.verify(sandboxValidator, org.mockito.Mockito.times(2)).validate(any(), any());
        assertThatThrownBy(() -> service.publish(context(2L, true), io.saasforge.metadata.MetadataScope.APP,
                published.id(), published.versionNo())).isInstanceOf(RuntimeException.class);
    }

    @Test
    void sandboxPublicationRechecksAdmissionAndDoesNotPublishAnUnavailableRoute() {
        var staged = service.stage(context(1L, true), command("SANDBOX"));
        org.mockito.Mockito.doThrow(new IllegalArgumentException("route disabled")).when(sandboxValidator).validate(any(), any());
        assertThatThrownBy(() -> service.publish(context(1L, true), io.saasforge.metadata.MetadataScope.APP,
                staged.id(), staged.versionNo())).hasMessageContaining("route disabled");
        assertThat(stored.get().status().name()).isEqualTo("STAGED");
    }

    @Test
    void missingTargetOrRejectedAdmissionCannotPersistAnExecutableVersion() {
        when(sandboxValidator.executionTarget()).thenReturn(AgentCapabilityExecutionTarget.MCP);
        assertThat(service.supportedStageTargets(context(1L, true))).doesNotContain(AgentCapabilityExecutionTarget.SANDBOX);
        assertThatThrownBy(() -> service.stage(context(1L, true), command("SANDBOX")))
                .hasMessageContaining("target validator");
        when(sandboxValidator.executionTarget()).thenReturn(AgentCapabilityExecutionTarget.SANDBOX);
        org.mockito.Mockito.doThrow(new IllegalArgumentException("invalid sandbox configuration"))
                .when(sandboxValidator).validate(any(), any());
        assertThatThrownBy(() -> service.stage(context(1L, true), command("SANDBOX")))
                .hasMessageContaining("invalid sandbox configuration");
        assertThat(stored.get()).isNull();
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).insertVersion(any());
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).insert(any());
    }

    @Test
    void stagesThenPublishesOnlyRegisteredContentAndPreservesAuthor() {
        var staged = service.stage(context(1L, true), command("LOCAL_TRUSTED"));
        assertThat(staged.status().name()).isEqualTo("STAGED");
        assertThat(staged.publishedAt()).isNull();
        assertThat(staged.createdBy()).isEqualTo(30L);
        var published = service.publish(context(1L, true), io.saasforge.metadata.MetadataScope.APP,
                staged.id(), staged.versionNo());
        assertThat(published.status().name()).isEqualTo("ACTIVE");
        assertThat(published.publishedAt()).isEqualTo(Instant.EPOCH);
        assertThat(published.createdBy()).isEqualTo(30L);
    }

    @Test
    void deniesCrossAppMissingPermissionUnregisteredHandlerAndMcpBypass() {
        assertThatThrownBy(() -> service.stage(context(1L, false), command("LOCAL_TRUSTED")))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.stage(context(1L, true), command("MCP")))
                .isInstanceOf(RuntimeException.class).hasMessageContaining("dedicated");
        when(handler.supports(any())).thenReturn(false);
        assertThatThrownBy(() -> service.stage(context(1L, true), command("LOCAL_TRUSTED")))
                .isInstanceOf(RuntimeException.class).hasMessageContaining("handler");
        assertThat(stored.get()).isNull();
        when(handler.supports(any())).thenReturn(true);
        var staged = service.stage(context(1L, true), command("LOCAL_TRUSTED"));
        assertThatThrownBy(() -> service.publish(context(2L, true), io.saasforge.metadata.MetadataScope.APP,
                staged.id(), staged.versionNo())).isInstanceOf(RuntimeException.class);
        assertThat(stored.get().status().name()).isEqualTo("STAGED");
    }

    @Test
    void publicationRejectsChangedSessionAppActorTenantAndGrantsAfterValidation() {
        var caller = context(1L, true);
        var staged = service.stage(caller, command("SANDBOX"));
        var tenant = new TenantContext(3L, "other", "ADMIN", "Other", 0L);
        var actor = new SecurityActor(PrincipalType.SYS_USER, 31L, "Other", "INTERNAL");
        var otherTenant = new SecurityContext(tenant, caller.appContext(), caller.actor(), caller.roleCodes(),
                caller.permissionCodes(), caller.dataScopes(), "test").withSessionId(4L);
        var otherUser = new SecurityContext(caller.tenantContext(), caller.appContext(), actor, caller.roleCodes(),
                caller.permissionCodes(), caller.dataScopes(), "test").withSessionId(4L);
        for (var changed : List.of(context(2L, true), otherTenant, otherUser,
                caller.withSessionId(5L), context(1L, false))) {
            current.set(caller);
            doAnswer(invocation -> {
                current.set(changed);
                return null;
            }).when(sandboxValidator).validate(any(), any());
            assertThatThrownBy(() -> service.publish(caller, command("SANDBOX").scope(),
                    staged.id(), staged.versionNo())).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThat(stored.get()).isEqualTo(staged);
        }
    }

    @Test
    void publicationRechecksHandlerAndRejectsConcurrentRevision() {
        var staged = service.stage(context(1L, true), command("LOCAL_TRUSTED"));
        when(handler.supports(any())).thenReturn(false);
        assertThatThrownBy(() -> service.publish(context(1L, true), io.saasforge.metadata.MetadataScope.APP,
                staged.id(), staged.versionNo())).isInstanceOf(RuntimeException.class);
        when(handler.supports(any())).thenReturn(true);
        assertThatThrownBy(() -> service.publish(context(1L, true), io.saasforge.metadata.MetadataScope.APP,
                staged.id(), 99L)).isInstanceOf(RuntimeException.class);
        assertThat(stored.get().status().name()).isEqualTo("STAGED");
    }

    @Test
    void rejectsInvalidOrRemoteSchemaBeforePersistingContent() {
        var command = command("LOCAL_TRUSTED");
        var badSpec = command.specification();
        badSpec.putObject("inputSchema").put("$ref", "https://untrusted.invalid/schema");
        var badCommand = new AgentCapabilityPublicationService.StageCommand(command.scope(), command.code(),
                command.name(), command.version(), badSpec);
        assertThatThrownBy(() -> service.stage(context(1L, true), badCommand)).isInstanceOf(RuntimeException.class);
        assertThat(stored.get()).isNull();
    }

    @Test
    void missingGovernanceFieldsAreRejectedAsBadRequestBeforeWriting() {
        var valid = command("LOCAL_TRUSTED");
        var spec = valid.specification();
        spec.remove("riskLevel");
        var incomplete = new AgentCapabilityPublicationService.StageCommand(valid.scope(), valid.code(), valid.name(), valid.version(), spec);
        assertThatThrownBy(() -> service.stage(context(1L, true), incomplete))
                .isInstanceOf(io.saasforge.error.ApplicationException.class)
                .extracting("errorType").isEqualTo(io.saasforge.error.ErrorType.BAD_REQUEST);
        assertThat(stored.get()).isNull();
    }

    private static AgentCapabilityPublicationService.StageCommand command(String target) {
        var spec = JsonNodeFactory.instance.objectNode();
        spec.put("executionTarget", target).put("dataClassification", "INTERNAL")
                .put("riskLevel", "READ_ONLY").put("minimumApprovalMode", "NONE")
                .put("idempotencyMode", "IDEMPOTENT").put("timeoutMillis", 1000L)
                .put("maxInputBytes", 1024L).put("maxOutputBytes", 1024L);
        spec.putObject("inputSchema").put("type", "object");
        spec.putObject("outputSchema").put("type", "object");
        spec.putArray("requiredPermissions").add("test:tool:read");
        spec.putArray("allowedPrincipalTypes").add("SYS_USER");
        spec.putArray("allowedAuthenticationMethods").add("BEARER");
        spec.putArray("audiences").add("ADMIN");
        spec.putObject("retryPolicyPayload");
        spec.putObject("costModelPayload");
        return new AgentCapabilityPublicationService.StageCommand(io.saasforge.metadata.MetadataScope.APP,
                "test.tool", "Tool", 2, spec);
    }

    private static SecurityContext context(long appId, boolean permitted) {
        return new SecurityContext(new TenantContext(2L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 30L, "Operator", "INTERNAL"), Set.of(),
                permitted ? Set.of("agent:capability:manage", "agent:capability:publish") : Set.of(),
                List.of(new SecurityDataScope("agent:capability", DataScopeType.ALL, null)), "test").withSessionId(4L);
    }
}
