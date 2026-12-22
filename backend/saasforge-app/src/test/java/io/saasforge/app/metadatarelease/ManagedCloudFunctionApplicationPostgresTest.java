package io.saasforge.app.metadatarelease;

import com.aliyun.fc20230330.models.CreateSessionRequest;
import com.aliyun.fc20230330.models.CreateSessionResponse;
import com.aliyun.fc20230330.models.GetSessionResponse;
import com.aliyun.fc20230330.models.ListSessionsOutput;
import com.aliyun.fc20230330.models.ListSessionsResponse;
import com.aliyun.fc20230330.models.Session;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.adapter.remote.DirectHttpRemoteFunctionInvoker;
import io.saasforge.managedfunction.adapter.session.aliyun.AliyunFcSessionApi;
import io.saasforge.managedfunction.adapter.session.aliyun.AliyunFcSessionApiFactory;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionRoutePublisher;
import io.saasforge.managedfunction.application.ManagedFunctionRouteValidator.TargetDraft;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionProperties;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.adapter.remote.ManagedFunctionEndpointPolicy;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.QuerySandboxOperationResultCommand;
import io.saasforge.sandbox.application.ReconcileSandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxProviderOperationCompletion;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProfileCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProviderRouteCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishTemplateCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigActor;
import io.saasforge.sandbox.cloudfunction.CloudFunctionProviderBindingCodec;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@Import(ManagedCloudFunctionApplicationPostgresTest.ControlledProviders.class)
@TestPropertySource(properties = {
        "saasforge.sandbox.enabled=true", "saasforge.sandbox.cloud-function.enabled=true", "saasforge.sandbox.maintenance.enabled=false",
        "saasforge.sandbox.credentials.active-key-version=fixture",
        "saasforge.sandbox.credentials.keys-by-version.fixture=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "saasforge.credential.keyring.active-version=fixture",
        "saasforge.credential.keyring.keys.fixture=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "saasforge.managed-function.trusted-internal-hosts[0]=127.0.0.1",
        "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration"
})
class ManagedCloudFunctionApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    private static final String FUNCTION = "sandbox.protocol.dispatch";
    private static final String OLD_ACCOUNT = "111111111";
    private static final String CONTROL_KEY = "fixture-cloud-control-id";
    private static final String RUNTIME_KEY = "fixture-cloud-runtime-bearer";
    private static final CopyOnWriteArrayList<String> CONTROL = new CopyOnWriteArrayList<>();
    private static final Instant PROVIDER_CREATED_AT = Instant.now().minusSeconds(5);
    private static final AtomicReference<String> SESSION = new AtomicReference<>();
    private static final java.util.concurrent.atomic.AtomicBoolean LOSE_CREATE_RUNTIME = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean LOSE_RESTORE_RUNTIME = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean OLD_RUNTIME = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean CREATE_ACTIVE = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean LOSE_RESUME_CONTROL = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.ConcurrentHashMap<String, String> FC_SESSIONS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicBoolean LOSE_PAUSE_CONTROL = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean CHANGE_INSPECTED_CONTAINER = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean CHANGE_INSPECTED_SESSION = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean ABSENT_INSPECTED_SESSION = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean LOSE_KILL_CONTROL = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean LOSE_INSPECTION = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean RUNTIME_OFFLINE = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean STOP_AFTER_PREPARE = new java.util.concurrent.atomic.AtomicBoolean();
    private static final AtomicReference<Exception> CONTROL_FAILURE = new AtomicReference<>();
    private static final CopyOnWriteArrayList<String> RUNTIME_STAGES = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<String> RUNTIME_ACTIONS = new CopyOnWriteArrayList<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, RuntimeReceipt> RUNTIME_RECEIPTS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final AtomicReference<JsonNode> RUNTIME_INPUT = new AtomicReference<>();
    private static final AtomicReference<List<String>> RUNTIME_HEADERS = new AtomicReference<>();
    private static final ControlledHttpsIdentity TLS = ControlledHttpsIdentity.create(List.of("sandbox-runtime-fixture.test"));
    private static final HttpsServer SERVER = runtime();

    @Autowired SandboxConfigurationService configurations;
    @Autowired SandboxGateway sandbox;
    @Autowired CredentialManagementService credentials;
    @Autowired io.saasforge.credential.core.service.CredentialBindingService credentialBindings;
    @Autowired ManagedFunctionRoutePublisher functions;
    @Autowired ManagedFunctionProperties functionProperties;
    @Autowired ManagedFunctionService unbound;
    @Autowired io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCodec runtimeCodec;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeClient runtimeClient;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.sandbox.application.SandboxOperationAcceptanceService acceptance;

    @AfterAll static void stop() { SERVER.stop(0); TLS.close(); }

    @Test
    void actualSandboxJobRecoversOriginalControlAfterProfileRotationAndUsesSeparateRuntimeBearer() {
        var manager = context(1L);
        var rejected = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(invocation -> {
            io.saasforge.sandbox.provider.SandboxProviderRequestContext context = invocation.getArgument(0);
            io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest request = invocation.getArgument(1);
            io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTransport transport = invocation.getArgument(2);
            var encoded = runtimeCodec.encode(context, request);
            var json = JsonContractSupport.strictMapper();
            var body = (tools.jackson.databind.node.ObjectNode) json.readTree(encoded.body());
            var badHealth = new io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCall("HEALTH", encoded.body(),
                    encoded.deadline(), context.preparedBinding().digest(), null);
            assertThatThrownBy(() -> transport.exchange(badHealth)).hasMessageContaining("MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
            var mutated = body.deepCopy();
            ((tools.jackson.databind.node.ObjectNode) mutated.path("payload")).put("networkAllowed", true);
            var badPayload = new io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCall(encoded.operationType(),
                    json.writeValueAsBytes(mutated), encoded.deadline(), encoded.canonicalRequestDigest(), encoded.traceParent().orElse(null));
            assertThatThrownBy(() -> transport.exchange(badPayload)).hasMessageContaining("MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
            var wrongCaller = body.deepCopy().put("sourceAppId", "2");
            var badCaller = new io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCall(encoded.operationType(),
                    json.writeValueAsBytes(wrongCaller), encoded.deadline(), encoded.canonicalRequestDigest(), encoded.traceParent().orElse(null));
            assertThatThrownBy(() -> transport.exchange(badCaller)).hasMessageContaining("MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
            rejected.addAndGet(3);
            var result = invocation.callRealMethod();
            if ("PREPARE".equals(body.path("payload").path("sessionReplacementStage").asText())
                    && STOP_AFTER_PREPARE.getAndSet(false)) throw new IllegalStateException("fixture stopped after verified PREPARE");
            return result;
        }).when(runtimeClient).execute(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        var owner = CredentialScope.app(manager.appId());
        var key = credentials.create(manager, new CreateCredentialCommand(owner, "fc-control", "Fixture control",
                new CredentialMaterial.CloudAccessKey(CredentialMaterial.CloudVendor.ALIYUN, CONTROL_KEY, "fixture-fc-secret", null, null), null));
        var runtime = credentials.create(manager, new CreateCredentialCommand(owner, "fc-runtime", "Fixture runtime",
                new CredentialMaterial.BearerToken(RUNTIME_KEY, null), null));
        var profile = profile(OLD_ACCOUNT, key.id());
        functionProperties.setControlPlanes(Map.of("fixture", profile));
        var target = new TargetDraft("primary", ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, "fixture", "cn-hongkong", "sandbox", "stable",
                URI.create("https://127.0.0.1:" + SERVER.getAddress().getPort() + "/invoke"),
                ManagedFunctionSessionRouting.header("X-Fc-Session-Id"), Duration.ofSeconds(10));
        var secondTarget = new TargetDraft("secondary", ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, "fixture", "cn-hongkong", "sandbox", "stable",
                target.endpoint(), ManagedFunctionSessionRouting.header("X-Fc-Session-Id"), Duration.ofSeconds(10));
        var underlying = functions.publish(manager.appId(), FUNCTION, FUNCTION, MetadataScope.APP, "v1", List.of(target, secondTarget), 0L, 1L);
        assertThatThrownBy(() -> unbound.invoke(new ManagedFunctionInvokeCommand(FUNCTION, InvocationMode.SYNC,
                Map.of(), "bare", "no-job", "1", "1", null))).hasMessageContaining("BOUND_AUTHORITY_REQUIRED");
        var actor = new SandboxConfigActor(manager.actor().actorType(), manager.actor().actorId());
        configurations.publishTemplate(new PublishTemplateCommand(manager.appId(), MetadataScope.GLOBAL, "managed-cloud", 1,
                SandboxOwnedApplicationPostgresTest.TEMPLATE, true, 0L, actor));
        configurations.publishProfile(new PublishProfileCommand(manager.appId(), MetadataScope.GLOBAL, "managed-cloud", 1,
                600L, false, false, true, 0L, actor));
        String snapshot = """
                {"functionCode":"sandbox.protocol.dispatch","runtimeCredentialReference":"fixture-bearer","workspaceBinding":"persistent"}
                """.strip();
        assertThatThrownBy(() -> configurations.publishProviderRoute(route(manager, actor, snapshot, key.id())))
                .hasMessageContaining("MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
        var otherApp = context(2L);
        var foreign = credentials.create(otherApp, new CreateCredentialCommand(CredentialScope.app(2L), "foreign-runtime",
                "Other App runtime", new CredentialMaterial.BearerToken("fixture-other-app-runtime", null), null));
        assertThatThrownBy(() -> configurations.publishProviderRoute(route(manager, actor, snapshot, foreign.id())))
                .hasMessageContaining("MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
        profile.setDynamicWorkspaceMount(false);
        assertThatThrownBy(() -> configurations.publishProviderRoute(route(manager, actor, snapshot, runtime.id())))
                .hasMessageContaining("persistent workspace");
        assertThat(CONTROL).isEmpty();
        profile.setDynamicWorkspaceMount(true);
        profile.setSessionIsolationEnabled(false);
        assertThatThrownBy(() -> configurations.publishProviderRoute(route(manager, actor, snapshot, runtime.id())))
                .hasMessageContaining("session isolation must be enabled");
        profile.setSessionIsolationEnabled(true);
        var scope = new SandboxRuntimeScope(1L, 1L);
        var draft = configurations.checkRoute(scope, MetadataScope.APP, MetadataScope.GLOBAL, "managed-cloud", 1,
                "cloud-function", CloudFunctionProviderBindingCodec.PROTOCOL_VERSION, snapshot, true, manager, runtime.id(), null);
        assertThat(draft.healthy()).as(draft.safeMessage()).isTrue();
        assertThat(CONTROL).containsExactly("LIST:" + OLD_ACCOUNT);
        assertThat(RUNTIME_INPUT.get()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from sandbox_provider_route where code='managed-cloud'", Long.class)).isZero();
        assertThat(jdbc.queryForList("""
                select binding.status from managed_function_credential_slot slot join credential_binding binding on binding.id=slot.binding_id
                where slot.app_id=1 and slot.sandbox_route_id is null
                """, String.class)).containsExactly("UNBOUND");
        CONTROL.clear();

        var published = configurations.publishProviderRoute(route(manager, actor, snapshot, runtime.id()));
        var check = configurations.checkRoute(scope, MetadataScope.APP, MetadataScope.GLOBAL, "managed-cloud", 1,
                "cloud-function", CloudFunctionProviderBindingCodec.PROTOCOL_VERSION, snapshot, true, manager, null, published.id());
        assertThat(check.healthy()).as(check.safeMessage()).isTrue();
        assertThat(CONTROL).containsExactly("LIST:" + OLD_ACCOUNT);
        CONTROL.clear();
        var reused = configurations.checkRoute(scope, MetadataScope.APP, MetadataScope.GLOBAL, "managed-cloud", 1,
                "cloud-function", CloudFunctionProviderBindingCodec.PROTOCOL_VERSION, snapshot, true, manager, runtime.id(), null);
        assertThat(reused.healthy()).as(reused.safeMessage()).isTrue();
        assertThat(CONTROL).containsExactly("LIST:" + OLD_ACCOUNT);
        assertThat(RUNTIME_INPUT.get()).isNull();
        assertThat(jdbc.queryForObject("""
                select count(*) from managed_function_credential_slot where app_id=1 and sandbox_route_id is null
                """, Long.class)).isEqualTo(1);
        CONTROL.clear();
        var instance = sandbox.create(new CreateSandboxCommand(scope, SandboxActorRef.sysUser(1L), "TEST", "managed-unknown",
                "managed-cloud", 1, "managed-cloud", 1, "managed-cloud", 1, "managed-unknown"));
        await().atMost(Duration.ofSeconds(18)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select status from sandbox_operation where sandbox_id=?", String.class, instance.sandboxId()))
                        .isEqualTo("UNKNOWN"));
        Long operation = jdbc.queryForObject("select id from sandbox_operation where sandbox_id=?", Long.class, instance.sandboxId());
        assertThat(CONTROL).containsExactly("CREATE:" + OLD_ACCOUNT);
        assertThat(RUNTIME_INPUT.get()).isNull();

        functionProperties.setControlPlanes(Map.of("fixture", profile("222222222", key.id())));
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), operation));
        await().atMost(Duration.ofSeconds(18)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select status from sandbox_operation where id=?", String.class, operation)).isEqualTo("SUCCEEDED"));
        assertThat(CONTROL).containsExactly("CREATE:" + OLD_ACCOUNT, "INSPECT:" + OLD_ACCOUNT, "INSPECT:" + OLD_ACCOUNT);
        assertThat(RUNTIME_HEADERS.get()).containsExactly("Bearer " + RUNTIME_KEY, SESSION.get());
        assertThat(RUNTIME_INPUT.get().path("operationId").asText()).isEqualTo(operation.toString());
        assertThat(RUNTIME_INPUT.get().path("sourceAppId").asText()).isEqualTo("1");
        assertThat(RUNTIME_INPUT.get().path("tenantId").asText()).isEqualTo("1");
        assertThat(jdbc.queryForObject("select idempotency_key from sandbox_operation where id=?", String.class, operation))
                .isEqualTo("managed-unknown");
        assertThat(jdbc.queryForObject("select jsonb_array_length(control_dispatches) from sandbox_operation where id=?", Integer.class, operation))
                .isEqualTo(2);
        assertThat(jdbc.queryForList("""
                select distinct binding.use_purpose from credential_use_log usage
                join credential_binding binding on binding.id=usage.binding_id
                where usage.consumer_type='MANAGED_FUNCTION' and usage.execution_scope='APP'
                    and usage.source_app_id=1 and usage.execution_tenant_id=1 and usage.actor_type='SYSTEM'
                order by binding.use_purpose
                """, String.class)).containsExactly("ALIYUN_FC_SESSION_CONTROL", "CLOUD_FUNCTION_RUNTIME");
        assertThat(rejected.get()).isEqualTo(3);
        assertThat(RUNTIME_ACTIONS).containsExactly("SANDBOX_CREATE");

        CREATE_ACTIVE.set(true);
        LOSE_CREATE_RUNTIME.set(true);
        var lost = sandbox.create(new CreateSandboxCommand(scope, SandboxActorRef.sysUser(1L), "TEST", "managed-lost-runtime",
                "managed-cloud", 1, "managed-cloud", 1, "managed-cloud", 1, "managed-lost-runtime"));
        Long lostOperation = jdbc.queryForObject("select id from sandbox_operation where sandbox_id=?", Long.class, lost.sandboxId());
        awaitStatus(lostOperation, "UNKNOWN");
        assertThat(RUNTIME_ACTIONS).containsExactly("SANDBOX_CREATE", "SANDBOX_CREATE");
        OLD_RUNTIME.set(true);
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), lostOperation));
        await().atMost(Duration.ofSeconds(18)).untilAsserted(() ->
                assertThat(RUNTIME_ACTIONS).containsExactly("SANDBOX_CREATE", "SANDBOX_CREATE", "RECEIPT_READ"));
        awaitStatus(lostOperation, "UNKNOWN");
        OLD_RUNTIME.set(false);
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), lostOperation));
        awaitStatus(lostOperation, "SUCCEEDED");
        assertThat(RUNTIME_ACTIONS).containsExactly("SANDBOX_CREATE", "SANDBOX_CREATE", "RECEIPT_READ", "RECEIPT_READ");
        assertThat(CONTROL.stream().filter(call -> call.equals("CREATE:" + OLD_ACCOUNT))).hasSize(2);
        assertThat(jdbc.queryForObject("select jsonb_array_length(control_dispatches) from sandbox_operation where id=?", Integer.class, lostOperation))
                .isEqualTo(2);

        sandbox.pause(new io.saasforge.sandbox.application.PauseSandboxCommand(
                scope, SandboxActorRef.sysUser(1L), lost.sandboxId(), "managed-pause"));
        Long pauseOperation = jdbc.queryForObject("select id from sandbox_operation where idempotency_key='managed-pause'", Long.class);
        awaitStatus(pauseOperation, "SUCCEEDED");
        LOSE_RESUME_CONTROL.set(true);
        sandbox.resume(new io.saasforge.sandbox.application.ResumeSandboxCommand(
                scope, SandboxActorRef.sysUser(1L), lost.sandboxId(), "managed-resume"));
        Long resumeOperation = jdbc.queryForObject("select id from sandbox_operation where idempotency_key='managed-resume'", Long.class);
        awaitStatus(resumeOperation, "UNKNOWN");
        assertThat(RUNTIME_ACTIONS).doesNotContain("SANDBOX_RESUME");
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), resumeOperation));
        awaitStatus(resumeOperation, "SUCCEEDED");
        assertThat(RUNTIME_ACTIONS.stream().filter("SANDBOX_RESUME"::equals)).hasSize(1);
        assertThat(CONTROL.stream().filter(("RESUME:" + OLD_ACCOUNT)::equals)).hasSize(1);

        STOP_AFTER_PREPARE.set(true);
        sandbox.renew(new io.saasforge.sandbox.application.RenewSandboxCommand(
                scope, SandboxActorRef.sysUser(1L), lost.sandboxId(), 900L, "managed-renew"));
        Long renewOperation = operationId("managed-renew");
        awaitStatus(renewOperation, "UNKNOWN");
        assertThat(RUNTIME_STAGES).containsExactly("PREPARE");
        assertThat(CONTROL.stream().filter(("CREATE:" + OLD_ACCOUNT)::equals)).hasSize(2);
        assertThat(jdbc.queryForObject("""
                select count(*) from sandbox_operation, lateral jsonb_array_elements(control_dispatches) fact
                where id=? and fact->>'runtimeStep' is not null
                """, Long.class, renewOperation)).isEqualTo(1);
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), renewOperation));
        awaitStatus(renewOperation, "SUCCEEDED");
        assertThat(RUNTIME_STAGES).containsExactly("PREPARE", "ACTIVATE");
        assertThat(CONTROL.stream().filter(("CREATE:" + OLD_ACCOUNT)::equals)).hasSize(3);

        sandbox.pause(new io.saasforge.sandbox.application.PauseSandboxCommand(
                scope, SandboxActorRef.sysUser(1L), lost.sandboxId(), "managed-pause-before-renew"));
        awaitStatus(operationId("managed-pause-before-renew"), "SUCCEEDED");
        exercisePausedRotation(scope, lost.sandboxId(), "managed-renew-lost-replacement-pause", true);
        exercisePausedRotation(scope, lost.sandboxId(), "managed-renew-lost-old-terminate", false);
        sandbox.resume(new io.saasforge.sandbox.application.ResumeSandboxCommand(
                scope, SandboxActorRef.sysUser(1L), lost.sandboxId(), "managed-resume-after-renew"));
        awaitStatus(operationId("managed-resume-after-renew"), "SUCCEEDED");

        LOSE_PAUSE_CONTROL.set(true);
        sandbox.pause(new io.saasforge.sandbox.application.PauseSandboxCommand(
                scope, SandboxActorRef.sysUser(1L), lost.sandboxId(), "managed-lost-pause"));
        Long lostPause = operationId("managed-lost-pause");
        awaitStatus(lostPause, "UNKNOWN");
        var originalFacts = jdbc.queryForObject("select control_dispatches::text from sandbox_operation where id=?", String.class, lostPause);
        jdbc.update("""
                update sandbox_operation set control_dispatches=(
                    select jsonb_agg(case when fact->>'runtimeStep' is not null then to_jsonb(fact->>'runtimeStep') else fact end)
                    from jsonb_array_elements(control_dispatches) fact) where id=?
                """, lostPause);
        RUNTIME_OFFLINE.set(true);
        int legacyWireCount = RUNTIME_ACTIONS.size();
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), lostPause));
        await().atMost(Duration.ofSeconds(18)).untilAsserted(() ->
                assertThat(RUNTIME_ACTIONS).hasSize(legacyWireCount + 1).last().isEqualTo("RECEIPT_READ"));
        awaitStatus(lostPause, "UNKNOWN");
        jdbc.update("update sandbox_operation set control_dispatches=cast(? as jsonb) where id=?", originalFacts, lostPause);

        int runtimeBeforePauseReadback = RUNTIME_ACTIONS.size();
        RUNTIME_OFFLINE.set(true);
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), lostPause));
        awaitStatus(lostPause, "SUCCEEDED");
        assertThat(RUNTIME_ACTIONS).hasSize(runtimeBeforePauseReadback);
        assertRecoveryReceipt(lostPause);
        RUNTIME_OFFLINE.set(false);

        exerciseLegacyPauseReceipt(scope, lost.sandboxId());

        sandbox.resume(new io.saasforge.sandbox.application.ResumeSandboxCommand(
                scope, SandboxActorRef.sysUser(1L), lost.sandboxId(), "managed-ready-to-kill"));
        awaitStatus(operationId("managed-ready-to-kill"), "SUCCEEDED");
        LOSE_KILL_CONTROL.set(true);
        sandbox.requestTerminate(new io.saasforge.sandbox.application.RequestSandboxTerminateCommand(
                scope, SandboxActorRef.sysUser(1L), lost.sandboxId(), "fixture recovered kill", "managed-lost-kill"));
        Long lostKill = operationId("managed-lost-kill");
        awaitStatus(lostKill, "UNKNOWN");
        int runtimeBeforeKillReadback = RUNTIME_ACTIONS.size();
        RUNTIME_OFFLINE.set(true);
        for (var wrongIdentity : List.of(CHANGE_INSPECTED_CONTAINER, CHANGE_INSPECTED_SESSION)) {
            wrongIdentity.set(true);
            int reads = CONTROL.size();
            sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), lostKill));
            await().atMost(Duration.ofSeconds(18)).untilAsserted(() -> assertThat(CONTROL.size()).isGreaterThan(reads));
            await().atMost(Duration.ofSeconds(18)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                    "select status from async_job where biz_type='sandbox_operation' and biz_id=? order by job_id desc limit 1",
                    String.class, lostKill.toString())).isIn("SUCCEEDED", "WAITING_RETRY"));
            awaitStatus(lostKill, "UNKNOWN");
        }
        long mutationsBeforeKillReadback = CONTROL.stream().filter(action -> !action.startsWith("INSPECT:")).count();
        ABSENT_INSPECTED_SESSION.set(true);
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), lostKill));
        awaitStatus(lostKill, "SUCCEEDED");
        assertThat(RUNTIME_ACTIONS).hasSize(runtimeBeforeKillReadback);
        assertThat(CONTROL.stream().filter(action -> !action.startsWith("INSPECT:")).count()).isEqualTo(mutationsBeforeKillReadback);
        assertRecoveryReceipt(lostKill);
        RUNTIME_OFFLINE.set(false);

        exerciseSnapshotRestoreReceipt(scope, instance.sandboxId(), runtime.id());
        exerciseLegacyResume(scope, instance.sandboxId(), published.id());

        var noInstances = configurations.publishProviderRoute(new PublishProviderRouteCommand(manager.appId(), MetadataScope.APP,
                "managed-cloud-rotation", 1, MetadataScope.GLOBAL, "managed-cloud", 1, "cloud-function",
                CloudFunctionProviderBindingCodec.PROTOCOL_VERSION, snapshot, true, 0L, actor, manager, runtime.id()));
        assertThat(jdbc.queryForMap("""
                select jsonb_array_length(target_digests) as targets,published_by_type,published_by_id from sandbox_cloud_function_publication
                where app_id=1 and sandbox_route_id=? and route_version_no=?
                """, noInstances.id(), noInstances.versionNo())).containsEntry("targets", 2)
                .containsEntry("published_by_type", "SYS_USER").containsEntry("published_by_id", manager.actor().actorId());
        Long secondaryBinding = jdbc.queryForObject("""
                select binding_id from managed_function_credential_slot where app_id=1 and sandbox_route_id=?
                    and plane='RUNTIME' and target_snapshot->>'code'='secondary'
                """, Long.class, noInstances.id());
        var newTarget = new TargetDraft("primary", ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, "fixture", "cn-hongkong", "sandbox", "stable",
                URI.create("https://127.0.0.1:" + SERVER.getAddress().getPort() + "/invoke-v2"),
                ManagedFunctionSessionRouting.header("X-Fc-Session-Id"), Duration.ofSeconds(10));
        var v2 = functions.publish(manager.appId(), FUNCTION, FUNCTION, MetadataScope.APP, "v2", List.of(newTarget), underlying.versionNo(), 1L);
        assertThatThrownBy(() -> credentialBindings.unbindScoped(manager, owner, secondaryBinding, 0L))
                .hasMessageContaining("MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
        jdbc.update("update managed_function_credential_slot set binding_id=null where binding_id=?", secondaryBinding);
        try {
            assertThatThrownBy(() -> {
                try (var ignored = openApp()) {
                    assertThat(ignored.isActive()).isTrue();
                }
            }).hasRootCauseMessage("MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
        } finally {
            jdbc.update("""
                    update managed_function_credential_slot set binding_id=? where sandbox_route_id=? and plane='RUNTIME'
                        and target_snapshot->>'code'='secondary'
                    """, secondaryBinding, noInstances.id());
        }
        try (var restarted = openApp()) {
            assertThat(restarted.getBean(SandboxGateway.class)).isNotNull();
        }
        var newRuntime = credentials.create(manager, new CreateCredentialCommand(owner, "fc-runtime-v2", "Fixture runtime v2",
                new CredentialMaterial.BearerToken("fixture-explicit-new-runtime", null), null));
        configurations.publishProviderRoute(new PublishProviderRouteCommand(manager.appId(), MetadataScope.APP, "managed-cloud", 1,
                MetadataScope.GLOBAL, "managed-cloud", 1, "cloud-function", CloudFunctionProviderBindingCodec.PROTOCOL_VERSION,
                snapshot, true, published.versionNo(), actor, manager, newRuntime.id()));
        var v2Sandbox = configurations.publishProviderRoute(new PublishProviderRouteCommand(manager.appId(), MetadataScope.APP, "managed-cloud-rotation", 1,
                MetadataScope.GLOBAL, "managed-cloud", 1, "cloud-function", CloudFunctionProviderBindingCodec.PROTOCOL_VERSION,
                snapshot, true, noInstances.versionNo(), actor, manager, newRuntime.id()));
        assertThat(jdbc.queryForList("""
                select jsonb_array_length(target_digests) from sandbox_cloud_function_publication
                where app_id=1 and sandbox_route_id=? order by route_version_no
                """, Integer.class, noInstances.id())).containsExactly(2, 1);
        var v2Binding = jdbc.queryForObject("""
                select binding_id from managed_function_credential_slot where app_id=1 and sandbox_route_id=?
                    and plane='RUNTIME' and target_snapshot->>'routeConfigVersion'='v2'
                """, Long.class, noInstances.id());
        functions.publish(manager.appId(), FUNCTION, FUNCTION, MetadataScope.APP, "v1", List.of(target, secondTarget), v2.versionNo(), 1L);
        // Present the same protection-only state produced by the independent PG16/18 predecessor migration test.
        jdbc.update("""
                update sandbox_cloud_function_publication set dispatch_authorized=false, target_digests=(
                    select jsonb_agg(distinct digest order by digest) from sandbox_cloud_function_publication history,
                        lateral jsonb_array_elements_text(history.target_digests) digest where history.sandbox_route_id=?)
                where sandbox_route_id=? and route_version_no=?
                """, noInstances.id(), noInstances.id(), v2Sandbox.versionNo());
        try (var restarted = openApp()) {
            assertThat(restarted.getBean(SandboxGateway.class)).isNotNull();
        }
        assertThatThrownBy(() -> credentialBindings.unbindScoped(manager, owner, v2Binding, 0L))
                .hasMessageContaining("MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
        int controlCount = CONTROL.size();
        int runtimeCount = RUNTIME_ACTIONS.size();
        var blocked = sandbox.create(new CreateSandboxCommand(scope, SandboxActorRef.sysUser(1L),
                "TEST", "ambiguous-publication", "managed-cloud", 1, "managed-cloud", 1, "managed-cloud-rotation", 1,
                "ambiguous-publication"));
        awaitStatus(operationId("ambiguous-publication"), "UNKNOWN");
        assertThat(jdbc.queryForObject("select provider_binding_digest from sandbox_instance where id=?", String.class, blocked.sandboxId()))
                .isNull();
        assertThat(CONTROL).hasSize(controlCount);
        assertThat(RUNTIME_ACTIONS).hasSize(runtimeCount);
        try (var restarted = openApp()) {
            assertThat(restarted.getBean(SandboxGateway.class)).isNotNull();
        }
        var republished = configurations.publishProviderRoute(new PublishProviderRouteCommand(manager.appId(), MetadataScope.APP,
                "managed-cloud-rotation", 1, MetadataScope.GLOBAL, "managed-cloud", 1, "cloud-function",
                CloudFunctionProviderBindingCodec.PROTOCOL_VERSION, snapshot, true, v2Sandbox.versionNo(), actor, manager, runtime.id()));
        assertThat(jdbc.queryForMap("""
                select jsonb_array_length(target_digests) as targets,dispatch_authorized from sandbox_cloud_function_publication
                where sandbox_route_id=? and route_version_no=?
                """, noInstances.id(), republished.versionNo())).containsEntry("targets", 2).containsEntry("dispatch_authorized", true);
        var admitted = sandbox.create(new CreateSandboxCommand(scope, SandboxActorRef.sysUser(1L), "TEST", "republished",
                "managed-cloud", 1, "managed-cloud", 1, "managed-cloud-rotation", 1, "republished"));
        awaitStatus(jdbc.queryForObject("select id from sandbox_operation where sandbox_id=?", Long.class, admitted.sandboxId()), "SUCCEEDED");
        assertThat(credentialBindings.unbindScoped(manager, owner, v2Binding, 0L).status())
                .isEqualTo(io.saasforge.credential.core.model.CredentialBinding.Status.UNBOUND);
        assertThatThrownBy(() -> credentialBindings.unbindScoped(manager, owner, secondaryBinding, 0L))
                .hasMessageContaining("MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
        assertThat(jdbc.queryForList("""
                select credential_id from managed_function_credential_slot where app_id=1 and sandbox_route_id=?
                    and plane='RUNTIME' order by target_snapshot->>'routeConfigVersion'
                """, Long.class, published.id())).containsExactly(runtime.id(), runtime.id(), newRuntime.id());
    }

    private void exerciseSnapshotRestoreReceipt(SandboxRuntimeScope scope, Long sandboxId, Long runtimeCredentialId) {
        var json = JsonContractSupport.strictMapper();
        var actor = SandboxActorRef.sysUser(context(scope.sourceAppId()).actor().actorId());
        var session = restoreSession(sandboxId);
        String providerSession = (String) session.get("provider_instance_reference");
        int controlStart = CONTROL.size();
        int runtimeStart = RUNTIME_ACTIONS.size();
        String key = "managed-lost-restore";
        String snapshot = "fixture-workspace-snapshot";
        LOSE_RESTORE_RUNTIME.set(true);
        var operation = sandbox.operate(new SandboxOperationCommand(scope, actor, sandboxId, SandboxOperationType.SNAPSHOT_RESTORE,
                new SandboxSnapshotRestoreRequest(new SandboxProviderInstanceReference(providerSession),
                        new SandboxProviderSnapshotReference(snapshot), false), key));
        Long operationId = operation.operationId();
        awaitStatus(operationId, "UNKNOWN");
        assertThat(RUNTIME_ACTIONS.subList(runtimeStart, RUNTIME_ACTIONS.size())).containsExactly("SNAPSHOT_RESTORE");
        assertThat(RUNTIME_HEADERS.get()).containsExactly("Bearer " + RUNTIME_KEY, providerSession);
        var original = RUNTIME_RECEIPTS.get(key);
        assertThat(original).isNotNull();
        var input = original.input();
        assertThat(input.path("operationId").asText()).isEqualTo(operationId.toString());
        assertThat(input.path("requestId").asText()).isEqualTo("sandbox-request-" + operationId);
        assertThat(input.path("idempotencyKey").asText()).isEqualTo(key);
        assertThat(input.path("canonicalRequestDigest").asText()).isEqualTo(operation.requestDigest());
        assertThat(input.path("tenantId").asText()).isEqualTo(scope.tenantId().toString());
        assertThat(input.path("sourceAppId").asText()).isEqualTo(scope.sourceAppId().toString());
        assertThat(input.path("sandboxId").asText()).isEqualTo(sandboxId.toString());
        assertThat(input.path("routeBindingDigest").asText()).isEqualTo(session.get("provider_binding_digest"));
        assertThat(input.path("fencingToken").asText()).isEqualTo(session.get("fencing_token").toString());
        assertThat(input.path("payload").path("instance").asText()).isEqualTo(providerSession);
        assertThat(input.path("payload").path("snapshot").asText()).isEqualTo(snapshot);
        var receipt = json.readTree(original.response()).path("output").path("receipt");
        var expected = new SandboxProviderReceipt(receipt.path("providerRequestId").asText(),
                Instant.parse(receipt.path("acceptedAt").asText()));
        var mutationClaim = jdbc.queryForObject("select control_dispatches::text from sandbox_operation where id=?",
                String.class, operationId);
        assertThat(json.readTree(mutationClaim).size()).isEqualTo(1);

        var otherApp = context(2L);
        assertThatThrownBy(() -> sandbox.reconcile(new ReconcileSandboxOperationCommand(
                new SandboxRuntimeScope(scope.tenantId(), otherApp.appId()), SandboxActorRef.sysUser(otherApp.actor().actorId()), operationId)))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException.class);
        assertThat(RUNTIME_ACTIONS).hasSize(runtimeStart + 1);

        for (var fault : RestoreReceiptFault.values()) {
            if (fault == RestoreReceiptFault.ABSENT) {
                RUNTIME_RECEIPTS.remove(key);
            } else {
                RUNTIME_RECEIPTS.put(key, fault.apply(original));
            }
            int reads = RUNTIME_ACTIONS.size();
            sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, actor, operationId));
            awaitStatus(operationId, "UNKNOWN");
            awaitRestoreJob(operationId);
            assertThat(RUNTIME_ACTIONS.subList(reads, RUNTIME_ACTIONS.size())).as(fault.name()).containsExactly("RECEIPT_READ");
            assertThat(original.matches(RUNTIME_INPUT.get())).as("original wire identity for %s", fault).isTrue();
            assertThat(RUNTIME_INPUT.get().path("fencingToken")).isEqualTo(input.path("fencingToken"));
            assertThat(RUNTIME_HEADERS.get()).containsExactly("Bearer " + RUNTIME_KEY, providerSession);
            assertThat(restoreSession(sandboxId)).isEqualTo(session);
            assertThat(restoreResultCount(scope, operationId)).isZero();
        }

        RUNTIME_RECEIPTS.put(key, original);
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, actor, operationId));
        awaitStatus(operationId, "SUCCEEDED");
        awaitRestoreJob(operationId);
        assertThat(original.matches(RUNTIME_INPUT.get())).isTrue();
        assertThat(RUNTIME_INPUT.get().path("fencingToken")).isEqualTo(input.path("fencingToken"));
        assertThat(RUNTIME_HEADERS.get()).containsExactly("Bearer " + RUNTIME_KEY, providerSession);
        assertThat(RUNTIME_ACTIONS.subList(runtimeStart, RUNTIME_ACTIONS.size())).containsExactly(
                "SNAPSHOT_RESTORE", "RECEIPT_READ", "RECEIPT_READ", "RECEIPT_READ", "RECEIPT_READ", "RECEIPT_READ", "RECEIPT_READ");
        assertThat(CONTROL).hasSize(controlStart);
        assertThat(restoreSession(sandboxId)).isEqualTo(session);
        assertThat(restoreResultCount(scope, operationId)).isEqualTo(1);
        var result = sandbox.operationResult(new QuerySandboxOperationResultCommand(scope, actor, operationId));
        assertThat(result.payload()).containsEntry("providerInstanceRef", providerSession)
                .containsEntry("resourceAttemptKind", "SNAPSHOT_REPLACEMENT")
                .containsEntry("resourceAttemptOperationId", operationId.toString())
                .containsEntry("resourceAttemptOperationType", "SNAPSHOT_RESTORE")
                .containsEntry("resourceAttemptRequestDigest", operation.requestDigest());
        assertThat(jdbc.queryForObject("select control_dispatches::text from sandbox_operation where id=?",
                String.class, operationId)).isEqualTo(mutationClaim);
        org.mockito.Mockito.verify(acceptance).accept(org.mockito.ArgumentMatchers
                .<SandboxProviderOperationCompletion>argThat(completion -> operationId.equals(completion.operationId())
                        && completion.result() instanceof SandboxProviderOperationResult.Completed completed
                        && expected.equals(completed.receipt())));
        assertThat(jdbc.queryForList("""
                select job.payload->>'reconcile' from async_job job
                join credential_use_log usage
                    on usage.execution_reference=concat('sandbox:job:',job.job_id,':',job.attempts,':operation:',job.biz_id)
                join credential_binding binding on binding.id=usage.binding_id
                where job.biz_type='sandbox_operation' and job.biz_id=? and job.tenant_id=? and job.source_app_id=?
                    and usage.credential_id=? and usage.execution_scope='APP' and usage.source_app_id=job.source_app_id
                    and usage.execution_tenant_id=job.tenant_id and usage.actor_type='SYSTEM' and usage.actor_id is null
                    and usage.admission_phase='DISPATCH_ADMITTED' and binding.use_purpose='CLOUD_FUNCTION_RUNTIME'
                order by job.job_id
                """, String.class, operationId.toString(), scope.tenantId(), scope.sourceAppId(), runtimeCredentialId))
                .containsExactly(null, "true", "true", "true", "true", "true", "true");
    }

    private Map<String, Object> restoreSession(Long sandboxId) {
        return jdbc.queryForMap("""
                select provider_instance_reference,provider_binding_digest,provider_session_format,provider_session_digest,
                    provider_session_payload,provider_session_version,provider_session_fencing_token,fencing_token
                from sandbox_instance where id=?
                """, sandboxId);
    }

    private void awaitRestoreJob(Long operationId) {
        await().atMost(Duration.ofSeconds(18)).untilAsserted(() -> assertThat(jdbc.queryForObject("""
                select status from async_job where biz_type='sandbox_operation' and biz_id=? order by job_id desc limit 1
                """, String.class, operationId.toString())).isEqualTo("SUCCEEDED"));
    }

    private Long restoreResultCount(SandboxRuntimeScope scope, Long operationId) {
        return jdbc.queryForObject("""
                select count(*) from sandbox_operation_result where tenant_id=? and source_app_id=? and operation_id=?
                """, Long.class, scope.tenantId(), scope.sourceAppId(), operationId);
    }

    private enum RestoreReceiptFault {
        ABSENT, OWNER, REQUEST, BINDING, ATTEMPT;

        RuntimeReceipt apply(RuntimeReceipt original) {
            var json = JsonContractSupport.strictMapper();
            var input = (ObjectNode) original.input().deepCopy();
            var response = (ObjectNode) json.readTree(original.response());
            switch (this) {
                case OWNER -> input.put("sourceAppId", "2");
                case REQUEST -> ((ObjectNode) input.path("payload")).put("snapshot", "another-snapshot");
                case BINDING -> input.put("routeBindingDigest", "sha256:" + "f".repeat(64));
                case ATTEMPT -> ((ObjectNode) response.at("/output/result/resourceAttempt"))
                        .put("canonicalRequestDigest", "sha256:" + "f".repeat(64));
                case ABSENT -> throw new IllegalStateException("absent receipt has no response");
            }
            return new RuntimeReceipt(input, json.writeValueAsBytes(response));
        }
    }

    private void exerciseLegacyResume(SandboxRuntimeScope scope, Long sandboxId, Long routeId) {
        var actor = SandboxActorRef.sysUser(1L);
        sandbox.pause(new io.saasforge.sandbox.application.PauseSandboxCommand(scope, actor, sandboxId, "legacy-pause-proven"));
        awaitStatus(operationId("legacy-pause-proven"), "SUCCEEDED");
        LOSE_RESUME_CONTROL.set(true);
        sandbox.resume(new io.saasforge.sandbox.application.ResumeSandboxCommand(scope, actor, sandboxId, "legacy-resume-proven"));
        Long proven = operationId("legacy-resume-proven");
        awaitStatus(proven, "UNKNOWN");
        markLegacyAdoptionReceipt(routeId);
        markPreCutoverResume(proven, false);
        long resumes = RUNTIME_ACTIONS.stream().filter("SANDBOX_RESUME"::equals).count();
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, actor, proven));
        awaitStatus(proven, "SUCCEEDED");
        assertThat(RUNTIME_ACTIONS.stream().filter("SANDBOX_RESUME"::equals)).hasSize((int) resumes + 1);
        assertThat(jdbc.queryForObject("select first_recovery_effect->>'phase' from sandbox_operation where id=?", String.class, proven))
                .isEqualTo("CONTROL_PLANE_PENDING");

        sandbox.pause(new io.saasforge.sandbox.application.PauseSandboxCommand(scope, actor, sandboxId, "legacy-pause-unproven"));
        awaitStatus(operationId("legacy-pause-unproven"), "SUCCEEDED");
        LOSE_RESUME_CONTROL.set(true);
        sandbox.resume(new io.saasforge.sandbox.application.ResumeSandboxCommand(scope, actor, sandboxId, "legacy-resume-unproven"));
        Long unproven = operationId("legacy-resume-unproven");
        awaitStatus(unproven, "UNKNOWN");
        markPreCutoverResume(unproven, true);
        int wireCount = RUNTIME_ACTIONS.size();
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, actor, unproven));
        await().atMost(Duration.ofSeconds(18)).untilAsserted(() -> assertThat(RUNTIME_ACTIONS).hasSize(wireCount + 1));
        awaitStatus(unproven, "UNKNOWN");
        assertThat(RUNTIME_ACTIONS.getLast()).isEqualTo("RECEIPT_READ");
        assertThat(jdbc.queryForObject("select first_recovery_effect::text from sandbox_operation where id=?", String.class, unproven)).isNull();
    }

    private void markPreCutoverResume(Long operation, boolean overwritten) {
        assertThat(jdbc.update("""
                update sandbox_operation set created_at=created_at-interval '1 day', control_dispatches='[]',
                    provider_effect_phase=case when ? then 'RECONCILING' else provider_effect_phase end,
                    provider_effect_version=provider_effect_version+case when ? then 1 else 0 end
                where id=? and status='UNKNOWN' and version_no=2 and provider_effect_phase='CONTROL_PLANE_PENDING'
                """, overwritten, overwritten, operation)).isEqualTo(1);
    }

    private void markLegacyAdoptionReceipt(Long routeId) {
        // Model the offline cutover receipts for the real controlled route. The predecessor suite runs the actual importer.
        Long attempt = jdbc.queryForObject("""
                update credential_adoption_batch set state='CUTOVER',source_count=4,manifest_sha256=repeat('a',64),
                    import_execution_reference='credential-adoption:fixture', imported_at=now(),
                    import_maintenance_expires_at=now()+interval '1 hour',
                    verify_execution_reference='credential-adoption:fixture',verified_at=now(),
                    verify_maintenance_expires_at=now()+interval '1 hour',
                    cutover_execution_reference='credential-adoption:fixture',cutover_at=now(),
                    cutover_maintenance_expires_at=now()+interval '1 hour'
                where batch_code='MANAGED_FUNCTION' and state='VERIFIED_EMPTY' returning id
                """, Long.class);
        assertThat(jdbc.update("""
                insert into credential_import_entry(id,adoption_batch_code,adoption_attempt_id,app_id,source_kind,
                    source_owner_scope,source_id,source_revision,source_origin,source_material_version,
                    source_authorization_sha256,target_owner_scope,target_app_id,target_credential_id,target_binding_id,
                    target_binding_generation,target_consumer_type,target_consumer_id,manifest_sha256,authorized_binding,
                    upgrade_run_reference,status,created_at,verified_at,verified_execution_reference)
                select slot.id,'MANAGED_FUNCTION',?,slot.app_id,'MANAGED_FUNCTION','APP',slot.id,'fixture','DEPLOYMENT_VARIABLE',
                    binding.fixed_material_version,repeat('b',64),'APP',slot.app_id,slot.credential_id,slot.binding_id,
                    binding.binding_generation,'MANAGED_FUNCTION',slot.id,repeat('a',64),'{}',
                    'credential-adoption:fixture','VERIFIED',now(),now(),'credential-adoption:fixture'
                from managed_function_credential_slot slot join credential_binding binding on binding.id=slot.binding_id
                where slot.sandbox_route_id=? and slot.app_id=1
                """, attempt, routeId)).isEqualTo(4);
    }

    private static org.springframework.context.ConfigurableApplicationContext openApp() {
        return new org.springframework.boot.builder.SpringApplicationBuilder(io.saasforge.app.SaaSForgeApplication.class)
                .web(org.springframework.boot.WebApplicationType.NONE).run(
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--saasforge.env=test", "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                        "--saasforge.sandbox.enabled=true", "--saasforge.sandbox.cloud-function.enabled=true",
                        "--saasforge.sandbox.maintenance.enabled=false",
                        "--saasforge.sandbox.credentials.active-key-version=fixture",
                        "--saasforge.sandbox.credentials.keys-by-version.fixture=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                        "--saasforge.credential.keyring.active-version=fixture",
                        "--saasforge.credential.keyring.keys.fixture=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                        "--spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration");
    }

    private void exerciseLegacyPauseReceipt(SandboxRuntimeScope scope, Long sandboxId) {
        sandbox.resume(new io.saasforge.sandbox.application.ResumeSandboxCommand(
                scope, SandboxActorRef.sysUser(1L), sandboxId, "legacy-marker-resume"));
        awaitStatus(operationId("legacy-marker-resume"), "SUCCEEDED");
        LOSE_PAUSE_CONTROL.set(true);
        sandbox.pause(new io.saasforge.sandbox.application.PauseSandboxCommand(
                scope, SandboxActorRef.sysUser(1L), sandboxId, "legacy-marker-pause"));
        Long operation = operationId("legacy-marker-pause");
        awaitStatus(operation, "UNKNOWN");
        var before = jdbc.queryForMap("""
                select provider_session_format,provider_session_digest,provider_session_payload,provider_session_version
                from sandbox_instance where id=?
                """, sandboxId);
        var original = RUNTIME_RECEIPTS.values().stream()
                .filter(receipt -> operation.toString().equals(receipt.input().path("operationId").asText())).findFirst().orElseThrow();
        var receiptNode = JsonContractSupport.strictMapper().readTree(original.response()).path("output").path("receipt");
        var expected = new io.saasforge.sandbox.provider.SandboxProviderReceipt(
                receiptNode.path("providerRequestId").asText(), Instant.parse(receiptNode.path("acceptedAt").asText()));
        jdbc.update("""
                update sandbox_operation set control_dispatches=(
                    select jsonb_agg(case when fact->>'runtimeStep' is not null then to_jsonb(fact->>'runtimeStep') else fact end)
                    from jsonb_array_elements(control_dispatches) fact) where id=?
                """, operation);
        var legacyFacts = jdbc.queryForObject("select control_dispatches::text from sandbox_operation where id=?", String.class, operation);
        long mutations = CONTROL.stream().filter(action -> !action.startsWith("INSPECT:")).count();
        int runtimeStart = RUNTIME_ACTIONS.size();
        for (var wrongIdentity : List.of(CHANGE_INSPECTED_CONTAINER, CHANGE_INSPECTED_SESSION)) {
            // Each independent identity case starts from the original legacy marker, without a stored structured receipt.
            jdbc.update("update sandbox_operation set control_dispatches=cast(? as jsonb) where id=?", legacyFacts, operation);
            wrongIdentity.set(true);
            int reads = CONTROL.size();
            sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), operation));
            await().atMost(Duration.ofSeconds(18)).untilAsserted(() -> assertThat(CONTROL.size()).isGreaterThan(reads));
            await().atMost(Duration.ofSeconds(18)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                    "select status from async_job where biz_type='sandbox_operation' and biz_id=? order by job_id desc limit 1",
                    String.class, operation.toString())).isIn("SUCCEEDED", "WAITING_RETRY"));
            awaitStatus(operation, "UNKNOWN");
            assertThat(jdbc.queryForMap("""
                    select provider_session_format,provider_session_digest,provider_session_payload,provider_session_version
                    from sandbox_instance where id=?
                    """, sandboxId)).isEqualTo(before);
            org.mockito.Mockito.verify(acceptance, org.mockito.Mockito.never()).accept(org.mockito.ArgumentMatchers
                    .<io.saasforge.sandbox.application.SandboxProviderOperationCompletion>argThat(completion ->
                            operation.equals(completion.operationId()) && completion.result()
                                    instanceof io.saasforge.sandbox.provider.SandboxProviderOperationResult.Completed));
        }
        jdbc.update("update sandbox_operation set control_dispatches=cast(? as jsonb) where id=?", legacyFacts, operation);
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), operation));
        awaitStatus(operation, "SUCCEEDED");
        assertThat(RUNTIME_ACTIONS.subList(runtimeStart, RUNTIME_ACTIONS.size()))
                .containsExactly("RECEIPT_READ", "RECEIPT_READ", "RECEIPT_READ");
        assertThat(CONTROL.stream().filter(action -> !action.startsWith("INSPECT:")).count()).isEqualTo(mutations);
        org.mockito.Mockito.verify(acceptance).accept(org.mockito.ArgumentMatchers
                .<io.saasforge.sandbox.application.SandboxProviderOperationCompletion>argThat(completion ->
                        operation.equals(completion.operationId())
                                && completion.result() instanceof io.saasforge.sandbox.provider.SandboxProviderOperationResult.Completed completed
                                && expected.equals(completed.receipt())));
    }

    private void exercisePausedRotation(SandboxRuntimeScope scope, Long sandboxId, String key, boolean losePause) {
        long priorMutations = CONTROL.stream().filter(action -> !action.startsWith("INSPECT:")).count();
        if (losePause) LOSE_PAUSE_CONTROL.set(true);
        else LOSE_KILL_CONTROL.set(true);
        sandbox.renew(new io.saasforge.sandbox.application.RenewSandboxCommand(
                scope, SandboxActorRef.sysUser(1L), sandboxId, 900L, key));
        Long operation = operationId(key);
        awaitStatus(operation, "UNKNOWN");
        int wireCount = RUNTIME_ACTIONS.size();
        long priorCreates = CONTROL.stream().filter(action -> action.startsWith("CREATE:")).count();
        long priorPauses = CONTROL.stream().filter(action -> action.startsWith("PAUSE:")).count();
        assertThat(CONTROL.stream().filter(action -> !action.startsWith("INSPECT:")).count())
                .isEqualTo(priorMutations + (losePause ? 3 : 4));
        RUNTIME_OFFLINE.set(true);
        if (losePause) {
            CHANGE_INSPECTED_CONTAINER.set(true);
            int readbackStart = CONTROL.size();
            sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), operation));
            await().atMost(Duration.ofSeconds(18)).untilAsserted(() -> assertThat(CONTROL).hasSize(readbackStart + 1));
            awaitStatus(operation, "UNKNOWN");
            assertThat(RUNTIME_ACTIONS).hasSize(wireCount);
        }
        sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), operation));
        awaitStatus(operation, "SUCCEEDED");
        RUNTIME_OFFLINE.set(false);
        assertThat(RUNTIME_ACTIONS).hasSize(wireCount);
        assertThat(CONTROL.stream().filter(action -> action.startsWith("CREATE:")).count()).isEqualTo(priorCreates);
        assertThat(CONTROL.stream().filter(action -> action.startsWith("PAUSE:")).count()).isEqualTo(priorPauses);
        assertThat(CONTROL.stream().filter(action -> !action.startsWith("INSPECT:")).count()).isEqualTo(priorMutations + 4);
        assertRecoveryReceipt(operation, "-PREPARE", "-ACTIVATE");
    }

    private void assertRecoveryReceipt(Long operationId) {
        assertRecoveryReceipt(operationId, "");
    }

    private void assertRecoveryReceipt(Long operationId, String... stageSuffixes) {
        String prefix = "fixture-runtime-" + operationId;
        var expectedReceipts = java.util.Arrays.stream(stageSuffixes).map(prefix::concat).toList();
        String expected = expectedReceipts.getLast();
        var steps = jdbc.query("""
                select fact->>'receiptId',fact->>'receivedAt' from sandbox_operation, lateral jsonb_array_elements(control_dispatches) fact
                where id=? and fact->>'runtimeStep' is not null
                """, (row, index) -> new io.saasforge.sandbox.provider.SandboxProviderReceipt(
                        row.getString(1), Instant.parse(row.getString(2))), operationId);
        assertThat(steps).extracting(io.saasforge.sandbox.provider.SandboxProviderReceipt::receiptId)
                .containsExactlyElementsOf(expectedReceipts);
        var original = steps.stream().filter(receipt -> expected.equals(receipt.receiptId())).findFirst().orElseThrow();
        org.mockito.Mockito.verify(acceptance).accept(org.mockito.ArgumentMatchers
                .<io.saasforge.sandbox.application.SandboxProviderOperationCompletion>argThat(completion ->
                        operationId.equals(completion.operationId())
                                && completion.result() instanceof io.saasforge.sandbox.provider.SandboxProviderOperationResult.Completed completed
                                && original.equals(completed.receipt())));
    }

    private Long operationId(String key) {
        return jdbc.queryForObject("select id from sandbox_operation where idempotency_key=?", Long.class, key);
    }

    private void awaitStatus(Long operationId, String status) {
        await().atMost(Duration.ofSeconds(18)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "select status from sandbox_operation where id=?", String.class, operationId))
                .as("operation %s, control %s, runtime %s, SDK error %s", operationId, CONTROL, RUNTIME_STAGES,
                        CONTROL_FAILURE.get() == null ? null : CONTROL_FAILURE.get().toString()).isEqualTo(status));
    }

    private static PublishProviderRouteCommand route(io.saasforge.security.SecurityContext manager, SandboxConfigActor actor,
            String snapshot, Long id) {
        return new PublishProviderRouteCommand(manager.appId(), MetadataScope.APP, "managed-cloud", 1, MetadataScope.GLOBAL,
                "managed-cloud", 1, "cloud-function", CloudFunctionProviderBindingCodec.PROTOCOL_VERSION, snapshot, true, 0L, actor, manager, id);
    }

    private static ManagedFunctionProperties.ControlPlaneProperties profile(String account, Long credentialId) {
        var profile = new ManagedFunctionProperties.ControlPlaneProperties();
        profile.setPlatform(ManagedFunctionPlatform.ALIYUN_FC);
        profile.setSourceAppId(1L);
        profile.setAccountId(account);
        profile.setCredentialId(credentialId);
        profile.setAllowedAccountIds(Set.of(account));
        profile.setAllowedRegions(Set.of("cn-hongkong"));
        profile.setAllowedFunctionNames(Set.of("sandbox"));
        profile.setAllowedQualifiers(Set.of("stable"));
        profile.setCredentialRef("fixture-profile");
        profile.setDynamicWorkspaceMount(true);
        profile.setMaximumSessionTtl(Duration.ofMinutes(10));
        return profile;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ControlledProviders {
        @Bean
        AliyunFcSessionApiFactory controlledFcApi() {
            return new AliyunFcSessionApiFactory() {
                @Override public AliyunFcSessionApi open(ManagedFunctionControlPlaneProfile profile, ManagedFunctionTargetSnapshot target) {
                    throw new AssertionError("Cloud Function control did not carry persisted authority");
                }

                @Override public AliyunFcSessionApi open(ManagedFunctionControlPlaneProfile profile, ManagedFunctionTargetSnapshot target,
                        ManagedFunctionSessionAuthority authority, Instant deadline) {
                    return org.mockito.Mockito.mock(AliyunFcSessionApi.class, invocation -> {
                        try {
                            return switch (invocation.getMethod().getName()) {
                            case "createSession" -> {
                                String session = invocation.getArgument(1, CreateSessionRequest.class).getBody().getSessionId();
                                SESSION.set(session);
                                yield authority.use(ManagedFunctionSessionAuthority.Action.CREATE, target, session, (keys, expires, dispatch) -> {
                                    dispatch.run();
                                    assertThat(new String(keys.copyAccessKeyId())).isEqualTo(CONTROL_KEY);
                                    CONTROL.add("CREATE:" + keys.accountId());
                                    FC_SESSIONS.put(session, "Active");
                                    return new CreateSessionResponse().setBody(session(session, CREATE_ACTIVE.get() ? "Active" : "Unknown"));
                                });
                            }
                            case "getSession" -> {
                                String session = invocation.getArgument(1);
                                yield authority.use(ManagedFunctionSessionAuthority.Action.INSPECT, target, session, (keys, expires, dispatch) -> {
                                    dispatch.run();
                                    assertThat(new String(keys.copyAccessKeyId())).isEqualTo(CONTROL_KEY);
                                    CONTROL.add("INSPECT:" + keys.accountId());
                                    if (ABSENT_INSPECTED_SESSION.getAndSet(false)) {
                                        var absent = new com.aliyun.tea.TeaException();
                                        absent.setStatusCode(404);
                                        absent.setCode("SessionNotFound");
                                        throw absent;
                                    }
                                    String state = LOSE_INSPECTION.getAndSet(false) ? "Unknown" : FC_SESSIONS.getOrDefault(session, "Terminated");
                                    var view = session(session, state);
                                    if (CHANGE_INSPECTED_CONTAINER.getAndSet(false)) view.setContainerId("fixture-unrelated-container");
                                    if (CHANGE_INSPECTED_SESSION.getAndSet(false)) view.setSessionId("fixture-unrelated-session");
                                    return new GetSessionResponse().setBody(view);
                                });
                            }
                            case "pauseSession" -> {
                                String session = invocation.getArgument(1);
                                yield authority.use(ManagedFunctionSessionAuthority.Action.PAUSE, target, session, (keys, expires, dispatch) -> {
                                    dispatch.run();
                                    CONTROL.add("PAUSE:" + keys.accountId());
                                    FC_SESSIONS.put(session, "Paused");
                                    String observed = LOSE_PAUSE_CONTROL.getAndSet(false) ? "Unknown" : "Paused";
                                    return new com.aliyun.fc20230330.models.PauseSessionResponse().setBody(session(session, observed));
                                });
                            }
                            case "resumeSession" -> {
                                String session = invocation.getArgument(1);
                                yield authority.use(ManagedFunctionSessionAuthority.Action.RESUME, target, session, (keys, expires, dispatch) -> {
                                    dispatch.run();
                                    CONTROL.add("RESUME:" + keys.accountId());
                                    FC_SESSIONS.put(session, "Active");
                                    String observed = LOSE_RESUME_CONTROL.getAndSet(false) ? "Unknown" : "Active";
                                    return new com.aliyun.fc20230330.models.ResumeSessionResponse().setBody(session(session, observed));
                                });
                            }
                            case "deleteSession" -> {
                                String session = invocation.getArgument(1);
                                yield authority.use(ManagedFunctionSessionAuthority.Action.TERMINATE, target, session, (keys, expires, dispatch) -> {
                                    dispatch.run();
                                    CONTROL.add("TERMINATE:" + keys.accountId());
                                    FC_SESSIONS.put(session, "Terminated");
                                    if (LOSE_KILL_CONTROL.getAndSet(false)) {
                                        LOSE_INSPECTION.set(true);
                                        throw new java.net.SocketTimeoutException("fixture lost FC KILL response");
                                    }
                                    return new com.aliyun.fc20230330.models.DeleteSessionResponse();
                                });
                            }
                            case "listSessions" -> authority.use(ManagedFunctionSessionAuthority.Action.LIST, target, null,
                                    (keys, expires, dispatch) -> {
                                        dispatch.run();
                                        assertThat(new String(keys.copyAccessKeyId())).isEqualTo(CONTROL_KEY);
                                        CONTROL.add("LIST:" + keys.accountId());
                                        return new ListSessionsResponse().setBody(new ListSessionsOutput().setSessions(List.of()));
                                    });
                            case "close" -> null;
                            default -> throw new AssertionError(invocation.getMethod().getName());
                            };
                        } catch (Exception failure) {
                            CONTROL_FAILURE.set(failure);
                            throw failure;
                        }
                    });
                }
            };
        }

        @Bean DirectHttpRemoteFunctionInvoker directHttpRemoteFunctionInvoker(ManagedFunctionEnvelopeCodec codec) throws Exception {
            var keys = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(TLS.keyStorePath())) { keys.load(input, ControlledHttpsIdentity.PASSWORD.toCharArray()); }
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(keys);
            var guarded = new OkHttpClient.Builder()
                    .sslSocketFactory(TLS.sslContext().getSocketFactory(), (X509TrustManager) trust.getTrustManagers()[0]).build();
            return new DirectHttpRemoteFunctionInvoker(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
                    codec, new ManagedFunctionEndpointPolicy(false, Set.of("127.0.0.1"), false, java.net.InetAddress::getAllByName),
                    guarded);
        }

        private static Session session(String id, String state) {
            return new Session().setSessionId(id).setSessionStatus(state).setContainerId("fixture-container-" + id)
                    .setCreatedTime(PROVIDER_CREATED_AT.toString()).setSessionTTLInSeconds(600L).setSessionIdleTimeoutInSeconds(180L);
        }
    }

    private record RuntimeReceipt(JsonNode input, byte[] response) {
        boolean matches(JsonNode readback) {
            return List.of("operation", "operationId", "requestId", "idempotencyKey", "canonicalRequestDigest", "sandboxId",
                    "tenantId", "sourceAppId", "providerScopeTag", "routeBindingDigest", "payload").stream()
                    .allMatch(field -> input.path(field).equals(readback.path(field)));
        }
    }

    private static HttpsServer runtime() {
        try {
            var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(TLS.sslContext()));
            server.createContext("/invoke", exchange -> {
                var json = JsonContractSupport.strictMapper();
                var wire = json.readTree(exchange.getRequestBody()).path("input");
                String action = wire.path("operation").asText();
                RUNTIME_ACTIONS.add(action);
                if (RUNTIME_OFFLINE.get()) {
                    exchange.sendResponseHeaders(503, -1);
                    exchange.close();
                    return;
                }
                if ("RECEIPT_READ".equals(action) && OLD_RUNTIME.get()) {
                    exchange.sendResponseHeaders(400, -1);
                    exchange.close();
                    return;
                }
                var input = "RECEIPT_READ".equals(action) ? wire.path("original") : wire;
                RUNTIME_INPUT.set(input);
                String stage = input.path("payload").path("sessionReplacementStage").asText();
                if (!stage.isEmpty()) RUNTIME_STAGES.add(stage);
                RUNTIME_HEADERS.set(List.of(exchange.getRequestHeaders().getFirst("Authorization"),
                        exchange.getRequestHeaders().getFirst("X-Fc-Session-Id")));
                if ("RECEIPT_READ".equals(action)) {
                    var receipt = RUNTIME_RECEIPTS.get(input.path("idempotencyKey").asText());
                    if (receipt == null || !receipt.matches(input)) {
                        exchange.sendResponseHeaders(409, -1);
                        exchange.close();
                    } else {
                        exchange.sendResponseHeaders(200, receipt.response().length);
                        try (var output = exchange.getResponseBody()) { output.write(receipt.response()); }
                    }
                    return;
                }
                var response = json.createObjectNode().put("schemaVersion", "v1").put("executionStatus", "COMPLETED")
                        .put("runtimeRequestId", "fixture-runtime");
                var result = response.putObject("output").put("schemaVersion", "sandbox-function-v1")
                        .put("operationId", input.path("operationId").asText()).put("requestId", input.path("requestId").asText())
                        .put("status", "SUCCEEDED");
                String receipt = "fixture-runtime-" + input.path("operationId").asText() + (stage.isEmpty() ? "" : "-" + stage);
                result.putObject("receipt").put("providerRequestId", receipt).put("acceptedAt", Instant.now().toString());
                String runtimeStatus = switch (action) {
                    case "SANDBOX_PAUSE" -> "PAUSED";
                    case "SANDBOX_KILL" -> "KILLED";
                    case "SANDBOX_RENEW" -> "PREPARE".equals(stage) ? "ROTATING" : input.path("payload").path("returnStatus").asText();
                    default -> "RUNNING";
                };
                var view = result.putObject("result").put("logicalSandboxId", input.path("sandboxId").asText()).put("reference", "fixture-workspace")
                        .put("providerScopeTag", input.path("providerScopeTag").asText()).put("status", runtimeStatus)
                        .put("expiresAt", Instant.now().plusSeconds(500).toString());
                if ("ACTIVATE".equals(stage) || "SNAPSHOT_RESTORE".equals(action)) {
                    view.putObject("resourceAttempt").put("kind",
                                    "SNAPSHOT_RESTORE".equals(action) ? "SNAPSHOT_REPLACEMENT" : "SESSION_REPLACEMENT")
                            .put("operationId", input.path("operationId").asText()).put("operationType", action)
                            .put("canonicalRequestDigest", input.path("canonicalRequestDigest").asText());
                }
                byte[] bytes = json.writeValueAsBytes(response);
                RUNTIME_RECEIPTS.put(input.path("idempotencyKey").asText(), new RuntimeReceipt(input, bytes));
                if (("SANDBOX_CREATE".equals(action) && LOSE_CREATE_RUNTIME.getAndSet(false))
                        || ("SNAPSHOT_RESTORE".equals(action) && LOSE_RESTORE_RUNTIME.getAndSet(false))) {
                    exchange.sendResponseHeaders(503, -1);
                    exchange.close();
                    return;
                }
                exchange.sendResponseHeaders(200, bytes.length);
                try (var output = exchange.getResponseBody()) { output.write(bytes); }
            });
            server.start();
            return server;
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
