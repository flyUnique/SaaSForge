package io.saasforge.app.agent.workflow;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.agent.port.runtime.CapabilityResults;
import io.saasforge.agent.port.runtime.ExpectedCapabilityBinding;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentWorkflowToolBindingTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-31T03:00:00Z");
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 101L;
    private static final AgentCapabilityRef REF = AgentCapabilityRef.of("agent.test.echo", 1);
    private static final String HASH = "a".repeat(64);
    private static final String OTHER_HASH = "b".repeat(64);

    @Test
    void defaultWorkflowDispatcherUsesItsHeldGatewayForOrdinaryDispatch() {
        AgentCapabilityVersion selected = capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.ACTIVE
        );
        RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(selected);
        RecordingExecutor executor = new RecordingExecutor();
        AgentWorkflowToolCapabilityDispatcher dispatcher = new DefaultAgentWorkflowToolCapabilityDispatcher(
                capabilities,
                List.of(executor),
                Clock.fixed(NOW, ZoneOffset.UTC),
                AgentMetrics.noop(),
                AgentTracePort.noop()
        );

        CapabilityDispatchResult result = dispatcher.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID),
                OBJECT_MAPPER.createObjectNode().put("message", "hello")
        ));

        assertThat(dispatcher.supportsStandaloneReadOnlySamples()).isTrue();

        assertThat(result).isInstanceOf(CapabilityExecuted.class);
        assertThat(capabilities.calls).containsExactly(
                new CapabilityLookup(new AgentMetadataLookup(APP_ID, TENANT_ID), REF)
        );
        assertThat(executor.commands).hasSize(1);
        assertThat(executor.commands.getFirst().capabilityVersion()).isSameAs(selected);
    }

    @Test
    void customWorkflowDispatcherDefaultCheckedOverloadFailsClosedWithoutCallingOrdinarySam() {
        List<CapabilityDispatchCommand> ordinaryCommands = new ArrayList<>();
        AgentWorkflowToolCapabilityDispatcher dispatcher = command -> {
            ordinaryCommands.add(command);
            return CapabilityResults.executed(
                    command.toolCallId(),
                    OBJECT_MAPPER.createObjectNode().put("ok", true),
                    AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE)
            );
        };
        assertThat(dispatcher.supportsStandaloneReadOnlySamples()).isFalse();

        CapabilityDispatchResult result = dispatcher.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID),
                OBJECT_MAPPER.createObjectNode()
        ), validBinding());

        assertThat(result).isInstanceOfSatisfying(
                CapabilityRejected.class,
                rejected -> {
                    assertThat(rejected.toolCallId()).isEqualTo(4001L);
                    assertThat(rejected.policyCode()).isEqualTo("AGENT_CAPABILITY_BINDING_CHECK_UNSUPPORTED");
                    assertThat(rejected.safeMessage()).isEqualTo("AGENT_CAPABILITY_BINDING_CHECK_UNSUPPORTED");
                }
        );
        assertThat(ordinaryCommands).isEmpty();
    }

    @Test
    void defaultWorkflowDispatcherForwardsCheckedDispatchToItsHeldGateway() {
        AgentCapabilityVersion selected = capabilityVersion(
                MetadataOwner.app(APP_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.ACTIVE
        );
        RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(selected);
        RecordingExecutor executor = new RecordingExecutor();
        AgentWorkflowToolCapabilityDispatcher dispatcher = new DefaultAgentWorkflowToolCapabilityDispatcher(
                capabilities,
                List.of(executor),
                Clock.fixed(NOW, ZoneOffset.UTC),
                AgentMetrics.noop(),
                AgentTracePort.noop()
        );

        CapabilityDispatchResult result = dispatcher.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID),
                OBJECT_MAPPER.createObjectNode()
        ), validBinding());

        assertThat(result).isInstanceOf(CapabilityExecuted.class);
        assertThat(capabilities.calls).containsExactly(
                new CapabilityLookup(new AgentMetadataLookup(APP_ID, TENANT_ID), REF)
        );
        assertThat(executor.commands).hasSize(1);
        assertThat(executor.commands.getFirst().capabilityVersion()).isSameAs(selected);
    }

    @Test
    void defaultWorkflowDispatcherReturnsBindingMismatchWithoutExecuting() {
        AgentCapabilityVersion selected = capabilityVersion(
                MetadataOwner.tenant(APP_ID, TENANT_ID),
                REF,
                HASH,
                AgentCapabilityVersionStatus.ACTIVE
        );
        RecordingCapabilityRepository capabilities = new RecordingCapabilityRepository(selected);
        RecordingExecutor executor = new RecordingExecutor();
        AgentWorkflowToolCapabilityDispatcher dispatcher = new DefaultAgentWorkflowToolCapabilityDispatcher(
                capabilities,
                List.of(executor),
                Clock.fixed(NOW, ZoneOffset.UTC),
                AgentMetrics.noop(),
                AgentTracePort.noop()
        );

        CapabilityDispatchResult result = dispatcher.dispatch(dispatchCommand(
                securityContext(TENANT_ID, APP_ID),
                OBJECT_MAPPER.createObjectNode()
        ), bindingWithHash(OTHER_HASH));

        assertThat(result).isInstanceOfSatisfying(
                CapabilityRejected.class,
                rejected -> {
                    assertThat(rejected.policyCode()).isEqualTo("AGENT_CAPABILITY_BINDING_MISMATCH");
                    assertThat(rejected.safeMessage()).isEqualTo("AGENT_CAPABILITY_BINDING_MISMATCH");
                }
        );
        assertThat(capabilities.calls).containsExactly(
                new CapabilityLookup(new AgentMetadataLookup(APP_ID, TENANT_ID), REF)
        );
        assertThat(executor.commands).isEmpty();
    }

    private static CapabilityDispatchCommand dispatchCommand(SecurityContext context, JsonNode arguments) {
        return new CapabilityDispatchCommand(
                context,
                1001L,
                2001L,
                3001L,
                4001L,
                5001L,
                REF.capabilityCode(),
                REF.capabilityVersion(),
                arguments,
                NOW.plusSeconds(60),
                "workflow-tool:tenant:101:app:22:instance:1001:node-run:4001"
        );
    }

    private static ExpectedCapabilityBinding validBinding() {
        return bindingWithHash(HASH);
    }

    private static ExpectedCapabilityBinding bindingWithHash(String contentHash) {
        return new ExpectedCapabilityBinding(
                "AGENT_CAPABILITY",
                1,
                APP_ID,
                null,
                6001L,
                7001L,
                REF.capabilityCode(),
                REF.capabilityVersion(),
                contentHash
        );
    }

    private static SecurityContext securityContext(Long tenantId, Long appId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "BUSINESS", "Tenant " + tenantId, 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("agent-user"),
                Set.of("agent:test:execute"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                9001L
        );
    }

    private static AgentCapabilityVersion capabilityVersion(
            MetadataOwner scope,
            AgentCapabilityRef ref,
            String contentHash,
            AgentCapabilityVersionStatus status
    ) {
        return new AgentCapabilityVersion(
                7001L,
                scope,
                6001L,
                ref,
                AgentCapabilityKind.TOOL,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                status,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                AgentDataClassification.PUBLIC,
                Set.of("agent:test:execute"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("agent"),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                30_000L,
                4096L,
                4096L,
                null,
                contentHash,
                501L,
                NOW,
                status == AgentCapabilityVersionStatus.RETIRED ? 501L : null,
                status == AgentCapabilityVersionStatus.RETIRED ? NOW.plusSeconds(60) : null,
                NOW,
                NOW,
                0L
        );
    }

    private record CapabilityLookup(AgentMetadataLookup scope, AgentCapabilityRef ref) {
    }

    private static final class RecordingCapabilityRepository implements AgentCapabilityRepository {
        @Override public java.util.List<io.saasforge.agent.port.metadata.AgentActiveVersionReference> activeVersionReferences(io.saasforge.metadata.MetadataOwner owner, Long versionId) {
            throw new AssertionError("Workflow fixture does not provide native restoration admission");
        }
        @Override public boolean hasActiveReferences(io.saasforge.metadata.MetadataOwner owner, Long versionId) {
                throw new UnsupportedOperationException("Native reference lookup is not used by this fixture");
            }
            public io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native publication history not used by this fixture"); }
        @Override public void lockExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native history lock not used by this fixture"); }

        @Override public java.util.List<io.saasforge.agent.core.capability.AgentCapabilityVersion> pageExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, int offset, int limit) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public long countExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public java.util.Optional<io.saasforge.agent.core.capability.AgentCapabilityVersion> findExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, Long id) { throw new UnsupportedOperationException("History not used by this fixture"); }


        private final AgentCapabilityVersion selected;
        private final List<CapabilityLookup> calls = new ArrayList<>();

        private RecordingCapabilityRepository(AgentCapabilityVersion selected) {
            this.selected = selected;
        }

        @Override
        public void insert(AgentCapability capability) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AgentCapability> findExactById(MetadataOwner owner, Long id) {
            throw new UnsupportedOperationException("Exact native source history is not used by this runtime fixture");
        }

        public Optional<AgentCapability> findExactByCode(MetadataOwner owner, String code) {
            return findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(owner), code).filter(row -> row.scope().equals(owner));
        }

        public Optional<AgentCapability> findVisibleByCode(AgentMetadataLookup scope, String code) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateIfVersionMatches(AgentCapability capability, long expectedVersionNo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void insertVersion(AgentCapabilityVersion version) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionById(AgentMetadataLookup scope, Long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionByRef(AgentMetadataLookup scope, AgentCapabilityRef ref) {
            calls.add(new CapabilityLookup(scope, ref));
            if (!selected.ref().equals(ref)) {
                return Optional.empty();
            }
            if (!scope.appId().equals(selected.scope().appId())) {
                return Optional.empty();
            }
            if (selected.scope().tenantId() != null && !selected.scope().tenantId().equals(scope.tenantId())) {
                return Optional.empty();
            }
            return Optional.of(selected);
        }

        @Override
        public List<AgentCapabilityVersion> findVisibleVersionsByIds(
                AgentMetadataLookup accessScope,
                List<Long> capabilityVersionIds
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AgentCapabilityVersion> listVisiblePublishedVersions(
                AgentMetadataLookup accessScope,
                long afterIdExclusive,
                int limit
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateVersionStatusIfVersionMatches(AgentCapabilityVersion next, long expectedVersionNo) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class RecordingExecutor implements CapabilityExecutor {

        private final List<CapabilityExecutionCommand> commands = new ArrayList<>();

        @Override
        public AgentCapabilityExecutionTarget executionTarget() {
            return AgentCapabilityExecutionTarget.LOCAL_TRUSTED;
        }

        @Override
        public boolean supports(AgentCapabilityVersion capabilityVersion) {
            return true;
        }

        @Override
        public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
            commands.add(command);
            JsonNode output = OBJECT_MAPPER.createObjectNode().put("ok", true);
            return new CapabilityExecuted(
                    command.toolCallId(),
                    output,
                    AgentCanonicalJson.sha256Hex(output),
                    AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE),
                    false
            );
        }
    }
}
