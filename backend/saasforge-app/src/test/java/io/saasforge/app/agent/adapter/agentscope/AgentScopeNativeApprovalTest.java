package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.agentscope.AgentScopeExecutionSession;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory;
import io.saasforge.agent.adapter.agentscope.AgentScopeRuntimeAdapter;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeTurnCompletionRepository;
import io.saasforge.agent.application.approval.AgentApprovalService;
import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.runtime.AgentNativeToolService;
import io.saasforge.agent.application.runtime.AgentRunWakeupService;
import io.saasforge.agent.application.runtime.AgentRuntimeBudgetGuard;
import io.saasforge.agent.application.runtime.DefaultCapabilityGateway;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.execution.AgentExecutionResult;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.Version;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import reactor.core.publisher.Flux;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

class AgentScopeNativeApprovalTest extends AgentScopeHostFixture {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    @Autowired AgentToolCallRepository tools;
    @Autowired AgentRunWakeupService realWakeups;
    @Autowired io.saasforge.asynctask.core.AsyncJobControlService jobControl;
    @Autowired io.saasforge.agent.application.approval.AgentApprovalExpiryService expiry;
    @Autowired io.saasforge.agent.application.runtime.AgentRunCancellationService cancellations;

    @Autowired
    io.saasforge.agent.application.runtime.AgentRunDeliveryReconciliationService delivery;

    private boolean useRealWakeup;
    @Autowired AgentApprovalRepository approvals;
    @Autowired io.saasforge.agent.port.metadata.AgentMcpConnectionRepository mcpConnections;
    private final java.util.List<io.saasforge.agent.core.crypto.AgentPayloadDigest>
            acceptedDigests = new java.util.ArrayList<>();
    private final AgentMetrics toolMetrics = mock(AgentMetrics.class);
    private AgentProperties gatewayProperties;
    private long capabilityTimeoutMillis = 30000;
    private final java.util.concurrent.atomic.AtomicBoolean loseReceipt =
            new java.util.concurrent.atomic.AtomicBoolean();
    private java.util.Map<io.saasforge.agent.core.budget.AgentBudgetUnit, java.math.BigDecimal>
            reportedUsage = Map.of();

    @Test
    void nativeHostResumesPreviousSdkApprovalWithoutRepeatingModelOrToolCalls() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
        var original = fixture.invocation();
        var cap = fixture.capability();
        ready(original);
        var calls = new AtomicInteger();
        var writes = new AtomicInteger();
        var model = model(calls, "cap_" + cap.id());
        var first = nativeAdapter(original, model, writes).execute(command(original, 1));
        assertThat(first).isInstanceOf(AgentExecutionResult.Waiting.class);
        var pending = (AgentExecutionResult.Waiting) first;
        assertThat(pending.approvalId()).isNotNull();
        assertThat(calls).hasValue(1);
        assertThat(writes).hasValue(0);
        markPauseAsPreviousSdk(original);
        assertThat(nativeAdapter(original, model, writes).execute(command(original, 2)))
                .isEqualTo(first);
        assertThat(calls).hasValue(1);
        assertThat(writes).hasValue(0);
        jobControl.awaitInput(original.run().scope().tenantId(), original.run().scope().sourceAppId(), original.run().asyncJobId(), "APPROVAL");
        useRealWakeup = true;
        decide(original, pending.approvalId(), AgentApprovalDecisionValue.APPROVE);
        assertThat(
                        runs.findById(original.run().scope(), original.run().id())
                                .orElseThrow()
                                .status())
                .isEqualTo(io.saasforge.agent.core.run.AgentRunStatus.WAITING_APPROVAL);
        assertThat(runs.listApprovalResumeCandidates(0L, 100))
                .anySatisfy(
                        candidate -> {
                            assertThat(candidate.scope()).isEqualTo(original.run().scope());
                            assertThat(candidate.runId()).isEqualTo(original.run().id());
                        });
        var resumed =
                jobs.findById(original.run().scope().tenantId(), original.run().asyncJobId())
                        .orElseThrow();
        assertThat(resumed.status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.PENDING);
        long resumedVersion = resumed.versionNo();
        resumed.markRunning(Instant.now());
        assertThat(jobs.updateIfVersionMatches(resumed, resumedVersion)).isTrue();
        var result = nativeAdapter(original, model, writes).execute(command(original, 3));
        assertThat(result).isInstanceOf(AgentExecutionResult.Completed.class);
        assertThat(calls).hasValue(2);
        assertThat(writes).hasValue(1);
        assertThat(nativeAdapter(original, model, writes).execute(command(original, 4)))
                .isEqualTo(result);
        assertThat(calls).hasValue(2);
        assertThat(writes).hasValue(1);
        var receipt =
                tools.findBySdkToolCallId(
                                original.run().scope(), original.run().id(), "original-sdk-id")
                        .orElseThrow();
        assertThat(receipt.status().name()).isEqualTo("SUCCEEDED");
        assertThat(receipt.approvalId()).isEqualTo(pending.approvalId());
        assertThat(jdbc.queryForObject("""
                select sdk_version from agent_scope_session_state
                where tenant_id=? and source_app_id=? and turn_run_id=? and state_key='agent_state'
                """, String.class, original.run().scope().tenantId(),
                original.run().scope().sourceAppId(), original.run().id()))
                .isEqualTo(Version.VERSION);
    }

    private void markPauseAsPreviousSdk(AgentScopeInvocation original) {
        var run = original.run();
        var rows = jdbc.queryForList("""
                select id, state_key, payload from agent_scope_session_state
                where tenant_id=? and source_app_id=? and turn_run_id=?
                """, run.scope().tenantId(), run.scope().sourceAppId(), run.id());
        assertThat(rows).extracting(row -> row.get("state_key"))
                .contains("agent_state", "suspension:" + run.id());
        for (var row : rows) {
            var envelope = (ObjectNode) JSON.readTree((String) row.get("payload"));
            envelope.put("sdkVersion", "2.0.3");
            if (row.get("state_key").equals("suspension:" + run.id()))
                ((ObjectNode) envelope.get("value")).put("sdkVersion", "2.0.3");
            assertThat(jdbc.update("""
                    update agent_scope_session_state set sdk_version=?, payload=?, digest=?
                    where id=? and tenant_id=? and source_app_id=?
                    """, "2.0.3", AgentCanonicalJson.canonicalString(envelope),
                    AgentCanonicalJson.sha256Hex(envelope), row.get("id"),
                    run.scope().tenantId(), run.scope().sourceAppId())).isEqualTo(1);
        }
    }

    @Test
    void rejectedApprovalNeverInvokesTheToolOrAnotherModelCall() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
        var original = fixture.invocation();
        var cap = fixture.capability();
        ready(original);
        var calls = new AtomicInteger();
        var writes = new AtomicInteger();
        var model = model(calls, "cap_" + cap.id());
        var waiting =
                (AgentExecutionResult.Waiting)
                        nativeAdapter(original, model, writes).execute(command(original, 1));
        decide(original, waiting.approvalId(), AgentApprovalDecisionValue.REJECT);
        assertThat(nativeAdapter(original, model, writes).execute(command(original, 2)))
                .isEqualTo(
                        new AgentExecutionResult.PermanentFailure(
                                original.run().id(), "AGENT_APPROVAL_REJECTED"));
        assertThat(calls).hasValue(1);
        assertThat(writes).hasValue(0);
    }

    @Test
    void receiptLossAfterApprovedDispatchCannotCauseTheWriteToBeDispatchedAgain() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
        var original = fixture.invocation();
        var cap = fixture.capability();
        ready(original);
        var calls = new AtomicInteger();
        var writes = new AtomicInteger();
        var model = model(calls, "cap_" + cap.id());
        var waiting =
                (AgentExecutionResult.Waiting)
                        nativeAdapter(original, model, writes).execute(command(original, 1));
        decide(original, waiting.approvalId(), AgentApprovalDecisionValue.APPROVE);
        loseReceipt.set(true);
        var failed = nativeAdapter(original, model, writes).execute(command(original, 2));
        assertThat(failed).isInstanceOf(AgentExecutionResult.PermanentFailure.class);
        assertThat(nativeAdapter(original, model, writes).execute(command(original, 3)))
                .isEqualTo(failed);
        assertThat(calls).hasValue(1);
        assertThat(writes).hasValue(1);
        assertThat(
                        tools.findBySdkToolCallId(
                                        original.run().scope(),
                                        original.run().id(),
                                        "original-sdk-id")
                                .orElseThrow()
                                .status()
                                .name())
                .isEqualTo("UNKNOWN");
    }

    private Model model(AtomicInteger calls, String toolName) {
        return new Model() {
            public String getModelName() {
                return "approval-native-host";
            }

            public Flux<ChatResponse> stream(
                    List<Msg> input, List<ToolSchema> tools, GenerateOptions options) {
                if (calls.incrementAndGet() == 1)
                    return Flux.just(
                            ChatResponse.builder()
                                    .content(
                                            List.of(
                                                    ToolUseBlock.builder()
                                                            .id("original-sdk-id")
                                                            .name(toolName)
                                                            .input(Map.of("value", "original"))
                                                            .content("{\"value\":\"original\"}")
                                                            .build()))
                                    .usage(new ChatUsage(1, 1, 0))
                                    .build());
                boolean originalResult =
                        input.stream()
                                .flatMap(
                                        msg -> msg.getContentBlocks(ToolResultBlock.class).stream())
                                .anyMatch(block -> block.getId().equals("original-sdk-id"));
                if (!originalResult)
                    return Flux.error(new IllegalStateException("original-tool-result-missing"));
                return Flux.just(
                        new ChatResponse(
                                "answer",
                                List.of(TextBlock.builder().text("Done").build()),
                                new ChatUsage(1, 1, 0),
                                Map.of(),
                                "stop"));
            }
        };
    }

    private AgentScopeRuntimeAdapter nativeAdapter(
            AgentScopeInvocation original, Model raw, AtomicInteger writes) {
        var clock = Clock.systemUTC();
        var completed =
                new AgentScopeTurnCompletionRepository(
                        states,
                        leases,
                        new AgentScopeStateCodec(payloadCodec),
                        sources,
                        snapshot -> original.securityContext(),
                        clock,
                        IDS::incrementAndGet);
        var service = nativeTools(writes, snapshot -> original.securityContext());
        var toolkits =
                new io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory(
                        service, () -> sources, () -> snapshot -> original.securityContext());
        return new AgentScopeRuntimeAdapter(
                host(original),
                (invocation, firstExecution) -> {
                    var store = store(invocation.lease());
                    var harness =
                            new AgentScopeHarnessFactory()
                                    .create(
                                            new AgentScopeHarnessConfiguration(
                                                    "approval",
                                                    "Write once",
                                                    governed(invocation, raw),
                                                    toolkits.create(invocation),
                                                    store,
                                                    new RemoteFilesystem(
                                                            workspace(invocation.lease()),
                                                            List.of("workspace")),
                                                    java.nio.file.Path.of("/workspace"),
                                                    8));
                    return new AgentScopeExecutionSession(
                            harness,
                            store,
                            RuntimeContext.builder()
                                    .userId(invocation.lease().key().userKey())
                                    .sessionId(invocation.lease().key().sessionKey())
                                    .build(),
                            List.of(Msg.builder().role(MsgRole.USER).textContent("Write").build()),
                            false);
                },
                acceptance(original, List.of()),
                completed,
                completed,
                leases,
                runs,
                tools,
                approvals,
                receipts,
                clock);
    }

    private AgentNativeToolService nativeTools(
            AtomicInteger executions, AgentCurrentSecurityContextResolver security) {
        var executor =
                new CapabilityExecutor() {
                    public AgentCapabilityExecutionTarget executionTarget() {
                        return AgentCapabilityExecutionTarget.LOCAL_TRUSTED;
                    }

                    public boolean supports(AgentCapabilityVersion version) {
                        return true;
                    }

                    public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
                        executions.incrementAndGet();
                        acceptedDigests.add(
                                payloadCodec.fingerprint(
                                        io.saasforge.agent.core.payload
                                                .AgentPayloadContexts.toolArguments(
                                                new io.saasforge.agent.core.scope
                                                        .AgentRuntimeScope(
                                                        command.context().tenantId(),
                                                        command.context().appId()),
                                                command.toolCallId()),
                                        command.proposedArguments()));
                        if (loseReceipt.get())
                            throw new IllegalStateException("private provider receipt lost");
                        var output =
                                JSON.createObjectNode()
                                        .put(
                                                "written",
                                                command.proposedArguments().path("value").asText());
                        return new CapabilityExecuted(
                                command.toolCallId(),
                                output,
                                AgentCanonicalJson.sha256Hex(output),
                                new AgentUsageDelta(reportedUsage),
                                false);
                    }
                };
        return nativeTools(List.of(executor), security);
    }

    private AgentNativeToolService nativeTools(
            List<CapabilityExecutor> executors, AgentCurrentSecurityContextResolver security) {
        var tx = new TransactionTemplate(transactionManager);
        var clock = Clock.systemUTC();
        var properties = new AgentProperties();
        gatewayProperties = properties;
        properties.getPlatformHardPolicy().setExecutionEnabled(true);
        var policiesResolver = new EffectiveAgentPolicyResolver(policies, properties);
        var guard = new AgentRuntimeBudgetGuard(budgets, runs, tx, IDS::incrementAndGet, clock);
        var gateway =
                new DefaultCapabilityGateway(
                        capabilities,
                        executors,
                        tools,
                        payloadCodec,
                        approvals,
                        IDS::incrementAndGet,
                        tx,
                        clock,
                        toolMetrics,
                        AgentTracePort.noop(),
                        policiesResolver,
                        releases,
                        guard,
                        leases,
                        security);
        return new AgentNativeToolService(
                leases,
                security,
                releases,
                capabilities,
                tools,
                steps,
                approvals,
                payloadCodec,
                gateway,
                policiesResolver,
                guard,
                IDS::incrementAndGet,
                clock);
    }

    private record CapabilityInvocation(AgentScopeInvocation invocation, AgentCapabilityVersion capability) { }

    private CapabilityInvocation capabilityInvocation(int maxTurns, long maxMillis, AgentApprovalMode approval) {
        var runtime = scope(IDS.incrementAndGet(), IDS.incrementAndGet());
        var owner = MetadataOwner.app(runtime.sourceAppId());
        var version = capability(approval, AgentCapabilityExecutionTarget.LOCAL_TRUSTED, owner,
                JSON.createObjectNode().put("type", "object"), JSON.createObjectNode().put("type", "object"));
        return new CapabilityInvocation(invocation(fixtureContent(maxTurns, maxMillis), runtime, owner,
                List.of(new io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding(version.id(),
                        version.ref(), version.riskLevel(), version.minimumApprovalMode()))), version);
    }

    private AgentCapabilityVersion capability(
            AgentApprovalMode approval,
            AgentCapabilityExecutionTarget target,
            MetadataOwner scope,
            tools.jackson.databind.JsonNode inputSchema,
            tools.jackson.databind.JsonNode outputSchema) {
        var now = Instant.now();
        var id = IDS.incrementAndGet();
        var versionId = IDS.incrementAndGet();
        capabilities.insert(
                new AgentCapability(
                        id,
                        scope,
                        "fixture.write",
                        "Fixture write",
                        AgentCapabilityKind.TOOL,
                        AgentCapabilityStatus.ACTIVE,
                        9001L,
                        now,
                        9001L,
                        now,
                        0));
        var version =
                new AgentCapabilityVersion(
                        versionId,
                        scope,
                        id,
                        AgentCapabilityRef.of("fixture.write", 1),
                        AgentCapabilityKind.TOOL,
                        target,
                        AgentCapabilityVersionStatus.ACTIVE,
                        inputSchema,
                        outputSchema,
                        AgentDataClassification.INTERNAL,
                        Set.of("fixture.write"),
                        Set.of(PrincipalType.SYS_USER),
                        Set.of(AuthenticationMethod.BEARER),
                        Set.of("agent"),
                        AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                        approval,
                        AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                        JSON.createObjectNode(),
                        JSON.createObjectNode(),
                        capabilityTimeoutMillis,
                        64000,
                        64000,
                        null,
                        HASH,
                        9001L,
                        now,
                        null,
                        null,
                        now,
                        now,
                        0);
        capabilities.insertVersion(version);
        return version;
    }

    @Test
    void expiredNativeApprovalTerminatesUnderSessionLockWithoutCheckpoint() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
        var original = fixture.invocation();
        var cap = fixture.capability();
        ready(original);
        var calls = new AtomicInteger();
        var writes = new AtomicInteger();
        var paused =
                (AgentExecutionResult.Waiting)
                        nativeAdapter(original, model(calls, "cap_" + cap.id()), writes)
                                .execute(command(original, 1));
        jobControl.awaitInput(original.run().scope().tenantId(), original.run().scope().sourceAppId(), original.run().asyncJobId(), "APPROVAL");
        jdbc.update(
                "update agent_approval set created_at=now()-interval '2"
                        + " seconds',expires_at=now()-interval '1 second' where id=?",
                paused.approvalId());
        var candidate =
                approvals.listDueCandidates(Instant.now(), Instant.EPOCH, 0, 100).stream()
                        .filter(row -> row.approvalId().equals(paused.approvalId()))
                        .findFirst()
                        .orElseThrow();
        assertThat(expiry.expire(candidate)).isTrue();
        assertThat(expiry.expire(candidate)).isFalse();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from information_schema.tables where"
                                    + " table_schema='public' and table_name='agent_checkpoint'",
                                Integer.class))
                .isZero();
        assertThat(
                        runs.findById(original.run().scope(), original.run().id())
                                .orElseThrow()
                                .terminalReasonCode())
                .isEqualTo("AGENT_APPROVAL_EXPIRED");
        assertThat(
                        jobs.findById(
                                        original.run().scope().tenantId(),
                                        original.run().asyncJobId())
                                .orElseThrow()
                                .status())
                .isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.CANCELLED);
        assertThat(
                        approvals
                                .findById(original.run().scope(), paused.approvalId())
                                .orElseThrow()
                                .status())
                .isEqualTo(io.saasforge.agent.core.approval.AgentApprovalStatus.EXPIRED);
        assertThat(calls).hasValue(1);
        assertThat(writes).hasValue(0);
    }

    @Test
    void nativeCancellationCommitsRequestBeforeRevokingSessionAndCancellingWaitingJob() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
        var original = fixture.invocation();
        var cap = fixture.capability();
        ready(original);
        var calls = new AtomicInteger();
        var writes = new AtomicInteger();
        var paused =
                nativeAdapter(original, model(calls, "cap_" + cap.id()), writes)
                        .execute(command(original, 1));
        assertThat(paused).isInstanceOf(AgentExecutionResult.Waiting.class);
        jobControl.awaitInput(original.run().scope().tenantId(), original.run().scope().sourceAppId(), original.run().asyncJobId(), "APPROVAL");
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        status -> {
                            var result =
                                    cancellations.request(
                                            original.securityContext(),
                                            original.run().id(),
                                            "native-cancel");
                            assertThat(result.changed()).isTrue();
                            assertThat(result.run().status())
                                    .isEqualTo(
                                            io.saasforge.agent.core.run.AgentRunStatus
                                                    .CANCEL_REQUESTED);
                            assertThat(
                                            jobs.findById(
                                                            original.run().scope().tenantId(),
                                                            original.run().asyncJobId())
                                                    .orElseThrow()
                                                    .status())
                                    .isEqualTo(
                                            io.saasforge.asynctask.core.AsyncJobStatus
                                                    .WAITING_INPUT);
                        });
        assertThat(
                        runs.findById(original.run().scope(), original.run().id())
                                .orElseThrow()
                                .status())
                .isEqualTo(io.saasforge.agent.core.run.AgentRunStatus.CANCELLED);
        assertThat(
                        jobs.findById(
                                        original.run().scope().tenantId(),
                                        original.run().asyncJobId())
                                .orElseThrow()
                                .status())
                .isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.CANCELLED);
        assertThat(
                        cancellations
                                .request(
                                        original.securityContext(),
                                        original.run().id(),
                                        "native-cancel")
                                .changed())
                .isFalse();
        assertThat(calls).hasValue(1);
        assertThat(writes).hasValue(0);
    }

    @Test
    void cancellationReconcilerRecoversBothCommittedRequestAndTerminalBeforeJobSignal() {
        for (boolean terminalBeforeSignal : List.of(false, true)) {
            var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
            var original = fixture.invocation();
            var cap = fixture.capability();
            ready(original);
            nativeAdapter(
                            original,
                            model(new AtomicInteger(), "cap_" + cap.id()),
                            new AtomicInteger())
                    .execute(command(original, 1));
            jobControl.awaitInput(original.run().scope().tenantId(), original.run().scope().sourceAppId(), original.run().asyncJobId(), "APPROVAL");
            if (terminalBeforeSignal)
                host(original)
                        .cancel(original.run().scope(), original.run().id(), "AGENT_RUN_CANCELLED");
            else
                new TransactionTemplate(transactionManager)
                        .executeWithoutResult(
                                status ->
                                        host(original)
                                                .requestCancellation(
                                                        original.run().scope(),
                                                        original.run().id()));
            assertThat(runs.listDeliveryReconciliationCandidates(0, 100))
                    .anySatisfy(
                            candidate ->
                                    assertThat(candidate.runId()).isEqualTo(original.run().id()));
            delivery.reconcile(original.run().scope(), original.run().id());
            assertThat(
                            runs.findById(original.run().scope(), original.run().id())
                                    .orElseThrow()
                                    .status())
                    .isEqualTo(io.saasforge.agent.core.run.AgentRunStatus.CANCELLED);
            assertThat(
                            jobs.findById(
                                            original.run().scope().tenantId(),
                                            original.run().asyncJobId())
                                    .orElseThrow()
                                    .status())
                    .isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.CANCELLED);
        }
    }

    private void decide(
            AgentScopeInvocation invocation, Long approvalId, AgentApprovalDecisionValue value) {
        var original = invocation.securityContext();
        var reviewer =
                new SecurityContext(
                                original.tenantContext(),
                                original.appContext(),
                                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 9003L, "Reviewer", "INTERNAL"),
                                Set.of(),
                                Set.of(),
                                List.of(),
                                "review")
                        .withSessionId(9004L);
        new AgentApprovalService(
                approvals,
                runs,
                threads,
                useRealWakeup ? realWakeups : mock(AgentRunWakeupService.class),
                new TransactionTemplate(transactionManager),
                IDS::incrementAndGet,
                Clock.systemUTC(),
                io.saasforge.agent.port.AgentMetrics.noop()
        )
                .decide(
                        reviewer,
                        new AgentGovernanceQueries.DecideApproval(
                                approvalId, value, "decision-" + approvalId, "Fixture decision"));
    }
}
