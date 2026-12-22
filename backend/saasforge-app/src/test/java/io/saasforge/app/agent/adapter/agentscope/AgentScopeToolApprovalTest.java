package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.application.approval.AgentApprovalService;
import io.saasforge.agent.application.mcp.AgentMcpCapabilitySchemas;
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
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityApprovalRequired;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

class AgentScopeToolApprovalTest extends AgentScopeRuntimeFixture {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    @Autowired AgentToolCallRepository tools;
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
    void approvalFreezesExactSdkCallAndRepeatedRestoreNeverRepeatsTheWrite() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
        var invocation = fixture.invocation();
        var capability = fixture.capability();
        AtomicInteger executions = new AtomicInteger();
        var service = nativeTools(executions, snapshot -> invocation.securityContext());
        var args = JSON.createObjectNode().put("value", "original");
        var pending =
                (CapabilityApprovalRequired)
                        service.dispatch(invocation, "sdk-one", capability.ref(), args);
        var receipt =
                tools.findBySdkToolCallId(
                                invocation.run().scope(), invocation.run().id(), "sdk-one")
                        .orElseThrow();
        assertThat(receipt.sdkToolCallId()).isEqualTo("sdk-one");
        assertThat(executions).hasValue(0);
        assertThatThrownBy(
                        () ->
                                service.dispatch(
                                        invocation,
                                        "sdk-one",
                                        capability.ref(),
                                        JSON.createObjectNode().put("value", "changed")))
                .hasMessage("AGENT_TOOL_ARGUMENT_MISMATCH");
        var decisions =
                new AgentApprovalService(
                approvals,
                runs,
                threads,
                mock(AgentRunWakeupService.class),
                new TransactionTemplate(transactionManager),
                IDS::incrementAndGet,
                Clock.systemUTC(),
                io.saasforge.agent.port.AgentMetrics.noop()
        );
        var command =
                new AgentGovernanceQueries.DecideApproval(
                        pending.approvalId(),
                        AgentApprovalDecisionValue.APPROVE,
                        "approve-one",
                        "Approved fixture");
        assertThatThrownBy(() -> decisions.decide(invocation.securityContext(), command))
                .hasMessage("approval requester cannot decide their own approval");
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
        decisions.decide(reviewer, command);
        decisions.decide(reviewer, command);
        assertThat(service.dispatch(invocation, "sdk-one", capability.ref(), args))
                .isInstanceOf(CapabilityExecuted.class);
        assertThat(service.dispatch(invocation, "sdk-one", capability.ref(), args))
                .isInstanceOf(CapabilityExecuted.class);
        assertThat(executions).hasValue(1);
        assertThat(acceptedDigests).containsExactly(receipt.argumentFingerprint());
        org.mockito.Mockito.verify(toolMetrics, org.mockito.Mockito.times(2))
                .recordToolCall(
                        org.mockito.ArgumentMatchers.eq(capability.ref().capabilityCode()),
                        org.mockito.ArgumentMatchers.eq("success"),
                        org.mockito.ArgumentMatchers.any(java.time.Duration.class));
        org.mockito.Mockito.verify(toolMetrics)
                .recordToolCall(
                        org.mockito.ArgumentMatchers.eq(capability.ref().capabilityCode()),
                        org.mockito.ArgumentMatchers.eq("approval_required"),
                        org.mockito.ArgumentMatchers.any(java.time.Duration.class));
        assertThat(
                        tools.findById(invocation.run().scope(), receipt.id())
                                .orElseThrow()
                                .argumentFingerprint())
                .isEqualTo(receipt.argumentFingerprint());
    }

    @Test
    void lostReceiptStopsRecoveryAfterOneActualSideEffect() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.NONE);
        var invocation = fixture.invocation();
        var capability = fixture.capability();
        var count = new AtomicInteger();
        var service = nativeTools(count, snapshot -> invocation.securityContext());
        loseReceipt.set(true);
        var args = JSON.createObjectNode().put("value", "write");
        assertThatThrownBy(() -> service.dispatch(invocation, "lost", capability.ref(), args));
        loseReceipt.set(false);
        assertThatThrownBy(() -> service.dispatch(invocation, "lost", capability.ref(), args))
                .hasMessage("AGENT_TOOL_OUTCOME_UNKNOWN");
        assertThat(count).hasValue(1);
        assertThatThrownBy(
                        () -> service.dispatch(invocation, "different-id", capability.ref(), args))
                .hasMessage("AGENT_TOOL_OUTCOME_UNKNOWN");
        assertThat(
                        tools.findBySdkToolCallId(
                                        invocation.run().scope(), invocation.run().id(), "lost")
                                .orElseThrow()
                                .status()
                                .name())
                .isEqualTo("UNKNOWN");
    }

    @Test
    void actualAdditionalToolUsageIsDurableAndNeverCountedAgainOnReplay() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.NONE);
        var invocation = fixture.invocation();
        var capability = fixture.capability();
        reportedUsage =
                Map.of(
                        io.saasforge.agent.core.budget.AgentBudgetUnit.OUTPUT_BYTE,
                        java.math.BigDecimal.valueOf(7),
                        io.saasforge.agent.core.budget.AgentBudgetUnit.TOOL_CALL,
                        java.math.BigDecimal.ONE);
        var count = new AtomicInteger();
        var service = nativeTools(count, snapshot -> invocation.securityContext());
        var args = JSON.createObjectNode().put("value", "write");
        service.dispatch(invocation, "usage", capability.ref(), args);
        service.dispatch(invocation, "usage", capability.ref(), args);
        assertThat(
                        jdbc.queryForObject(
                                "select sum(amount) from agent_usage_ledger where run_id=? and"
                                        + " budget_unit='OUTPUT_BYTE'",
                                Long.class,
                                invocation.run().id()))
                .isEqualTo(7);
        assertThat(
                        jdbc.queryForObject(
                                "select sum(amount) from agent_usage_ledger where run_id=? and"
                                        + " budget_unit='TOOL_CALL'",
                                Long.class,
                                invocation.run().id()))
                .isEqualTo(1);
        assertThat(count).hasValue(1);
    }

    @Test
    void expiredRejectedRevokedAndFencedCallsCannotReachTheExecutor() {
        for (String mode : List.of("expired", "rejected", "revoked", "fenced", "app-mismatch")) {
            var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
            var invocation = fixture.invocation();
            var capability = fixture.capability();
            var allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
            var count = new AtomicInteger();
            var service =
                    nativeTools(
                            count,
                            snapshot -> {
                                if (!allowed.get()) throw new SecurityException("SESSION_REVOKED");
                                return invocation.securityContext();
                            });
            var args = JSON.createObjectNode().put("value", "write");
            var pending =
                    (CapabilityApprovalRequired)
                            service.dispatch(invocation, mode, capability.ref(), args);
            if (mode.equals("expired"))
                jdbc.update(
                        "update agent_approval set expires_at=created_at + interval '1 millisecond'"
                                + " where id=?",
                        pending.approvalId());
            if (mode.equals("rejected"))
                decide(invocation, pending.approvalId(), AgentApprovalDecisionValue.REJECT);
            if (mode.equals("revoked")) allowed.set(false);
            if (mode.equals("fenced")) expire(invocation.lease());
            if (mode.equals("app-mismatch")) {
                var other = invocation(8);
                assertThat(
                                tools.findBySdkToolCallId(
                                        other.run().scope(), invocation.run().id(), mode))
                        .isEmpty();
                assertThatThrownBy(
                        () -> service.dispatch(other, mode, capability.ref(), args));
            } else
                assertThatThrownBy(
                        () -> service.dispatch(invocation, mode, capability.ref(), args));
            assertThat(count).hasValue(0);
        }
    }

    @Test
    void currentPermissionRevocationAndPolicyTighteningBlockAnApprovedWrite() {
        for (boolean tighten : List.of(false, true)) {
            var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
            var invocation = fixture.invocation();
            var cap = fixture.capability();
            var current =
                    new java.util.concurrent.atomic.AtomicReference<>(invocation.securityContext());
            var count = new AtomicInteger();
            var service = nativeTools(count, snapshot -> current.get());
            var args = JSON.createObjectNode().put("value", "write");
            var pending =
                    (CapabilityApprovalRequired)
                            service.dispatch(invocation, "approval", cap.ref(), args);
            decide(invocation, pending.approvalId(), AgentApprovalDecisionValue.APPROVE);
            if (tighten)
                gatewayProperties
                        .getPlatformHardPolicy()
                        .setMinimumApprovalMode(AgentApprovalMode.DUAL);
            else {
                var old = current.get();
                current.set(
                        new SecurityContext(
                                        old.tenantContext(),
                                        old.appContext(),
                                        old.actor(),
                                        Set.of(),
                                        Set.of(),
                                        List.of(),
                                        "revoked")
                                .withSessionId(old.sessionId()));
            }
            assertThat(service.dispatch(invocation, "approval", cap.ref(), args))
                    .isInstanceOf(io.saasforge.agent.port.runtime.CapabilityRejected.class);
            assertThat(count).hasValue(0);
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
                mock(AgentRunWakeupService.class),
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

    @org.junit.jupiter.api.io.TempDir java.nio.file.Path hostWorkspace;

    @Test
    void actualHarnessSuspendsSavesRebuildsAndResumesFromOriginalPendingCall() throws Exception {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
        var invocation = fixture.invocation();
        var capability = fixture.capability();
        AtomicInteger executions = new AtomicInteger();
        var service = nativeTools(executions, snapshot -> invocation.securityContext());
        var factory =
                new io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory(service);
        var toolkit = factory.create(invocation);
        String name = toolkit.getToolNames().iterator().next();
        AtomicInteger modelCalls = new AtomicInteger();
        var model =
                new io.agentscope.core.model.Model() {
                    public String getModelName() {
                        return "fixture";
                    }

                    public reactor.core.publisher.Flux<io.agentscope.core.model.ChatResponse>
                            stream(
                                    List<io.agentscope.core.message.Msg> messages,
                                    List<io.agentscope.core.model.ToolSchema> schemas,
                                    io.agentscope.core.model.GenerateOptions options) {
                        if (modelCalls.incrementAndGet() == 1)
                            return reactor.core.publisher.Flux.just(
                                    io.agentscope.core.model.ChatResponse.builder()
                                            .content(
                                                    List.of(
                                                            io.agentscope.core.message.ToolUseBlock
                                                                    .builder()
                                                                    .id("sdk-native")
                                                                    .name(name)
                                                                    .input(
                                                                            Map.of(
                                                                                    "value",
                                                                                    "frozen"))
                                                                    .content(
                                                                            "{\"value\":\"frozen\"}")
                                                                    .build()))
                                            .usage(new io.agentscope.core.model.ChatUsage(4, 3, 0))
                                            .build());
                        return reactor.core.publisher.Flux.just(
                                io.agentscope.core.model.ChatResponse.builder()
                                        .content(
                                                List.of(
                                                        io.agentscope.core.message.TextBlock
                                                                .builder()
                                                                .text("Done")
                                                                .build()))
                                        .usage(new io.agentscope.core.model.ChatUsage(5, 2, 0))
                                        .build());
                    }
                };
        var lease = invocation.lease();
        var rc =
                io.agentscope.core.agent.RuntimeContext.builder()
                        .userId(lease.key().userKey())
                        .sessionId(lease.key().sessionKey())
                        .build();
        var config =
                new io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration(
                        "test",
                        "Write using the declared tool.",
                        governed(invocation, model),
                        toolkit,
                        store(lease),
                        new io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem(
                                workspace(lease), List.of("workspace")),
                        hostWorkspace,
                        4);
        try (var harness =
                new io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory()
                        .create(config)) {
            var pending = harness.call("Write", rc).block(java.time.Duration.ofSeconds(10));
            assertThat(pending.getGenerateReason())
                    .isEqualTo(io.agentscope.core.message.GenerateReason.TOOL_SUSPENDED);
        }
        assertThat(executions).hasValue(0);
        assertThat(modelCalls).hasValue(1);
        var receipt =
                tools.findBySdkToolCallId(
                                invocation.run().scope(), invocation.run().id(), "sdk-native")
                        .orElseThrow();
        var decisions =
                new AgentApprovalService(
                approvals,
                runs,
                threads,
                mock(AgentRunWakeupService.class),
                new TransactionTemplate(transactionManager),
                IDS::incrementAndGet,
                Clock.systemUTC(),
                io.saasforge.agent.port.AgentMetrics.noop()
        );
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
        decisions.decide(
                reviewer,
                new AgentGovernanceQueries.DecideApproval(
                        receipt.approvalId(),
                        AgentApprovalDecisionValue.APPROVE,
                        "native-approve",
                        "Approved fixture"));
        var restoredToolkit = factory.create(invocation);
        var tool = restoredToolkit.getTool(name);
        var savedState =
                store(lease)
                        .get(
                                lease.key().userKey(),
                                lease.key().sessionKey(),
                                "agent_state",
                                io.agentscope.core.state.AgentState.class)
                        .orElseThrow();
        var originalBlock =
                savedState.getContext().stream()
                        .flatMap(
                                message ->
                                        message
                                                .getContentBlocks(
                                                        io.agentscope.core.message.ToolUseBlock
                                                                .class)
                                                .stream())
                        .filter(block -> block.getId().equals("sdk-native"))
                        .findFirst()
                        .orElseThrow();
        var toolResult =
                tool.callAsync(
                                io.agentscope.core.tool.ToolCallParam.builder()
                                        .toolUseBlock(originalBlock)
                                        .build())
                        .block(java.time.Duration.ofSeconds(10));
        var restored =
                new io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration(
                        "test",
                        "Write using the declared tool.",
                        governed(invocation, model),
                        restoredToolkit,
                        store(lease),
                        new io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem(
                                workspace(lease), List.of("workspace")),
                        hostWorkspace,
                        4);
        try (var harness =
                new io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory()
                        .create(restored)) {
            var result =
                    harness.call(
                                    List.of(
                                            io.agentscope.core.message.Msg.builder()
                                                    .role(io.agentscope.core.message.MsgRole.TOOL)
                                                    .content(toolResult)
                                                    .build()),
                                    rc)
                            .block(java.time.Duration.ofSeconds(10));
            assertThat(result.getTextContent()).isEqualTo("Done");
        }
        tool.callAsync(
                        io.agentscope.core.tool.ToolCallParam.builder()
                                .toolUseBlock(originalBlock)
                                .build())
                .block(java.time.Duration.ofSeconds(10));
        assertThat(executions).hasValue(1);
        assertThat(modelCalls).hasValue(2);
        try (var files = java.nio.file.Files.walk(hostWorkspace)) {
            assertThat(files.filter(java.nio.file.Files::isRegularFile).toList()).isEmpty();
        }
    }

    @Test
    void actualSdkToolLoopUsesExistingMcpAndSandboxFacadesWithinTwoAppScopes() throws Exception {
        var seenApps = new java.util.HashSet<Long>();
        for (int app = 0; app < 2; app++) {
            for (var target :
                    List.of(
                            AgentCapabilityExecutionTarget.MCP,
                            AgentCapabilityExecutionTarget.SANDBOX)) {
                var runtime = scope(IDS.incrementAndGet(), IDS.incrementAndGet());
                seenApps.add(runtime.sourceAppId());
                var scope = MetadataOwner.tenant(runtime.sourceAppId(), runtime.tenantId());
                var calls = new AtomicInteger();
                var keys = new java.util.ArrayList<String>();
                tools.jackson.databind.node.ObjectNode input =
                        JSON.createObjectNode().put("type", "object");
                tools.jackson.databind.JsonNode output =
                        JSON.createObjectNode().put("type", "object");
                CapabilityExecutor executor;
                if (target == AgentCapabilityExecutionTarget.MCP) {
                    var connection =
                            io.saasforge.agent.core.mcp.AgentMcpConnection.create(
                                    IDS.incrementAndGet(),
                                    scope,
                                    "same-mcp",
                                    "Fixture",
                                    null,
                                    io.saasforge.agent.core.mcp.AgentMcpTransport.STREAMABLE_HTTP,
                                    "https://mcp.example.com/mcp",
                                    JSON.createObjectNode(),
                                    PrincipalType.SYS_USER,
                                    9001L,
                                    Instant.now());
                    mcpConnections.insert(connection);
                    var remoteTool = JSON.createObjectNode().put("name", "write");
                    remoteTool.set("inputSchema", input.deepCopy());
                    var remoteTools = JSON.createArrayNode().add(remoteTool);
                    var snapshot =
                            io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot.succeeded(IDS.incrementAndGet(), scope, connection.id(), 1, remoteTools, JSON.createArrayNode(), JSON.createArrayNode(), JsonNodeFactory.instance.arrayNode(), PrincipalType.SYS_USER, 9001L, Instant.now(), connection.versionNo());
                    mcpConnections.insertDiscoverySnapshot(snapshot);
                    input = AgentMcpCapabilitySchemas.input(connection, snapshot, remoteTool, "write");
                    output =
                            io.saasforge.agent.application.mcp.AgentMcpToolSchemas.outputSchema(
                                    remoteTool);
                    var client =
                            new io.saasforge.app.agent.mcp.StreamableHttpAgentMcpClient(
                                    JSON,
                                    request -> {
                                        if (request.body() == null)
                                            return new io.saasforge.app.agent.mcp
                                                    .StreamableHttpAgentMcpClient
                                                    .HttpTransportResponse(
                                                    202, "application/json", "");
                                        var body = JSON.readTree(request.body());
                                        var method = body.path("method").asText();
                                        if (method.equals("notifications/initialized"))
                                            return new io.saasforge.app.agent.mcp
                                                    .StreamableHttpAgentMcpClient
                                                    .HttpTransportResponse(
                                                    202, "application/json", "");
                                        var result = JSON.createObjectNode();
                                        if (method.equals("initialize")) {
                                            result.put(
                                                    "protocolVersion",
                                                    io.saasforge.app.agent.mcp
                                                            .StreamableHttpAgentMcpClient
                                                            .PROTOCOL_VERSION);
                                            result.putObject("capabilities").putObject("tools");
                                        }
                                        if (method.equals("tools/list"))
                                            result.set("tools", remoteTools);
                                        if (method.equals("tools/call")) {
                                            calls.incrementAndGet();
                                            keys.add(body.path("id").asText());
                                            assertThat(request.headers()).doesNotContainKey("Authorization");
                                            assertThat(
                                                            body.path("params")
                                                                    .path("arguments")
                                                                    .path("value")
                                                                    .asText())
                                                    .isEqualTo("original");
                                            result.set(
                                                    "content",
                                                    JSON.createArrayNode()
                                                            .add(
                                                                    JSON.createObjectNode()
                                                                            .put("type", "text")
                                                                            .put(
                                                                                    "text",
                                                                                    "written")));
                                            result.putObject("structuredContent")
                                                    .put("app", scope.appId().toString());
                                        }
                                        var envelope =
                                                JSON.createObjectNode().put("jsonrpc", "2.0");
                                        envelope.set("id", body.get("id"));
                                        envelope.set("result", result);
                                        return new io.saasforge.app.agent.mcp
                                                .StreamableHttpAgentMcpClient.HttpTransportResponse(
                                                200, "application/json", envelope.toString());
                                    },
                                    new io.saasforge.app.agent.mcp.UnauthenticatedAgentMcpCredentials(),
                                    new io.saasforge.app.agent.mcp.AgentMcpNetworkPolicy(
                                            Set.of(),
                                            host ->
                                                    new java.net.InetAddress[] {
                                                        java.net.InetAddress.getByAddress(
                                                                new byte[] {8, 8, 8, 8})
                                                    }));
                    executor =
                            new io.saasforge.agent.application.runtime.McpCapabilityExecutor(
                                    mcpConnections, client, JSON);
                } else {
                    input.set(
                            "x-saasforge-sandbox",
                            JSON.readTree(
                                    """
{"template":{"scope":"APP","code":"fixture","version":1},"profile":{"scope":"APP","code":"fixture","version":1},
 "providerRoute":{"scope":"APP","code":"fixture","version":1},"process":{"executable":"python3","args":["runner.py"],"cwd":"workspace",
 "environmentLiterals":{},"limits":{"cpuCount":1,"memoryBytes":536870912,"outputBytes":1048576,"wallClockTimeoutMillis":30000}},
 "request":{"path":"workspace/request.json","contentType":"application/json","classification":"AGENT_SANDBOX_TOOL_REQUEST"},
 "outputPaths":["workspace/result.json"],"waitTimeoutMillis":30000}
"""));
                    executor =
                            new io.saasforge.app.agent.sandbox.AgentSandboxCapabilityExecutor(
                                    command -> {
                                        calls.incrementAndGet();
                                        keys.add(command.idempotencyKey());
                                        var authority =
                                                (io.saasforge.sandbox.application.execution
                                                                .SandboxExecutionAuthority.User)
                                                        command.authority();
                                        assertThat(authority.context().appId())
                                                .isEqualTo(scope.appId());
                                        String envelope =
                                                new String(
                                                        command.inlineInputArtifacts()
                                                                .getFirst()
                                                                .bytes(),
                                                        java.nio.charset.StandardCharsets.UTF_8);
                                        assertThat(envelope)
                                                .contains("original", scope.appId().toString());
                                        return new io.saasforge.sandbox.application.execution
                                                .SandboxExecutionResult(
                                                io.saasforge.sandbox.application.execution
                                                        .SandboxExecutionResult.Status.SUCCEEDED,
                                                101L,
                                                102L,
                                                103L,
                                                0,
                                                Map.of("written", true),
                                                List.of(),
                                                Map.of(),
                                                null,
                                                false);
                                    },
                                    JSON);
                }
                var cap = capability(AgentApprovalMode.NONE, target, scope, input, output);
                var invocation = invocation(fixtureContent(8, 60000), runtime, scope,
                        List.of(new io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding(
                                cap.id(), cap.ref(), cap.riskLevel(), cap.minimumApprovalMode())));
                var service =
                        nativeTools(List.of(executor), identity -> invocation.securityContext());
                var toolkit =
                        new io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory(
                                        service)
                                .create(invocation);
                var nativeName = "cap_" + cap.id();
                assertThat(JSON.writeValueAsString(toolkit.getTool(nativeName).getParameters()))
                        .doesNotContain("secret://", "x-saasforge-", "providerRoute");
                var modelCalls = new AtomicInteger();
                var model =
                        new io.agentscope.core.model.Model() {
                            public String getModelName() {
                                return "external-fixture";
                            }

                            public reactor.core.publisher.Flux<
                                            io.agentscope.core.model.ChatResponse>
                                    stream(
                                            List<io.agentscope.core.message.Msg> messages,
                                            List<io.agentscope.core.model.ToolSchema> schemas,
                                            io.agentscope.core.model.GenerateOptions options) {
                                if (modelCalls.incrementAndGet() == 1)
                                    return reactor.core.publisher.Flux.just(
                                            io.agentscope.core.model.ChatResponse.builder()
                                                    .content(
                                                            List.of(
                                                                    io.agentscope.core.message
                                                                            .ToolUseBlock.builder()
                                                                            .id("same-sdk-id")
                                                                            .name(nativeName)
                                                                            .input(
                                                                                    Map.of(
                                                                                            "value",
                                                                                            "original"))
                                                                            .content(
                                                                                    "{\"value\":\"original\"}")
                                                                            .build()))
                                                    .usage(
                                                            new io.agentscope.core.model.ChatUsage(
                                                                    4, 3, 0))
                                                    .build());
                                return reactor.core.publisher.Flux.just(
                                        io.agentscope.core.model.ChatResponse.builder()
                                                .content(
                                                        List.of(
                                                                io.agentscope.core.message.TextBlock
                                                                        .builder()
                                                                        .text("Done")
                                                                        .build()))
                                                .usage(
                                                        new io.agentscope.core.model.ChatUsage(
                                                                5, 2, 0))
                                                .build());
                            }
                        };
                var lease = invocation.lease();
                var config =
                        new io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration(
                                "external",
                                "Use the tool.",
                                governed(invocation, model),
                                toolkit,
                                store(lease),
                                new io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem(
                                        workspace(lease), List.of("workspace")),
                                hostWorkspace,
                                4);
                try (var harness =
                        new io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory()
                                .create(config)) {
                    assertThat(
                                    harness.call(
                                                    "Write",
                                                    io.agentscope.core.agent.RuntimeContext
                                                            .builder()
                                                            .userId(lease.key().userKey())
                                                            .sessionId(lease.key().sessionKey())
                                                            .build())
                                            .block(java.time.Duration.ofSeconds(10))
                                            .getTextContent())
                            .isEqualTo("Done");
                }
                var receipt =
                        tools.findBySdkToolCallId(runtime, invocation.run().id(), "same-sdk-id")
                                .orElseThrow();
                assertThat(receipt.status().name()).isEqualTo("SUCCEEDED");
                service.dispatch(
                        invocation,
                        "same-sdk-id",
                        cap.ref(),
                        JSON.createObjectNode().put("value", "original"));
                assertThat(calls)
                        .as("app=%s target=%s result=%s", runtime.sourceAppId(), target,
                                receipt.storedResult().payload())
                        .hasValue(1);
                assertThat(keys).hasSize(1);
                assertThat(
                                jdbc.queryForObject(
                                        "select sum(amount) from agent_usage_ledger where run_id=?"
                                                + " and budget_unit='TOOL_CALL'",
                                        Long.class,
                                        invocation.run().id()))
                        .isEqualTo(1);
            }
        }
        assertThat(seenApps).hasSize(4);
    }

    @Test
    void budgetExhaustionPersistsARejectionWithoutLeakingNestedRollbackFailure() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.NONE);
        var invocation = fixture.invocation();
        var cap = fixture.capability();
        var count = new AtomicInteger();
        var service = nativeTools(count, snapshot -> invocation.securityContext());
        var args = JSON.createObjectNode().put("value", "write");
        service.dispatch(invocation, "one", cap.ref(), args);
        assertThat(service.dispatch(invocation, "two", cap.ref(), args))
                .isInstanceOfSatisfying(
                        io.saasforge.agent.port.runtime.CapabilityRejected.class,
                        rejection ->
                                assertThat(rejection.policyCode())
                                        .isEqualTo("AGENT_USAGE_LIMIT_EXCEEDED"));
        assertThat(count).hasValue(1);
        assertThat(
                        tools.findBySdkToolCallId(
                                        invocation.run().scope(), invocation.run().id(), "two")
                                .orElseThrow()
                                .status()
                                .name())
                .isEqualTo("FAILED");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void cancelledToolTimeoutFencesLateReceiptAndNewCallIds(boolean lateFailure) throws Exception {
        capabilityTimeoutMillis = 400;
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.NONE);
        var invocation = fixture.invocation();
        var cap = fixture.capability();
        var calls = new AtomicInteger();
        var release = new java.util.concurrent.CountDownLatch(1);
        var finished = new java.util.concurrent.CountDownLatch(1);
        var dropped = new java.util.concurrent.CountDownLatch(1);
        var droppedFailure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        reactor.core.publisher.Hooks.onErrorDropped(
                error -> {
                    droppedFailure.set(error);
                    dropped.countDown();
                });
        var executor =
                new CapabilityExecutor() {
                    public AgentCapabilityExecutionTarget executionTarget() {
                        return AgentCapabilityExecutionTarget.LOCAL_TRUSTED;
                    }

                    public boolean supports(AgentCapabilityVersion version) {
                        return true;
                    }

                    public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
                        calls.incrementAndGet();
                        try {
                            while (release.getCount() > 0) {
                                try {
                                    release.await();
                                } catch (InterruptedException ignored) {
                                    /* Simulate a provider that cannot cancel an accepted write. */
                                }
                            }
                        } finally {
                            finished.countDown();
                        }
                        if (lateFailure) throw new IllegalStateException("late-provider-secret");
                        var output = JSON.createObjectNode().put("written", true);
                        return new CapabilityExecuted(
                                command.toolCallId(),
                                output,
                                AgentCanonicalJson.sha256Hex(output),
                                new AgentUsageDelta(Map.of()),
                                false);
                    }
                };
        var service = nativeTools(List.of(executor), identity -> invocation.securityContext());
        var tool =
                new io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory(service)
                        .create(invocation)
                        .getTool("cap_" + cap.id());
        var block =
                io.agentscope.core.message.ToolUseBlock.builder()
                        .id("timeout")
                        .name(tool.getName())
                        .input(Map.of("value", "write"))
                        .content("{\"value\":\"write\"}")
                        .build();
        try {
            assertThatThrownBy(
                            () ->
                                    tool.callAsync(
                                                    io.agentscope.core.tool.ToolCallParam.builder()
                                                            .toolUseBlock(block)
                                                            .build())
                                            .block(java.time.Duration.ofSeconds(3)))
                    .isInstanceOf(io.agentscope.core.tool.ToolSuspendException.class);
            assertThat(calls).hasValue(1);
            assertThat(
                            tools.findBySdkToolCallId(
                                            invocation.run().scope(),
                                            invocation.run().id(),
                                            "timeout")
                                    .orElseThrow()
                                    .status()
                                    .name())
                    .isEqualTo("UNKNOWN");
            assertThatThrownBy(
                            () ->
                                    service.dispatch(
                                            invocation,
                                            "new-id",
                                            cap.ref(),
                                            JSON.createObjectNode().put("value", "write")))
                    .hasMessage("AGENT_TOOL_OUTCOME_UNKNOWN");
        } finally {
            release.countDown();
            try {
                assertThat(finished.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThat(dropped.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThat(droppedFailure.get().getMessage())
                        .doesNotContain("late-provider-secret");
                assertThat(droppedFailure.get().getCause()).isNull();
            } finally {
                reactor.core.publisher.Hooks.resetOnErrorDropped();
            }
        }
    }

    @Test
    void toolTimeoutCannotOutliveTheCurrentPolicyDeadline() {
        var fixture = capabilityInvocation(8, 10000, AgentApprovalMode.NONE);
        var invocation = fixture.invocation();
        var cap = fixture.capability();
        var service = nativeTools(new AtomicInteger(), snapshot -> invocation.securityContext());
        assertThat(service.remainingToolDuration(invocation, cap))
                .isPositive()
                .isLessThanOrEqualTo(java.time.Duration.ofSeconds(10));
    }

    @Test
    void revokedCapabilityIsNotExposedInTheNativeToolkit() {
        var invocation = capabilityInvocation(8, 60000, AgentApprovalMode.NONE).invocation();
        var old = invocation.securityContext();
        var revoked =
                new SecurityContext(
                                old.tenantContext(),
                                old.appContext(),
                                old.actor(),
                                Set.of(),
                                Set.of(),
                                List.of(),
                                "revoked")
                        .withSessionId(old.sessionId());
        var service = nativeTools(new AtomicInteger(), snapshot -> revoked);
        assertThat(
                        new io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory(
                                        service)
                                .create(invocation)
                                .getToolNames())
                .isEmpty();
    }

    @Test
    void measuredToolOverrunIsRecordedAndReturnedAsAStop() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.NONE);
        var invocation = fixture.invocation();
        var cap = fixture.capability();
        var count = new AtomicInteger();
        reportedUsage =
                Map.of(
                        io.saasforge.agent.core.budget.AgentBudgetUnit.OUTPUT_BYTE,
                        java.math.BigDecimal.valueOf(200000));
        var service = nativeTools(count, snapshot -> invocation.securityContext());
        assertThat(
                        (CapabilityExecuted)
                                service.dispatch(
                                        invocation,
                                        "overrun",
                                        cap.ref(),
                                        JSON.createObjectNode().put("value", "write")))
                .extracting(CapabilityExecuted::budgetOverrun)
                .isEqualTo(true);
        assertThat(
                        jdbc.queryForObject(
                                "select sum(amount) from agent_usage_ledger where run_id=? and"
                                        + " budget_unit='OUTPUT_BYTE'",
                                Long.class,
                                invocation.run().id()))
                .isEqualTo(200000);
        assertThat(count).hasValue(1);
    }

    @Test
    void twoToolsInOneSdkTurnKeepSeparateApprovals() {
        var fixture = capabilityInvocation(8, 60000, AgentApprovalMode.SINGLE);
        var invocation = fixture.invocation();
        var cap = fixture.capability();
        var count = new AtomicInteger();
        var service = nativeTools(count, snapshot -> invocation.securityContext());
        var toolkit =
                new io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory(service)
                        .create(invocation);
        String name = "cap_" + cap.id();
        var model =
                new io.agentscope.core.model.Model() {
                    public String getModelName() {
                        return "multi-tool";
                    }

                    public reactor.core.publisher.Flux<io.agentscope.core.model.ChatResponse>
                            stream(
                                    List<io.agentscope.core.message.Msg> messages,
                                    List<io.agentscope.core.model.ToolSchema> schemas,
                                    io.agentscope.core.model.GenerateOptions options) {
                        return reactor.core.publisher.Flux.just(
                                io.agentscope.core.model.ChatResponse.builder()
                                        .content(
                                                List.of(
                                                        io.agentscope.core.message.ToolUseBlock
                                                                .builder()
                                                                .id("first")
                                                                .name(name)
                                                                .input(Map.of("value", "first"))
                                                                .content("{\"value\":\"first\"}")
                                                                .build(),
                                                        io.agentscope.core.message.ToolUseBlock
                                                                .builder()
                                                                .id("second")
                                                                .name(name)
                                                                .input(Map.of("value", "second"))
                                                                .content("{\"value\":\"second\"}")
                                                                .build()))
                                        .usage(new io.agentscope.core.model.ChatUsage(4, 4, 0))
                                        .build());
                    }
                };
        var lease = invocation.lease();
        var config =
                new io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration(
                        "multi",
                        "Use tools.",
                        governed(invocation, model),
                        toolkit,
                        store(lease),
                        new io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem(
                                workspace(lease), List.of("workspace")),
                        hostWorkspace,
                        4);
        try (var harness =
                new io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory()
                        .create(config)) {
            assertThat(
                            harness.call(
                                            "Write twice",
                                            io.agentscope.core.agent.RuntimeContext.builder()
                                                    .userId(lease.key().userKey())
                                                    .sessionId(lease.key().sessionKey())
                                                    .build())
                                    .block(java.time.Duration.ofSeconds(10))
                                    .getGenerateReason())
                    .isEqualTo(io.agentscope.core.message.GenerateReason.TOOL_SUSPENDED);
        }
        var first =
                tools.findBySdkToolCallId(invocation.run().scope(), invocation.run().id(), "first")
                        .orElseThrow();
        var second =
                tools.findBySdkToolCallId(invocation.run().scope(), invocation.run().id(), "second")
                        .orElseThrow();
        assertThat(first.approvalId()).isNotEqualTo(second.approvalId());
        decide(invocation, first.approvalId(), AgentApprovalDecisionValue.APPROVE);
        service.dispatch(
                invocation, "first", cap.ref(), JSON.createObjectNode().put("value", "first"));
        assertThat(
                        service.dispatch(
                                invocation,
                                "second",
                                cap.ref(),
                                JSON.createObjectNode().put("value", "second")))
                .isInstanceOf(CapabilityApprovalRequired.class);
        assertThat(count).hasValue(1);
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
}
