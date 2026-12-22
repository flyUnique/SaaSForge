package io.saasforge.app.agent;

import io.saasforge.app.agent.security.SysUserBearerAgentCurrentSecurityContextResolver;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import org.mybatis.spring.SqlSessionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.application.approval.AgentApprovalService;
import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.application.event.AgentRunEventQueryService;
import io.saasforge.agent.application.query.AgentApprovalQueryService;
import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.query.AgentUsageQueryService;
import io.saasforge.agent.application.thread.AgentThreadCommands;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.run.AgentRunEventTypes;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.agent.tool.AgentCreateFollowUpTodoToolHandler;
import io.saasforge.app.agent.tool.AgentOpenTodoListToolHandler;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

@Testcontainers(disabledWithoutDocker = true)
class AgentRuntimePhaseOneAcceptanceTest {

    private static final int NATIVE_TOOL_VERSION = 2;
    private static final String LOCAL_TOOL_MANIFEST = io.saasforge.app.testsupport.AgentTodoToolFixtures.deploymentManifest();
    private static final Long APP_ID = 1L;
    private static final Long OTHER_APP_ID = 2L;
    private static final Long TENANT_A_ID = 990701L;
    private static final Long TENANT_B_ID = 990702L;
    private static final Long REQUESTER_ID = 990801L;
    private static final Long APPROVER_ID = 990802L;
    private static final Long REQUESTER_SESSION_ID = 990901L;
    private static final Long APPROVER_SESSION_ID = 990902L;
    private static final Long VISIBLE_TODO_ID = 990803L;
    private static final Instant NOW = Instant.now();
    private static final String MODEL_PROFILE_CODE = "phase-one-model";
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    private com.sun.net.httpserver.HttpsServer nativeServer;
    private static io.saasforge.testsupport.ControlledHttpsIdentity nativeTls;
    private static String nativeEndpoint;

    @BeforeEach
    void resetState() throws java.io.IOException {
        PhaseOneRuntimeState.reset();
        nativeTls = io.saasforge.testsupport.ControlledHttpsIdentity.create(List.of("agent-provider.test"));
        nativeServer =
                com.sun.net.httpserver.HttpsServer.create(
                        new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        nativeServer.setHttpsConfigurator(new com.sun.net.httpserver.HttpsConfigurator(nativeTls.sslContext()));
        nativeServer.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        nativeServer.createContext(
                "/team/a/v1/chat/completions",
                exchange -> {
                    try {
                        assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer fixture-key");
                        assertThat(exchange.getRequestURI().getRawPath()).isEqualTo("/team/a/v1/chat/completions");
                        assertThat(exchange.getRequestHeaders().getFirst("User-Agent"))
                                .isEqualTo(io.agentscope.core.Version.getUserAgent());
                        var request = OBJECT_MAPPER.readTree(exchange.getRequestBody());
                        byte[] response =
                                OBJECT_MAPPER.writeValueAsBytes(
                                        PhaseOneRuntimeState.nativeResponse(request));
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        exchange.sendResponseHeaders(200, response.length);
                        exchange.getResponseBody().write(response);
                    } finally {
                        exchange.close();
                    }
                });
        nativeServer.start();
        nativeEndpoint = "https://127.0.0.1:" + nativeServer.getAddress().getPort() + "/team%2Fa/v1";
    }

    @org.junit.jupiter.api.AfterEach
    void stopNativeServer() {
        if (nativeServer != null) nativeServer.stop(0);
        if (nativeTls != null) nativeTls.close();
    }

    @Test
    void phaseOneRuntimeSupportsToolApprovalRestartEventReplayIsolationIdempotencyAndKillSwitch() {
        Long definitionId;
        Long releaseId;
        Long threadId;
        Long createRunId;
        Long createAsyncJobId;
        Long approvalId;

        try (ConfigurableApplicationContext first = startContext(true)) {
            JdbcTemplate jdbc = first.getBean(JdbcTemplate.class);
            cleanAcceptanceFacts(jdbc);
            seedAcceptanceTenants(jdbc);
            seedVisibleTodo(jdbc);
            publishCurrentLocalTools(first);
            AgentDefinitionViews.ReleaseDetail release = createDefinitionReleaseAndAlias(first);
            definitionId = release.definitionId();
            releaseId = release.releaseId();
            threadId = createThread(first, definitionId).threadId();

            SubmitAgentRunResult readRun =
                    submitRun(
                            first,
                            threadId,
                            definitionId,
                            releaseId,
                            "phase-one-read-run",
                            "List my open todos");
            AsyncJobResult readResult = handle(first, readRun.asyncJobId());

            assertThat(readResult.outcome())
                    .as(
                            "readResult=%s payload=%s",
                            readResult.errorMessage(), readResult.resultPayload())
                    .isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
            AgentRuntimeViews.RunDetail readDetail =
                    first.getBean(AgentRuntimeQueryService.class)
                            .getRun(requesterContext(), readRun.runId());
            assertThat(readDetail.run().status()).isEqualTo(AgentRunStatus.SUCCEEDED);
            assertThat(readDetail.run().approvalNeeded()).isFalse();
            assertThat(readDetail.toolCalls())
                    .singleElement()
                    .satisfies(
                            tool -> {
                                assertThat(tool.capabilityCode())
                                        .isEqualTo(
                                                AgentOpenTodoListToolHandler.CAPABILITY_CODE);
                                assertThat(tool.status()).isEqualTo(AgentToolCallStatus.SUCCEEDED);
                                assertThat(tool.approvalId()).isNull();
                            });
            assertReconnectPageContainsRunSucceeded(
                    first, readRun.runId(), readDetail.run().lastEventSequence());

            SubmitAgentRunResult createRun =
                    submitRun(
                            first,
                            threadId,
                            definitionId,
                            releaseId,
                            "phase-one-create-run",
                            "Create a client follow-up todo");
            createRunId = createRun.runId();
            createAsyncJobId = createRun.asyncJobId();

            AsyncJobResult waiting = handle(first, createAsyncJobId);

            assertThat(waiting.outcome()).isEqualTo(AsyncJobResultOutcome.WAITING_INPUT);
            assertThat(waiting.errorMessage()).isEqualTo("AGENT_APPROVAL_REQUIRED");
            approvalId = Long.valueOf(waiting.resultPayload().get("approvalId").toString());
            AgentRuntimeViews.RunDetail waitingDetail =
                    first.getBean(AgentRuntimeQueryService.class)
                            .getRun(requesterContext(), createRunId);
            assertThat(waitingDetail.run().status()).isEqualTo(AgentRunStatus.WAITING_APPROVAL);
            assertThat(waitingDetail.run().approvalNeeded()).isTrue();
            assertThat(waitingDetail.toolCalls())
                    .singleElement()
                    .satisfies(
                            tool -> {
                                assertThat(tool.capabilityCode())
                                        .isEqualTo(
                                                AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE);
                                assertThat(tool.status())
                                        .isEqualTo(AgentToolCallStatus.WAITING_APPROVAL);
                                assertThat(tool.approvalId()).isEqualTo(approvalId);
                            });
        }

        try (ConfigurableApplicationContext second = startContext(true)) {
            JdbcTemplate jdbc = second.getBean(JdbcTemplate.class);
            AgentGovernanceViews.ApprovalDecisionResult approved =
                    second.getBean(AgentApprovalService.class)
                            .decide(
                                    approverContext(),
                                    new AgentGovernanceQueries.DecideApproval(
                                            approvalId,
                                            AgentApprovalDecisionValue.APPROVE,
                                            "phase-one-approval-event",
                                            "approved by acceptance test"));

            assertThat(approved.changed()).isTrue();
            assertThat(approved.idempotentReplay()).isFalse();
            assertThat(approved.detail().approval().status())
                    .isEqualTo(AgentApprovalStatus.APPROVED);
            assertThat(
                            second.getBean(AgentApprovalQueryService.class)
                                    .get(requesterContext(), approvalId)
                                    .approval()
                                    .status())
                    .isEqualTo(AgentApprovalStatus.APPROVED);

            AsyncJobResult resumed = handle(second, createAsyncJobId);

            assertThat(resumed.outcome())
                    .as(
                            "resumed=%s retryable=%s payload=%s",
                            resumed.errorMessage(), resumed.retryable(), resumed.resultPayload())
                    .isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
            assertThat(
                            second.getBean(AgentApprovalQueryService.class)
                                    .get(requesterContext(), approvalId)
                                    .approval()
                                    .status())
                    .isEqualTo(AgentApprovalStatus.CONSUMED);
            AgentRuntimeViews.RunDetail createDetail =
                    second.getBean(AgentRuntimeQueryService.class)
                            .getRun(requesterContext(), createRunId);
            assertThat(createDetail.run().status()).isEqualTo(AgentRunStatus.SUCCEEDED);
            assertThat(createDetail.toolCalls())
                    .singleElement()
                    .satisfies(
                            tool -> {
                                assertThat(tool.capabilityCode())
                                        .isEqualTo(
                                                AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE);
                                assertThat(tool.status()).isEqualTo(AgentToolCallStatus.SUCCEEDED);
                            });
            assertReconnectPageContainsRunSucceeded(
                    second, createRunId, createDetail.run().lastEventSequence());
            assertCreatedFollowUpTodo(jdbc, createRunId);

            SubmitAgentRunResult replayedRun =
                    submitRun(
                            second,
                            threadId,
                            definitionId,
                            releaseId,
                            "phase-one-create-run",
                            "Create a client follow-up todo");
            assertThat(replayedRun.idempotentReplay()).isTrue();
            assertThat(replayedRun.runId()).isEqualTo(createRunId);
            assertThat(replayedRun.asyncJobId()).isEqualTo(createAsyncJobId);

            AgentGovernanceViews.ApprovalDecisionResult replayedDecision =
                    second.getBean(AgentApprovalService.class)
                            .decide(
                                    approverContext(),
                                    new AgentGovernanceQueries.DecideApproval(
                                            approvalId,
                                            AgentApprovalDecisionValue.APPROVE,
                                            "phase-one-approval-event",
                                            "approved by acceptance test"));
            assertThat(replayedDecision.changed()).isFalse();
            assertThat(replayedDecision.idempotentReplay()).isTrue();

            AsyncJobResult redelivery = handle(second, createAsyncJobId);
            assertThat(redelivery.outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
            assertThat(followUpTodoCount(jdbc, createRunId)).isEqualTo(1L);
            assertCreateFollowUpUsage(second, jdbc, definitionId, createRunId);
            assertRunAndApprovalAreIsolated(second, createRunId, approvalId);

            PhaseOneRuntimeState.setRequesterCanCreateFollowUp(false);
            SubmitAgentRunResult revokedRun =
                    submitRun(
                            second,
                            threadId,
                            definitionId,
                            releaseId,
                            "phase-one-revoked-run",
                            "Create a follow-up after permission was revoked");
            AsyncJobResult revokedResult = handle(second, revokedRun.asyncJobId());

            assertThat(revokedResult.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
            assertThat(revokedResult.retryable()).isFalse();
            assertThat(revokedResult.errorMessage()).isEqualTo("AGENT_SESSION_SOURCE_UNAVAILABLE");
            AgentRuntimeViews.RunDetail revokedDetail =
                    second.getBean(AgentRuntimeQueryService.class)
                            .getRun(requesterContext(), revokedRun.runId());
            assertThat(revokedDetail.run().status()).isEqualTo(AgentRunStatus.FAILED);
            assertThat(revokedDetail.run().safeErrorCode())
                    .isEqualTo("AGENT_SESSION_SOURCE_UNAVAILABLE");
            assertThat(followUpTodoCount(jdbc, createRunId)).isEqualTo(1L);
            verifySameRunCannotReplaceUncommittedObservation(second, jdbc, definitionId, releaseId, createRunId);
        }

        try (ConfigurableApplicationContext disabled = startContext(false)) {
            int modelCallsBefore = PhaseOneRuntimeState.modelCalls();
            SubmitAgentRunResult disabledRun =
                    submitRun(
                            disabled,
                            createThread(disabled, definitionId).threadId(),
                            definitionId,
                            releaseId,
                            "phase-one-disabled-run",
                            "This run should be blocked before model execution");

            AsyncJobResult disabledResult = handle(disabled, disabledRun.asyncJobId());

            assertThat(disabledResult.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
            assertThat(disabledResult.retryable()).isFalse();
            assertThat(disabledResult.errorMessage()).isEqualTo("AGENT_EXECUTION_DISABLED");
            assertThat(PhaseOneRuntimeState.modelCalls()).isEqualTo(modelCallsBefore);
            assertThat(
                            disabled.getBean(AgentRuntimeQueryService.class)
                                    .getRun(requesterContext(), disabledRun.runId())
                                    .run()
                                    .safeErrorCode())
                    .isEqualTo("AGENT_EXECUTION_DISABLED");
        }
    }

    private static void verifySameRunCannotReplaceUncommittedObservation(ConfigurableApplicationContext context,
            JdbcTemplate jdbc, Long definitionId, Long releaseId, Long priorRunId) {
        PhaseOneRuntimeState.setRequesterCanCreateFollowUp(true);
        var recovered = submitRun(context, createThread(context, definitionId).threadId(), definitionId, releaseId,
                "phase-one-owner-recovery", "Recover the original model turn");
        long original = PhaseOneRuntimeState.nextId();
        assertThat(jdbc.update("""
                insert into ai_invocation (id,tenant_id,source_app_id,invocation_type,biz_type,biz_id,provider_code,model_name,
                    idempotency_key,status,attempt_count,lease_expires_at,retention_expires_at,created_at,updated_at)
                select ?,tenant_id,source_app_id,invocation_type,biz_type,?,provider_code,model_name,
                    ?, 'RUNNING', 1, clock_timestamp()-interval '1 second', retention_expires_at,clock_timestamp(),clock_timestamp()
                from ai_invocation where biz_type='AGENT_RUN' and biz_id=? order by created_at limit 1
                """, original, recovered.runId().toString(), "fixture-owner-crash:" + original, priorRunId.toString())).isOne();
        assertThat(jdbc.update("""
                insert into http_provider_dispatch (tenant_id,source_app_id,owner_kind,owner_id,attempt_no,execution_ref,job_id,
                    operation,provider_id,provider_revision,binding_id,dispatched_at,returned_at)
                select d.tenant_id,d.source_app_id,d.owner_kind,?,1,?,?,d.operation,d.provider_id,d.provider_revision,d.binding_id,
                    d.dispatched_at,d.returned_at
                from http_provider_dispatch d join ai_invocation i on i.id=d.owner_id and i.tenant_id=d.tenant_id and i.source_app_id=d.source_app_id
                where d.operation='AGENT_MODEL' and d.returned_at is not null and i.biz_type='AGENT_RUN' and i.biz_id=?
                order by d.dispatched_at limit 1
                """, original, "fixture-owner-crash:" + original, recovered.asyncJobId(), priorRunId.toString())).isOne();
        int before = PhaseOneRuntimeState.modelCalls();
        assertThat(handle(context, recovered.asyncJobId()).outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(PhaseOneRuntimeState.modelCalls()).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from http_provider_dispatch where job_id=?", Integer.class,
                recovered.asyncJobId())).isOne();
    }

    private static ConfigurableApplicationContext startContext(boolean executionEnabled) {
        SpringApplication application =
                new SpringApplicationBuilder(
                                SaaSForgeApplication.class,
                                AgentRuntimePhaseOneAcceptanceConfiguration.class)
                        .web(org.springframework.boot.WebApplicationType.NONE)
                        .initializers(
                                context ->
                                        context.getEnvironment()
                                                .getPropertySources()
                                                .addFirst(
                                                        new org.springframework.core.env
                                                                .MapPropertySource(
                                                                "native-phase-one",
                                                                Map.<String, Object>ofEntries(
                                                                        Map.entry(
                                                                                "spring.main.web-application-type",
                                                                                "none"),
                                                                        Map.entry(
                                                                                "spring.datasource.url",
                                                                                POSTGRES
                                                                                        .getJdbcUrl()),
                                                                        Map.entry(
                                                                                "spring.datasource.username",
                                                                                POSTGRES
                                                                                        .getUsername()),
                                                                        Map.entry(
                                                                                "spring.datasource.password",
                                                                                POSTGRES
                                                                                        .getPassword()),
                                                                        Map.entry(
                                                                                "saasforge.redis.enabled",
                                                                                "false"),
                                                                        Map.entry(
                                                                                "saasforge.messaging.enabled",
                                                                                "false"),
                                                                        Map.entry(
                                                                                "saasforge.ocr.enabled",
                                                                                "false"),
                                                                        Map.entry(
                                                                                "saasforge.sandbox.enabled",
                                                                                "false"),
                                                                        Map.entry(
                                                                                "saasforge.ai.enabled",
                                                                                "true"),
                                                                        Map.entry(
                                                                                "saasforge.ai.protocol",
                                                                                "openai-compatible"),
                                                                        Map.entry(
                                                                                "saasforge.ai.provider",
                                                                                "phase-one-provider"),
                                                                        Map.entry(
                                                                                "saasforge.ai.model-profiles.structured-default.model",
                                                                                "phase-one-test-model"),
                                                                        Map.entry(
                                                                                "saasforge.ai.model-profiles.multimodal-default.model",
                                                                                "phase-one-test-model"),
                                                                        Map.entry(
                                                                                "saasforge.ai.model-profiles.structured-default.max-input-tokens",
                                                                                "32768"),
                                                                        Map.entry(
                                                                                "saasforge.ai.model-profiles.structured-default.max-output-tokens",
                                                                                "2048"),
                                                                        Map.entry(
                                                                                "saasforge.ai.model-profiles.multimodal-default.max-input-tokens",
                                                                                "32768"),
                                                                        Map.entry(
                                                                                "saasforge.ai.model-profiles.multimodal-default.max-output-tokens",
                                                                                "2048"),
                                                                        Map.entry(
                                                                                "saasforge.ai.openai-compatible.base-url",
                                                                                nativeEndpoint),
                                                                        Map.entry(
                                                                                "saasforge.ai.openai-compatible.provider-id",
                                                                                io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture.AI_ID),
                                                                        Map.entry(
                                                                                "saasforge.ai.openai-compatible.agent-provider-id",
                                                                                io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture.AGENT_ID),
                                                                        Map.entry(
                                                                                "saasforge.credential.keyring.active-version",
                                                                                io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.KEYRING_VERSION),
                                                                        Map.entry(
                                                                                "saasforge.credential.keyring.keys." + io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                                                                                io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.KEYRING_KEY),
                                                                        Map.entry("saasforge.bootstrap.admin.enabled", "true"),
                                                                        Map.entry("saasforge.bootstrap.admin.username", "admin"),
                                                                        Map.entry("saasforge.bootstrap.admin.password", "Test-only-" + java.util.UUID.randomUUID()),
                                                                        Map.entry("saasforge.bootstrap.admin.execution-id", "phase-one-test:" + java.util.UUID.randomUUID()),
                                                                        Map.entry(
                                                                                "saasforge.agent.local-tools-deployment-manifest", LOCAL_TOOL_MANIFEST),
                                                                        Map.entry(
                                                                                "saasforge.agent.platform-hard-policy.execution-enabled",
                                                                                Boolean.toString(
                                                                                        executionEnabled))))))
                        .build();
        return application.run();
    }

    private static AgentDefinitionViews.ReleaseDetail createDefinitionReleaseAndAlias(
            ConfigurableApplicationContext context) {
        AgentDefinitionService definitions = context.getBean(AgentDefinitionService.class);
        AgentDefinitionViews.DefinitionDetail definition =
                definitions.create(
                        requesterContext(),
                        new AgentDefinitionCommands.CreateDefinition(
                                io.saasforge.metadata.MetadataScope.TENANT,
                                "phase-one-agent",
                                "Phase One Acceptance Agent",
                                "Acceptance coverage for agent runtime phase one"));
        AgentDefinitionViews.ReleaseDetail release =
                definitions.createRelease(
                        requesterContext(),
                        new AgentDefinitionCommands.CreateRelease(
                                io.saasforge.metadata.MetadataScope.TENANT,
                                definition.definition().definitionId(),
                                "Use available tools, request approval for mutations, then"
                                        + " summarize the outcome.",
                                MODEL_PROFILE_CODE,
                                AgentDataClassification.CONFIDENTIAL,
                                AgentDataClassification.CONFIDENTIAL,
                                outputSchema(),
                                new AgentRetentionPolicy(
                                        Duration.ofDays(7),
                                        Duration.ofDays(7),
                                        Duration.ofDays(7),
                                        Duration.ofDays(7)),
                                new AgentTimingPolicy(Duration.ofMinutes(2)),
                                Set.of(
                                        io.saasforge.agent.core.capability.AgentCapabilityRef.of(AgentOpenTodoListToolHandler.CAPABILITY_CODE, NATIVE_TOOL_VERSION),
                                        io.saasforge.agent.core.capability.AgentCapabilityRef.of(AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE, NATIVE_TOOL_VERSION)),
                                Set.of(),
                                Set.of("agent"),
                                Set.of(PrincipalType.SYS_USER),
                                Set.of(AuthenticationMethod.BEARER),
                                6,
                                4,
                                2,
                                Duration.ofMinutes(5).toMillis(),
                                32_768L, // SDK history includes prior native tool calls and
                                // receipts.
                                1_024L,
                                65_536L,
                                // This baseline permits unapproved reads; the mutation capability
                                // itself requires SINGLE.
                                // Release-wide minima are now enforced for every tool, including
                                // read-only tools.
                                AgentCapabilityRiskLevel.READ_ONLY,
                                AgentApprovalMode.NONE,
                                "phase-one-release"));
        AgentDefinitionViews.ReleaseDetail published =
                definitions.publish(
                        requesterContext(),
                        new AgentDefinitionCommands.PublishRelease(
                                io.saasforge.metadata.MetadataScope.TENANT,
                                definition.definition().definitionId(),
                                release.releaseId(),
                                release.versionNo()));
        definitions.putAlias(
                requesterContext(),
                new AgentDefinitionCommands.PutAlias(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        definition.definition().definitionId(),
                        "prod",
                        published.releaseId(),
                        0L));
        return published;
    }

    private static AgentRuntimeViews.ThreadView createThread(
            ConfigurableApplicationContext context, Long definitionId) {
        return context.getBean(AgentThreadService.class)
                .create(
                        requesterContext(),
                        new AgentThreadCommands.CreateThread(
                                definitionId,
                                "prod",
                                "phase-one-thread-" + java.util.UUID.randomUUID()));
    }

    private static SubmitAgentRunResult submitRun(
            ConfigurableApplicationContext context,
            Long threadId,
            Long definitionId,
            Long releaseId,
            String idempotencyKey,
            String prompt) {
        return context.getBean(AgentRunSubmissionService.class)
                .submit(
                        new SubmitAgentRunCommand(
                                new AgentRuntimeScope(TENANT_A_ID, APP_ID),
                                threadId,
                                definitionId,
                                releaseId,
                                PrincipalType.SYS_USER,
                                REQUESTER_ID,
                                AuthenticationMethod.BEARER,
                                REQUESTER_SESSION_ID,
                                "platform",
                                "Platform Console",
                                1L,
                                "trace-phase-one",
                                Map.of("scenario", "agent-phase-one"),
                                sha256Hex("roles:" + idempotencyKey),
                                sha256Hex("permissions:" + idempotencyKey),
                                sha256Hex("data-scopes:" + idempotencyKey),
                                sha256Hex("org-context:" + idempotencyKey),
                                idempotencyKey,
                                sha256Hex(idempotencyKey + ":" + prompt),
                                OBJECT_MAPPER.createObjectNode().put("prompt", prompt),
                                AgentDataClassification.CONFIDENTIAL,
                                prompt,
                                NOW.plus(Duration.ofDays(7)),
                                NOW.plus(Duration.ofMinutes(5))));
    }

    private static AsyncJobResult handle(ConfigurableApplicationContext context, Long asyncJobId) {
        context.getBean(io.saasforge.asynctask.core.AsyncJobWorker.class).runById(asyncJobId);
        AsyncJob job =
                context.getBean(AsyncJobRepository.class)
                        .findById(TENANT_A_ID, asyncJobId)
                        .orElseThrow();
        return new AsyncJobResult(AsyncJobResultOutcome.valueOf(job.status().name()),
                false,
                job.resultPayload(),
                job.status() == io.saasforge.asynctask.core.AsyncJobStatus.WAITING_INPUT
                        ? job.progressDescription()
                        : job.lastError(),
                null,
                null);
    }

    private static void assertReconnectPageContainsRunSucceeded(
            ConfigurableApplicationContext context, Long runId, long lastEventSequence) {
        AgentRuntimeViews.EventPage page =
                context.getBean(AgentRunEventQueryService.class)
                        .findAfter(
                                requesterContext(),
                                runId,
                                Math.max(0L, lastEventSequence - 1L),
                                10);
        assertThat(page.items())
                .anySatisfy(
                        event ->
                                assertThat(event.eventType())
                                        .isEqualTo(AgentRunEventTypes.RUN_SUCCEEDED));
    }

    private static void assertCreatedFollowUpTodo(JdbcTemplate jdbc, Long runId) {
        assertThat(followUpTodoCount(jdbc, runId)).isEqualTo(1L);
        Map<String, Object> row =
                jdbc.queryForMap(
                        """
                        select todo.title, todo.summary, todo.assignee_type, todo.assignee_id,
                               todo.biz_type, todo.biz_id, todo.source_event_type,
                               todo.source_event_id, todo.rule_code,
                               tool.idempotency_key as tool_idempotency_key
                        from todo_item todo
                        join agent_tool_call tool
                          on tool.tenant_id = todo.tenant_id
                         and tool.idempotency_key = todo.source_event_id
                        where todo.tenant_id = ?
                          and tool.source_app_id = ?
                          and tool.run_id = ?
                          and tool.capability_code = ?
                          and tool.capability_version = ?
                          and tool.status = 'SUCCEEDED'
                          and todo.source_event_type = ?
                          and todo.rule_code = ?
                          and todo.biz_type = ?
                        """,
                        TENANT_A_ID,
                        APP_ID,
                        runId,
                        AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE,
                        NATIVE_TOOL_VERSION,
                        AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_EVENT_TYPE,
                        AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_RULE_CODE,
                        AgentCreateFollowUpTodoToolHandler.BIZ_TYPE);
        assertThat(row.get("title")).isEqualTo("Call client");
        assertThat(row.get("summary")).isEqualTo("Confirm signing documents");
        assertThat(row.get("assignee_type")).isEqualTo("USER");
        assertThat(((Number) row.get("assignee_id")).longValue()).isEqualTo(REQUESTER_ID);
        assertThat(row.get("biz_type")).isEqualTo(AgentCreateFollowUpTodoToolHandler.BIZ_TYPE);
        assertThat(row.get("biz_id")).isEqualTo("customer-42");
        assertThat(row.get("rule_code"))
                .isEqualTo(AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_RULE_CODE);
        assertThat(row.get("source_event_type"))
                .isEqualTo(AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_EVENT_TYPE);
        assertThat(row.get("source_event_id")).isEqualTo(row.get("tool_idempotency_key"));
    }

    private static long followUpTodoCount(JdbcTemplate jdbc, Long runId) {
        return jdbc.queryForObject(
                """
                select count(*)
                from todo_item todo
                join agent_tool_call tool
                  on tool.tenant_id = todo.tenant_id
                 and tool.idempotency_key = todo.source_event_id
                where todo.tenant_id = ?
                  and tool.source_app_id = ?
                  and tool.run_id = ?
                  and tool.capability_code = ?
                  and tool.capability_version = ?
                  and tool.status = 'SUCCEEDED'
                  and todo.source_event_type = ?
                  and todo.rule_code = ?
                  and todo.biz_type = ?
                """,
                Long.class,
                TENANT_A_ID,
                APP_ID,
                runId,
                AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE,
                NATIVE_TOOL_VERSION,
                AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_EVENT_TYPE,
                AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_RULE_CODE,
                AgentCreateFollowUpTodoToolHandler.BIZ_TYPE);
    }

    private static void assertCreateFollowUpUsage(
            ConfigurableApplicationContext context,
            JdbcTemplate jdbc,
            Long definitionId,
            Long runId) {
        AgentGovernanceViews.UsageSummary usage =
                context.getBean(AgentUsageQueryService.class)
                        .summarize(
                                requesterContext(),
                                new AgentGovernanceQueries.Usage(
                                        NOW.minus(Duration.ofSeconds(1)),
                                        Instant.now().plus(Duration.ofSeconds(1)),
                                        definitionId,
                                        AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE,
                                        NATIVE_TOOL_VERSION,
                                        20));
        assertThat(usage.rows())
                .extracting(AgentGovernanceViews.UsageRow::budgetUnit)
                .containsExactlyInAnyOrder(AgentBudgetUnit.TOOL_CALL, AgentBudgetUnit.WRITE_ACTION);
        assertThat(usage.rows())
                .allSatisfy(
                        row -> {
                            assertThat(row.capability())
                                    .isEqualTo(io.saasforge.agent.core.capability.AgentCapabilityRef.of(AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE, NATIVE_TOOL_VERSION));
                            assertThat(row.totalAmount()).isEqualByComparingTo(BigDecimal.ONE);
                            assertThat(row.entryCount()).isEqualTo(1L);
                            assertThat(row.usageCode()).startsWith("tool:");
                        });
        for (AgentBudgetUnit unit :
                List.of(AgentBudgetUnit.TOOL_CALL, AgentBudgetUnit.WRITE_ACTION)) {
            assertThat(
                            jdbc.queryForObject(
                                    """
                                    select coalesce(sum(usage.amount), 0)
                                    from agent_usage_ledger usage
                                    join agent_tool_call tool
                                      on tool.id = usage.tool_call_id
                                     and tool.tenant_id = usage.tenant_id
                                     and tool.source_app_id = usage.source_app_id
                                    where usage.tenant_id = ?
                                      and usage.source_app_id = ?
                                      and usage.run_id = ?
                                      and usage.budget_unit = ?
                                      and tool.capability_code = ?
                                      and tool.capability_version = ?
                                    """,
                                    BigDecimal.class,
                                    TENANT_A_ID,
                                    APP_ID,
                                    runId,
                                    unit.name(),
                                    AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE,
                                    NATIVE_TOOL_VERSION))
                    .isEqualByComparingTo(BigDecimal.ONE);
        }
    }

    private static void assertRunAndApprovalAreIsolated(
            ConfigurableApplicationContext context, Long runId, Long approvalId) {
        AgentRuntimeQueryService runtimeQuery = context.getBean(AgentRuntimeQueryService.class);
        AgentApprovalQueryService approvalQuery = context.getBean(AgentApprovalQueryService.class);

        assertThatThrownBy(() -> runtimeQuery.getRun(otherTenantContext(), runId))
                .isInstanceOf(AgentMetadataNotFoundException.class);
        assertThatThrownBy(() -> runtimeQuery.getRun(otherAppContext(), runId))
                .isInstanceOf(AgentMetadataNotFoundException.class);
        assertThatThrownBy(() -> approvalQuery.get(otherTenantContext(), approvalId))
                .isInstanceOf(AgentMetadataNotFoundException.class);
        assertThatThrownBy(() -> approvalQuery.get(otherAppContext(), approvalId))
                .isInstanceOf(AgentMetadataNotFoundException.class);
    }

    private static void cleanAcceptanceFacts(JdbcTemplate jdbc) {
        for (String table :
                List.of(
                        "agent_run_result",
                        "agent_scope_source_dependency",
                        "agent_scope_session_state",
                        "agent_scope_workspace_entry",
                        "agent_scope_session")) {
            jdbc.update(
                    "delete from "
                            + table
                            + " where tenant_id in (?, ?) and source_app_id in (?, ?)",
                    TENANT_A_ID,
                    TENANT_B_ID,
                    APP_ID,
                    OTHER_APP_ID);
        }

        jdbc.update(
                "delete from agent_usage_ledger where tenant_id in (?, ?) and source_app_id in (?,"
                        + " ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from agent_budget_reservation where tenant_id in (?, ?) and source_app_id"
                        + " in (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from agent_approval_decision where tenant_id in (?, ?) and source_app_id in"
                        + " (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from agent_run_event where tenant_id in (?, ?) and source_app_id in (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                """
                update agent_run
                set final_message_id = null
                where tenant_id in (?, ?) and source_app_id in (?, ?)
                """,
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "update agent_tool_call set approval_id = null where tenant_id in (?, ?) and"
                        + " source_app_id in (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "update agent_message set run_id = null where tenant_id in (?, ?) and source_app_id"
                        + " in (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from agent_approval where tenant_id in (?, ?) and source_app_id in (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from agent_tool_call where tenant_id in (?, ?) and source_app_id in (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from agent_run_step where tenant_id in (?, ?) and source_app_id in (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from agent_run where tenant_id in (?, ?) and source_app_id in (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from agent_message where tenant_id in (?, ?) and source_app_id in (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from agent_thread where tenant_id in (?, ?) and source_app_id in (?, ?)",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from async_job where tenant_id in (?, ?) and source_app_id in (?, ?) and"
                        + " job_type = 'agent_run'",
                TENANT_A_ID,
                TENANT_B_ID,
                APP_ID,
                OTHER_APP_ID);
        jdbc.update(
                "delete from agent_alias where app_id in (?, ?) and tenant_id in (?, ?)",
                APP_ID,
                OTHER_APP_ID,
                TENANT_A_ID,
                TENANT_B_ID);
        jdbc.update(
                "delete from agent_release_skill where app_id in (?, ?) and tenant_id in (?, ?)",
                APP_ID,
                OTHER_APP_ID,
                TENANT_A_ID,
                TENANT_B_ID);
        jdbc.update(
                "delete from agent_release_capability where app_id in (?, ?) and tenant_id in (?,"
                        + " ?)",
                APP_ID,
                OTHER_APP_ID,
                TENANT_A_ID,
                TENANT_B_ID);
        jdbc.update(
                "delete from agent_policy where app_id in (?, ?) and tenant_id in (?, ?)",
                APP_ID,
                OTHER_APP_ID,
                TENANT_A_ID,
                TENANT_B_ID);
        jdbc.update(
                "delete from agent_release where app_id in (?, ?) and tenant_id in (?, ?)",
                APP_ID,
                OTHER_APP_ID,
                TENANT_A_ID,
                TENANT_B_ID);
        jdbc.update(
                "delete from agent_definition where app_id in (?, ?) and tenant_id in (?, ?)",
                APP_ID,
                OTHER_APP_ID,
                TENANT_A_ID,
                TENANT_B_ID);
        jdbc.update("delete from todo_item where tenant_id in (?, ?)", TENANT_A_ID, TENANT_B_ID);
    }

    private static void seedAcceptanceTenants(JdbcTemplate jdbc) {
        jdbc.update("""
                insert into sys_app(id,app_code,app_name,app_type,status,created_at,updated_at)
                values (?, 'acceptance-app-two', 'Acceptance App Two', 'BUSINESS', 'ACTIVE', now(), now())
                on conflict(id) do nothing
                """, OTHER_APP_ID);
        seedTenant(jdbc, TENANT_A_ID, "agent-phase-one-a", "Agent Phase One A");
        seedTenant(jdbc, TENANT_B_ID, "agent-phase-one-b", "Agent Phase One B");
        seedTenantApp(jdbc, 990711L, TENANT_A_ID, APP_ID);
        seedTenantApp(jdbc, 990712L, TENANT_A_ID, OTHER_APP_ID);
        seedTenantApp(jdbc, 990713L, TENANT_B_ID, APP_ID);
        seedTenantApp(jdbc, 990714L, TENANT_B_ID, OTHER_APP_ID);
    }

    private static void seedTenant(JdbcTemplate jdbc, Long tenantId, String code, String name) {
        jdbc.update(
                """
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode,
                    created_at, updated_at
                ) values (
                    ?, ?, ?, 'ORGANIZATION', 'ACTIVE', 'SHARED_SCHEMA', ?, ?
                ) on conflict (id) do update
                set tenant_code = excluded.tenant_code,
                    tenant_name = excluded.tenant_name,
                    status = 'ACTIVE',
                    updated_at = excluded.updated_at
                """,
                tenantId,
                code,
                name,
                ts(NOW),
                ts(NOW));
    }

    private static void seedTenantApp(JdbcTemplate jdbc, Long id, Long tenantId, Long appId) {
        jdbc.update(
                """
                insert into sys_tenant_app (
                    id, tenant_id, app_id, status, config_payload, enabled_at,
                    disabled_at, created_at, updated_at, version_no
                ) values (
                    ?, ?, ?, 'ACTIVE', '{}'::jsonb, ?, null, ?, ?, 0
                ) on conflict (tenant_id, app_id) do update
                set status = 'ACTIVE',
                    disabled_at = null,
                    updated_at = excluded.updated_at,
                    version_no = sys_tenant_app.version_no + 1
                """,
                id,
                tenantId,
                appId,
                ts(NOW),
                ts(NOW),
                ts(NOW));
    }

    private static void seedVisibleTodo(JdbcTemplate jdbc) {
        jdbc.update(
                """
insert into todo_item (
    id, tenant_id, source_app_id, title, summary, status, priority, assignee_type,
    assignee_id, assignee_code, biz_type, biz_id, source_event_type,
    source_event_id, rule_code, idempotency_key, read_at, opened_at,
    closed_at, closed_by_type, closed_by_id, close_reason, action_payload,
    created_at, updated_at, version_no
) values (
    ?, ?, ?, 'Existing client todo', 'Existing visible todo', 'OPEN', 'NORMAL', 'USER',
    ?, null, 'ACCEPTANCE', 'existing-1', 'AcceptanceSeeded',
    'seed-visible-todo', 'acceptance_seed', 'acceptance:visible-todo',
    null, ?, null, null, null, null, '{}'::jsonb, ?, ?, 0
) on conflict (tenant_id, source_app_id, idempotency_key) do update
set title = excluded.title,
    status = 'OPEN',
    assignee_type = 'USER',
    assignee_id = excluded.assignee_id,
    updated_at = excluded.updated_at
""",
                VISIBLE_TODO_ID,
                TENANT_A_ID,
                APP_ID,
                REQUESTER_ID,
                ts(NOW),
                ts(NOW),
                ts(NOW));
    }

    private static void publishCurrentLocalTools(ConfigurableApplicationContext context) {
        var authentication = context.getBean(io.saasforge.iam.application.IamAuthenticationService.class);
        var administrator = authentication.createSecurityContext(1L, 1L,
                new AppContext(APP_ID, "platform", "Platform Console", 1L));
        var issued = context.getBean(io.saasforge.authsession.application.RefreshSessionService.class)
                .create(new io.saasforge.authsession.application.CreateRefreshSessionCommand(administrator,
                        io.saasforge.authsession.domain.RefreshClientType.ADMIN_WEB, "platform-admin-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        administrator = issued.context().withSessionId(issued.sessionId());
        var publications = context.getBean(io.saasforge.agent.application.capability.AgentCapabilityPublicationService.class);
        var mapper = context.getBean(tools.jackson.databind.ObjectMapper.class);
        for (var handler : List.of(context.getBean(AgentOpenTodoListToolHandler.class),
                context.getBean(AgentCreateFollowUpTodoToolHandler.class))) {
            var provider = (io.saasforge.agent.port.runtime.LocalTrustedCapabilityBindingProvider) handler;
            var declared = provider.definition();
            var spec = io.saasforge.app.testsupport.AgentTodoToolFixtures.specification(declared);
            var staged = publications.stage(administrator,
                    new io.saasforge.agent.application.capability.AgentCapabilityPublicationService.StageCommand(
                            io.saasforge.metadata.MetadataScope.APP,
                            declared.capabilityCode(), "Controlled local tool", NATIVE_TOOL_VERSION, mapper.valueToTree(spec)));
            var published = publications.publish(administrator,
                    io.saasforge.metadata.MetadataScope.APP,
                    staged.id(), staged.versionNo());
            assertThat(provider.supports(published)).isTrue();
        }
    }

    private static SecurityContext requesterContext() {
        return securityContext(
                TENANT_A_ID,
                "agent-phase-one-a",
                "Agent Phase One A",
                APP_ID,
                "platform",
                "Platform Console",
                REQUESTER_ID,
                "Requester",
                REQUESTER_SESSION_ID,
                false,
                PhaseOneRuntimeState.requesterPermissions(),
                "trace-phase-one-requester");
    }

    private static SecurityContext approverContext() {
        return securityContext(
                TENANT_A_ID,
                "agent-phase-one-a",
                "Agent Phase One A",
                APP_ID,
                "platform",
                "Platform Console",
                APPROVER_ID,
                "Approver",
                APPROVER_SESSION_ID,
                false,
                Set.of(
                        "agent:run:read",
                        "agent:approval:read",
                        "agent:approval:decide",
                        "agent:tool-todo:read-open",
                        "agent:tool-todo:create-follow-up"),
                "trace-phase-one-approver");
    }

    private static SecurityContext otherTenantContext() {
        return securityContext(
                TENANT_B_ID,
                "agent-phase-one-b",
                "Agent Phase One B",
                APP_ID,
                "platform",
                "Platform Console",
                REQUESTER_ID,
                "Requester",
                REQUESTER_SESSION_ID,
                false,
                PhaseOneRuntimeState.requesterPermissions(),
                "trace-phase-one-tenant-b");
    }

    private static SecurityContext otherAppContext() {
        return securityContext(
                TENANT_A_ID,
                "agent-phase-one-a",
                "Agent Phase One A",
                OTHER_APP_ID,
                "app-b",
                "Secondary App",
                REQUESTER_ID,
                "Requester",
                REQUESTER_SESSION_ID,
                false,
                PhaseOneRuntimeState.requesterPermissions(),
                "trace-phase-one-app-b");
    }

    private static SecurityContext securityContext(
            Long tenantId,
            String tenantCode,
            String tenantName,
            Long appId,
            String appCode,
            String appName,
            Long principalId,
            String displayName,
            Long sessionId,
            boolean superAdmin,
            Set<String> permissions,
            String traceId) {
        Set<String> roleCodes =
                superAdmin ? Set.of(SecurityRoles.SUPER_ADMIN) : Set.of("AGENT_TESTER");
        return new SecurityContext(
                new TenantContext(tenantId, tenantCode, "ORGANIZATION", tenantName, 1L),
                new AppContext(appId, appCode, appName, 1L),
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, displayName, "INTERNAL"),
                roleCodes,
                permissions,
                List.of(
                        new SecurityDataScope("agent", DataScopeType.ALL, null),
                        new SecurityDataScope("agent:run", DataScopeType.ALL, null)),
                990911L,
                Set.of(990911L),
                Set.of(990921L),
                traceId,
                AuthenticationMethod.BEARER,
                sessionId);
    }

    private static JsonNode outputSchema() {
        return json(
                """
                {
                  "type": "object",
                  "additionalProperties": false,
                  "required": ["answer"],
                  "properties": {
                    "answer": {
                      "type": "string"
                    }
                  }
                }
                """);
    }

    private static JsonNode json(String value) {
        try {
            return OBJECT_MAPPER.readTree(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException(ex);
        }
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AgentRuntimePhaseOneAcceptanceConfiguration {
        @Bean org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy managedProviderAdoption() {
            return flyway -> io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture.migrate(flyway, Map.of(
                    "AI_ENABLED", "true", "AI_PROVIDER", "phase-one-provider",
                    "AI_OPENAI_COMPATIBLE_BASE_URL", nativeEndpoint, "AI_OPENAI_COMPATIBLE_API_KEY", "fixture-key"));
        }

        @Bean("managedProviderHttpClient") java.net.http.HttpClient managedProviderHttpClient() {
            return java.net.http.HttpClient.newBuilder().sslContext(nativeTls.sslContext())
                    .followRedirects(java.net.http.HttpClient.Redirect.NEVER).build();
        }

        @Bean
        @Primary
        Clock agentRuntimePhaseOneAcceptanceClock() {
            return Clock.systemUTC();
        }

        @Bean("agentIdSupplier")
        Supplier<Long> agentIdSupplier() {
            return PhaseOneRuntimeState::nextId;
        }

        @Bean("asyncJobTrigger")
        @Primary
        AsyncJobTrigger asyncJobTrigger() {
            return new AsyncJobTrigger() {
                @Override public boolean supports(io.saasforge.asynctask.core.AsyncJobTriggerMode mode) {
                    return mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD
                            || mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED
                            || mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.MANUAL;
                }
                @Override public void trigger(io.saasforge.asynctask.core.AsyncJob job) {
                    // The acceptance fixture explicitly advances the selected workers.
                }
            };
        }

        @Bean
        @Primary
        AgentPayloadCodec agentPayloadCodec() {
            return new PhaseOnePayloadPayloadCodec();
        }

        @Bean
        AgentCurrentSecurityContextResolver agentCurrentSecurityContextResolver(
                RefreshSessionService sessions, IamAppRepository apps, IamAuthenticationService authentication,
                SqlSessionTemplate sqlSessions) {
            var administrator = new SysUserBearerAgentCurrentSecurityContextResolver(
                    sessions, apps, authentication, sqlSessions);
            return snapshot -> {
                if (snapshot.principalId().equals(1L)) {
                    return administrator.resolve(snapshot);
                }
                assertThat(snapshot.sourceAppId()).isEqualTo(APP_ID);
                assertThat(snapshot.tenantId()).isEqualTo(TENANT_A_ID);
                assertThat(snapshot.principalType()).isEqualTo(PrincipalType.SYS_USER);
                assertThat(snapshot.principalId()).isEqualTo(REQUESTER_ID);
                assertThat(snapshot.authenticationMethod()).isEqualTo(AuthenticationMethod.BEARER);
                assertThat(snapshot.sessionId()).isEqualTo(REQUESTER_SESSION_ID);
                return requesterContext();
            };
        }

        @Bean
        AiInvocationRetentionPolicy aiInvocationRetentionPolicy() {
            return new AiInvocationRetentionPolicy(Duration.ofHours(1));
        }

        @Bean
        AiModelProvider phaseOneModelProvider() {
            return new AiModelProvider() {
                @Override
                public String providerCode() {
                    return "phase-one-provider";
                }

                @Override
                public Set<AiProviderCapability> capabilities() {
                    return Set.of(
                            AiProviderCapability.MULTI_MESSAGE,
                            AiProviderCapability.STRUCTURED_OUTPUT);
                }

                @Override
                public AiModelResponse generate(AiModelRequest request) {
                    throw new AssertionError(
                            "native AgentScope must call the HTTP boundary directly");
                }
            };
        }

        @Bean
        AiModelProfileRegistry aiModelProfileRegistry(AiModelProvider phaseOneModelProvider) {
            AiModelProfile profile = modelProfile();
            return new AiModelProfileRegistry() {
                @Override
                public AiModelProfile resolve(Long appId, String code) {
                    assertThat(code).isEqualTo(MODEL_PROFILE_CODE);
                    return profile;
                }

                @Override
                public List<AiModelProfile> listAvailable(Long appId) {
                    return List.of(profile);
                }
            };
        }

        @Bean
        AiModelProfileCapabilityResolver aiModelProfileCapabilityResolver(
                AiModelProvider phaseOneModelProvider) {
            return (appId, code) -> {
                assertThat(code).isEqualTo(MODEL_PROFILE_CODE);
                AiModelProfile profile = modelProfile();
                return new AiResolvedModelProfile(
                        profile,
                        phaseOneModelProvider,
                        Set.of(
                                AiProviderCapability.MULTI_MESSAGE,
                                AiProviderCapability.STRUCTURED_OUTPUT));
            };
        }

        private static AiModelProfile modelProfile() {
            return new AiModelProfile(
                    MODEL_PROFILE_CODE,
                    "phase-one-provider",
                    "phase-one-test-model",
                    32_768,
                    2_048);
        }
    }

    private static final class PhaseOnePayloadPayloadCodec implements AgentPayloadCodec {

        @Override
        public AgentStoredPayload encode(
                AgentPayloadContext context, JsonNode plaintext) {
            String digest = fingerprint(context, plaintext).digest();
            PhaseOneRuntimeState.storePayload(digest, plaintext);
            return new AgentStoredPayload("{}", digest);
        }

        @Override
        public AgentPayloadDigest fingerprint(
                AgentPayloadContext context, JsonNode plaintext) {
            ObjectNode node = OBJECT_MAPPER.createObjectNode();
                        node.set("payload", plaintext);
            return new AgentPayloadDigest(AgentCanonicalJson.sha256Hex(node));
        }

        @Override
        public JsonNode decode(
                AgentPayloadContext context, AgentStoredPayload storedPayload) {
            return PhaseOneRuntimeState.revealPayload(storedPayload.digest());
        }
    }

    private static final class PhaseOneRuntimeState {

        private static final AtomicLong IDS = new AtomicLong(5_000_000_000_000L);
        private static final AtomicInteger MODEL_CALLS = new AtomicInteger();
        private static final AtomicBoolean REQUESTER_CAN_CREATE_FOLLOW_UP = new AtomicBoolean(true);
        private static final Map<String, JsonNode> PLAINTEXT_BY_DIGEST = new ConcurrentHashMap<>();

        private static void reset() {
            IDS.set(5_000_000_000_000L);
            MODEL_CALLS.set(0);
            REQUESTER_CAN_CREATE_FOLLOW_UP.set(true);
            PLAINTEXT_BY_DIGEST.clear();
        }

        private static long nextId() {
            return IDS.incrementAndGet();
        }

        private static void setRequesterCanCreateFollowUp(boolean allowed) {
            REQUESTER_CAN_CREATE_FOLLOW_UP.set(allowed);
        }

        private static Set<String> requesterPermissions() {
            if (REQUESTER_CAN_CREATE_FOLLOW_UP.get()) {
                return Set.of(
                        "agent:run:read",
                        "agent:approval:read",
                        "agent:approval:decide",
                        "agent:tool-todo:read-open",
                        "agent:tool-todo:create-follow-up");
            }
            return Set.of(
                    "agent:run:read",
                    "agent:approval:read",
                    "agent:approval:decide",
                    "agent:tool-todo:read-open");
        }

        private static String mutationToolName;

        private static JsonNode nativeResponse(JsonNode request) throws java.io.IOException {
            int call = MODEL_CALLS.incrementAndGet();
            var response =
                    OBJECT_MAPPER
                            .createObjectNode()
                            .put("id", "phase-one-" + call)
                            .put("model", "phase-one-test-model");
            var choice = response.putArray("choices").addObject().put("index", 0);
            var message = choice.putObject("message").put("role", "assistant");
            if (call == 1 || call == 3 || call == 5) {
                String code =
                        call == 1
                                ? AgentOpenTodoListToolHandler.CAPABILITY_CODE
                                : AgentCreateFollowUpTodoToolHandler.CAPABILITY_CODE;
                String name = null;
                for (var tool : request.path("tools"))
                    if (tool.path("function")
                            .path("description")
                            .asText()
                            .equals("Agent capability " + code))
                        name = tool.path("function").path("name").asText();
                if (call == 5) {
                    assertThat(name).isNull();
                    name = mutationToolName;
                } else assertThat(name).isNotBlank();
                if (call == 3) mutationToolName = name;
                var arguments =
                        call == 1
                                ? OBJECT_MAPPER.createObjectNode().put("limit", 10)
                                : OBJECT_MAPPER
                                        .createObjectNode()
                                        .put("title", "Call client")
                                        .put("summary", "Confirm signing documents")
                                        .put("bizId", "customer-42");
                message.putArray("tool_calls")
                        .addObject()
                        .put("id", "phase-one-tool-" + call)
                        .put("type", "function")
                        .putObject("function")
                        .put("name", name)
                        .put("arguments", OBJECT_MAPPER.writeValueAsString(arguments));
                choice.put("finish_reason", "tool_calls");
                response.putObject("usage").put("prompt_tokens", 12).put("completion_tokens", 4);
            } else {
                assertThat(call).isIn(2, 4);
                message.put(
                        "content",
                        OBJECT_MAPPER.writeValueAsString(
                                java.util.Map.of(
                                        "output",
                                        java.util.Map.of(
                                                "answer",
                                                call == 2
                                                        ? "listed open todos"
                                                        : "follow-up todo created"))));
                choice.put("finish_reason", "stop");
                response.putObject("usage").put("prompt_tokens", 10).put("completion_tokens", 3);
            }
            return response;
        }

        private static int modelCalls() {
            return MODEL_CALLS.get();
        }

        private static void storePayload(String digest, JsonNode plaintext) {
            PLAINTEXT_BY_DIGEST.put(digest, plaintext.deepCopy());
        }

        private static JsonNode revealPayload(String digest) {
            JsonNode plaintext = PLAINTEXT_BY_DIGEST.get(digest);
            if (plaintext == null) {
                throw new AssertionError("stored payload is missing from phase-one test store");
            }
            return plaintext.deepCopy();
        }
    }
}
