package io.saasforge.app.metadatarelease;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.scope.AgentMetadataOwners;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.credential.http.HttpCredentialSelection;
import io.saasforge.app.credential.http.HttpProfileCredentialService;
import io.saasforge.app.credential.http.ManagedHttpAuthentication;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credential.http.SaveHttpProfileCommand;
import io.saasforge.app.workflow.application.AcceptWorkflowRunAttemptResultCommand;
import io.saasforge.app.workflow.application.ReceiveWorkflowSignalCommand;
import io.saasforge.app.workflow.application.StartWorkflowRunCommand;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.app.workflow.application.WorkflowRunApplicationService;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.httpclient.adapter.http.PinnedHttpTransport;
import io.saasforge.httpclient.core.model.HttpAuthOptions;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.httpclient.core.service.CreateHttpEndpointProfileCommand;
import io.saasforge.httpclient.core.service.HttpEndpointProfileService;
import io.saasforge.httpclient.core.service.UpdateHttpEndpointProfileCommand;
import io.saasforge.httpclient.port.HttpDnsResolver;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.httpclient.port.HttpTransport;
import io.saasforge.iam.port.PasswordHasher;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationException;
import io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(WorkflowHttpApplicationPostgresTest.ControlledNetwork.class)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "saasforge.env=test", "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false"})
@TestPropertySource(properties = {"saasforge.scheduled-task.bootstrap-enabled=false",
        "saasforge.scheduled-task.registry-reconciler.enabled=false", "saasforge.scheduled-task.spring.enabled=false",
        "saasforge.credential.keyring.active-version=workflow-fixture",
        "saasforge.credential.keyring.keys.workflow-fixture=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
class WorkflowHttpApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    private static final ControlledHttpsIdentity TLS = ControlledHttpsIdentity.create(List.of("localhost"));
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final AtomicInteger RESPONSE_STATUS = new AtomicInteger(202);
    private static final AtomicInteger RESPONSE_BYTES = new AtomicInteger();
    private static final AtomicReference<WireGate> DNS_GATE = new AtomicReference<>();
    private static final AtomicReference<WireGate> RECEIVER_GATE = new AtomicReference<>();
    private static final AtomicReference<WireGate> RESPONSE_BODY_GATE = new AtomicReference<>();
    private static final AtomicReference<WireGate> TRANSPORT_RESULT_GATE = new AtomicReference<>();
    private static final AtomicReference<WireGate> HEADER_WRITE_GATE = new AtomicReference<>();
    private static final AtomicReference<ObservedHeaders> OBSERVED_HEADERS = new AtomicReference<>();
    private static final AtomicReference<String> REQUEST_BODY = new AtomicReference<>();
    private static final AtomicReference<String> REQUEST_CREDENTIAL = new AtomicReference<>();
    private static final String FIXTURE_KEY = "synthetic-workflow-api-key";
    private static final String FIXTURE_TOOL = "workflow.http.route.fixture";
    private static final HttpsServer RECEIVER = receiver();

    @Autowired HttpEndpointProfileService profiles;
    @Autowired AgentCapabilityRepository capabilities;
    @Autowired AuthTokenService authTokens;
    @Autowired tools.jackson.databind.ObjectMapper jsonMapper;
    @Autowired javax.sql.DataSource dataSource;
    @MockitoSpyBean ManagedHttpAuthentication authenticationPreparation;
    @MockitoSpyBean WorkflowRuntimeTransactions workflowTransactions;
    @MockitoSpyBean HttpEndpointProfileRepository profileRepository;
    @Autowired WorkflowTemplateManagementUseCase templates;
    @Autowired WorkflowRunApplicationService runs;
    @Autowired PasswordHasher passwords;
    @LocalServerPort int port;
    @Autowired CredentialManagementService credentials;
    @Autowired HttpProfileCredentialService managedProfiles;
    @Autowired AsyncJobRepository jobs;
    @Autowired AsyncJobScheduler scheduler;
    @Autowired GraphWorkflowEngine engine;
    @Autowired WorkflowSignalService signals;
    @Autowired io.saasforge.app.workflow.http.WorkflowHttpProfileAccess profileAccess;

    @BeforeEach
    void resetWire() {
        CALLS.set(0);
        RESPONSE_STATUS.set(202);
        RESPONSE_BYTES.set(0);
        DNS_GATE.set(null);
        RECEIVER_GATE.set(null);
        RESPONSE_BODY_GATE.set(null);
        TRANSPORT_RESULT_GATE.set(null);
        HEADER_WRITE_GATE.set(null);
        OBSERVED_HEADERS.set(null);
        REQUEST_BODY.set(null);
        REQUEST_CREDENTIAL.set(null);
    }

    @AfterAll
    static void stopReceiver() {
        RECEIVER.stop(0);
        TLS.close();
    }

    @Test
    void committedWaitDispatchesImmediatelyWithTheUnifiedScannerDisabled() throws Exception {
        var user = context(1L);
        var profile = managedProfile(user);
        var flowCode = publish(user, "immediate", profile.id(), "/invoke", 10);
        var run = runs.start(new StartWorkflowRunCommand(user, flowCode, Map.of()));
        var node = awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.SUCCEEDED);
        assertThat(CALLS).hasValue(1);
        assertThat(REQUEST_CREDENTIAL).hasValue(FIXTURE_KEY);
        assertThat(REQUEST_BODY).hasValue("{\"text\":\"fixture\"}");
        assertThat(node.outputRefs()).containsEntry("statusCode", 202).containsEntry("outcome", "SUCCEEDED")
                .containsOnlyKeys("statusCode", "durationMillis", "responseDigest", "outcome");
        assertThat(job(user, run.instanceId()).resultPayload()).doesNotContainValue(FIXTURE_KEY);
        assertThat(job(user, run.instanceId()).payload()).containsOnlyKeys("profileId");
    }

    @Test
    void waitingAdmissionRollbackCreatesNoJobSubscriptionOrSocket() throws Exception {
        var user = context(1L);
        var flow = publish(user, "rollback", profile(user).id(), "/invoke", 10);
        failInsert("workflow_run_event", "new.event_type = 'NODE_ATTEMPT_ACCEPTED' and new.event_payload->>'nodeKey' = 'request'");
        try {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            await(() -> jdbc.queryForObject("""
                    select count(*) from async_job where job_type='workflow_graph_execute_ready'
                        and biz_id=? and status in ('WAITING_RETRY','FAILED')
                    """, Integer.class, run.instanceId().toString()) == 1);
            assertThat(jdbc.queryForObject("select count(*) from workflow_http_job where workflow_instance_id=?", Integer.class, run.instanceId())).isZero();
            assertThat(jdbc.queryForObject("select count(*) from workflow_signal_subscription where workflow_instance_id=?", Integer.class, run.instanceId())).isZero();
            assertThat(jdbc.queryForObject("""
                    select count(*) from async_job j join workflow_node_attempt a on j.biz_id=a.id::text
                    where j.job_type='workflow-http' and a.workflow_instance_id=?
                    """, Integer.class, run.instanceId())).isZero();
            assertThat(CALLS).hasValue(0);
        } finally {
            clearInsertFailure("workflow_run_event");
        }
    }

    @Test
    void cancellationBeforeWireAndProfileMutationBothFailClosed() throws Exception {
        var user = context(1L);
        var profile = profile(user);
        var flow = publish(user, "blocked", profile.id(), "/invoke", 20);
        try (var gate = new WireGate(DNS_GATE)) {
            var cancelled = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            gate.awaitArrival();
            var wait = runs.getRuntime(user, cancelled.instanceId()).signalSubscriptions().getFirst();
            assertThatThrownBy(() -> runs.receiveSignal(new ReceiveWorkflowSignalCommand(user, cancelled.instanceId(),
                    wait.signalType(), wait.correlationKey(), "spoof", Map.of("outcome", "SUCCEEDED"), null)))
                    .isInstanceOf(IllegalArgumentException.class);
            var attempt = runs.listAttempts(user, cancelled.instanceId()).getFirst();
            assertThatThrownBy(() -> runs.acceptAttemptResult(new AcceptWorkflowRunAttemptResultCommand(user,
                    cancelled.instanceId(), attempt.id(), new WorkflowNodeExecutionResult.Succeeded(
                    Map.of("outcome", "SUCCEEDED"), List.of("success"), Map.of())))).isInstanceOf(IllegalArgumentException.class);
            assertThat(runs.cancel(user, cancelled.instanceId()).status()).isEqualTo(WorkflowInstanceStatus.CANCELLED);
            gate.release();
            await(() -> job(user, cancelled.instanceId()).status() == AsyncJobStatus.FAILED);
            assertThat(CALLS).hasValue(0);
        }
        try (var gate = new WireGate(DNS_GATE)) {
            var drift = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            gate.awaitArrival();
            profiles.update(user, new UpdateHttpEndpointProfileCommand(user.appId(), user.tenantId(), profile.id(),
                    profile.profileName(), URI.create(origin() + "/changed"), profile.allowedPathPatterns(), profile.allowedMethods(),
                    profile.allowedHeaderNames(), true, HttpAuthType.NONE, HttpAuthenticationBinding.empty(), profile.timeout(),
                    profile.versionNo(), user.actor().actorId()));
            gate.release();
            assertThat(awaitNode(user, drift.instanceId(), WorkflowNodeRunStatus.HANDLED_FAILURE).outputRefs())
                    .containsExactlyEntriesOf(Map.of("outcome", "NOT_SENT"));
            assertThat(CALLS).hasValue(0);
        }
    }

    @Test
    void revokedSessionOrCredentialBlocksAQueuedRequestBeforeWire() throws Exception {
        var user = context(1L);
        var profile = managedProfile(user);
        var flow = publish(user, "revocation", profile.id(), "/invoke", 20);
        var requester = newSession(1L, 1L);
        try (var gate = new WireGate(DNS_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(requester, flow, Map.of()));
            gate.awaitArrival();
            assertThat(sessions.revokeByPrincipal(1L, PrincipalType.SYS_USER, requester.actor().actorId(),
                    RefreshClientType.ADMIN_WEB, "formal-native-fixture-1", "workflow-fixture-revoked")).isPositive();
            gate.release();
            assertThat(awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.HANDLED_FAILURE).outputRefs())
                    .containsExactlyEntriesOf(Map.of("outcome", "NOT_SENT"));
        }
        var nextRequester = newSession(1L, 1L);
        try (var gate = new WireGate(DNS_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(nextRequester, flow, Map.of()));
            gate.awaitArrival();
            var scope = new CredentialScope(nextRequester.appId(), nextRequester.tenantId());
            Long credentialId = managedProfiles.selection(profile).credentialId();
            var credential = credentials.get(nextRequester, scope, credentialId);
            credentials.changeStatus(nextRequester, scope, credentialId, credential.versionNo(), CredentialStatus.DISABLED);
            gate.release();
            assertThat(awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.HANDLED_FAILURE).outputRefs())
                    .containsExactlyEntriesOf(Map.of("outcome", "NOT_SENT"));
        }
        assertThat(CALLS).hasValue(0);
    }

    @Test
    void profileMaintenanceAndWorkflowStartAloneCannotUseManagedMaterial() throws Exception {
        var admin = context(1L);
        var profile = managedProfile(admin);
        var flow = publish(admin, "no-material-grant", profile.id(), "/invoke", 10);
        jdbc.update("""
                insert into sys_user(id,user_type,username,password_hash,display_name,status,created_at,updated_at,
                    created_by_type,created_execution_reference,updated_by_type,updated_execution_reference,version_no)
                values(90740,'INTERNAL','workflow_profile_fixture','unusable-test-hash','Workflow fixture maintainer','ACTIVE',
                    now(),now(),'SYSTEM','test:WorkflowHttpApplicationPostgresTest','SYSTEM','test:WorkflowHttpApplicationPostgresTest',0)
                """);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(90741,1,'WORKFLOW_FIXTURE_PROFILE_MAINTAINER','Workflow fixture profile maintainer','INTERNAL','ACTIVE',now(),now())
                """);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values(90742,90740,1,'ACTIVE',now(),now())
                """);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(90743,1,90740,90741,now())");
        jdbc.update("""
                insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at)
                select 90743+row_number() over (order by id),1,90741,id,now() from sys_permission
                where permission_code in ('workflow:run:start','http-client:profile:read','http-client:profile:write')
                  and metadata_scope='GLOBAL'
                """);
        jdbc.update("""
                insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at)
                values(90747,1,'workflow:run','ALL',now(),now()),(90748,1,'http-client:profile','ALL',now(),now())
                on conflict do nothing
                """);
        jdbc.update("""
                insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at)
                select 90748+row_number() over (order by id),1,90741,id,now() from sys_data_scope
                where tenant_id=1 and resource_code in ('workflow:run','http-client:profile') and scope_type='ALL'
                """);
        var authenticated = authentication.createSecurityContext(90740L, 1L, admin.appContext());
        var session = sessions.create(new CreateRefreshSessionCommand(authenticated, RefreshClientType.ADMIN_WEB,
                "formal-native-fixture-1", SessionAuthenticationOrigin.nativeAuthentication()));
        var user = authenticated.withSessionId(session.sessionId());
        assertThat(user.hasPermission("workflow:run:start")).isTrue();
        assertThat(user.hasPermission("http-client:profile:write")).isTrue();
        assertThat(user.hasDataScope("http-client:profile", DataScopeType.ALL)).isTrue();
        assertThat(user.hasPermission("credential:material:use")).isFalse();
        var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
        await(() -> {
            var candidate = job(user, run.instanceId());
            return candidate != null && Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED).contains(candidate.status());
        });
        assertThat(job(user, run.instanceId()).resultPayload()).containsExactlyEntriesOf(Map.of("outcome", "NOT_SENT"));
        assertThat(CALLS).hasValue(0);
        assertThat(io.saasforge.app.workflow.http.WorkflowHttpProfileAccess.canSelect(user)).isFalse();
    }

    @Test
    void knownRejectionFollowsTheErrorPortAndLostResponseNeverReplays() throws Exception {
        var user = context(1L);
        var flow = publish(user, "failure", profile(user).id(), "/invoke", 10);
        RESPONSE_STATUS.set(409);
        var rejection = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
        var handled = awaitNode(user, rejection.instanceId(), WorkflowNodeRunStatus.HANDLED_FAILURE);
        assertThat(handled.selectedPorts()).containsExactly("error");
        assertThat(handled.outputRefs()).containsEntry("statusCode", 409).containsEntry("outcome", "HTTP_REJECTED");
        await(() -> runs.listNodes(user, rejection.instanceId()).stream().anyMatch(node -> node.nodeKey().equals("failure-end")));
        RESPONSE_STATUS.set(0);
        var lost = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
        assertThat(awaitNode(user, lost.instanceId(), WorkflowNodeRunStatus.FAILED).outputRefs())
                .containsExactlyEntriesOf(Map.of("outcome", "UNKNOWN"));
        assertThat(runs.listAttempts(user, lost.instanceId())).singleElement()
                .satisfies(attempt -> assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.UNKNOWN));
        assertThat(job(user, lost.instanceId()).attempts()).isEqualTo(1);
        scheduler.runDueJobs(100);
        assertThat(CALLS).hasValue(2);
    }

    @Test
    void timelyJobResultSurvivesSignalRollbackAndDeadlineBeforeReconciliation() throws Exception {
        var user = context(1L);
        var flow = publish(user, "recovery", profile(user).id(), "/invoke", 3);
        failInsert("workflow_signal_inbox", "new.signal_type = 'owned:workflow-http'");
        var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
        try {
            await(() -> job(user, run.instanceId()) != null && job(user, run.instanceId()).status() == AsyncJobStatus.SUCCEEDED);
            assertThat(engine.nextExecutionAt(user.appId(), user.tenantId(), run.instanceId()))
                    .as("owned HTTP waits use only the unified Job deadline").isEmpty();
            await(() -> java.time.Instant.now().isAfter(job(user, run.instanceId()).timeoutAt()));
            engine.expireDueWaits(user.tenantId(), run.instanceId(), 10);
            assertThat(httpNode(user, run.instanceId()).status()).isEqualTo(WorkflowNodeRunStatus.WAITING_SIGNAL);
        } finally {
            clearInsertFailure("workflow_signal_inbox");
        }
        reconcileInFreshProcess();
        var result = awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.SUCCEEDED);
        scheduler.runDueJobs(100);
        assertThat(CALLS).hasValue(1);
        assertThat(result.outputRefs()).containsEntry("statusCode", 202);
        assertThat(runs.getRuntime(user, run.instanceId()).signalSubscriptions()).singleElement()
                .satisfies(subscription -> assertThat(subscription.consumedMessageId())
                        .isEqualTo("workflow-http-job:" + job(user, run.instanceId()).jobId() + ":1"));
        assertThat(runs.listEvents(user, run.instanceId())).filteredOn(event -> event.eventType().equals("SIGNAL_CONSUMED")).hasSize(1);
    }

    @Test
    void lateResponseKeepsOriginalJobEvidenceWithoutAdvancingCancelledRun() throws Exception {
        var user = context(1L);
        var flow = publish(user, "late", profile(user).id(), "/invoke", 10);
        try (var gate = new WireGate(RECEIVER_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            gate.awaitArrival();
            assertThat(runs.cancel(user, run.instanceId()).status()).isEqualTo(WorkflowInstanceStatus.CANCELLED);
            gate.release();
            await(() -> job(user, run.instanceId()) != null && job(user, run.instanceId()).status() == AsyncJobStatus.SUCCEEDED);
            scheduler.runDueJobs(100);
            assertThat(CALLS).hasValue(1);
            assertThat(httpNode(user, run.instanceId()).status()).isEqualTo(WorkflowNodeRunStatus.CANCELLED);
            assertThat(runs.listNodes(user, run.instanceId())).noneMatch(node -> node.nodeKey().endsWith("-end"));
            assertThat(job(user, run.instanceId()).resultPayload()).containsEntry("statusCode", 202);
        }
    }

    @Test
    void publishingRejectsProfileFromAnotherAppAndPathsOutsideItsPolicy() {
        var user = context(1L);
        var profile = profile(user);
        assertThatThrownBy(() -> publish(context(2L), "wrong-app", profile.id(), "/invoke", 10))
                .isInstanceOf(WorkflowTemplateValidationException.class);
        assertThatThrownBy(() -> publish(user, "wrong-path", profile.id(), "/outside", 10))
                .isInstanceOf(WorkflowTemplateValidationException.class);
        profiles.disable(user, user.appId(), user.tenantId(), profile.id(), profile.versionNo(), user.actor().actorId());
        assertThatThrownBy(() -> publish(user, "disabled", profile.id(), "/invoke", 10))
                .isInstanceOf(WorkflowTemplateValidationException.class);
        assertThat(CALLS).hasValue(0);
    }

    @Test
    void refusesToPersistRawAuthenticationInAnHttpDraft() {
        var user = context(1L);
        var profile = profile(user);
        assertThatThrownBy(() -> draft(user, "workflow-http-raw-auth", Map.of("profileId", profile.id().toString(),
                "method", "POST", "path", "/invoke", "headers", Map.of("Authorization", "fixture-secret"),
                "timeoutSeconds", 10), Map.of(), Map.of())).isInstanceOf(WorkflowTemplateValidationException.class);
        assertThat(jdbc.queryForObject("select count(*) from workflow_template where flow_code='workflow-http-raw-auth'",
                Integer.class)).isZero();
    }

    @Test
    void draftApiRejectsTheSelectedProfilesCustomAuthenticationHeaderBeforeStorage() throws Exception {
        var user = context(1L);
        var profile = managedProfile(user);
        var code = "workflow-http-custom-auth";
        var response = createDraftHttp(user, code, Map.of("profileId", profile.id().toString(), "method", "POST",
                "path", "/invoke", "headers", Map.of("x-WORKFLOW-key", "fixture-raw-secret"), "timeoutSeconds", 10));
        assertThat(response.statusCode()).isEqualTo(422);
        assertThat(response.body()).doesNotContain("fixture-raw-secret");
        assertThat(jdbc.queryForObject("select count(*) from workflow_template where flow_code=?", Integer.class, code)).isZero();
    }

    @Test
    void draftEditorCannotProbeProfileExistenceOrItsCustomAuthenticationHeader() throws Exception {
        var admin = context(1L);
        var profile = managedProfile(admin);
        var other = managedProfile(context(2L));
        seedDraftEditor();
        for (boolean readGrant : List.of(false, true)) {
            if (readGrant) {
                jdbc.update("""
                        insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at)
                        select 90846,1,90841,id,now() from sys_permission
                        where permission_code='http-client:profile:read' and metadata_scope='GLOBAL'
                        """);
            }
            var current = authentication.createSecurityContext(90840L, 1L, admin.appContext());
            var session = sessions.create(new CreateRefreshSessionCommand(current, RefreshClientType.ADMIN_WEB,
                    "formal-native-fixture-1", SessionAuthenticationOrigin.nativeAuthentication()));
            var editor = current.withSessionId(session.sessionId());
            assertThat(editor.hasPermission("workflow:template:edit")).isTrue();
            assertThat(editor.hasPermission("http-client:profile:read")).isEqualTo(readGrant);
            assertThat(editor.hasDataScope("http-client:profile", DataScopeType.ALL)).isFalse();
            org.mockito.Mockito.clearInvocations(profileRepository);
            var responseMessages = new java.util.HashSet<String>();
            for (Long id : List.of(profile.id(), other.id(), 9223372036854775800L)) {
                for (String name : List.of("content-type", "X-Workflow-Key")) {
                    String code = "workflow-http-profile-probe-" + UUID.randomUUID().toString().substring(0, 8);
                    var response = createDraftHttp(editor, code, Map.of("profileId", id.toString(), "method", "POST",
                            "path", "/invoke", "headers", Map.of(name, "controlled-guess")));
                    assertThat(response.statusCode()).isEqualTo(422);
                    assertThat(response.body()).doesNotContain("controlled-guess");
                    var body = jsonMapper.readTree(response.body());
                    responseMessages.add(body.path("code") + "|" + body.path("message") + "|" + body.path("data"));
                    assertThat(jdbc.queryForObject("select count(*) from workflow_template where flow_code=?", Integer.class, code)).isZero();
                }
            }
            assertThat(responseMessages).hasSize(1);
            assertThat(createDraftHttp(editor, "workflow-http-incomplete-" + readGrant, Map.of("method", "POST", "path", ""))
                    .statusCode()).isEqualTo(200);
            org.mockito.Mockito.verify(profileRepository, org.mockito.Mockito.never()).findById(
                    org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong());
        }
        for (var own : List.of(profile, other)) {
            var authorized = context(own.appId());
            var result = createDraftHttp(authorized, "workflow-http-authorized-header-" + own.appId(),
                    Map.of("profileId", own.id().toString(), "method", "POST", "path", "/invoke",
                            "headers", Map.of("content-type", "application/json")));
            assertThat(result.statusCode()).isEqualTo(200);
        }
    }

    private void seedDraftEditor() {
        jdbc.update("""
                insert into sys_user(id,user_type,username,password_hash,display_name,status,created_at,updated_at,
                    created_by_type,created_execution_reference,updated_by_type,updated_execution_reference,version_no)
                values(90840,'INTERNAL','workflow_draft_fixture','unusable-test-hash','Workflow draft editor','ACTIVE',
                    now(),now(),'SYSTEM','test:WorkflowHttpApplicationPostgresTest','SYSTEM','test:WorkflowHttpApplicationPostgresTest',0)
                """);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(90841,1,'WORKFLOW_FIXTURE_DRAFT_EDITOR','Workflow fixture draft editor','INTERNAL','ACTIVE',now(),now())
                """);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values(90842,90840,1,'ACTIVE',now(),now())
                """);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(90843,1,90840,90841,now())");
        jdbc.update("""
                insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at)
                select 90844,1,90841,id,now() from sys_permission
                where permission_code='workflow:template:edit' and metadata_scope='GLOBAL'
                """);
        jdbc.update("""
                insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at)
                values(90845,1,'workflow:template','ALL',now(),now()) on conflict do nothing
                """);
        jdbc.update("""
                insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at)
                select 90847,1,90841,id,now() from sys_data_scope
                where tenant_id=1 and resource_code='workflow:template' and scope_type='ALL'
                """);
    }

    @Test
    void getBodiesAndBodyMappingsAreRejectedBeforeCreatingAJob() throws Exception {
        var user = context(1L);
        var profile = profiles.create(user, new CreateHttpEndpointProfileCommand(user.appId(), user.tenantId(),
                "workflow-" + UUID.randomUUID(), "Workflow GET fixture", origin(), List.of("/invoke"),
                Set.of("GET"), Set.of(), true, HttpAuthType.NONE, HttpAuthenticationBinding.empty(),
                Duration.ofSeconds(10), user.actor().actorId()));
        for (var body : List.of(Map.entry("body", Map.of("text", "ignored")), Map.entry("bodyInput", "payload"))) {
            var response = createDraftHttp(user, "workflow-http-get-" + body.getKey().toLowerCase(java.util.Locale.ROOT),
                    Map.of("profileId", profile.id().toString(), "method", "GET", "path", "/invoke",
                            body.getKey(), body.getValue(), "timeoutSeconds", 10));
            assertThat(response.statusCode()).isEqualTo(422);
        }
        var safe = draft(user, "workflow-http-ordinary-get", Map.of("profileId", profile.id().toString(), "method", "GET",
                "path", "/invoke", "timeoutSeconds", 10), Map.of(), Map.of());
        publish(user, safe);
        var run = runs.start(new StartWorkflowRunCommand(user, safe.flowCode(), Map.of()));
        awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.SUCCEEDED);
        assertThat(CALLS).hasValue(1);
        assertThat(REQUEST_BODY).hasValue("");
    }

    @Test
    void knownStatusSelectsThePublishedPortWhenTheResponseBodyIsUnavailable() throws Exception {
        var user = context(1L);
        var flow = publish(user, "bounded-response", profile(user).id(), "/invoke", 10);
        for (int status : List.of(202, 409)) {
            for (int bytes : List.of(1_048_577, -1)) {
                int before = CALLS.get();
                RESPONSE_STATUS.set(status);
                RESPONSE_BYTES.set(bytes);
                var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
                var node = awaitNode(user, run.instanceId(),
                        status == 202 ? WorkflowNodeRunStatus.SUCCEEDED : WorkflowNodeRunStatus.HANDLED_FAILURE);
                assertThat(node.outputRefs()).containsEntry("statusCode", status)
                        .containsEntry("outcome", status == 202 ? "SUCCEEDED" : "HTTP_REJECTED")
                        .doesNotContainKey("responseDigest");
                assertThat(node.selectedPorts()).containsExactly(status == 202 ? "success" : "error");
                assertThat(job(user, run.instanceId()).attempts()).isEqualTo(1);
                assertThat(CALLS).hasValue(before + 1);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {202, 409})
    void timelyHeadersSelectThePublishedPortWhenBodyStallsPastTheDeadline(int status) throws Exception {
        var user = context(1L);
        var flow = publish(user, "stalled-body-" + status, profile(user).id(), "/invoke", 2);
        RESPONSE_STATUS.set(status);
        try (var gate = new WireGate(RESPONSE_BODY_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            gate.awaitArrival();
            var started = job(user, run.instanceId());
            assertThat(Instant.now()).isBefore(started.timeoutAt());
            await(() -> hasTimelyHeader(started.jobId(), status));
            assertThat(httpNode(user, run.instanceId()).status()).isEqualTo(WorkflowNodeRunStatus.WAITING_SIGNAL);
            await(() -> {
                var job = job(user, run.instanceId());
                return job.finishedAt() != null;
            });
            var completed = job(user, run.instanceId());
            assertThat(completed.finishedAt()).isAfterOrEqualTo(completed.timeoutAt());
            assertThat(completed.attempts()).isEqualTo(1);
            await(() -> httpNode(user, run.instanceId()).status() != WorkflowNodeRunStatus.WAITING_SIGNAL);
            assertThat(httpNode(user, run.instanceId()).outputRefs())
                    .containsExactlyInAnyOrderEntriesOf(Map.of("statusCode", status, "outcome", status == 202 ? "SUCCEEDED" : "HTTP_REJECTED"));
            assertThat(httpNode(user, run.instanceId()).selectedPorts()).containsExactly(status == 202 ? "success" : "error");
            assertOwnedReceiptUsesHeaderTime(started.jobId());
            scheduler.runDueJobs(100);
            assertThat(CALLS).hasValue(1);
        }
    }

    @Test
    void timedOutOriginalJobRecoversItsTimelyHeadersInAFreshProcess() throws Exception {
        var user = context(1L);
        var flow = publish(user, "timed-out-headers", profile(user).id(), "/invoke", 2);
        var run = startWithTimedOutBody(user, flow);
        var original = job(user, run.instanceId());
        assertThat(original.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(original.attempts()).isEqualTo(1);
        assertThat(httpNode(user, run.instanceId()).status()).isEqualTo(WorkflowNodeRunStatus.WAITING_SIGNAL);
        reconcileInFreshProcess();
        assertThat(awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.SUCCEEDED).outputRefs())
                .containsExactlyInAnyOrderEntriesOf(Map.of("statusCode", 202, "outcome", "SUCCEEDED"));
        assertThat(job(user, run.instanceId()).jobId()).isEqualTo(original.jobId());
        assertThat(job(user, run.instanceId()).status()).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThat(runs.getRuntime(user, run.instanceId()).signalSubscriptions().getFirst().consumedMessageId())
                .isEqualTo("workflow-http-job:" + original.jobId() + ":1");
        assertOwnedReceiptUsesHeaderTime(original.jobId());
        assertThat(CALLS).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {202, 409})
    void timelyHeadersCanPersistAfterTheTimeoutHookAndAnEarlyReconciliation(int status) throws Exception {
        var user = context(1L);
        var flow = publish(user, "header-write-race-" + status, profile(user).id(), "/invoke", 2);
        RESPONSE_STATUS.set(status);
        try (var write = new WireGate(HEADER_WRITE_GATE); var body = new WireGate(RESPONSE_BODY_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            write.awaitArrival();
            var running = job(user, run.instanceId());
            var observation = OBSERVED_HEADERS.get();
            assertThat(observation.status()).isEqualTo(status);
            assertThat(observation.at()).isBefore(running.timeoutAt());
            var timedOut = expireOriginalJob(user, run.instanceId());
            assertThat(timedOut.jobId()).isEqualTo(running.jobId());
            assertThat(timedOut.timeoutAt()).isEqualTo(running.timeoutAt());
            assertThat(timedOut.attempts()).isEqualTo(1);
            scheduler.runDueJobs(100);
            assertThat(hasTimelyHeader(timedOut.jobId(), status)).isFalse();
            assertThat(ownedReceipts(timedOut.jobId())).isZero();
            assertThat(httpNode(user, run.instanceId()).status()).isEqualTo(WorkflowNodeRunStatus.WAITING_SIGNAL);

            write.release();
            await(() -> hasTimelyHeader(timedOut.jobId(), status));
            scheduler.runDueJobs(100);
            assertThat(awaitNode(user, run.instanceId(), status == 202
                    ? WorkflowNodeRunStatus.SUCCEEDED : WorkflowNodeRunStatus.HANDLED_FAILURE).outputRefs())
                    .containsExactlyInAnyOrderEntriesOf(Map.of("statusCode", status, "outcome", status == 202 ? "SUCCEEDED" : "HTTP_REJECTED"));
            assertThat(httpNode(user, run.instanceId()).selectedPorts()).containsExactly(status == 202 ? "success" : "error");
            assertThat(job(user, run.instanceId()).status()).isEqualTo(AsyncJobStatus.TIMEOUT);
            assertOwnedReceiptUsesHeaderTime(timedOut.jobId());
            scheduler.runDueJobs(100);
            assertThat(ownedReceipts(timedOut.jobId())).isEqualTo(1);
            assertThat(CALLS).hasValue(1);
        }
    }

    @Test
    void expiredReceiptWindowSettlesAnOriginalTimeoutWithoutHeadersExactlyOnce() throws Exception {
        var user = context(1L);
        var flow = publish(user, "no-headers-at-timeout", profile(user).id(), "/invoke", 2);
        try (var beforeHeaders = new WireGate(RECEIVER_GATE); var result = new WireGate(TRANSPORT_RESULT_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            beforeHeaders.awaitArrival();
            var timedOut = expireOriginalJob(user, run.instanceId());
            result.awaitArrival();
            beforeHeaders.release();
            scheduler.runDueJobs(100);
            assertThat(ownedReceipts(timedOut.jobId())).isZero();
            assertThat(httpNode(user, run.instanceId()).status()).isEqualTo(WorkflowNodeRunStatus.WAITING_SIGNAL);

            awaitReceiptCutoff(timedOut);
            scheduler.runDueJobs(100);
            assertThat(awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.FAILED).outputRefs())
                    .containsExactlyEntriesOf(Map.of("outcome", "UNKNOWN"));
            result.release();
            scheduler.runDueJobs(100);
            assertThat(hasTimelyHeader(timedOut.jobId(), 202)).isFalse();
            assertThat(ownedReceipts(timedOut.jobId())).isEqualTo(1);
            assertThat(job(user, run.instanceId()).attempts()).isEqualTo(1);
            assertThat(CALLS).hasValue(1);
        }
    }

    @Test
    void pausedHeaderCannotEnterAfterTheReceiptWindowEvenBeforeReconciliation() throws Exception {
        var user = context(1L);
        var flow = publish(user, "header-after-receipt-window", profile(user).id(), "/invoke", 2);
        try (var write = new WireGate(HEADER_WRITE_GATE, 10); var result = new WireGate(TRANSPORT_RESULT_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            write.awaitArrival();
            var timedOut = expireOriginalJob(user, run.instanceId());
            assertThat(OBSERVED_HEADERS.get().at()).isBefore(timedOut.timeoutAt());
            awaitReceiptCutoff(timedOut);
            write.release();
            result.awaitArrival();
            assertThat(ownedReceipts(timedOut.jobId())).isZero();
            assertThat(hasTimelyHeader(timedOut.jobId(), 202)).isFalse();
            scheduler.runDueJobs(100);
            assertThat(awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.FAILED).outputRefs())
                    .containsExactlyEntriesOf(Map.of("outcome", "UNKNOWN"));
            assertThat(ownedReceipts(timedOut.jobId())).isEqualTo(1);
            assertThat(job(user, run.instanceId()).status()).isEqualTo(AsyncJobStatus.TIMEOUT);
            assertThat(job(user, run.instanceId()).attempts()).isEqualTo(1);
            assertThat(CALLS).hasValue(1);
        }
    }

    private io.saasforge.asynctask.core.AsyncJob expireOriginalJob(SecurityContext user, Long instanceId) throws Exception {
        await(() -> Instant.now().isAfter(job(user, instanceId).timeoutAt()));
        scheduler.runDueJobs(100);
        var timedOut = job(user, instanceId);
        assertThat(timedOut.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
        return timedOut;
    }

    private void awaitReceiptCutoff(io.saasforge.asynctask.core.AsyncJob job) throws Exception {
        await(() -> jdbc.queryForObject("select clock_timestamp() >= ?", Boolean.class,
                job.finishedAt().plusSeconds(5).atOffset(java.time.ZoneOffset.UTC)));
    }

    private int ownedReceipts(Long jobId) {
        return jdbc.queryForObject("""
                select count(*) from workflow_signal_inbox i join workflow_http_job h on i.owned_subscription_id=h.subscription_id
                where h.job_id=? and i.source_app_id=h.source_app_id and i.tenant_id=h.tenant_id
                """, Integer.class, jobId);
    }

    private io.saasforge.workflow.core.WorkflowInstance startWithTimedOutBody(SecurityContext user, String flow) throws Exception {
        failInsert("workflow_signal_inbox", "new.signal_type = 'owned:workflow-http'");
        try (var body = new WireGate(RESPONSE_BODY_GATE); var result = new WireGate(TRANSPORT_RESULT_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            body.awaitArrival();
            await(() -> hasTimelyHeader(job(user, run.instanceId()).jobId(), 202));
            result.awaitArrival();
            await(() -> Instant.now().isAfter(job(user, run.instanceId()).timeoutAt()));
            scheduler.runDueJobs(100);
            await(() -> job(user, run.instanceId()).status() == AsyncJobStatus.TIMEOUT);
            return run;
        } finally {
            clearInsertFailure("workflow_signal_inbox");
        }
    }

    @Test
    void headersSentOnlyAfterTheDeadlineDoNotReplaceAnUnknownOutcome() throws Exception {
        var user = context(1L);
        var flow = publish(user, "headers-after-deadline", profile(user).id(), "/invoke", 2);
        try (var beforeHeaders = new WireGate(RECEIVER_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            beforeHeaders.awaitArrival();
            await(() -> Instant.now().isAfter(job(user, run.instanceId()).timeoutAt()));
            beforeHeaders.release();
            assertThat(awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.FAILED).outputRefs())
                    .containsExactlyEntriesOf(Map.of("outcome", "UNKNOWN"));
            assertThat(jdbc.queryForObject("select response_headers_at is null from workflow_http_job where job_id=?",
                    Boolean.class, job(user, run.instanceId()).jobId())).isTrue();
            scheduler.runDueJobs(100);
            assertThat(job(user, run.instanceId()).attempts()).isEqualTo(1);
            assertThat(CALLS).hasValue(1);
        }
    }

    @Test
    void cancellationAfterTimelyHeadersPreventsTheResponseFromAdvancingTheRun() throws Exception {
        var user = context(1L);
        var flow = publish(user, "cancel-after-headers", profile(user).id(), "/invoke", 2);
        try (var body = new WireGate(RESPONSE_BODY_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            body.awaitArrival();
            var original = job(user, run.instanceId());
            await(() -> hasTimelyHeader(original.jobId(), 202));
            assertThat(runs.cancel(user, run.instanceId()).status()).isEqualTo(WorkflowInstanceStatus.CANCELLED);
            await(() -> job(user, run.instanceId()).finishedAt() != null);
            scheduler.runDueJobs(100);
            assertThat(httpNode(user, run.instanceId()).status()).isEqualTo(WorkflowNodeRunStatus.CANCELLED);
            assertThat(runs.listNodes(user, run.instanceId())).noneMatch(node -> node.nodeKey().endsWith("-end"));
            assertOwnedReceiptUsesHeaderTime(original.jobId());
            assertThat(CALLS).hasValue(1);
        }
    }

    private boolean hasTimelyHeader(Long jobId, int statusCode) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select coalesce(response_status_code=? and response_headers_at>=dispatched_at
                    and response_headers_at<deadline_at, false)
                from workflow_http_job where job_id=?
                """, Boolean.class, statusCode, jobId));
    }

    private void assertOwnedReceiptUsesHeaderTime(Long jobId) {
        assertThat(jdbc.queryForObject("""
                select count(*) from workflow_signal_inbox i join workflow_http_job h on i.owned_subscription_id=h.subscription_id
                where h.job_id=? and i.source_app_id=h.source_app_id and i.tenant_id=h.tenant_id
                    and i.occurred_at=h.response_headers_at and i.message_id=concat('workflow-http-job:', h.job_id, ':1')
                """, Integer.class, jobId)).isEqualTo(1);
    }

    @Test
    void revocationAfterMaterialAdmissionCommitsTheDispatchDenialWithoutWire() throws Exception {
        var user = context(1L);
        var profile = managedProfile(user);
        var flow = publish(user, "post-admission-revocation", profile.id(), "/invoke", 10);
        var slot = new AtomicReference<WireGate>();
        org.mockito.Mockito.doAnswer(call -> {
            var prepared = call.callRealMethod();
            var gate = slot.get();
            if (gate != null) { gate.waitForRelease(); }
            return prepared;
        }).when(authenticationPreparation).prepare(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        try (var gate = new WireGate(slot)) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            gate.awaitArrival();
            var job = job(user, run.instanceId());
            var reference = "async-job:" + job.jobId();
            assertThat(jdbc.queryForObject("select count(*) from credential_use_log where execution_reference=? and admission_phase='ADMITTED'",
                    Integer.class, reference)).isEqualTo(1);
            var scope = new CredentialScope(user.appId(), user.tenantId());
            var credential = credentials.get(user, scope, managedProfiles.selection(profile).credentialId());
            credentials.changeStatus(user, scope, credential.id(), credential.versionNo(), CredentialStatus.DISABLED);
            gate.release();
            assertThat(awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.HANDLED_FAILURE).outputRefs())
                    .containsExactlyEntriesOf(Map.of("outcome", "NOT_SENT"));
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_use_log where execution_reference=? and admission_phase='DENIED'
                    and outcome_code='CREDENTIAL_USE_DENIED' and actor_type='SYSTEM' and actor_id is null
                    and app_id=? and tenant_id=? and source_app_id=? and execution_tenant_id=?
                    """, Integer.class, reference, user.appId(), user.tenantId(), user.appId(), user.tenantId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from workflow_http_job where job_id=? and dispatched_at is null",
                    Integer.class, job.jobId())).isEqualTo(1);
            assertThat(CALLS).hasValue(0);
        }
    }

    @Test
    void oneSecondBudgetStartsAfterWaitingForTheOwningDatabaseLock() throws Exception {
        var user = context(1L);
        var flow = publish(user, "locked-admission", profile(user).id(), "/invoke", 1);
        var slot = new AtomicReference<WireGate>();
        org.mockito.Mockito.doAnswer(call -> {
            var gate = slot.get();
            if (gate != null && StackWalker.getInstance().walk(frames -> frames.anyMatch(frame ->
                    frame.getClassName().equals(GraphWorkflowEngine.class.getName()) && frame.getMethodName().equals("acceptAttemptResult")))) {
                gate.waitForRelease();
            }
            return call.callRealMethod();
        }).when(workflowTransactions).required(org.mockito.ArgumentMatchers.any());
        try (var gate = new WireGate(slot); var connection = dataSource.getConnection()) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            gate.awaitArrival();
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement("select id from workflow_instance where id=? for update")) {
                lock.setLong(1, run.instanceId());
                try (var row = lock.executeQuery()) { assertThat(row.next()).isTrue(); }
                gate.release();
                await(() -> jdbc.queryForObject("""
                        select count(*) from pg_stat_activity where wait_event_type='Lock' and query like '%workflow_instance%'
                        and lower(query) like '%for update%'
                        """, Integer.class) > 0);
                Thread.sleep(1200);
                assertThat(job(user, run.instanceId())).isNull();
            } finally {
                connection.commit();
            }
            awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.SUCCEEDED);
            assertThat(job(user, run.instanceId()).attempts()).isEqualTo(1);
            assertThat(CALLS).hasValue(1);
        }
    }

    @Test
    void ordinaryOwnedPrefixSignalCanPublishWakeConsumeAndExpire() throws Exception {
        var user = context(1L);
        String flowCode = "workflow-predecessor-prefixed-wait";
        publishOrdinarySignalWait(user, flowCode, 2);
        var first = runs.start(new StartWorkflowRunCommand(user, flowCode, Map.of()));
        await(() -> !runs.getRuntime(user, first.instanceId()).signalSubscriptions().isEmpty());
        var wait = runs.getRuntime(user, first.instanceId()).signalSubscriptions().getFirst();
        assertThat(engine.nextExecutionAt(user.appId(), user.tenantId(), first.instanceId())).isPresent();
        runs.receiveSignal(new ReceiveWorkflowSignalCommand(user, first.instanceId(), wait.signalType(),
                wait.correlationKey(), "ticket", Map.of(), null));
        assertThat(runs.get(user, first.instanceId()).status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
        var expiring = runs.start(new StartWorkflowRunCommand(user, flowCode, Map.of()));
        await(() -> !runs.getRuntime(user, expiring.instanceId()).signalSubscriptions().isEmpty());
        await(() -> {
            engine.expireDueWaits(user.tenantId(), expiring.instanceId(), 10);
            return runs.get(user, expiring.instanceId()).status() == WorkflowInstanceStatus.COMPLETED;
        });
        assertThat(runs.getRuntime(user, expiring.instanceId()).signalSubscriptions().getFirst().status()).isEqualTo("TIMED_OUT");
        assertThat(CALLS).hasValue(0);
    }

    @Test
    void restartsWithOrdinaryPublishedWaitsAndExactOwnedReceipts() throws Exception {
        var user = context(1L);
        String flowCode = "workflow-restarted-prefixed-wait";
        publishOrdinarySignalWait(user, flowCode, 180);
        var consume = runs.start(new StartWorkflowRunCommand(user, flowCode, Map.of()));
        var expire = runs.start(new StartWorkflowRunCommand(user, flowCode, Map.of()));
        await(() -> !runs.getRuntime(user, consume.instanceId()).signalSubscriptions().isEmpty()
                && !runs.getRuntime(user, expire.instanceId()).signalSubscriptions().isEmpty());
        var ordinary = runs.getRuntime(user, consume.instanceId()).signalSubscriptions().getFirst();
        var httpFlow = publish(user, "restarted-owned", profile(user).id(), "/invoke", 10);
        var http = runs.start(new StartWorkflowRunCommand(user, httpFlow, Map.of()));
        awaitNode(user, http.instanceId(), WorkflowNodeRunStatus.SUCCEEDED);
        var owned = jdbc.queryForObject("select subscription_id from workflow_http_job where workflow_instance_id=?",
                Long.class, http.instanceId());
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            FileParseDeliveryAdoptionFixture.migrateEmpty(flyway);
            var restored = new JdbcTemplate(source);
            copyPublishedTemplate(restored, consume.templateId());
            copyPublishedTemplate(restored, http.templateId());
            copyRows(restored, "workflow_instance", "id in (?, ?, ?)", consume.instanceId(), expire.instanceId(), http.instanceId());
            for (String table : List.of("workflow_node_run", "workflow_node_attempt", "workflow_signal_subscription",
                    "workflow_run_event", "workflow_token")) {
                copyRows(restored, table, "workflow_instance_id in (?, ?, ?)", consume.instanceId(), expire.instanceId(), http.instanceId());
            }
            copyRows(restored, "workflow_http_job", "subscription_id = ?", owned);
            copyRows(restored, "async_job", "job_id = ?", job(user, http.instanceId()).jobId());
            copyRows(restored, "workflow_signal_inbox", "owned_subscription_id = ?", owned);
            restored.update("update workflow_node_run set deadline_at=now()-interval '1 second' where workflow_instance_id=? and node_key='wait'",
                    expire.instanceId());
            var publishedSnapshot = restored.queryForObject("select to_jsonb(t)::text from workflow_template t where id=?",
                    String.class, consume.templateId());
            try (var restarted = WorkflowHttpRecoveryProbe.open(database.getJdbcUrl(), database.getUsername(), database.getPassword())) {
                assertThat(restored.queryForObject("""
                        select count(*) from flyway_schema_history where success and version <= '20261117102501'
                        """, Integer.class)).isEqualTo(2);
                assertThat(restored.queryForObject("select to_jsonb(t)::text from workflow_template t where id=?",
                        String.class, consume.templateId())).isEqualTo(publishedSnapshot);
                assertThat(restored.queryForObject("select owned from workflow_signal_subscription where id=?", Boolean.class, ordinary.id())).isFalse();
                assertThat(restored.queryForObject("select owned from workflow_signal_subscription where id=?", Boolean.class, owned)).isTrue();
                assertThat(restored.queryForObject("select count(*) from workflow_signal_inbox where owned_subscription_id=?",
                        Integer.class, owned)).isEqualTo(1);
                var restoredEngine = restarted.getBean(GraphWorkflowEngine.class);
                var restoredSignals = restarted.getBean(WorkflowSignalService.class);
                assertThat(restoredEngine.nextExecutionAt(user.appId(), user.tenantId(), consume.instanceId())).isPresent();
                restoredSignals.receiveSignal(new WorkflowSignalMessage(user.appId(), user.tenantId(), "owned:ticket",
                        ordinary.correlationKey(), "restarted-ordinary", Map.of(), Instant.now()));
                assertThat(restoredSignals.consumeSignal(user.tenantId(), consume.instanceId(), "owned:ticket",
                        ordinary.correlationKey(), "restarted-ordinary").status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
                assertThat(restoredEngine.nextExecutionAt(user.appId(), user.tenantId(), expire.instanceId())).isPresent();
                assertThat(restoredEngine.expireDueWaits(user.tenantId(), expire.instanceId(), 10)).isEqualTo(1);
                assertThat(restored.queryForObject("select status from workflow_instance where id=?", String.class, expire.instanceId()))
                        .isEqualTo("COMPLETED");
            }
        }
        assertThat(CALLS).hasValue(1);
    }

    @Test
    void ordinaryInboxCannotReplaceTheTrustedReceiptForTheSameSignalTextAndMessageId() throws Exception {
        var user = context(1L);
        var flow = publish(user, "isolated-inbox", profile(user).id(), "/invoke", 10);
        try (var gate = new WireGate(DNS_GATE)) {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            gate.awaitArrival();
            var wait = runs.getRuntime(user, run.instanceId()).signalSubscriptions().getFirst();
            String messageId = "workflow-http-job:" + job(user, run.instanceId()).jobId() + ":1";
            signals.receiveSignal(new WorkflowSignalMessage(user.appId(), user.tenantId(), wait.signalType(), wait.correlationKey(),
                    messageId, Map.of("statusCode", 299), Instant.now()));
            gate.release();
            assertThat(awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.SUCCEEDED).outputRefs()).containsEntry("statusCode", 202);
            assertThat(jdbc.queryForObject("""
                    select payload->>'statusCode' from workflow_signal_inbox where owned_subscription_id=? and message_id=?
                    """, String.class, wait.id(), messageId)).isEqualTo("202");
            assertThat(jdbc.queryForObject("""
                    select payload->>'statusCode' from workflow_signal_inbox where owned_subscription_id is null and message_id=?
                    """, String.class, messageId)).isEqualTo("299");
        }
        assertThat(CALLS).hasValue(1);
    }

    @Test
    void budgetSpentDuringWaitPersistenceCommitsAKnownRefusalWithoutAnOrphan() throws Exception {
        var user = context(1L);
        var flow = publish(user, "expired-reservation", profile(user).id(), "/invoke", 1);
        jdbc.execute("""
                create function workflow_fixture_delay_subscription() returns trigger language plpgsql as $$
                begin perform pg_sleep(1.2); return new; end $$
                """);
        jdbc.execute("""
                create trigger workflow_fixture_delay_subscription before insert on workflow_signal_subscription
                for each row when (new.owned) execute function workflow_fixture_delay_subscription()
                """);
        try {
            var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
            assertThat(awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.HANDLED_FAILURE).outputRefs())
                    .containsExactlyEntriesOf(Map.of("outcome", "NOT_SENT"));
            assertThat(job(user, run.instanceId())).isNull();
            assertThat(runs.listAttempts(user, run.instanceId())).allSatisfy(attempt ->
                    assertThat(attempt.status()).isNotEqualTo(WorkflowNodeAttemptStatus.UNKNOWN));
            assertThat(runs.getRuntime(user, run.instanceId()).signalSubscriptions().getFirst().status()).isEqualTo("TIMED_OUT");
            assertThat(CALLS).hasValue(0);
        } finally {
            jdbc.execute("drop trigger workflow_fixture_delay_subscription on workflow_signal_subscription");
            jdbc.execute("drop function workflow_fixture_delay_subscription()");
        }
    }

    private void publishOrdinarySignalWait(SecurityContext user, String flowCode, int timeout) {
        var graph = new WorkflowGraphDefinition(List.of(new WorkflowGraphEdge("start-wait", "start", "success", "wait", Map.of()),
                new WorkflowGraphEdge("wait-success", "wait", "success", "end", Map.of()),
                new WorkflowGraphEdge("wait-timeout", "wait", "timeout", "timed-out", Map.of())), Map.of(), Map.of());
        var draft = templates.createDraft(new CreateWorkflowTemplateDraftCommand(user, MetadataScope.TENANT, flowCode,
                "Ordinary signal fixture", WorkflowFlowMode.GRAPH, List.of(node("start", WorkflowNodeType.START, Map.of()),
                node("wait", WorkflowNodeType.WAIT, Map.of("wait", Map.of("mode", "SIGNAL", "signalType", "owned:ticket",
                        "inputSchema", Map.of(), "timeoutSeconds", timeout, "timeoutPort", "timeout"))),
                node("end", WorkflowNodeType.END, Map.of()), node("timed-out", WorkflowNodeType.END, Map.of())), graph));
        publish(user, draft);
    }

    private void copyRows(JdbcTemplate target, String table, String condition, Object... ids) {
        var rows = jdbc.queryForList("select to_jsonb(stored)::text from " + table + " stored where " + condition, String.class, ids);
        for (String row : rows) {
            target.update("insert into " + table + " select * from json_populate_record(null::" + table + ", ?::json)", row);
        }
    }

    private void copyPublishedTemplate(JdbcTemplate target, Long id) {
        var snapshot = jdbc.queryForObject("select to_jsonb(t)::text from workflow_template t where id=?", String.class, id);
        target.update("""
                insert into workflow_template
                select * from json_populate_record(null::workflow_template, (?::jsonb || jsonb_build_object(
                    'status','DRAFT','compiled_payload','{}'::jsonb,'content_hash',null,'published_at',null,'published_by',null,
                    'updated_at',?::jsonb->'created_at','updated_by_type',?::jsonb->'created_by_type',
                    'updated_by_id',?::jsonb->'created_by_id','updated_execution_reference',?::jsonb->'created_execution_reference',
                    'version_no',0))::json)
                """, snapshot, snapshot, snapshot, snapshot, snapshot);
        target.update("""
                update workflow_template t set (status,compiled_payload,content_hash,published_at,published_by,updated_at,
                    updated_by_type,updated_by_id,updated_execution_reference,version_no) =
                    (r.status,r.compiled_payload,r.content_hash,r.published_at,r.published_by,r.updated_at,
                    r.updated_by_type,r.updated_by_id,r.updated_execution_reference,r.version_no)
                from json_populate_record(null::workflow_template, ?::json) r where r.id=t.id
                """, snapshot);
        assertThat(target.queryForObject("select to_jsonb(t)::text from workflow_template t where id=?", String.class, id))
                .isEqualTo(snapshot);
    }
    @Test
    void publishesAndRunsToolOutputMappingsIntoHttpRequest() throws Exception {
        var user = context(1L);
        var owner = AgentMetadataOwners.fromCoordinates(user.appId(), user.tenantId());
        var profile = profile(user);
        long parentId = com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var now = Instant.now();
        var schema = jsonMapper.readTree("""
                {"type":"object","required":["route","text"],"properties":{"route":{"type":"string"},"text":{"type":"string"}}}
                """);
        var empty = jsonMapper.createObjectNode();
        capabilities.insert(new AgentCapability(parentId, owner, FIXTURE_TOOL, "Workflow route fixture",
                AgentCapabilityKind.TOOL, AgentCapabilityStatus.ACTIVE, user.actor().actorId(), now, user.actor().actorId(), now, 0));
        capabilities.insertVersion(new AgentCapabilityVersion(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), owner, parentId,
                AgentCapabilityRef.of(FIXTURE_TOOL, 1), AgentCapabilityKind.TOOL, AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE, jsonMapper.readTree("{\"type\":\"object\"}"), schema,
                AgentDataClassification.PUBLIC, Set.of("workflow:run:start"), Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER), Set.of("agent-runtime"), AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE, AgentCapabilityIdempotencyMode.IDEMPOTENT, empty, empty, 5000, 4096, 4096,
                null, "a".repeat(64), user.actor().actorId(), now, null, null, now, now, 0));
        String flow = "workflow-http-from-tool";
        var graph = new WorkflowGraphDefinition(List.of(
                new WorkflowGraphEdge("start-tool", "start", "success", "tool", Map.of()),
                new WorkflowGraphEdge("tool-http", "tool", "success", "request", Map.of(
                        "requestPath", Map.of("source", "$.output.route", "required", true),
                        "payload", Map.of("source", "$.output.text", "required", true))),
                new WorkflowGraphEdge("http-ok", "request", "success", "end", Map.of()),
                new WorkflowGraphEdge("http-rejected", "request", "error", "failure-end", Map.of())), Map.of(), Map.of());
        var draft = templates.createDraft(new CreateWorkflowTemplateDraftCommand(user, MetadataScope.TENANT, flow,
                "Mapped TOOL to HTTP fixture", WorkflowFlowMode.GRAPH, List.of(node("start", WorkflowNodeType.START,
                        Map.of("startInput", Map.of("schemaVersion", 1, "mode", "EMPTY", "fields", List.of()))),
                node("tool", WorkflowNodeType.TOOL, Map.of("capabilityCode", FIXTURE_TOOL, "capabilityVersion", 1, "successPort", "success")),
                node("request", WorkflowNodeType.HTTP, Map.of("http", Map.of("profileId", profile.id().toString(), "method", "POST",
                        "pathInput", "requestPath", "bodyInput", "payload", "timeoutSeconds", 10))),
                node("end", WorkflowNodeType.END, Map.of()), node("failure-end", WorkflowNodeType.END, Map.of())), graph));
        assertThat(templates.validateDraft(user, draft).errors()).isEmpty();
        publish(user, draft);
        var run = runs.start(new StartWorkflowRunCommand(user, flow, Map.of()));
        await(() -> runs.listNodes(user, run.instanceId()).stream().anyMatch(node -> node.nodeType() == WorkflowNodeType.HTTP));
        assertThat(awaitNode(user, run.instanceId(), WorkflowNodeRunStatus.SUCCEEDED).selectedPorts()).containsExactly("success");
        assertThat(CALLS).hasValue(1);
        assertThat(REQUEST_BODY).hasValue("\"from scoped tool\"");
    }

    @Test
    void otherAppCanUseItsOwnProfileWhileTenantAndAppOwnershipStayOnTheJob() throws Exception {
        var appOne = context(1L);
        var appTwo = context(2L);
        var first = profile(appOne);
        var second = profile(appTwo);
        var appDraft = draft(appTwo, MetadataScope.APP, "workflow-http-app-two",
                Map.of("profileId", second.id().toString(), "method", "POST", "path", "/invoke", "timeoutSeconds", 10),
                Map.of(), Map.of());
        assertThat(appDraft.tenantId()).isNull();
        publish(appTwo, appDraft);
        var run = runs.start(new StartWorkflowRunCommand(appTwo, appDraft.flowCode(), Map.of()));
        awaitNode(appTwo, run.instanceId(), WorkflowNodeRunStatus.SUCCEEDED);
        var job = job(appTwo, run.instanceId());
        assertThat(job.sourceAppId()).isEqualTo(2L);
        assertThat(job.tenantId()).isEqualTo(1L);
        assertThat(jobs.findById(1L, 1L, job.jobId())).isEmpty();
        assertThat(jobs.findById(2L, 2L, job.jobId())).isEmpty();
        assertThatThrownBy(() -> publish(appTwo, "app-two-wrong", first.id(), "/invoke", 10))
                .isInstanceOf(WorkflowTemplateValidationException.class);
        assertThat(CALLS).hasValue(1);
    }

    @Test
    void mapsPublishedInputAliasesIntoTheRequestAndDeniesAnOutOfPolicyMappedPath() throws Exception {
        var user = context(1L);
        var profile = profile(user);
        var start = Map.<String, Object>of("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields", List.of(
                Map.of("path", "route", "type", "STRING", "required", true, "nullable", false),
                Map.of("path", "message", "type", "STRING", "required", true, "nullable", false))));
        var http = Map.<String, Object>of("profileId", profile.id().toString(), "method", "POST",
                "pathInput", "requestPath", "bodyInput", "payload", "timeoutSeconds", 10);
        var aliases = Map.<String, Object>of("requestPath", Map.of("source", "$.route", "required", true),
                "payload", Map.of("source", "$.message", "required", true));
        var draft = draft(user, "workflow-http-mapped", http, start, aliases);
        publish(user, draft);
        var sent = runs.start(new StartWorkflowRunCommand(user, draft.flowCode(), Map.of("route", "/invoke", "message", "mapped")));
        awaitNode(user, sent.instanceId(), WorkflowNodeRunStatus.SUCCEEDED);
        assertThat(REQUEST_BODY).hasValue("\"mapped\"");
        var denied = runs.start(new StartWorkflowRunCommand(user, draft.flowCode(), Map.of("route", "/other", "message", "denied")));
        assertThat(awaitNode(user, denied.instanceId(), WorkflowNodeRunStatus.HANDLED_FAILURE).outputRefs())
                .containsExactlyEntriesOf(Map.of("outcome", "NOT_SENT"));
        assertThat(CALLS).hasValue(1);
    }

    @Test
    @EnabledIfSystemProperty(named = "saasforge.workflow.http.browser", matches = ".+")
    void servesAnIsolatedBackendForRoleGatedBrowserAcceptance() throws Exception {
        var user = context(1L);
        var profile = profile(user);
        var draft = draft(user, "workflow-http-browser", Map.of("method", "POST", "path", "/invoke", "timeoutSeconds", 10),
                Map.of("startInput", Map.of("schemaVersion", 1, "mode", "EMPTY", "fields", List.of())), Map.of());
        String password = "Synthetic-" + UUID.randomUUID();
        String fixture = "test:WorkflowHttpBrowser";
        jdbc.update("""
                update sys_user set password_hash=?, updated_at=now(), updated_execution_reference=?,
                    version_no=version_no+1 where id in (1, 90002)
                """, passwords.hash(password), fixture);
        jdbc.update("""
                update sys_app_client set allowed_origins='["http://127.0.0.1:18963"]'::jsonb
                where client_code='platform-admin-web'
                """);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(90721,1,'WORKFLOW_FIXTURE_EDITOR','Workflow fixture editor','INTERNAL','ACTIVE',now(),now())
                """);
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(90722,90002,1,'ACTIVE',now(),now())");
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(90723,1,90002,90721,now())");
        jdbc.update("""
                insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at)
                select 90724+row_number() over (order by id),1,90721,id,now() from sys_permission
                where permission_code in ('workflow:template:edit','workflow:template:publish') and metadata_scope='GLOBAL'
                """);
        jdbc.update("insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at) values(90727,1,'workflow:template','ALL',now(),now()) on conflict do nothing");
        jdbc.update("""
                insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at)
                select 90728,1,90721,id,now() from sys_data_scope where tenant_id=1 and resource_code='workflow:template' and scope_type='ALL'
                """);
        var ready = Path.of(System.getProperty("saasforge.workflow.http.browser"));
        var done = Path.of(ready + ".done");
        Files.deleteIfExists(done);
        Files.createFile(ready, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            Files.writeString(ready, new tools.jackson.databind.json.JsonMapper().writeValueAsString(Map.of(
                    "port", port, "password", password, "profileId", profile.id().toString(),
                    "profileCode", profile.profileCode(), "flowCode", draft.flowCode(), "version", draft.version())));
            long deadline = System.nanoTime() + Duration.ofMinutes(12).toNanos();
            while (!Files.exists(done) && System.nanoTime() < deadline) { Thread.sleep(100); }
            assertThat(Files.exists(done)).isTrue();
            assertThat(CALLS).hasValue(1);
        } finally {
            Files.deleteIfExists(ready);
        }
    }

    private String publish(SecurityContext user, String name, Long profileId, String path, int timeout) {
        var draft = draft(user, "workflow-http-" + name, Map.of("profileId", profileId.toString(), "method", "POST",
                "path", path, "headers", Map.of("content-type", "application/json"),
                "body", Map.of("text", "fixture"), "timeoutSeconds", timeout), Map.of(), Map.of());
        publish(user, draft);
        return draft.flowCode();
    }

    private WorkflowTemplate draft(SecurityContext user, String flowCode, Map<String, Object> request,
            Map<String, Object> start, Map<String, Object> mapping) {
        return draft(user, MetadataScope.TENANT, flowCode, request, start, mapping);
    }

    private HttpResponse<String> createDraftHttp(SecurityContext user, String code, Map<String, Object> request)
            throws Exception {
        var nodes = List.of(node("start", WorkflowNodeType.START, Map.of()), node("request", WorkflowNodeType.HTTP, Map.of("http", request)),
                node("end", WorkflowNodeType.END, Map.of()));
        var payload = Map.of("metadataScope", "TENANT", "flowName", "Workflow draft safety fixture", "flowMode", "GRAPH",
                "nodes", nodes, "graphDefinition", new WorkflowGraphDefinition(List.of(
                        new WorkflowGraphEdge("start-request", "start", "success", "request", Map.of()),
                        new WorkflowGraphEdge("request-end", "request", "success", "end", Map.of())), Map.of(), Map.of()));
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/api/v1/workflow/templates/" + code + "/drafts"))
                .header("Authorization", "Bearer " + authTokens.issueToken(user).accessToken())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(payload))).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private WorkflowTemplate draft(SecurityContext user, MetadataScope scope, String flowCode, Map<String, Object> request,
            Map<String, Object> start, Map<String, Object> mapping) {
        return templates.createDraft(new CreateWorkflowTemplateDraftCommand(user, scope, flowCode,
                "Workflow HTTP fixture", WorkflowFlowMode.GRAPH, List.of(
                    node("start", WorkflowNodeType.START, start),
                    node("request", WorkflowNodeType.HTTP, Map.of("http", request)),
                    node("success-end", WorkflowNodeType.END, Map.of()),
                    node("failure-end", WorkflowNodeType.END, Map.of())),
                new WorkflowGraphDefinition(List.of(
                    new WorkflowGraphEdge("start-request", "start", "success", "request", mapping),
                    new WorkflowGraphEdge("request-ok", "request", "success", "success-end", Map.of()),
                    new WorkflowGraphEdge("request-failure", "request", "error", "failure-end", Map.of())),
                    Map.of("maxNodeExecutions", 20), Map.of())));
    }

    private void publish(SecurityContext user, WorkflowTemplate draft) {
        var scope = draft.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT;
        var prepared = templates.preparePublish(user, draft.flowCode(), draft.version(), scope);
        templates.publish(user, draft.flowCode(), draft.version(), scope, prepared.authoringDigest(), prepared.revisionDigest());
    }

    private HttpEndpointProfile profile(SecurityContext user) {
        return profiles.create(user, new CreateHttpEndpointProfileCommand(user.appId(), user.tenantId(),
                "workflow-" + UUID.randomUUID(), "Workflow HTTP fixture", origin(), List.of("/invoke"),
                Set.of("POST"), Set.of("content-type"), true, HttpAuthType.NONE, HttpAuthenticationBinding.empty(),
                Duration.ofSeconds(20), user.actor().actorId()));
    }

    private HttpEndpointProfile managedProfile(SecurityContext user) {
        var credential = credentials.create(user, new CreateCredentialCommand(new CredentialScope(user.appId(), user.tenantId()),
                "workflow-" + UUID.randomUUID(), "Workflow synthetic key", new CredentialMaterial.ApiKey(FIXTURE_KEY), null));
        return managedProfiles.create(user, new SaveHttpProfileCommand("workflow-" + UUID.randomUUID(),
                "Workflow managed fixture", origin(), List.of("/invoke"), Set.of("POST"), Set.of("content-type"), true,
                HttpAuthType.API_KEY, new HttpAuthOptions("X-Workflow-Key", null, List.of(), null, null),
                new HttpCredentialSelection(credential.id(), null, null, Set.of(), null), Duration.ofSeconds(10), null));
    }

    private static URI origin() { return URI.create("https://127.0.0.1:" + RECEIVER.getAddress().getPort()); }

    private WorkflowNodeRun httpNode(SecurityContext user, Long instanceId) {
        return runs.listNodes(user, instanceId).stream().filter(node -> node.nodeType() == WorkflowNodeType.HTTP)
                .findFirst().orElseThrow();
    }

    private WorkflowNodeRun awaitNode(SecurityContext user, Long instanceId, WorkflowNodeRunStatus expected) throws Exception {
        await(() -> httpNode(user, instanceId).status() == expected);
        return httpNode(user, instanceId);
    }

    private static void await(java.util.function.BooleanSupplier test) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (!test.getAsBoolean() && System.nanoTime() < deadline) { Thread.sleep(25); }
        assertThat(test.getAsBoolean()).isTrue();
    }

    private io.saasforge.asynctask.core.AsyncJob job(SecurityContext user, Long instanceId) {
        var ids = jdbc.queryForList("select job_id from workflow_http_job where workflow_instance_id=?", Long.class, instanceId);
        return ids.isEmpty() ? null : jobs.findById(user.tenantId(), user.appId(), ids.getFirst()).orElseThrow();
    }

    private static void reconcileInFreshProcess() throws Exception {
        var log = Files.createTempFile("workflow-http-recovery-", ".log");
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Process process = new ProcessBuilder(java, "-cp", classpath, WorkflowHttpRecoveryProbe.class.getName(),
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertThat(process.waitFor(70, TimeUnit.SECONDS)).as("fresh recovery process exited").isTrue();
            assertThat(process.exitValue()).as(Files.readString(log)).isZero();
        } finally {
            if (process.isAlive()) { process.destroyForcibly().waitFor(); }
            Files.deleteIfExists(log);
        }
    }

    private void failInsert(String table, String predicate) {
        jdbc.execute("create function workflow_http_fixture_failure() returns trigger language plpgsql as $$ begin "
                + "if " + predicate + " then raise exception 'fixture transaction failure'; end if; return new; end $$");
        jdbc.execute("create trigger workflow_http_fixture_failure before insert on " + table
                + " for each row execute function workflow_http_fixture_failure()");
    }

    private void clearInsertFailure(String table) {
        jdbc.execute("drop trigger workflow_http_fixture_failure on " + table);
        jdbc.execute("drop function workflow_http_fixture_failure()");
    }

    private static WorkflowNodeTemplate node(String key, WorkflowNodeType type, Map<String, Object> config) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, key, 10, true,
                Map.of(), Map.of(), config, Map.of());
    }

    private static HttpsServer receiver() {
        try {
            var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(TLS.sslContext()));
            server.createContext("/invoke", exchange -> {
                try (exchange) {
                    CALLS.incrementAndGet();
                    int bytes = RESPONSE_BYTES.get();
                    byte[] body = bytes > 0 ? new byte[bytes] : "fixture response".getBytes(StandardCharsets.UTF_8);
                    REQUEST_BODY.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    REQUEST_CREDENTIAL.set(exchange.getRequestHeaders().getFirst("X-Workflow-Key"));
                    var gate = RECEIVER_GATE.get();
                    if (gate != null) { gate.waitForRelease(); }
                    int status = RESPONSE_STATUS.get();
                    if (status != 0) {
                        if (bytes < 0) { exchange.getResponseHeaders().set("Connection", "close"); }
                        exchange.sendResponseHeaders(status, bytes < 0 ? body.length + 100 : body.length);
                        var bodyGate = RESPONSE_BODY_GATE.get();
                        if (bodyGate != null) {
                            exchange.getResponseBody().flush();
                            bodyGate.waitForRelease();
                        }
                        exchange.getResponseBody().write(body);
                    }
                }
            });
            server.start();
            return server;
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static final class WireGate implements AutoCloseable {
        private final AtomicReference<WireGate> slot;
        private final int seconds;
        private final CountDownLatch arrived = new CountDownLatch(1);
        private final CountDownLatch resume = new CountDownLatch(1);

        private WireGate(AtomicReference<WireGate> slot) { this(slot, 7); }
        private WireGate(AtomicReference<WireGate> slot, int seconds) {
            this.slot = slot;
            this.seconds = seconds;
            slot.set(this);
        }
        void awaitArrival() throws InterruptedException { assertThat(arrived.await(6, TimeUnit.SECONDS)).isTrue(); }
        void release() { resume.countDown(); }
        void waitForRelease() {
            arrived.countDown();
            try {
                if (!resume.await(seconds, TimeUnit.SECONDS)) { throw new IllegalStateException("Fixture wire gate expired"); }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        @Override public void close() { slot.compareAndSet(this, null); release(); }
    }

    private record ObservedHeaders(int status, Instant at) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class ControlledNetwork {
        @Bean CapabilityExecutor controlledWorkflowTool(tools.jackson.databind.ObjectMapper mapper) {
            return new CapabilityExecutor() {
                @Override public AgentCapabilityExecutionTarget executionTarget() { return AgentCapabilityExecutionTarget.LOCAL_TRUSTED; }
                @Override public boolean supports(AgentCapabilityVersion version) { return FIXTURE_TOOL.equals(version.ref().capabilityCode()); }
                @Override public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
                    var output = mapper.createObjectNode().put("route", "/invoke").put("text", "from scoped tool");
                    return new CapabilityExecuted(command.toolCallId(), output, AgentCanonicalJson.sha256Hex(output),
                            new AgentUsageDelta(Map.of()), false);
                }
            };
        }
        @Bean HttpDnsResolver controlledWorkflowDns() {
            return (host, timeout) -> {
                if (!"127.0.0.1".equals(host)) { throw new IllegalArgumentException("Fixture host denied"); }
                var gate = DNS_GATE.get();
                if (gate != null) { gate.waitForRelease(); }
                return List.of(InetAddress.getByName(host));
            };
        }
        @Bean HttpTransport controlledWorkflowHttpTransport(Clock clock) {
            var delegate = new PinnedHttpTransport(new BoundedPinnedHttpTransport(TLS.sslContext()), clock);
            return request -> {
                try {
                    var headerGate = HEADER_WRITE_GATE.get();
                    if (headerGate == null || request.responseHeaders() == null) { return delegate.send(request); }
                    var gated = new HttpTransport.Request(request.uri(), request.method(), request.headers(), request.body(),
                            request.approvedAddresses(), request.timeout(), request.maxResponseBytes(), request.responseHeaderNames(),
                            request.tlsContext(), request.retainResponseStatusOnBodyFailure(), (status, observedAt) -> {
                                OBSERVED_HEADERS.set(new ObservedHeaders(status, observedAt));
                                headerGate.waitForRelease();
                                request.responseHeaders().receive(status, observedAt);
                            });
                    return delegate.send(gated);
                }
                finally {
                    var gate = TRANSPORT_RESULT_GATE.get();
                    if (gate != null) { gate.waitForRelease(); }
                }
            };
        }
    }
}
