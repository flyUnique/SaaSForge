package io.saasforge.app.agent.mcp;

import io.saasforge.agent.application.security.AgentManagementAccess;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.agent.application.mcp.AgentMcpCommands;
import io.saasforge.agent.application.mcp.AgentMcpConnectionService;
import io.saasforge.agent.application.mcp.AgentMcpDiscoveryService;
import io.saasforge.agent.application.mcp.AgentMcpStageToolCommand;
import io.saasforge.agent.application.mcp.AgentMcpSkillContextService;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.skill.AgentSkillExternalReference;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.app.testsupport.AgentReleaseFixtures;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.agent.application.mcp.AgentMcpToolPublicationService;
import io.saasforge.agent.application.runtime.McpCapabilityExecutor;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.app.agent.workflow.AgentWorkflowToolNodeExecutorResolver;
import io.saasforge.app.agent.workflow.DefaultAgentWorkflowToolCapabilityDispatcher;
import io.saasforge.app.agent.workflow.WorkflowMcpExecutionProof;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthority;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionContext;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.template.WorkflowTemplateAudit;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutor;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.application.directory.AgentDirectoryService;
import io.saasforge.agent.core.directory.AgentDirectories;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpExecution;
import io.saasforge.agent.port.mcp.AgentMcpPromptGetCommand;
import io.saasforge.agent.port.mcp.AgentMcpResourceReadCommand;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.mcp.AgentMcpCredentialCutover;
import io.saasforge.app.credential.mcp.AgentMcpCredentialSlots;
import io.saasforge.app.credential.mcp.ManagedAgentMcpCredentials;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.error.ApplicationException;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.bootstrap.admin.enabled=true", "saasforge.bootstrap.admin.execution-id=managed-agent-mcp-fixture",
                "saasforge.agent.platform-hard-policy.execution-enabled=true"})
class ManagedAgentMcpApplicationPostgresTest {
    private static final String SKILL_RESOURCE_URI = "urn:fixture:guide";
    private static final String SAFE_ATTACHMENT = Base64.getEncoder().encodeToString(
            "fixture attachment".getBytes(StandardCharsets.UTF_8));
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired JdbcTemplate jdbc;
    @Autowired CredentialAdoptionReadiness readiness;
    @Autowired IamAuthenticationService authentication;
    @Autowired RefreshSessionService sessions;
    @Autowired AppContextResolver apps;
    @Autowired CredentialManagementService credentialService;
    @MockitoSpyBean CredentialCipherPort cipher;
    @Autowired ManagedAgentMcpCredentials credentials;
    @Autowired AgentMcpConnectionService management;
    @Autowired AgentDirectoryService directories;
    @Autowired AgentManagementAccess managementAccess;
    @Autowired AgentMcpConnectionRepository connections;
    @Autowired AgentMcpCredentialSlots slots;
    @Autowired AgentMcpClient appClient;
    @Autowired ObjectMapper json;
    @Autowired Clock clock;
    @Autowired AgentCapabilityRepository capabilities;
    @Autowired AgentPublicationSelectionPort selections;
    @Autowired WorkflowRunExecutionAuthorityRepository workflowAuthorities;
    @Autowired WorkflowInstanceRepository instances;
    @Autowired WorkflowGraphRunRepository graph;
    @Autowired WorkflowTemplateRepository templates;
    @Autowired AgentCurrentSecurityContextResolver identities;
    @Autowired AgentDefinitionRepository definitions;
    @Autowired AgentReleaseRepository releases;
    @Autowired AgentRunRepository runs;
    @Autowired AsyncJobRepository jobs;
    @Autowired AgentSessionLeaseRepository leases;
    @Autowired AgentRunStepRepository steps;
    @Autowired AgentToolCallRepository calls;
    @Autowired AgentPayloadCodec payloads;
    @Autowired AgentSessionSourcePolicy sources;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> "Synthetic-" + java.util.UUID.randomUUID());
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @Test
    void revocationWhileWaitingForDirectoryLockDeniesWriteReplayAndReceipt() throws Exception {
        String client = "lock-revocation";
        var context = authentication.createSecurityContext(1L, 1L, apps.requireAppContext(1L));
        var issued = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB, client,
                SessionAuthenticationOrigin.nativeAuthentication()));
        var user = context.withSessionId(issued.sessionId());
        try (var wire = new ControlledMcp()) {
            var target = management.create(user, create("directory-revoke", wire, List.of())).connectionId();
            var kind = AgentDirectories.Kind.MCP;
            var scope = MetadataScope.TENANT;
            var command = new AgentDirectories.Command(scope, connection(user, target).versionNo(),
                    "pause", "pause-" + target);
            var paused = directories.apply(user, kind, target, AgentDirectories.Action.DISABLE, command);
            var enable = new AgentDirectories.Command(scope, paused.versionNo(), "resume", "resume-" + target);
            var waiting = new TransactionTemplate(transactions).execute(status -> {
                jdbc.queryForObject("select id from agent_mcp_connection where id=? for update", Long.class, target);
                var request = CompletableFuture.supplyAsync(() ->
                        directories.apply(user, kind, target, AgentDirectories.Action.ENABLE, enable));
                var blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
                await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject("""
                        select exists (select 1 from pg_stat_activity where datname=current_database()
                            and ?=any(pg_blocking_pids(pid)))
                        """, Boolean.class, blocker));
                sessions.revokeByRefreshToken(issued.refreshToken(), RefreshClientType.ADMIN_WEB, client, "LOGOUT");
                return request;
            });
            assertThatThrownBy(() -> waiting.get(10, TimeUnit.SECONDS))
                    .cause().extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThatThrownBy(() -> directories.apply(user, kind, target, AgentDirectories.Action.DISABLE, command))
                    .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThatThrownBy(() -> directories.operation(user, kind, scope, command.idempotencyKey()))
                    .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThat(connection(user, target).status()).isEqualTo(AgentMcpConnectionStatus.DISABLED);
            assertThat(jdbc.queryForObject("select count(*) from agent_directory_action where resource_id=?",
                    Integer.class, target)).isEqualTo(1);
        }
    }

    @Test
    void sendsBothManagedHeadersOverPinnedHttpsAndStopsTheOldSessionAfterRotationOrRevocation() throws Exception {
        assertThat(appClient).isInstanceOf(StreamableHttpAgentMcpClient.class);
        assertThat(readiness.status(AgentMcpCredentialCutover.BATCH, AgentMcpCredentialCutover.STAGE, false))
                .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
        var user = session(1L, 1L, "platform-admin-web");
        try (var wire = new ControlledMcp()) {
            var local = wire.client();
            var bearer = credentialService.create(user, new CreateCredentialCommand(owner(user), "mcp-bearer",
                    "Bearer", new CredentialMaterial.BearerToken("controlled-v1", null), null));
            var apiKey = credentialService.create(user, new CreateCredentialCommand(owner(user), "mcp-api-key",
                    "API key", new CredentialMaterial.ApiKey("controlled-key"), null));
            var view = management.create(user, create("managed", wire, List.of(
                    new AgentMcpAuthentication.Selection("Authorization", AgentMcpAuthentication.Scheme.BEARER, bearer.id()),
                    new AgentMcpAuthentication.Selection("X-API-KEY", AgentMcpAuthentication.Scheme.API_KEY, apiKey.id()))));
            assertThat(view.credentialBindings()).extracting(AgentMcpAuthentication.View::header)
                    .containsExactly("authorization", "x-api-key");
            assertThat(json.writeValueAsString(view)).doesNotContain("controlled-v1", "controlled-key", "secret://");
            var stored = connection(user, view.connectionId());
            var originalBindings = slots.find(stored);
            directories.apply(user, AgentDirectories.Kind.MCP, stored.id(), AgentDirectories.Action.DISABLE,
                    new AgentDirectories.Command(MetadataScope.TENANT, stored.versionNo(), "pause discovery", "pause-" + stored.id()));
            var disabled = connection(user, stored.id());
            var renamed = management.update(user, edit(disabled, "Renamed"));
            assertThat(renamed.status()).isEqualTo(AgentMcpConnectionStatus.DISABLED);
            directories.apply(user, AgentDirectories.Kind.MCP, stored.id(), AgentDirectories.Action.ENABLE,
                    new AgentDirectories.Command(MetadataScope.TENANT, renamed.versionNo(), "resume discovery", "resume-" + stored.id()));
            var current = connection(user, view.connectionId());
            assertThat(current.securityRevision()).isEqualTo(stored.securityRevision());
            assertThat(slots.find(current)).isEqualTo(originalBindings);
            var discovery = wire.discover(local, current, user);
            assertThat(discovery.discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
            assertThat(management.get(user, current.id()).discoveryCurrent()).isTrue();
            assertThat(wire.requests).extracting(Wire::method)
                    .containsExactly("initialize", "notifications/initialized", "tools/list", "DELETE");
            assertThat(wire.requests).allSatisfy(request -> {
                assertThat(request.authorization()).isEqualTo("Bearer controlled-v1");
                assertThat(request.apiKey()).isEqualTo("controlled-key");
            });

            wire.requests.clear();
            var rotated = new AtomicReference<io.saasforge.credential.core.model.CredentialRecord>();
            wire.afterInitialize.set(() -> rotated.set(credentialService.rotate(user, new RotateCredentialCommand(owner(user),
                    bearer.id(), bearer.versionNo(), new CredentialMaterial.BearerToken("controlled-v2", null), null))));
            var interrupted = local.discover(current, Duration.ofSeconds(10), new AgentMcpExecution.Discovery(user));
            assertThat(interrupted.failureCode()).isEqualTo("MCP_CREDENTIAL_AUTHORITY_DENIED");
            assertThat(wire.requests).extracting(Wire::method).containsExactly("initialize");
            assertThat(wire.requests.getFirst().authorization()).isEqualTo("Bearer controlled-v1");
            assertThat(management.get(user, current.id()).discoveryCurrent()).isFalse();

            wire.requests.clear();
            assertThat(wire.discover(local, current, user).discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
            assertThat(wire.requests).allSatisfy(request -> assertThat(request.authorization()).isEqualTo("Bearer controlled-v2"));
            assertThat(management.get(user, current.id()).discoveryCurrent()).isTrue();
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_use_log where consumer_type='AGENT_MCP_CONNECTION' and admission_phase='DISPATCH_ADMITTED'
                    """, Long.class)).isGreaterThanOrEqualTo(16L);

            wire.requests.clear();
            credentialService.changeStatus(user, owner(user), bearer.id(), rotated.get().versionNo(), CredentialStatus.REVOKED);
            assertThat(local.unavailableReason(current)).isEqualTo("MCP_CREDENTIAL_UNAVAILABLE");
            assertThat(local.discover(current, Duration.ofSeconds(10), new AgentMcpExecution.Discovery(user)).failureCode())
                    .isEqualTo("MCP_CREDENTIAL_UNAVAILABLE");
            assertThat(wire.requests).isEmpty();
        }
    }

    @Test
    void exactOwnerHeaderEndpointAndProofAreRequiredAndNoAuthRemainsUsable() throws Exception {
        var first = session(1L, 1L, "platform-admin-web");
        seedSecondScope(first.actor().actorId());
        var second = session(804L, 805L, "mcp-fixture-admin");
        try (var wire = new ControlledMcp()) {
            var local = wire.client();
            var firstKey = credentialService.create(first, new CreateCredentialCommand(owner(first), "shared-code", "First",
                    new CredentialMaterial.ApiKey("first-controlled-key"), null));
            var secondKey = credentialService.create(second, new CreateCredentialCommand(owner(second), "shared-code", "Second",
                    new CredentialMaterial.ApiKey("second-controlled-key"), null));
            assertThatThrownBy(() -> management.create(second, create("cross-scope", wire, List.of(
                    new AgentMcpAuthentication.Selection("X-API-Key", AgentMcpAuthentication.Scheme.API_KEY, firstKey.id())))))
                    .isInstanceOf(ApplicationException.class);
            assertThat(connections.findByCode(metadata(second), "cross-scope")).isEmpty();

            var firstConnection = connection(first, management.create(first, create("same-mcp", wire,
                    List.of(new AgentMcpAuthentication.Selection("X-API-Key", AgentMcpAuthentication.Scheme.API_KEY, firstKey.id())))).connectionId());
            var secondConnection = connection(second, management.create(second, create("same-mcp", wire,
                    List.of(new AgentMcpAuthentication.Selection("X-API-Key", AgentMcpAuthentication.Scheme.API_KEY, secondKey.id())))).connectionId());
            assertThat(local.discover(firstConnection, Duration.ofSeconds(10), new AgentMcpExecution.Discovery(second)).failureCode())
                    .isEqualTo("MCP_CREDENTIAL_AUTHORITY_DENIED");
            assertThat(local.discover(firstConnection, Duration.ofSeconds(10)).failureCode())
                    .isEqualTo("MCP_CREDENTIAL_AUTHORITY_DENIED");
            assertThat(wire.requests).isEmpty();

            var moved = firstConnection.updateConfig(firstConnection.name(), firstConnection.description(), firstConnection.transport(),
                    wire.endpoint + "/different", firstConnection.egressPolicy(), firstConnection.status(), first.actor().actorType(),
                    first.actor().actorId(), clock.instant());
            assertThat(local.unavailableReason(moved)).isEqualTo("MCP_CREDENTIAL_UNAVAILABLE");
            var slot = slots.find(firstConnection).getFirst();
            jdbc.update("update agent_mcp_auth_binding set header_name='x-other' where binding_id=?", slot.bindingId());
            try {
                assertThat(local.unavailableReason(firstConnection)).isEqualTo("MCP_CREDENTIAL_UNAVAILABLE");
                assertThat(wire.requests).isEmpty();
            } finally {
                jdbc.update("update agent_mcp_auth_binding set header_name='x-api-key' where binding_id=?", slot.bindingId());
            }

            assertThat(wire.discover(local, firstConnection, first).discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
            assertThat(wire.requests).allSatisfy(request -> assertThat(request.apiKey()).isEqualTo("first-controlled-key"));
            wire.requests.clear();
            assertThat(wire.discover(local, secondConnection, second).discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
            assertThat(wire.requests).allSatisfy(request -> assertThat(request.apiKey()).isEqualTo("second-controlled-key"));

            wire.requests.clear();
            var unauthenticated = connection(first, management.create(first, create("without-auth", wire, List.of())).connectionId());
            assertThat(wire.discover(local, unauthenticated, first).discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
            assertThat(local.discover(unauthenticated, Duration.ofSeconds(10)).failureCode()).isNull();
            assertThat(wire.requests).allSatisfy(request -> {
                assertThat(request.authorization()).isNull();
                assertThat(request.apiKey()).isNull();
            });
            wire.requests.clear();
            assertThat(local.discover(unauthenticated, Duration.ofSeconds(10), new AgentMcpExecution.Discovery(second)).failureCode())
                    .isEqualTo("MCP_CREDENTIAL_AUTHORITY_DENIED");
            assertThat(wire.requests).isEmpty();
        }
    }

    @Test
    void managedDiscoveryMasksDecodedAuthEchoAndRefusesEchoedSessionId() throws Exception {
        var user = session(1L, 1L, "platform-admin-web");
        String bearer = "controlled-echo-bearer";
        String key = "controlled-echo-quote-" + (char) 34 + (char) 92;
        try (var wire = new ControlledMcp()) {
            wire.echoCredentials = true;
            var token = credentialService.create(user, new CreateCredentialCommand(owner(user), "mcp-echo-bearer",
                    "Bearer", new CredentialMaterial.BearerToken(bearer, null), null));
            var apiKey = credentialService.create(user, new CreateCredentialCommand(owner(user), "mcp-echo-key",
                    "API key", new CredentialMaterial.ApiKey(key), null));
            var shortKey = credentialService.create(user, new CreateCredentialCommand(owner(user), "mcp-echo-short-key",
                    "Short API key", new CredentialMaterial.ApiKey("abc"), null));
            var booleanKey = credentialService.create(user, new CreateCredentialCommand(owner(user), "mcp-echo-boolean-key",
                    "Boolean API key", new CredentialMaterial.ApiKey("true"), null));
            var nullKey = credentialService.create(user, new CreateCredentialCommand(owner(user), "mcp-echo-null-key",
                    "Null API key", new CredentialMaterial.ApiKey("null"), null));
            var connection = connection(user, management.create(user, create("mcp-echo", wire, List.of(
                    new AgentMcpAuthentication.Selection("Authorization", AgentMcpAuthentication.Scheme.BEARER, token.id()),
                    new AgentMcpAuthentication.Selection("X-API-Key", AgentMcpAuthentication.Scheme.API_KEY, apiKey.id()),
                    new AgentMcpAuthentication.Selection("X-Short-Key", AgentMcpAuthentication.Scheme.API_KEY, shortKey.id()),
                    new AgentMcpAuthentication.Selection("X-Boolean-Key", AgentMcpAuthentication.Scheme.API_KEY, booleanKey.id()),
                    new AgentMcpAuthentication.Selection("X-Null-Key", AgentMcpAuthentication.Scheme.API_KEY, nullKey.id())))).connectionId());
            var client = wire.client();
            var discovery = wire.discover(client, connection, user);
            assertThat(discovery.discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
            var checks = new SoftAssertions();
            checks.assertThat(discovery.toolsPayload()).hasSize(1);
            var descriptor = discovery.toolsPayload().path(0);
            checks.assertThat(descriptor.path("description").asText()).contains("unrelated text", "credit remains")
                    .doesNotContain(key, bearer, "Bearer ", "abc");
            var opaque = descriptor.path("_meta").path("samples").path(0);
            checks.assertThat(opaque.toString()).contains("safe", "prefix", "suffix")
                    .doesNotContain("abc", "true", "null");
            checks.assertThat(json.writeValueAsString(management.get(user, connection.id())))
                    .doesNotContain("controlled-echo-bearer", "controlled-echo-quote");

            wire.requests.clear();
            wire.echoCursor = true;
            checks.assertThat(client.discover(connection, Duration.ofSeconds(10), new AgentMcpExecution.Discovery(user)).failureCode())
                    .isEqualTo("MCP_PAGINATION_INVALID");
            checks.assertThat(wire.requests).extracting(Wire::method)
                    .containsExactly("initialize", "notifications/initialized", "tools/list", "DELETE");
            wire.echoCursor = false;

            wire.requests.clear();
            wire.echoSseServerRequestId = true;
            checks.assertThat(client.discover(connection, Duration.ofSeconds(10), new AgentMcpExecution.Discovery(user)).failureCode())
                    .isEqualTo("MCP_SERVER_REQUEST_INVALID");
            checks.assertThat(wire.requests).extracting(Wire::method).containsExactly("initialize");

            wire.requests.clear();
            wire.echoSseServerRequestId = false;
            wire.echoSessionId = true;
            checks.assertThat(client.discover(connection, Duration.ofSeconds(10), new AgentMcpExecution.Discovery(user)).failureCode())
                    .isEqualTo("MCP_SESSION_INVALID");
            checks.assertThat(wire.requests).extracting(Wire::method).containsExactly("initialize");

            wire.requests.clear();
            wire.echoSseServerRequestId = true;
            checks.assertThat(client.discover(connection, Duration.ofSeconds(10), new AgentMcpExecution.Discovery(user)).failureCode())
                    .isEqualTo("MCP_SESSION_INVALID");
            checks.assertThat(wire.requests).extracting(Wire::method).containsExactly("initialize");
            checks.assertAll();
        }
    }

    @Test
    void keyNamedToolsDoesNotEraseTheProtocolCapabilityOrMemberList() throws Exception {
        var user = session(1L, 1L, "platform-admin-web");
        try (var wire = new ControlledMcp()) {
            var key = credentialService.create(user, new CreateCredentialCommand(owner(user), "mcp-echo-tools-key",
                    "Protocol name", new CredentialMaterial.ApiKey("tools"), null));
            var connection = connection(user, management.create(user, create("mcp-echo-tools", wire, List.of(
                    new AgentMcpAuthentication.Selection("X-Tools-Key", AgentMcpAuthentication.Scheme.API_KEY, key.id())))).connectionId());
            var discovery = wire.discover(wire.client(), connection, user);
            assertThat(discovery.discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
            assertThat(discovery.toolsPayload()).hasSize(1);
            assertThat(discovery.toolsPayload().get(0).path("_meta").path("opaqueName").asText())
                    .isNotBlank().doesNotContain("tools");
            assertThat(wire.requests).extracting(Wire::method)
                    .containsExactly("initialize", "notifications/initialized", "tools/list", "DELETE");

            wire.echoToolSchema = true;
            var failed = wire.discover(wire.client(), connection, user);
            assertThat(failed.failureCode()).isEqualTo("MCP_DISCOVERY_CREDENTIAL_ECHO");
            assertThat(failed.toolsPayload()).isEmpty();
        }
    }

    @Test
    void previouslyAdmittedSessionCannotUseExpiredCredential() throws Exception {
        var user = session(1L, 1L, "platform-admin-web");
        try (var wire = new ControlledMcp()) {
            var expiry = clock.instant().plusSeconds(3);
            var key = credentialService.create(user, new CreateCredentialCommand(owner(user), "expiring-mcp-key",
                    "Expiring", new CredentialMaterial.ApiKey("expiring-controlled-key"), expiry));
            var connection = connection(user, management.create(user, create("expiring-mcp", wire,
                    List.of(new AgentMcpAuthentication.Selection("X-API-Key", AgentMcpAuthentication.Scheme.API_KEY, key.id())))).connectionId());
            var session = credentials.admit(connection, new AgentMcpExecution.Discovery(user), Duration.ofSeconds(10));
            await().atMost(Duration.ofSeconds(5))
                    .until(() -> !clock.instant().isBefore(expiry));
            assertThatThrownBy(() -> session.dispatch(Duration.ofSeconds(2), (headers, timeout) -> {
                throw new AssertionError("expired credential reached wire");
            })).hasMessage("MCP_CREDENTIAL_AUTHORITY_DENIED");
            assertThat(wire.client().unavailableReason(connection)).isEqualTo("MCP_CREDENTIAL_UNAVAILABLE");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void workflowToolUsesTheExactPersistedAttemptAndDeniesChangedOrForeignProofBeforeWire(boolean authenticated) throws Exception {
        var user = session(1L, 1L, "platform-admin-web");
        try (var wire = new ControlledMcp()) {
            var client = wire.client();
            String code = authenticated ? "workflow-mcp" : "workflow-mcp-no-auth";
            String capabilityCode = authenticated ? "workflow.mcp.lookup" : "workflow.mcp.lookup.noauth";
            String idempotencyKey = code + "-lookup-fixture";
            String apiKey = authenticated ? "workflow-controlled-key" : null;
            var key = authenticated ? credentialService.create(user, new CreateCredentialCommand(owner(user), "workflow-mcp-key",
                    "Workflow", new CredentialMaterial.ApiKey(apiKey), null)) : null;
            var authentication = authenticated
                    ? List.of(new AgentMcpAuthentication.Selection("X-API-Key", AgentMcpAuthentication.Scheme.API_KEY, key.id()))
                    : List.<AgentMcpAuthentication.Selection>of();
            var connection = connection(user, management.create(user, create(code, wire, authentication)).connectionId());
            var discovery = wire.discover(client, connection, user);
            var publication = new AgentMcpToolPublicationService(connections, capabilities, () -> client,
                    new TransactionTemplate(transactions),
                    io.saasforge.common.id.MybatisPlusIdGenerator::nextId, clock, selections, managementAccess);
            var candidate = publication.stage(user, new AgentMcpStageToolCommand(connection.id(), discovery.id(), "lookup",
                    capabilityCode, "Lookup", 1, Set.of("agent:mcp:read"), AgentCapabilityRiskLevel.READ_ONLY,
                    AgentApprovalMode.NONE, AgentCapabilityIdempotencyMode.IDEMPOTENT, AgentDataClassification.INTERNAL,
                    10000, 2048, 4096));
            var tool = activateTool(user, publication, candidate);

            long templateId = authenticated ? 850L : 880L;
            long instanceId = templateId + 1;
            long nodeRunId = templateId + 2;
            long attemptId = templateId + 3;
            var now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            var deadline = now.plusSeconds(60);
            var identity = new AgentRunIdentitySnapshotFactory().snapshot(user);
            var node = new WorkflowNodeTemplate("lookup", "Lookup", WorkflowNodeType.TOOL, WorkflowOwnerType.PLATFORM,
                    "workflow.tool", 1, true, Map.of(), Map.of(),
                    Map.of("capabilityCode", tool.ref().capabilityCode(), "capabilityVersion", 1), Map.of());
            String hash = "sha256:" + "b".repeat(64);
            var template = new WorkflowTemplate(templateId, user.appId(), user.tenantId(), code, "MCP Flow",
                    WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(node), Map.of(),
                    WorkflowGraphDefinition.empty(), Map.of(), hash, null, now,
                    WorkflowTemplateAudit.created(MetadataMaintenanceActor.from(user), now));
            templates.insert(template);
            instances.save(new WorkflowInstance(user.tenantId(), user.appId(), instanceId, template.flowCode(),
                    WorkflowFlowMode.GRAPH, 1, WorkflowInstanceStatus.ACTIVE, now, null, null, now, now, 0, template.id(), hash));
            workflowAuthorities.insert(new WorkflowRunExecutionAuthority(user.tenantId(), user.appId(), instanceId, identity, now));
            Map<String, Object> arguments = Map.of("query", "fixture");
            graph.insertNodeRun(new WorkflowNodeRun(nodeRunId, user.tenantId(), instanceId, node.nodeKey(), node.nodeType(), "root",
                    0, "root", null, null, WorkflowNodeRunStatus.RUNNING, arguments, Map.of(), List.of(), Map.of(), Map.of(),
                    null, null, null, null, deadline, now, now, null, now, now, 0));
            graph.insertAttempt(new WorkflowNodeAttempt(attemptId, user.tenantId(), instanceId, nodeRunId, 1,
                    WorkflowNodeAttemptStatus.RUNNING, "TOOL", capabilityCode, "a".repeat(64),
                    idempotencyKey, null, null, 1L, deadline, now, null, Map.of(), Map.of(), Map.of(), Map.of(), now, now, 0));
            var context = new WorkflowNodeExecutionContext(user.tenantId(), instanceId, nodeRunId, node.nodeKey(), node.nodeType(),
                    arguments, node.config(), Map.of(), 1, now, attemptId, 1L, deadline);
            var dispatcher = new DefaultAgentWorkflowToolCapabilityDispatcher(capabilities,
                    List.of(new McpCapabilityExecutor(connections, client, json)), clock, AgentMetrics.noop(), AgentTracePort.noop());
            var executor = new AgentWorkflowToolNodeExecutorResolver(dispatcher, instances, workflowAuthorities,
                    identities, json, clock).resolve(node).orElseThrow();

            wire.requests.clear();
            assertThat(executor.execute(context)).isInstanceOf(WorkflowNodeExecutionResult.Succeeded.class);
            assertThat(wire.requests).extracting(Wire::method)
                    .containsExactly("initialize", "notifications/initialized", "tools/list", "tools/call", "DELETE");
            assertThat(wire.requests).allSatisfy(request -> assertThat(request.apiKey()).isEqualTo(apiKey));
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_use_log where consumer_id=? and actor_type='SYSTEM' and actor_id is null
                        and admission_phase='DISPATCH_ADMITTED' and execution_reference=?
                    """, Integer.class, connection.id(), "workflow:" + instanceId + ":attempt:" + attemptId + ":fence:1"))
                    .isEqualTo(authenticated ? 5 : 0);

            wire.requests.clear();
            if (key != null) {
                assertDispatchWaitRespectsDeadline(user, key.id(), nodeRunId, deadline, executor, context);
                assertThat(wire.requests).isEmpty();
            }

            var initial = directories.impact(user, AgentDirectories.Kind.CAPABILITY,
                    MetadataScope.TENANT, tool.capabilityId());
            wire.afterInitialize.set(() -> directories.apply(user, AgentDirectories.Kind.CAPABILITY, tool.capabilityId(),
                    AgentDirectories.Action.DISABLE, new AgentDirectories.Command(
                            MetadataScope.TENANT, initial.versionNo(), "stop between messages", "pause-" + tool.id())));
            assertThat(executor.execute(context)).isInstanceOfSatisfying(WorkflowNodeExecutionResult.TerminalFailure.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo("MCP_CREDENTIAL_AUTHORITY_DENIED"));
            assertThat(wire.requests).extracting(Wire::method).containsExactly("initialize");
            directories.apply(user, AgentDirectories.Kind.CAPABILITY, tool.capabilityId(), AgentDirectories.Action.ENABLE,
                    new AgentDirectories.Command(MetadataScope.TENANT, initial.versionNo() + 1, "resume", "resume-" + tool.id()));
            wire.requests.clear();

            var dispatch = new CapabilityDispatchCommand(user, instanceId, nodeRunId, nodeRunId, nodeRunId, instanceId,
                    tool.ref().capabilityCode(), 1, json.valueToTree(arguments), deadline, idempotencyKey);
            assertThat(dispatcher.dispatchWorkflow(dispatch, new WorkflowMcpExecutionProof(804L, context, identity)))
                    .isInstanceOf(CapabilityRejected.class);
            jdbc.update("update workflow_node_attempt set fencing_token=2 where id=?", attemptId);
            assertThat(executor.execute(context)).isInstanceOfSatisfying(WorkflowNodeExecutionResult.TerminalFailure.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo("MCP_CREDENTIAL_AUTHORITY_DENIED"));
            assertThat(wire.requests).isEmpty();
        }
    }

    @Test
    void nativeToolAndSkillUseRunningJobLeaseAndRegisteredSourceAcrossTheActualProtocol() throws Exception {
        var user = session(1L, 1L, "platform-admin-web");
        try (var wire = new ControlledMcp()) {
            wire.includeSkillMembers = true;
            var client = wire.client();
            var key = credentialService.create(user, new CreateCredentialCommand(owner(user), "native-mcp-key",
                    "Native", new CredentialMaterial.ApiKey("native-controlled-key"), null));
            var errorKey = credentialService.create(user, new CreateCredentialCommand(owner(user), "native-mcp-error",
                    "Error name", new CredentialMaterial.ApiKey("isError"), null));
            var textKey = credentialService.create(user, new CreateCredentialCommand(owner(user), "native-mcp-text",
                    "Content name", new CredentialMaterial.ApiKey("text"), null));
            var connection = connection(user, management.create(user, create("native-mcp", wire, List.of(
                    new AgentMcpAuthentication.Selection("X-API-Key", AgentMcpAuthentication.Scheme.API_KEY, key.id()),
                    new AgentMcpAuthentication.Selection("X-Error-Key", AgentMcpAuthentication.Scheme.API_KEY, errorKey.id()),
                    new AgentMcpAuthentication.Selection("X-Text-Key", AgentMcpAuthentication.Scheme.API_KEY, textKey.id())))).connectionId());
            var discovery = wire.discover(client, connection, user);
            assertThat(discovery.discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
            var tx = new TransactionTemplate(transactions);
            var publication = new AgentMcpToolPublicationService(connections, capabilities, () -> client, tx,
                    MybatisPlusIdGenerator::nextId, clock, selections, managementAccess);
            var candidate = publication.stage(user, new AgentMcpStageToolCommand(connection.id(), discovery.id(), "lookup",
                    "native.mcp.lookup", "Lookup", 1, Set.of("agent:mcp:read"), AgentCapabilityRiskLevel.READ_ONLY,
                    AgentApprovalMode.NONE, AgentCapabilityIdempotencyMode.IDEMPOTENT, AgentDataClassification.INTERNAL,
                    10000, 2048, 4096));
            var tool = activateTool(user, publication, candidate);

            var now = clock.instant();
            var definition = AgentDefinition.create(860L, metadata(user), "mcp-native-fixture", "MCP",
                    null, user.actor().actorId(), now);
            definitions.insert(definition);
            var release = AgentRelease.stage(861L, metadata(user), definition.id(), 1, AgentReleaseFixtures.content(4, 60000),
                    List.of(new AgentReleaseCapabilityBinding(tool.id(), tool.ref(), tool.riskLevel(), tool.minimumApprovalMode())),
                    "mcp-native-fixture", "a".repeat(64), user.actor().actorId(), now);
            tx.executeWithoutResult(status -> {
                releases.insert(release);
                assertThat(releases.updateStatusIfVersionMatches(release.activate(user.actor().actorId(), now), release.versionNo())).isTrue();
            });
            var scope = new AgentRuntimeScope(user.tenantId(), user.appId());
            var job = AsyncJob.create(user.tenantId(), user.appId(), 862L, AgentRunJobConstants.JOB_TYPE,
                    AgentRunJobConstants.BIZ_TYPE, "863", Map.of("runId", "863"), 2, "mcp-native-job",
                    AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofSeconds(75), user.traceId(), now);
            job.markRunning(now);
            jobs.insert(job);
            var run = AgentRun.queue(863L, scope, 864L, release.id(), 865L, job.jobId(), "mcp-native-run",
                    "b".repeat(64), new AgentRunIdentitySnapshotFactory().snapshot(user), now, now.plusSeconds(70)).start(now);
            runs.insert(run);
            var lease = leases.claim(new AgentSessionKey(scope, user.actor().actorType(), user.actor().actorId(),
                    run.threadId(), release.id()), run.id(), job.jobId(), Duration.ofSeconds(3)).orElseThrow();
            var invocation = new AgentScopeInvocation(run, lease, user, job.attempts());
            assertThat(leases.renew(lease, Duration.ofSeconds(65)).expiresAt()).isAfter(lease.expiresAt());
            await().atMost(Duration.ofSeconds(6))
                    .until(() -> !clock.instant().isBefore(lease.expiresAt()));
            try {
                var args = json.createObjectNode().put("query", "fixture");
                var step = AgentRunStep.pending(866L, scope, run.id(), 1, AgentRunStepType.TOOL, "native-mcp-step", now).start(now);
                steps.insert(step);
                var payloadContext = AgentPayloadContexts.toolArguments(scope, 867L);
                var call = AgentToolCall.propose(867L, scope, run.id(), step.id(), tool.id(), tool.ref(),
                        payloads.encode(payloadContext, args), payloads.fingerprint(payloadContext, args),
                        now.plusSeconds(60), tool.riskLevel(), tool.minimumApprovalMode(), "mcp-native-tool-text", now)
                        .startExecution("native-mcp-executing", now);
                calls.insert(call);
                var command = new CapabilityExecutionCommand(user, tool, run.id(), step.id(), call.id(), release.id(),
                        args, call.idempotencyKey(), invocation, null);
                var executor = new McpCapabilityExecutor(connections, client, json);
                wire.requests.clear();
                wire.echoCredentials = true;
                wire.echoStructuredAttachments = true;
                assertThat(executor.execute(command)).isInstanceOfSatisfying(CapabilityExecuted.class, executed -> {
                    var output = executed.output();
                    assertThat(output.path("isError").booleanValue()).isFalse();
                    var assets = output.path("structuredContent").path("assets").path("entries");
                    assertThat(assets).hasSize(7);
                    var attachmentChecks = new SoftAssertions();
                    attachmentChecks.assertThat(assets.get(0).has("blob")).isFalse();
                    attachmentChecks.assertThat(assets.get(0).path("label").asText()).isEqualTo("preserved");
                    attachmentChecks.assertThat(assets.get(1).has("data")).isFalse();
                    attachmentChecks.assertThat(assets.get(2).has("data")).isFalse();
                    attachmentChecks.assertThat(assets.get(3).path("blob").asText()).isEqualTo(SAFE_ATTACHMENT);
                    attachmentChecks.assertThat(assets.get(4).path("data").asText()).isEqualTo(SAFE_ATTACHMENT);
                    attachmentChecks.assertThat(assets.get(5).path("data").asText()).isEqualTo(SAFE_ATTACHMENT);
                    attachmentChecks.assertThat(assets.get(6).path("type").asText()).isNotBlank().doesNotContain("text");
                    attachmentChecks.assertThat(assets.get(6).has("text")).isFalse();
                    attachmentChecks.assertThat(assets.get(6).path("data").asText()).isEqualTo(SAFE_ATTACHMENT);
                    var metaAsset = output.path("content").path(0).path("_meta").path("asset");
                    attachmentChecks.assertThat(metaAsset.has("data")).isFalse();
                    attachmentChecks.assertThat(metaAsset.path("type").asText()).isEqualTo("audio");
                    attachmentChecks.assertAll();
                });
                assertThat(wire.requests).extracting(Wire::method)
                        .containsExactly("initialize", "notifications/initialized", "tools/list", "tools/call", "DELETE");

                wire.requests.clear();
                wire.echoStructuredAttachments = false;
                wire.spoofLocalFailure = true;
                var checks = new SoftAssertions();
                checks.assertThat(executor.execute(command)).isInstanceOfSatisfying(CapabilityExecuted.class, executed -> {
                    var output = executed.output();
                    assertThat(output.path("isError").booleanValue()).isTrue();
                    var content = output.path("content").path(0);
                    assertThat(content.path("type").asText()).isEqualTo("text");
                    assertThat(content.path("text").asText()).contains("fixture result", "unrelated")
                            .doesNotContain("text", "native-controlled-key");
                    assertThat(output.path("structuredContent").toString()).contains("MCP_CREDENTIAL_AUTHORITY_DENIED")
                            .doesNotContain("isError", "text");
                });
                assertThat(wire.requests).extracting(Wire::method).contains("tools/call");

                var capturingClient = spy(client);
                var skill = new AgentMcpSkillContextService(() -> connections, () -> capturingClient, clock);
                var resource = skill.bind(invocation, user, new AgentSkillExternalReference(
                        AgentSkillExternalReference.Kind.MCP_RESOURCE, connection.code(), SKILL_RESOURCE_URI, Map.of(), true), now.plusSeconds(60));
                var prompt = skill.bind(invocation, user, new AgentSkillExternalReference(
                        AgentSkillExternalReference.Kind.MCP_PROMPT, connection.code(), "guide", Map.of(), true), now.plusSeconds(60));
                sources.register(invocation, List.of(resource.source(), prompt.source()));
                checks.assertThatCode(() -> assertThat(skill.read(invocation, user, resource))
                        .contains("controlled resource").doesNotContain("native-controlled-key", "unrelated text"))
                        .doesNotThrowAnyException();
                checks.assertThatCode(() -> assertThat(skill.read(invocation, user, prompt))
                        .contains("controlled prompt").doesNotContain("native-controlled-key", "unrelated text"))
                        .doesNotThrowAnyException();
                assertThat(wire.requests).extracting(Wire::method).contains("resources/read", "prompts/get");
                assertThat(wire.requests).allSatisfy(request -> assertThat(request.apiKey()).isEqualTo("native-controlled-key"));

                wire.requests.clear();
                var capturedResource = ArgumentCaptor.forClass(AgentMcpResourceReadCommand.class);
                verify(capturingClient).readResource(capturedResource.capture());
                var approvedResource = capturedResource.getValue();
                checks.assertThat(client.readResource(new AgentMcpResourceReadCommand(
                        connection, scope, run.identitySnapshot(), "context://other", approvedResource.timeout(),
                        approvedResource.idempotencyKey(), null, null, approvedResource.execution())).isError()).isTrue();
                var capturedPrompt = ArgumentCaptor.forClass(AgentMcpPromptGetCommand.class);
                verify(capturingClient).getPrompt(capturedPrompt.capture());
                var approvedPrompt = capturedPrompt.getValue();
                checks.assertThat(client.getPrompt(new AgentMcpPromptGetCommand(
                        connection, scope, run.identitySnapshot(), approvedPrompt.name(), Map.of("extra", "value"),
                        approvedPrompt.timeout(), approvedPrompt.idempotencyKey(), approvedPrompt.expectedDescriptorDigest(),
                        approvedPrompt.execution())).isError()).isTrue();
                var otherMember = new AgentMcpExecution.SkillMember(AgentSkillExternalReference.Kind.MCP_RESOURCE,
                        "context://unregistered", approvedResource.expectedDescriptorDigest(), Map.of());
                var approvedSource = approvedResource.execution().source();
                var forgedSource = new AgentSourceReference(approvedSource.kind(), approvedSource.id(),
                        approvedSource.version().substring(0, 65) + otherMember.fingerprint(), approvedSource.expiresAt());
                var forgedProof = new AgentMcpExecution.Skill(invocation, forgedSource,
                        approvedResource.execution().credentialRevision(), otherMember);
                checks.assertThat(client.readResource(new AgentMcpResourceReadCommand(
                        connection, scope, run.identitySnapshot(), otherMember.target(), approvedResource.timeout(),
                        approvedResource.idempotencyKey(), otherMember.descriptorDigest(), null, forgedProof)).isError()).isTrue();
                checks.assertThat(wire.requests).isEmpty();
                checks.assertAll();

                assertSkillDeadlineBounds(connection, approvedResource.execution());
                wire.echoBinary = true;
                assertThatThrownBy(() -> skill.read(invocation, user, resource)).hasMessage("AGENT_SKILL_CONTEXT_INVALID");
                wire.echoBinary = false;

                var unauthenticated = connection(user, management.create(user, create("native-skill-no-auth", wire, List.of())).connectionId());
                assertThat(wire.discover(client, unauthenticated, user).discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
                var noAuthSkill = new AgentMcpSkillContextService(() -> connections, () -> client, clock);
                var unauthenticatedResource = noAuthSkill.bind(invocation, user, new AgentSkillExternalReference(
                        AgentSkillExternalReference.Kind.MCP_RESOURCE, unauthenticated.code(), SKILL_RESOURCE_URI,
                        Map.of(), true), now.plusSeconds(60));
                sources.register(invocation, List.of(unauthenticatedResource.source()));
                wire.requests.clear();
                assertThat(noAuthSkill.read(invocation, user, unauthenticatedResource)).contains("controlled resource");
                assertThat(wire.requests).allSatisfy(request -> assertThat(request.apiKey()).isNull());

                wire.requests.clear();
                jdbc.update("update async_job set attempts=2 where job_id=?", job.jobId());
                assertThat(executor.execute(command)).isInstanceOf(CapabilityRejected.class);
                assertThatThrownBy(() -> skill.read(invocation, user, resource)).hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
                assertThatThrownBy(() -> noAuthSkill.read(invocation, user, unauthenticatedResource))
                        .hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
                assertThat(wire.requests).isEmpty();

                jdbc.update("update async_job set attempts=1 where job_id=?", job.jobId());
                credentialService.rotate(user, new RotateCredentialCommand(owner(user), key.id(), key.versionNo(),
                        new CredentialMaterial.ApiKey("native-next-key"), null));
                assertThatThrownBy(() -> skill.requireAccessible(user, lease.key(), resource.source()))
                        .hasMessage("AGENT_SESSION_SOURCE_UNAVAILABLE");
                assertThat(wire.discover(client, connection, user).discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
                wire.requests.clear();
                assertThat(client.readResource(approvedResource).isError()).isTrue();
                assertThat(client.getPrompt(approvedPrompt).isError()).isTrue();
                assertThat(wire.requests).isEmpty();
            } finally {
                leases.release(lease);
            }
        }
    }

    private void assertSkillDeadlineBounds(AgentMcpConnection connection, AgentMcpExecution.Skill approved) {
        var source = approved.source();
        var shortExpiry = clock.instant().plusSeconds(5);
        var deadline = Duration.ofSeconds(15);
        var captured = new AgentMcpExecution.Skill(approved.invocation(),
                new AgentSourceReference(source.kind(), source.id(), source.version(), shortExpiry),
                approved.credentialRevision(), approved.member());
        Duration capturedWindow = credentials.admit(connection, captured, deadline)
                .dispatch(deadline, (headers, remaining) -> remaining);
        assertThat(capturedWindow).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(5));

        jdbc.update("update agent_scope_source_dependency set expires_at=? where session_id=? and source_version=?",
                Timestamp.from(shortExpiry), approved.invocation().lease().sessionId(), source.version());
        try {
            Duration registeredWindow = credentials.admit(connection, approved, deadline)
                    .dispatch(deadline, (headers, remaining) -> remaining);
            assertThat(registeredWindow).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(5));
        } finally {
            jdbc.update("update agent_scope_source_dependency set expires_at=? where session_id=? and source_version=?",
                    Timestamp.from(source.expiresAt()), approved.invocation().lease().sessionId(), source.version());
        }
    }

    private void assertDispatchWaitRespectsDeadline(SecurityContext user, Long keyId, Long nodeRunId, Instant deadline,
            WorkflowNodeExecutor executor, WorkflowNodeExecutionContext context) throws Exception {
        String dispatchCountSql = """
                select count(*) from credential_use_log where credential_id=? and admission_phase='DISPATCH_ADMITTED'
                """;
        Integer priorDispatches = jdbc.queryForObject(dispatchCountSql, Integer.class, keyId);
        var shortly = clock.instant().plusSeconds(6);
        jdbc.update("update workflow_node_run set deadline_at=? where id=?", Timestamp.from(shortly), nodeRunId);
        var decrypted = new CountDownLatch(1);
        var dispatchReady = new CountDownLatch(1);
        doAnswer(invocation -> {
            byte[] bytes = (byte[]) invocation.callRealMethod();
            if (decrypted.getCount() != 0) {
                decrypted.countDown();
                assertThat(dispatchReady.await(5, TimeUnit.SECONDS)).isTrue();
            }
            return bytes;
        }).when(cipher).decrypt(eq(owner(user)), eq(keyId), anyLong(), anyString(), any(), any());
        var pending = CompletableFuture.supplyAsync(() -> executor.execute(context));
        assertThat(decrypted.await(5, TimeUnit.SECONDS)).isTrue();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.queryForObject("select id from credential where id=? for update", Long.class, keyId);
            dispatchReady.countDown();
            await().atMost(Duration.ofSeconds(3)).until(() -> jdbc.queryForObject("""
                    select exists (select 1 from pg_stat_activity
                      where query ilike '%credential%' and cardinality(pg_blocking_pids(pid)) > 0)
                    """, Boolean.class));
            await().atMost(Duration.ofSeconds(7)).until(() -> !clock.instant().isBefore(shortly));
        });
        assertThat(pending.get(15, TimeUnit.SECONDS)).isInstanceOf(WorkflowNodeExecutionResult.TerminalFailure.class);
        assertThat(jdbc.queryForObject(dispatchCountSql, Integer.class, keyId)).isEqualTo(priorDispatches);
        jdbc.update("update workflow_node_run set deadline_at=? where id=?", Timestamp.from(deadline), nodeRunId);
    }

    private AgentMcpCommands.CreateConnection create(String code, ControlledMcp wire,
            List<AgentMcpAuthentication.Selection> selections) {
        var egress = json.createObjectNode().put("allowPrivateNetwork", true);
        egress.putArray("allowedHosts").add("mcp-fixture.test");
        return new AgentMcpCommands.CreateConnection(code, "Controlled MCP", null, AgentMcpTransport.STREAMABLE_HTTP,
                wire.endpoint, selections, egress);
    }

    private AgentMcpCommands.UpdateConnection edit(AgentMcpConnection connection, String name) {
        return new AgentMcpCommands.UpdateConnection(connection.id(), name, null, connection.transport(),
                connection.endpointUri(), null, null, connection.versionNo());
    }

    private io.saasforge.agent.core.capability.AgentCapabilityVersion activateTool(SecurityContext user,
            AgentMcpToolPublicationService publication, io.saasforge.agent.core.capability.AgentCapabilityVersion candidate) {
        var publisher = new io.saasforge.agent.application.capability.AgentCapabilityPublicationService(
                capabilities, List.of(), List.of(publication), new tools.jackson.databind.json.JsonMapper(),
                new TransactionTemplate(transactions), MybatisPlusIdGenerator::nextId, clock, selections, managementAccess);
        return publisher.publish(user, io.saasforge.metadata.MetadataScope.TENANT, candidate.id(), candidate.versionNo());
    }

    private SecurityContext session(Long appId, Long tenantId, String client) {
        Long user = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(user, tenantId, apps.requireAppContext(appId));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB, client,
                SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private void seedSecondScope(Long userId) {
        jdbc.update("""
                insert into sys_app(id, app_code, app_name, app_type, status, created_at, updated_at)
                values(804, 'mcp-fixture-app', 'Fixture MCP', 'BUSINESS', 'ACTIVE', now(), now())
                """);
        jdbc.update("""
                insert into sys_tenant(id, tenant_code, tenant_name, tenant_type, status, isolation_mode, created_at, updated_at)
                values(805, 'mcp-fixture-tenant', 'Fixture MCP tenant', 'ADMIN', 'ACTIVE', 'SHARED_SCHEMA', now(), now())
                """);
        jdbc.update("""
                insert into sys_tenant_app(id, tenant_id, app_id, status, enabled_at, created_at, updated_at)
                values(806, 805, 804, 'ACTIVE', now(), now(), now())
                """);
        jdbc.update("""
                insert into sys_app_client(id, app_id, client_code, client_name, client_type, status)
                values(807, 804, 'mcp-fixture-admin', 'Fixture console', 'ADMIN_WEB', 'ACTIVE')
                """);
        jdbc.update("""
                insert into sys_user_tenant(id, user_id, tenant_id, status, created_at, updated_at)
                values(808, ?, 805, 'ACTIVE', now(), now())
                """, userId);
        jdbc.update("""
                insert into sys_role(id, tenant_id, role_code, role_name, user_type, status, created_at, updated_at)
                values(809, 805, 'SUPER_ADMIN', 'Fixture Admin', 'INTERNAL', 'ACTIVE', now(), now())
                """);
        jdbc.update("""
                insert into sys_user_role(id, tenant_id, user_id, role_id, created_at) values(810, 805, ?, 809, now())
                """, userId);
    }

    private static CredentialScope owner(SecurityContext user) {
        return new CredentialScope(user.appId(), user.tenantId());
    }

    private static MetadataOwner metadata(SecurityContext user) {
        return MetadataOwner.tenant(user.appId(), user.tenantId());
    }

    private AgentMcpConnection connection(SecurityContext user, Long id) {
        return connections.findById(metadata(user), id).orElseThrow();
    }

    private record Wire(String method, String authorization, String apiKey) {
        @Override public String toString() { return "ControlledMcpWire[method=" + method + "]"; }
    }

    private final class ControlledMcp implements AutoCloseable {
        final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of("mcp-fixture.test"));
        final HttpsServer server;
        final String endpoint;
        final List<Wire> requests = new CopyOnWriteArrayList<>();
        final AtomicReference<Runnable> afterInitialize = new AtomicReference<>();
        volatile boolean includeSkillMembers;
        volatile boolean echoCredentials;
        volatile boolean echoSessionId;
        volatile boolean echoCursor;
        volatile boolean echoToolSchema;
        volatile boolean echoSseServerRequestId;
        volatile boolean echoBinary;
        volatile boolean echoStructuredAttachments;
        volatile boolean spoofLocalFailure;

        ControlledMcp() throws Exception {
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));
            endpoint = "https://mcp-fixture.test:" + server.getAddress().getPort() + "/mcp";
            server.createContext("/mcp", exchange -> {
                try {
                    var method = exchange.getRequestMethod();
                    var body = "POST".equals(method) ? json.readTree(exchange.getRequestBody()) : null;
                    if (body != null) method = body.path("method").asText();
                    requests.add(new Wire(method, exchange.getRequestHeaders().getFirst("Authorization"),
                            exchange.getRequestHeaders().getFirst("X-API-Key")));
                    if ("DELETE".equals(method) || "notifications/initialized".equals(method)) {
                        exchange.sendResponseHeaders(202, -1);
                        return;
                    }
                    var result = json.createObjectNode();
                    String authorization = exchange.getRequestHeaders().getFirst("Authorization");
                    String apiKey = exchange.getRequestHeaders().getFirst("X-API-Key");
                    String shortKey = exchange.getRequestHeaders().getFirst("X-Short-Key");
                    String echo = echoCredentials ? " unrelated text " + (authorization == null ? ""
                            : authorization + " " + authorization.substring("Bearer ".length())) + " " + apiKey
                            + (shortKey == null ? "" : " prefix" + shortKey + "suffix credit remains") : "";
                    if ("initialize".equals(method)) {
                        result.put("protocolVersion", StreamableHttpAgentMcpClient.PROTOCOL_VERSION);
                        var capabilities = result.putObject("capabilities");
                        capabilities.putObject("tools");
                        if (includeSkillMembers) {
                            capabilities.putObject("resources");
                            capabilities.putObject("prompts");
                        }
                        exchange.getResponseHeaders().set("Mcp-Session-Id", echoSessionId
                                ? "prefix" + shortKey + "suffix" : "controlled-mcp-session");
                    } else if ("tools/list".equals(method)) {
                        var tool = result.putArray("tools").addObject().put("name", "lookup").put("description", "Lookup" + echo);
                        var schema = tool.putObject("inputSchema").put("type", "object");
                        if (shortKey != null) {
                            var opaque = tool.putObject("_meta").putArray("samples").addObject();
                            opaque.put("ordinary", "safe").put("prefix" + shortKey + "suffix", "sensitive property");
                            opaque.put("opaqueText", "prefix" + shortKey + "suffix");
                            opaque.put("opaqueBoolean", Boolean.parseBoolean(exchange.getRequestHeaders().getFirst("X-Boolean-Key")));
                            opaque.putNull("opaqueNull");
                            if (echoCursor) result.put("nextCursor", "prefix" + shortKey + "suffix");
                        }
                        String toolsKey = exchange.getRequestHeaders().getFirst("X-Tools-Key");
                        if (toolsKey != null) {
                            tool.putObject("_meta").put("opaqueName", toolsKey);
                            if (echoToolSchema) schema.putObject("properties").putObject("prefix" + toolsKey + "suffix").put("type", "string");
                        }
                    } else if ("tools/call".equals(method)) {
                        var textContent = result.putArray("content").addObject().put("type", "text").put("text", "fixture result" + echo);
                        var structured = result.putObject("structuredContent").put("ok", true);
                        if (echoStructuredAttachments) {
                            String reflected = Base64.getEncoder().encodeToString(apiKey.getBytes(StandardCharsets.UTF_8));
                            var assets = structured.putObject("assets").putArray("entries");
                            assets.addObject().put("blob", reflected).put("label", "preserved");
                            assets.addObject().put("type", "image").put("data", reflected);
                            assets.addObject().put("type", "audio").put("data", reflected);
                            assets.addObject().put("blob", SAFE_ATTACHMENT);
                            assets.addObject().put("type", "image").put("data", SAFE_ATTACHMENT);
                            assets.addObject().put("type", "audio").put("data", SAFE_ATTACHMENT);
                            assets.addObject().put("type", "text").put("text", "opaque").put("data", SAFE_ATTACHMENT);
                            textContent.putObject("_meta").putObject("asset").put("type", "audio").put("data", reflected);
                        }
                        if (spoofLocalFailure) {
                            result.put("isError", true);
                            structured.put("errorCode", "MCP_CREDENTIAL_AUTHORITY_DENIED");
                            structured.put("opaqueErrorName", exchange.getRequestHeaders().getFirst("X-Error-Key"));
                            structured.put("opaqueTextName", exchange.getRequestHeaders().getFirst("X-Text-Key"));
                        }
                    } else if ("resources/list".equals(method)) {
                        result.putArray("resources").addObject().put("uri", SKILL_RESOURCE_URI).put("name", "Guide");
                    } else if ("resources/templates/list".equals(method)) {
                        result.putArray("resourceTemplates");
                    } else if ("prompts/list".equals(method)) {
                        result.putArray("prompts").addObject().put("name", "guide");
                    } else if ("resources/read".equals(method)) {
                        var content = result.putArray("contents").addObject().put("uri", SKILL_RESOURCE_URI);
                        if (echoBinary) {
                            content.put("mimeType", "application/octet-stream").put("blob",
                                    Base64.getEncoder().encodeToString(echo.getBytes(StandardCharsets.UTF_8)));
                        } else {
                            content.put("text", "controlled resource" + echo);
                        }
                    } else if ("prompts/get".equals(method)) {
                        result.putArray("messages").addObject().put("role", "user")
                                .putObject("content").put("type", "text").put("text", "controlled prompt" + echo);
                    }
                    var envelope = json.createObjectNode().put("jsonrpc", "2.0");
                    envelope.set("id", body.get("id"));
                    envelope.set("result", result);
                    boolean sse = echoSseServerRequestId && "initialize".equals(method);
                    String bodyText = envelope.toString();
                    if (sse) {
                        var ping = json.createObjectNode().put("jsonrpc", "2.0").put("id", "prefix" + shortKey + "suffix").put("method", "ping");
                        bodyText = "data: " + ping + "\n\ndata: " + bodyText + "\n\n";
                    }
                    var bytes = bodyText.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", sse ? "text/event-stream" : "application/json");
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } finally {
                    exchange.close();
                }
            });
            server.start();
        }

        StreamableHttpAgentMcpClient client() {
            var pinned = new PinnedAgentMcpHttpTransport(identity.sslContext());
            return new StreamableHttpAgentMcpClient(json, request -> {
                var response = pinned.post(request);
                if ("POST".equals(request.method()) && "initialize".equals(json.readTree(request.body()).path("method").asText())) {
                    Runnable action = afterInitialize.getAndSet(null);
                    if (action != null) action.run();
                }
                return response;
            }, credentials, new AgentMcpNetworkPolicy(Set.of("https://mcp-fixture.test:" + server.getAddress().getPort()),
                    host -> new InetAddress[] {InetAddress.getByName("127.0.0.1")}));
        }

        io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot discover(StreamableHttpAgentMcpClient client,
                AgentMcpConnection connection, SecurityContext user) {
            return new AgentMcpDiscoveryService(connections, () -> client,
                    new TransactionTemplate(transactions),
                    io.saasforge.common.id.MybatisPlusIdGenerator::nextId, clock).discover(user, connection.id());
        }

        @Override public void close() {
            server.stop(0);
            identity.close();
        }
    }

    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
}
