package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistration;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseOcrTargetEquivalence;
import io.saasforge.ocr.application.OcrApplicationService;
import io.saasforge.ocr.application.OcrUrlInput;
import io.saasforge.ocr.application.SubmitOcrRecognitionCommand;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import io.saasforge.testsupport.PlatformSchemaFixture;
import okhttp3.OkHttpClient;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class SignedOcrProviderPostgresTest {
    private static final Long APP = 98101L;
    private static final Long TENANT = 98102L;
    private static final String STS = "controlled-huawei-session";
    private static final byte[] SECRET = "controlled-signed-ocr-secret".getBytes(StandardCharsets.UTF_8);

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void importsOriginalKeysAndUsesOriginalVaultEffectFromTheRealThreadJob(String image, CapturedOutput output) throws Exception {
        try (var database = new PostgreSQLContainer(image); var peer = new Peer()) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            NativeOcrProviderAdoptionFixture.migrate(flyway, Map.of(), Map.of());
            var jdbc = new JdbcTemplate(source);
            assertThat(jdbc.queryForObject("""
                    select count(*) from flyway_schema_history where success and version=?
                    """, Integer.class, CredentialAdoptionReadiness.BASELINE_SEED_VERSION)).isEqualTo(1);
            PlatformSchemaFixture.seedScope(source, APP, TENANT);
            jdbc.update("""
                    insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                    values (98103,98102,98101,'ACTIVE',clock_timestamp(),clock_timestamp(),clock_timestamp())
                    """);
            var historical = publishHistoricalFlow(database, peer);
            String immutableBefore = immutableVersion(jdbc, historical.versionId());
            var adapter = new NativeOcrProviderAdoptionFactory.Signed().create(new CredentialAdoptionEnvironment(Map.ofEntries(
                    Map.entry("OCR_ENABLED", "true"),
                    Map.entry("OCR_VOLCENGINE_ENDPOINT", peer.origin()),
                    Map.entry("OCR_VOLCENGINE_ACCESS_KEY_ID", "controlled-signed-ocr-id"),
                    Map.entry("OCR_VOLCENGINE_SECRET_ACCESS_KEY", new String(SECRET, StandardCharsets.UTF_8)),
                    Map.entry("OCR_HUAWEI_ENDPOINT", peer.origin()),
                    Map.entry("OCR_HUAWEI_PROJECT_ID", "original-project"),
                    Map.entry("OCR_HUAWEI_ACCESS_KEY_ID", "controlled-signed-ocr-id"),
                    Map.entry("OCR_HUAWEI_SECRET_ACCESS_KEY", new String(SECRET, StandardCharsets.UTF_8)),
                    Map.entry("OCR_HUAWEI_SESSION_TOKEN", STS),
                    Map.entry("OCR_HUAWEI_CREDENTIAL_EXPIRES_AT", Instant.now().plusSeconds(600).toString()),
                    Map.entry("OCR_REQUEST_TIMEOUT", "9s"))));
            var manifest = new CredentialConsumerAdoptionCommand.Manifest(adapter.inventory(jdbc).stream()
                    .map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            var command = FileParseDeliveryAdoptionFixture.command(source, adapter);
            assertCompactOcrMustDrain(jdbc, adapter);
            assertThat(command.run(Phase.PREFLIGHT, manifest, null, null).ready()).isTrue();
            var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
            assertThat(staged.state()).as(staged.code()).isEqualTo("STAGED");
            Long attempt = Long.valueOf(staged.attemptId());
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            seedVolcenginePin(jdbc, APP, TENANT, 98104L, true);
            seedVolcenginePin(jdbc, 1L, 1L, 98105L, false);
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
            assertThat(jdbc.queryForMap("""
                    select source_app_id,profile_version_id,original_binding_digest,cutover_execution_ref,qualified_at
                    from ocr_huawei_historical_target_alias where node_id=?
                    """, historical.node().id())).containsEntry("source_app_id", APP).containsEntry("profile_version_id", historical.versionId())
                    .containsEntry("original_binding_digest", historical.pin().bindingDigest())
                    .containsEntry("cutover_execution_ref", proof().executionReference()).containsEntry("qualified_at", null);
            assertThat(immutableVersion(jdbc, historical.versionId())).isEqualTo(immutableBefore);

            assertThat(jdbc.queryForList("""
                    select provider_id,app_id,granted_by_id,granted_execution_ref from ocr_native_provider_app_grant
                    """)).hasSize(2)
                    .allSatisfy(grant -> assertThat(grant).containsEntry("app_id", APP)
                            .containsEntry("granted_by_id", null)
                            .containsEntry("granted_execution_ref", proof().executionReference()))
                    .extracting(grant -> grant.get("provider_id"))
                    .containsExactlyInAnyOrder(NativeOcrProviderRegistration.LEGACY_VOLCENGINE_ID,
                            NativeOcrProviderRegistration.LEGACY_HUAWEI_ID);
            if (image.contains(":16")) assertIncompatibleStartup(database, peer, jdbc, historical, false, output);
            try (var app = start(database, peer, true)) {
                assertHistoricalAdmission(jdbc, app, historical, immutableBefore);
                var ocr = app.getBean(OcrApplicationService.class);
                var jobs = app.getBean(AsyncJobRepository.class);
                var context = SecurityContext.systemExecution(
                        app.getBean(io.saasforge.iam.application.IamTenantService.class).requireActiveTenantContext(98102L),
                        app.getBean(io.saasforge.security.AppContextResolver.class).requireAppContext(98101L),
                        "signed-ocr-fixture", "signed-ocr-fixture");
                for (String vendor : new String[]{"volcengine", "huawei"}) {
                    var submission = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                            new OcrUrlInput(URI.create("https://images.example.test/original.png"), "original.png", "image/png"),
                            OcrRecognitionType.GENERAL_TEXT, UUID.randomUUID().toString(), vendor));
                    var end = Instant.now().plusSeconds(20);
                    while (Instant.now().isBefore(end) && !Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED,
                            AsyncJobStatus.TIMEOUT).contains(jobs.findById(98102L, 98101L, submission.jobId())
                                    .orElseThrow().status())) {
                        Thread.sleep(20);
                    }
                    var job = jobs.findById(98102L, 98101L, submission.jobId()).orElseThrow();
                    assertThat(job.status()).as(job.lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                    assertThat(job.attempts()).isEqualTo(1);
                    assertThat(jdbc.queryForObject("""
                            select outcome from ocr_native_provider_dispatch
                            where tenant_id=98102 and source_app_id=98101 and job_id=?
                            """, String.class, job.jobId())).isEqualTo("RETURNED");
                    assertThat(jobs.findById(98102L, 1L, job.jobId())).isEmpty();
                }
                assertThat(peer.valid).containsExactly(true, true, true);
                assertThat(jdbc.queryForList("""
                        select distinct source_app_id from credential_use_log where admission_phase='DISPATCH_ADMITTED'
                          and consumer_type='OCR_NATIVE_PROVIDER'
                        """, Long.class)).containsExactly(98101L);
            }
            if (image.contains(":16")) assertIncompatibleStartup(database, peer, jdbc, historical, true, output);
        }
    }

    private static ConfigurableApplicationContext start(PostgreSQLContainer database, Peer peer, boolean managed) {
        return start(database, peer, managed, "9s");
    }

    private static ConfigurableApplicationContext start(PostgreSQLContainer database, Peer peer, boolean managed, String timeout) {
        var args = new ArrayList<>(List.of("--server.port=0", "--spring.main.web-application-type=none", "--spring.main.keep-alive=false",
                "--spring.datasource.url=" + database.getJdbcUrl(), "--spring.datasource.username=" + database.getUsername(),
                "--spring.datasource.password=" + database.getPassword(), "--saasforge.redis.enabled=false",
                "--saasforge.messaging.enabled=false", "--saasforge.ai.enabled=false", "--saasforge.sandbox.enabled=false",
                "--saasforge.scheduled-task.bootstrap-enabled=false",
                "--saasforge.credential.keyring.active-version=" + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                "--saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION
                        + "=" + FileParseDeliveryAdoptionFixture.KEYRING_KEY,
                "--saasforge.ocr.enabled=true", "--saasforge.ocr.request-timeout=" + timeout,
                "--saasforge.ocr.provider=" + (managed ? "volcengine" : "huawei"),
                "--saasforge.ocr.huawei.endpoint=" + peer.origin(), "--saasforge.ocr.huawei.project-id=original-project",
                "--saasforge.ocr.huawei.access-key-id=" + (managed ? "" : "controlled-signed-ocr-id"),
                "--saasforge.ocr.huawei.secret-access-key=" + (managed ? "" : new String(SECRET, StandardCharsets.UTF_8)),
                "--saasforge.ocr.huawei.session-token=" + (managed ? "" : STS),
                "--saasforge.verification.code-secret=controlled-ocr-fixture-verification"));
        int index = 0;
        for (Long sourceApp : List.of(APP, 1L)) {
            String prefix = "--saasforge.ocr.profiles[" + index++ + "].";
            args.addAll(List.of(prefix + "source-app-id=" + sourceApp, prefix + "code=historical-huawei",
                    prefix + "version=1", prefix + "provider-code=huawei", prefix + "active=true"));
        }
        if (managed) args.addAll(List.of("--saasforge.ocr.volcengine.managed-enabled=true",
                "--saasforge.ocr.volcengine.provider-id=" + NativeOcrProviderRegistration.LEGACY_VOLCENGINE_ID,
                "--saasforge.ocr.volcengine.endpoint=" + peer.origin(), "--saasforge.ocr.volcengine.access-key-id=",
                "--saasforge.ocr.volcengine.secret-access-key=", "--saasforge.ocr.huawei.managed-enabled=true",
                "--saasforge.ocr.huawei.provider-id=" + NativeOcrProviderRegistration.LEGACY_HUAWEI_ID));
        return new SpringApplicationBuilder(SaaSForgeApplication.class)
                .initializers(context -> ((GenericApplicationContext) context).registerBean(
                        "nativeOcrSdkHttpClient", OkHttpClient.class, () -> peer.client))
                .run(args.toArray(String[]::new));
    }

    private static HistoricalFlow publishHistoricalFlow(PostgreSQLContainer database, Peer peer) {
        try (var app = start(database, peer, false)) {
            var json = JsonContractSupport.strictMapper();
            var flow = FileParseFlowDefinition.parse("""
                    {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"SEQUENCE","id":"root","steps":[
                        {"type":"FOREACH","id":"pages","items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/pages"},
                        "parallelism":1,"maximumItems":1,"failurePolicy":"REQUIRE_ALL","body":
                            {"type":"TOOL","id":"historical-ocr","tool":{"code":"document.ocr-extract","version":"1"},
                            "inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},
                            "parameters":{"executionProfile":{"code":"historical-huawei","version":"1"}},"retry":{"maxAttempts":1}}},
                        {"type":"TOOL","id":"collect","tool":{"code":"candidate.collect-pages","version":"1"},
                        "inputs":{"pages":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"pages","pointer":""}},
                        "parameters":{},"retry":{"maxAttempts":1}}],
                        "yield":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"collect","pointer":""}}}
                    """);
            var stageCode = FileParseStageCode.EXTRACT;
            var admission = app.getBean(FileParseFlowPublicationAdmission.class);
            var preview = admission.preview(ExpressionScopeKey.app(APP), "historical-file-profile", 1, stageCode, flow);
            var frozen = admission.freeze(new FileParseFlowCompileRequest(flow, stageCode, preview.stageContract().input(),
                    ExpressionScopeKey.app(APP), "historical-file-profile", 1, FileParseFlowLimits.defaults(),
                    FileParseFlowCompileRequest.Mode.PUBLISH));
            var stage = new StageDefinition(stageCode, FileParseFlowPublicationAdmission.hostCode(stageCode), "1",
                    "local-only-v1", 1, false, Map.of("flow", flow.toJson()), null, frozen);
            var repairFlow = FileParseFlowDefinition.parse(flow.toJson().toString().replace("historical-ocr", "historical-repair-ocr"));
            var match = new StageDefinition(FileParseStageCode.BUSINESS_MATCH, "builtin.business-match", "1", "local-only-v1", 1, false,
                    Map.of("repair", Map.of("rounds", List.of(Map.of("code", "historical-repair",
                            "processorCode", stage.processorCode(), "processorVersion", "1", "parameters", Map.of("flow", repairFlow.toJson()))))));
            var aggregate = new StageDefinition(FileParseStageCode.AGGREGATE, "builtin.aggregate", "1", "local-only-v1", 1, false, Map.of());
            var definition = admission.freeze(new FileParseProfileDefinition(APP, "historical-file-profile", "Historical File Profile", 1, "fixture",
                    new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000), List.of(stage, aggregate, match),
                    json.createObjectNode().put("type", "object"), new FileParseProfileDefinition.QualityPolicy(80),
                    new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(7)));
            var hash = CanonicalJson.sha256Hex(definition.toSnapshotJson(json));
            var profiles = app.getBean(FileParseProfileRepository.class);
            var version = app.getBean(TransactionTemplate.class).execute(status -> profiles.savePublishedSnapshot(
                    new FileParseProfile(null, APP, definition.profileCode(), definition.displayName(), definition.businessHandlerCode(),
                            null, FileParseProfile.Status.DRAFT),
                    FileParseProfileVersion.published(APP, definition.profileCode(), 1, definition.businessHandlerCode(), definition, hash),
                    FileParseProfilePublication.system(APP, "test:historical-huawei-file-profile"), Instant.now()));
            var node = (FileParseFlowNodeDefinition.Tool) frozen.plan().definition().body().children().getFirst().children().getFirst();
            return new HistoricalFlow(version.profileVersionId(), frozen.plan().digest(), node, frozen.plan().targetBindings().get(node.id()));
        }
    }

    private static void assertHistoricalAdmission(JdbcTemplate jdbc, ConfigurableApplicationContext app, HistoricalFlow historical,
            String immutableBefore) {
        var targets = app.getBean(FileParseOcrNativeTargets.class);
        var port = app.getBean(FileParseOcrTargetEquivalence.class);
        var tool = app.getBean(FileParseToolRegistry.class).require(historical.pin().toolCode(), historical.pin().toolVersion());
        var version = app.getBean(FileParseProfileRepository.class).findVersionById(APP, historical.versionId()).orElseThrow();
        var plan = app.getBean(FileParseFlowPublicationAdmission.class).retainedStagePlan(version, version.stageConfig().getFirst());
        var request = new FileParseFlowCompileRequest(plan.definition(), plan.stageCode(), plan.inputSchema(),
                ExpressionScopeKey.app(APP), version.profileCode(), version.versionNo(), plan.limits(),
                FileParseFlowCompileRequest.Mode.VALIDATE);
        assertThat(app.getBean(FileParseFlowTargetBindingPort.class).matchesPinned(request, plan)).isTrue();
        var admission = app.getBean(FileParseFlowPublicationAdmission.class);
        assertThat(admission.verifyStage(version, version.stageConfig().getFirst())).isEqualTo(plan);
        var round = version.stageConfig().stream().flatMap(stage -> PostQualityConfiguration.rounds(stage).stream()).findFirst().orElseThrow();
        assertThat(admission.verifyRepair(version, round)).isEqualTo(round.frozenFlow().plan());
        HistoricalHuaweiFlowFixture.assertProductionAdmissions(app, jdbc, TENANT, version, plan, round);
        assertThatThrownBy(() -> admission.verify(request, version.stageConfig().getFirst().frozenFlow()))
                .hasMessageContaining("supplied frozen flow differs from server dependencies");
        var current = targets.resolve(APP, historical.node().parameters(), tool);
        var old = targets.resolvePinned(APP, historical.node().parameters(), tool, historical.pin());
        assertThat(old.target().bindingDigest()).isEqualTo(historical.pin().bindingDigest())
                .isNotEqualTo(current.target().bindingDigest());
        assertThat(old.implementation()).isEqualTo(historical.pin().implementation());
        assertThat(jdbc.queryForMap("""
                select plan_digest,replacement_binding_digest,replacement_implementation_digest from ocr_huawei_historical_target_alias
                where profile_version_id=? and node_id=? and qualified_at is not null
                """, historical.versionId(), historical.node().id())).containsEntry("plan_digest", historical.planDigest())
                .containsEntry("replacement_binding_digest", current.target().bindingDigest())
                .containsEntry("replacement_implementation_digest", current.implementation().digest());
        var pin = historical.pin();
        var crossApp = targets.resolve(1L, historical.node().parameters(), tool);
        assertThat(port.permits(new FileParseOcrTargetEquivalence.Check(1L, pin.targetCode(), pin.targetVersion(),
                crossApp.target().executionProfile().digest(), pin.toolCode(), pin.toolVersion(), pin.parametersDigest(),
                pin.bindingDigest(), pin.implementation().digest(), crossApp.target().bindingDigest(), crossApp.implementation().digest()))).isFalse();
        assertThatThrownBy(() -> targets.resolvePinned(1L, historical.node().parameters(), tool, pin))
                .hasMessageContaining("FLOW_OCR_PROVIDER_BINDING_UNAVAILABLE");
        assertThat(port.permits(new FileParseOcrTargetEquivalence.Check(APP, pin.targetCode(), pin.targetVersion(), pin.targetDefinitionDigest(),
                pin.toolCode(), pin.toolVersion(), pin.parametersDigest(), pin.bindingDigest(), pin.implementation().digest(),
                "9".repeat(64), current.implementation().digest()))).isFalse();
        var freshPin = new FileParseFlowToolTargetBinding(1L, pin.toolCode(), pin.toolVersion(), pin.parametersDigest(),
                pin.kind(), pin.targetCode(), pin.targetVersion(), crossApp.target().executionProfile().digest(),
                crossApp.target().bindingDigest(), crossApp.implementation());
        assertThat(targets.resolvePinned(1L, historical.node().parameters(), tool, freshPin)).isEqualTo(crossApp);
        HistoricalHuaweiFlowFixture.dispatchOriginal(app, jdbc, TENANT, version, plan, old);
        assertThat(immutableVersion(jdbc, historical.versionId())).isEqualTo(immutableBefore);
    }

    private static void assertIncompatibleStartup(PostgreSQLContainer database, Peer peer, JdbcTemplate jdbc,
            HistoricalFlow historical, boolean previouslyQualified, CapturedOutput output) {
        int outputStart = output.getAll().length();
        long before = peer.valid.size();
        var original = jdbc.queryForList("""
                select node_id,replacement_binding_digest,qualified_at from ocr_huawei_historical_target_alias order by node_id
                """);
        try (var app = start(database, peer, true, "30s")) {
            assertThat(output.getAll().substring(outputStart))
                    .contains("OCR_HUAWEI_HISTORICAL_TARGET_UNAVAILABLE recorded=2 available=0 unavailable=2");
            var profile = app.getBean(FileParseProfileRepository.class).findVersionById(APP, historical.versionId()).orElseThrow();
            var admission = app.getBean(FileParseFlowPublicationAdmission.class);
            assertThatThrownBy(() -> admission.verifyStage(profile, profile.stageConfig().getFirst()))
                    .hasMessage("FLOW_TARGET_BINDING_DRIFT");
            var round = profile.stageConfig().stream().flatMap(stage -> PostQualityConfiguration.rounds(stage).stream()).findFirst().orElseThrow();
            assertThatThrownBy(() -> admission.verifyRepair(profile, round)).hasMessage("FLOW_TARGET_BINDING_DRIFT");
            var tool = app.getBean(FileParseToolRegistry.class).require(historical.pin().toolCode(), historical.pin().toolVersion());
            var nativeTargets = app.getBean(FileParseOcrNativeTargets.class);
            assertThatThrownBy(() -> nativeTargets.resolvePinned(APP, historical.node().parameters(), tool, historical.pin()))
                    .hasMessage("FLOW_OCR_PROVIDER_BINDING_UNAVAILABLE");
            assertThat(jdbc.queryForList("""
                    select node_id,replacement_binding_digest,qualified_at from ocr_huawei_historical_target_alias order by node_id
                    """)).isEqualTo(original);
            assertThat(original).allSatisfy(alias -> {
                if (previouslyQualified) assertThat(alias.get("qualified_at")).isNotNull();
                else assertThat(alias.get("qualified_at")).isNull();
            });
            assertThat(peer.valid).hasSize(Math.toIntExact(before));
        }
    }

    private static void assertCompactOcrMustDrain(JdbcTemplate jdbc, CredentialAdoptionSource adapter) {
        jdbc.update("""
                insert into file_parse_tool_debug_run (id,tenant_id,source_app_id,requested_by,session_id,tool_code,tool_version,
                    implementation_digest,idempotency_key,command,command_digest,async_job_id,state,created_at,deadline)
                values (99001,?,?,?,?, 'document.ocr-extract','1',?,'pending-compact-ocr','{}'::jsonb,?,99003,
                    'WAITING_RESOURCE',clock_timestamp(),clock_timestamp()+interval '5 minutes')
                """, TENANT, APP, 1L, 99002L, "a".repeat(64), "b".repeat(64));
        assertThat(adapter.quiescent(jdbc)).isFalse();
        jdbc.update("""
                update file_parse_tool_debug_run set state='FAILED',finished_at=clock_timestamp(),error_code='FIXTURE_DRAINED',
                    version_no=version_no+1 where tenant_id=? and source_app_id=? and id=99001
                """, TENANT, APP);
        assertThat(adapter.quiescent(jdbc)).isTrue();
    }

    private static String immutableVersion(JdbcTemplate jdbc, Long versionId) {
        return jdbc.queryForObject("select to_jsonb(v)::text from file_parse_profile_version v where id=?", String.class, versionId);
    }

    private record HistoricalFlow(Long versionId, String planDigest, FileParseFlowNodeDefinition.Tool node,
            FileParseFlowToolTargetBinding pin) { }

    private static void seedVolcenginePin(JdbcTemplate jdbc, long appId, long tenantId, long jobId, boolean exactTarget) {
        long ownerId = jobId + 100;
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,
                    trigger_mode,status,payload,max_attempts,next_run_at,created_at,updated_at,requested_by_type,requested_by_id)
                values (?,?,?,'APP','ocr_recognition','ocr_recognition',?,'THREAD','SUCCEEDED',
                    '{}',1,clock_timestamp(),clock_timestamp(),clock_timestamp(),'SYSTEM',null)
                """, jobId, tenantId, appId, Long.toString(ownerId));
        assertThat(jdbc.update("""
                insert into ocr_native_provider_effect_pin(tenant_id,source_app_id,owner_kind,owner_id,effect_key,job_id,
                    provider_id,provider_revision,target_digest,binding_id,binding_generation,policy_generation,material_version)
                select ?,?,'OCR_RECOGNITION',?,repeat('a',64),?,r.provider_id,r.revision,
                    case when ? then r.configuration_digest else repeat('f',64) end,
                    r.binding_id,b.binding_generation,b.policy_generation,b.fixed_material_version
                from ocr_native_provider_registration r join credential_binding b on b.id=r.binding_id
                where r.provider_id=? and r.state='STAGED'
                """, tenantId, appId, ownerId, jobId, exactTarget, NativeOcrProviderRegistration.LEGACY_VOLCENGINE_ID)).isOne();
    }

    private static final class Peer implements AutoCloseable {
        private final ControlledHttpsIdentity identity;
        private final HttpsServer server;
        private final OkHttpClient client;
        private final CopyOnWriteArrayList<Boolean> valid = new CopyOnWriteArrayList<>();

        private Peer() throws Exception {
            identity = ControlledHttpsIdentity.create(java.util.List.of("127.0.0.1"));
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));
            server.createContext("/", exchange -> {
                try (exchange) {
                    var body = exchange.getRequestBody().readAllBytes();
                    var headers = exchange.getRequestHeaders();
                    String authorization = headers.getFirst("Authorization");
                    boolean huawei = exchange.getRequestURI().getPath().startsWith("/v2/");
                    String signed = field(authorization, "SignedHeaders");
                    var canonicalHeaders = new StringBuilder();
                    for (String name : signed.split(";"))
                        canonicalHeaders.append(name).append(':').append(headers.getFirst(name).trim()).append('\n');
                    String path = exchange.getRequestURI().getRawPath() + (huawei ? "/" : "");
                    String query = huawei ? "" : exchange.getRequestURI().getRawQuery();
                    String canonical = "POST\n" + path + "\n" + query + "\n" + canonicalHeaders + "\n" + signed + "\n" + Sha256Digests.bytes(body);
                    byte[] key = SECRET;
                    String timestamp = headers.getFirst(huawei ? "X-Sdk-Date" : "X-Date");
                    String scope = timestamp.substring(0, 8) + "/cn-north-1/cv/request";
                    if (!huawei) for (String part : scope.split("/")) key = hmac(key, part);
                    String toSign = (huawei ? "SDK-HMAC-SHA256" : "HMAC-SHA256") + "\n" + timestamp + "\n"
                            + (huawei ? "" : scope + "\n") + Sha256Digests.bytes(canonical.getBytes(StandardCharsets.UTF_8));
                    valid.add(field(authorization, "Signature").equals(HexFormat.of().formatHex(hmac(key, toSign)))
                            && (huawei ? "/v2/original-project/ocr/general-text".equals(exchange.getRequestURI().getRawPath())
                                    && "original-project".equals(headers.getFirst("X-Project-Id"))
                                    && STS.equals(headers.getFirst("X-Security-Token"))
                            : "Action=OCRNormal&Version=2020-08-26".equals(query)));
                    byte[] reply = (huawei
                            ? "{\"result\":{\"words_block_count\":1,\"words_block_list\":[{\"words\":\"signed owned result\"}]}}"
                            : "{\"code\":10000,\"data\":{\"line_texts\":[\"signed owned result\"]}}").getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, reply.length);
                    exchange.getResponseBody().write(reply);
                } catch (Exception failed) {
                    valid.add(false);
                }
            });
            server.start();
            var store = KeyStore.getInstance("PKCS12");
            try (var stream = Files.newInputStream(identity.keyStorePath())) {
                store.load(stream, ControlledHttpsIdentity.PASSWORD.toCharArray());
            }
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(store);
            client = new OkHttpClient.Builder().sslSocketFactory(identity.sslContext().getSocketFactory(),
                    (X509TrustManager) trust.getTrustManagers()[0]).build();
        }

        private String origin() { return "https://127.0.0.1:" + server.getAddress().getPort(); }

        private static String field(String header, String name) {
            return header.substring(header.indexOf(name + "=") + name.length() + 1).split(",", 2)[0];
        }

        private static byte[] hmac(byte[] key, String value) throws Exception {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        }

        @Override public void close() {
            server.stop(0);
            client.connectionPool().evictAll();
            identity.close();
        }
    }
}
