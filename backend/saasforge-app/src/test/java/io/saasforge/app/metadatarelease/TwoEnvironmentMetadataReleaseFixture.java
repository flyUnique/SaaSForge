package io.saasforge.app.metadatarelease;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.iam.application.ApiKeyApplicationService;
import io.saasforge.iam.application.CreateApiKeyCommand;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.core.apikey.IamApiKeyType;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Preview;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.security.AppContext;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Two independent databases and HTTP receivers; all metadata contributors are production beans. */
final class TwoEnvironmentMetadataReleaseFixture implements AutoCloseable {
    static final String APP_CODE = "native-app";
    static final String OTHER_APP_CODE = "other-native-app";
    private static final String AI_PROVIDER = "two-env-agent-provider";
    private static final String AI_BASE_URL = "http://127.0.0.1:1/v1";
    final Environment source;
    final Environment target;

    TwoEnvironmentMetadataReleaseFixture(PostgreSQLContainer sourceDb, PostgreSQLContainer targetDb) {
        this(sourceDb, targetDb, List.of(), Map.of());
    }

    TwoEnvironmentMetadataReleaseFixture(PostgreSQLContainer sourceDb, PostgreSQLContainer targetDb,
            List<Class<?>> externalConfiguration, Map<String, String> additionalProperties) {
        source = new Environment(start(sourceDb, "native-source", externalConfiguration, additionalProperties), 91_001L, 91_002L, 91_101L, 91_102L);
        try {
            target = new Environment(start(targetDb, "native-target", externalConfiguration, additionalProperties), 92_001L, 92_002L, 92_101L, 92_102L);
        } catch (RuntimeException failure) {
            source.close();
            throw failure;
        }
    }

    /** A single disposable local server with the same real trusted two-App/two-tenant identity fixture. */
    static Environment local(PostgreSQLContainer database,List<Class<?>> externalConfiguration,Map<String,String> properties) {
        return new Environment(start(database,"native-tool-flow",externalConfiguration,properties),93_001L,93_002L,93_101L,93_102L);
    }

    static Environment restartLocal(Environment previous,PostgreSQLContainer database,List<Class<?>> externalConfiguration,Map<String,String> properties) {
        previous.close();
        return new Environment(start(database,"native-tool-flow",externalConfiguration,properties),previous.appId,previous.otherAppId,previous.tenantA,previous.tenantB,false);
    }

    Promotion promote(List<ExportRequest> roots, String requestKey) {
        return promote(roots, requestKey, source.appId, target.appId);
    }

    Promotion promote(List<ExportRequest> roots, String requestKey, long sourceApp, long targetApp) {
        var tenantCodes = roots.stream().map(ExportRequest::key).filter(key -> key.metadataScope().equals("TENANT"))
                .map(key -> key.tenantCode()).distinct().toList();
        if (tenantCodes.size() > 1) throw new AssertionError("A release has one trusted source tenant");
        long sourceTenant = tenantCodes.isEmpty() ? 1L : source.bean(io.saasforge.iam.port.IamTenantRepository.class)
                .findByCode(tenantCodes.getFirst()).orElseThrow().tenantId();
        var caller = source.access(sourceApp, sourceTenant);
        var receiver = target.access(targetApp, 1L);
        var key = target.bean(ApiKeyApplicationService.class).createApiKey(new CreateApiKeyCommand(
                targetApp, 1L, 1L, "Native metadata receiver", IamApiKeyType.SHORT_TERM,
                "TEMPORARY_INTEGRATION", null,
                Set.of(ReleasePromotionService.RECEIVER_RECEIVE, ReleasePromotionService.RECEIVER_READ),
                Set.of(), Instant.now().plusSeconds(3600), 1L));
        var writer = source.access(sourceApp, 1L);
        var credential = source.bean(io.saasforge.credential.core.service.CredentialManagementService.class).create(
                writer.securityContext(), new io.saasforge.credential.core.service.CreateCredentialCommand(
                        io.saasforge.credential.core.model.CredentialScope.app(sourceApp),
                        "native-receiver-" + key.apiKey().apiKeyId(), "Native metadata receiver",
                        new io.saasforge.credential.core.model.CredentialMaterial.ApiKey(key.rawApiKey()), null));
        TargetRecord registered = source.bean(ReleasePromotionService.class).createTarget(writer,
                "native-target-" + io.saasforge.common.crypto.Sha256Digests.bytes(requestKey.getBytes(java.nio.charset.StandardCharsets.UTF_8)).substring(0, 12),
                "native-target", target.baseUri(), credential.id());
        var bundle = source.bean(ReleasePromotionService.class).createBundle(caller, roots);
        var receipt = source.bean(ReleasePromotionService.class).push(caller, bundle.id(), registered.id(), requestKey);
        if (!"native-target".equals(receipt.targetEnvironmentId())) throw new AssertionError("Wrong receiver identity");
        var installed = target.bean(ReleasePreflightService.class).installation(receiver, receipt.installationId());
        if (!installed.appId().equals(targetApp)) throw new AssertionError("Receiver App not translated");
        return new Promotion(bundle.id(), receipt.installationId());
    }

    record Promotion(Long sourceBundleId, Long targetInstallationId) { }

    Long bindAll(Promotion promotion, long sourceApp, long targetApp) {
        var bundle = source.bean(ReleasePromotionService.class).getBundle(source.access(sourceApp, 1L), promotion.sourceBundleId());
        var requirements = bundle.artifacts().stream().flatMap(artifact -> artifact.environmentRequirements().stream())
                .distinct().sorted(java.util.Comparator.comparingInt(requirement -> requirement.kind().equals("TENANT") ? 0 : 1)).toList();
        var bindings = target.bean(io.saasforge.metadatarelease.core.EnvironmentBindingService.class);
        Long installation = promotion.targetInstallationId();
        for (var requirement : requirements) {
            var candidates = bindings.candidates(target.access(targetApp, 1L), installation, requirement.logicalKey(),
                    new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0, 100, ""));
            var candidate = candidates.items().stream().filter(item -> {
                if (!(item.value() instanceof io.saasforge.metadatarelease.core.model.BindingValue.Tenant tenant)) return true;
                tools.jackson.databind.JsonNode contract;
                try { contract = target.bean(tools.jackson.databind.ObjectMapper.class).readTree(requirement.contractJson()); }
                catch (tools.jackson.core.JacksonException invalid) { throw new AssertionError(invalid); }
                String tenantCode = contract.path("sourceTenantCode").asText();
                Long expectedTenant = switch (tenantCode) {
                    case "tenant-a" -> target.tenantA;
                    case "tenant-b" -> target.tenantB;
                    default -> {
                        if (!source.caller(sourceApp, 1L).tenantContext().tenantCode().equals(tenantCode))
                            throw new AssertionError("Unregistered source tenant mapping: " + tenantCode);
                        yield 1L;
                    }
                };
                return tenant.tenantId().equals(expectedTenant);
            }).findFirst().orElseThrow(() -> new AssertionError("No qualified target binding: " + requirement));
            installation = bindings.bind(target.access(targetApp, 1L), installation, requirement.logicalKey(), candidate.value(), 0).installationId();
        }
        return installation;
    }

    static final class Environment implements AutoCloseable {
        final ConfigurableApplicationContext context;
        final JdbcTemplate jdbc;
        final TransactionTemplate transactions;
        final long appId;
        final long otherAppId;
        final long tenantA;
        final long tenantB;
        private final Map<String, SecurityContext> sessions = new ConcurrentHashMap<>();

        Environment(ConfigurableApplicationContext context,long appId,long otherAppId,long tenantA,long tenantB) {
            this(context,appId,otherAppId,tenantA,tenantB,true);
        }
        Environment(ConfigurableApplicationContext context,long appId,long otherAppId,long tenantA,long tenantB,boolean initializeIdentity) {
            this.context = context;
            if (!(bean(io.saasforge.metadatarelease.port.PreparationExecutionPort.class)
                    instanceof io.saasforge.app.metadatarelease.adapter.SessionValidatedPreparationExecutionAdapter)) {
                throw new AssertionError("Production requester-session fence missing");
            }
            this.jdbc = bean(JdbcTemplate.class);
            this.transactions = new TransactionTemplate(bean(PlatformTransactionManager.class));
            this.appId = appId;
            this.otherAppId = otherAppId;
            this.tenantA = tenantA;
            this.tenantB = tenantB;
            if(initializeIdentity)seedIdentity();
        }
        <T> T bean(Class<T> type) { return context.getBean(type); }
        URI baseUri() {
            return URI.create("http://127.0.0.1:" + ((ServletWebServerApplicationContext) context).getWebServer().getPort());
        }
        private String clientCode(long selectedApp) { return "native-acceptance-" + selectedApp; }
        SecurityContext caller(long selectedApp, long selectedTenant) {
            return sessions.computeIfAbsent(selectedApp + ":" + selectedTenant, ignored -> {
                var app = new AppContext(selectedApp, selectedApp == appId ? APP_CODE : OTHER_APP_CODE, "Native acceptance", 0L);
                var authenticated = bean(IamAuthenticationService.class).createSecurityContext(1L, selectedTenant, app);
                var issued = bean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(authenticated,
                        RefreshClientType.ADMIN_WEB, clientCode(selectedApp), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
                return authenticated.withSessionId(issued.sessionId());
            });
        }
        SecurityContext renewCaller(long selectedApp,long selectedTenant,long principalId) {
            var previous=caller(selectedApp,selectedTenant);
            bean(RefreshSessionService.class).revokeByPrincipal(selectedTenant,PrincipalType.SYS_USER,previous.actor().actorId(),
                    RefreshClientType.ADMIN_WEB,clientCode(selectedApp),"native-acceptance-session-switch");
            var authenticated=bean(IamAuthenticationService.class).createSecurityContext(principalId,selectedTenant,previous.appContext());
            var issued=bean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(authenticated,
                    RefreshClientType.ADMIN_WEB,clientCode(selectedApp), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
            var current=authenticated.withSessionId(issued.sessionId());
            if(current.sessionId().equals(previous.sessionId())) throw new AssertionError("Session must be newly persisted");
            sessions.put(selectedApp+":"+selectedTenant,current);return current;
        }
        ReleaseAccess access(long selectedApp, long selectedTenant) {
            var current = caller(selectedApp, selectedTenant);
            return new ReleaseAccess(current.appId(), current.appCode(), current.tenantId(),
                    new ReleaseActor(PrincipalType.SYS_USER, current.actor().actorId(), null), current);
        }
        String bearer(long selectedApp, long selectedTenant) {
            return bean(AuthTokenService.class).issueToken(caller(selectedApp, selectedTenant)).accessToken();
        }
        InstallationState prepare(Long installationId) { return prepare(installationId, appId); }
        InstallationState prepare(Long installationId, long selectedApp) {
            var access = access(selectedApp, 1L);
            var preflight = bean(ReleasePreflightService.class).preflight(access, installationId);
            if (preflight.state() != InstallationState.READY_TO_INSTALL)
                throw new AssertionError("Native preflight: " + preflight);
            var job = bean(AsyncJobService.class).submitOrGet(new SubmitAsyncJobCommand(1L, selectedApp,
                    MetadataReleaseInstallJobHandler.JOB_TYPE, MetadataReleaseInstallJobHandler.BIZ_TYPE,
                    installationId.toString(), Map.of("planRevision", Long.toString(preflight.planRevision()),
                    "requesterSessionId", access.securityContext().sessionId().toString()), 3,
                    "native-prepare:" + installationId + ":" + preflight.planRevision(), AsyncJobTriggerMode.SCHEDULED,
                    0, Duration.ofMinutes(10), null, true, ExecutionScope.APP),
                    new AsyncJobRequester(PrincipalType.SYS_USER, 1L));
            return completePreparationJob(installationId, selectedApp, job.jobId());
        }
        InstallationState completePreparationJob(Long installationId, long selectedApp, Long jobId) {
            var worker = bean(AsyncJobWorker.class);
            var jobs = bean(AsyncJobRepository.class);
            // A genuine preparation can yield after its execution slice and resume on the same job.
            org.awaitility.Awaitility.await().pollInSameThread().pollDelay(Duration.ZERO)
                    .pollInterval(Duration.ofMillis(100)).atMost(Duration.ofMinutes(2)).until(() -> {
                        worker.runById(jobId);
                        var status = jobs.findById(1L, selectedApp, jobId).orElseThrow().status();
                        return status != AsyncJobStatus.PENDING && status != AsyncJobStatus.RUNNING;
                    });
            var actualJob = jobs.findById(1L, selectedApp, jobId).orElseThrow();
            if (actualJob.status() != AsyncJobStatus.SUCCEEDED)
                throw new AssertionError("Native preparation job failed: " + actualJob.status()
                        + " error=" + actualJob.lastError());
            var access = access(selectedApp, 1L);
            var result = bean(ReleasePreflightService.class).installation(access, installationId);
            if (result.state() == InstallationState.READY_TO_INSTALL || result.state() == InstallationState.INSTALLING) {
                throw new AssertionError("Native preparation incomplete: " + actualJob + " installation=" + result);
            }
            return result.state();
        }
        Receipt apply(Long installationId, String requestKey) { return apply(installationId, requestKey, appId); }
        Receipt apply(Long installationId, String requestKey, long selectedApp) {
            var access = access(selectedApp, 1L);
            var applications = bean(MetadataApplicationService.class);
            var preview = applications.previewApply(access, installationId);
            if (preview.items().stream().anyMatch(item -> item.action().name().equals("BLOCKED")))
                throw new AssertionError("Native application blocked: " + preview.items());
            var receipt = applications.apply(access, installationId, confirm(preview, requestKey));
            NativeApplicationReceiptAssertions.assertReceipt(this, access, receipt);
            return receipt;
        }
        Receipt restore(Receipt application, String requestKey) { return restore(application, requestKey, appId); }
        Receipt restore(Receipt application, String requestKey, long selectedApp) {
            var access = access(selectedApp, 1L);
            var applications = bean(MetadataApplicationService.class);
            var preview = applications.previewRevert(access, application.id());
            if (preview.reverts().stream().anyMatch(item -> !item.findings().isEmpty()))
                throw new AssertionError("Native restoration blocked: " + preview.reverts());
            var receipt = applications.revert(access, application.id(), confirm(preview, requestKey));
            NativeApplicationReceiptAssertions.assertReceipt(this, access, receipt);
            return receipt;
        }
        private static Confirm confirm(Preview preview, String key) {
            return new Confirm(preview.id(), preview.digest(), key, "Independent native acceptance",
                    preview.items().stream().filter(item -> item.action().name().equals("REPLACE"))
                            .map(item -> item.key()).collect(java.util.stream.Collectors.toSet()));
        }
        private void seedIdentity() {
            for (long selectedApp : List.of(appId, otherAppId)) {
                jdbc.update("""
                        insert into sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no)
                        values(?,?,'Native acceptance','BUSINESS','ACTIVE','{}'::jsonb,now(),now(),0)
                        """, selectedApp, selectedApp == appId ? APP_CODE : OTHER_APP_CODE);
            }
            for (long selectedApp : List.of(appId, otherAppId)) {
                jdbc.update("""
                        insert into sys_app_client(id,app_id,client_code,client_name,client_type,status,allowed_origins,config_payload,created_at,updated_at,version)
                        values(?,?,?,'Native acceptance','ADMIN_WEB','ACTIVE','[]'::jsonb,'{}'::jsonb,now(),now(),0)
                        """, selectedApp * 100 + 50, selectedApp, clientCode(selectedApp));
            }
            for (long selectedTenant : List.of(tenantA, tenantB)) {
                String code = selectedTenant == tenantA ? "tenant-a" : "tenant-b";
                jdbc.update("""
                        insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)
                        values(?,?,?,'ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now())
                        """, selectedTenant, code, code);
                jdbc.update("""
                        insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                        values(?,1,?,'ACTIVE',now(),now())
                        """, selectedTenant * 10, selectedTenant);
                long roleId = selectedTenant * 10 + 1;
                jdbc.update("""
                        insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                        values(?,?,'SUPER_ADMIN','Native acceptance','INTERNAL','ACTIVE',now(),now())
                        """, roleId, selectedTenant);
                jdbc.update("""
                        insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(?,?,1,?,now())
                        """, roleId + 1, selectedTenant, roleId);
            }
            long linkId = appId * 100;
            for (long selectedApp : List.of(appId, otherAppId)) for (long selectedTenant : List.of(1L, tenantA, tenantB)) {
                jdbc.update("""
                        insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no)
                        values(?,?,?,'ACTIVE','{}'::jsonb,now(),now(),now(),0)
                        """, linkId++, selectedTenant, selectedApp);
            }
        }
        @Override public void close() { context.close(); }
    }

    private static ConfigurableApplicationContext start(PostgreSQLContainer database, String name,
            List<Class<?>> externalConfiguration, Map<String, String> additionalProperties) {
        String credentialKey = Base64.getEncoder().encodeToString(new byte[32]);
        var application = new SpringApplicationBuilder(SaaSForgeApplication.class, StorageConfiguration.class,
                TwoEnvironmentAgentNativeAcceptanceTest.AgentExternalConfiguration.class, AiRegistrationConfiguration.class)
                .sources(externalConfiguration.toArray(Class<?>[]::new)).web(WebApplicationType.SERVLET);
        var arguments = new java.util.ArrayList<>(List.of(
                        "--spring.datasource.url=" + database.getJdbcUrl(),
                        "--spring.datasource.username=" + database.getUsername(),
                        "--spring.datasource.password=" + database.getPassword(),
                        "--server.address=127.0.0.1", "--server.port=0", "--spring.main.banner-mode=off",
                        "--saasforge.auth.token-secret=native-metadata-acceptance-secret-32-bytes",
                        "--saasforge.security.api-key.pepper=native-api-key-acceptance-only-pepper",
                        "--saasforge.verification.code-secret=native-verification-acceptance-only-secret",
                        "--saasforge.verification.grant.secret=native-verification-grant-acceptance-secret",
                        "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.username=admin",
                        "--saasforge.bootstrap.admin.password=native-acceptance-only-password",
                        "--saasforge.bootstrap.admin.execution-id=native-acceptance:" + name,
                        "--saasforge.agent.mcp-skill-resource-manifest=" + TwoEnvironmentAgentNativeAcceptanceTest.MCP_MANIFEST,
                        "--saasforge.ai.enabled=true", "--saasforge.ai.provider=" + AI_PROVIDER,
                        "--saasforge.ai.protocol=openai-compatible", "--saasforge.ai.openai-compatible.base-url=" + AI_BASE_URL,
                        "--saasforge.ai.openai-compatible.provider-id=" + HttpProviderAdoptionFixture.AI_ID,
                        "--saasforge.ai.model-profiles.structured-default.model=fixture-agent-model",
                        "--saasforge.ai.model-profiles.structured-default.max-input-tokens=16000",
                        "--saasforge.ai.model-profiles.structured-default.max-output-tokens=2000",
                        "--saasforge.ai.model-profiles.multimodal-default.model=fixture-agent-model",
                        "--saasforge.ai.model-profiles.multimodal-default.max-input-tokens=64000",
                        "--saasforge.ai.model-profiles.multimodal-default.max-output-tokens=12000",
                        "--saasforge.ai.model-profiles.planner-safe.model=fixture-agent-model",
                        "--saasforge.ai.model-profiles.planner-safe.max-input-tokens=32768",
                        "--saasforge.ai.model-profiles.planner-safe.max-output-tokens=8192",
                        "--saasforge.env=" + name, "--saasforge.metadata-release.allow-loopback-http=true",
                        "--saasforge.credential.keyring.active-version=test-key",
                        "--saasforge.credential.keyring.keys.test-key=" + credentialKey,
                        "--saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION
                                + "=" + FileParseDeliveryAdoptionFixture.KEYRING_KEY,
                        "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                        "--saasforge.ocr.enabled=false", "--saasforge.external-automation.enabled=false",
                        "--saasforge.scheduled-task.bootstrap-enabled=false"));
        arguments.removeIf(argument -> additionalProperties.keySet().stream().anyMatch(key -> argument.startsWith("--"+key+"=")));
        additionalProperties.forEach((key, value) -> arguments.add("--" + key + "=" + value));
        return application.run(arguments.toArray(String[]::new));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AiRegistrationConfiguration {
        @Bean FlywayMigrationStrategy prepareAiProvider(org.springframework.core.env.Environment environment) {
            return flyway -> {
                if (!environment.getProperty("saasforge.ai.enabled", Boolean.class, false)) {
                    FileParseDeliveryAdoptionFixture.migrateEmpty(flyway);
                    return;
                }
                HttpProviderAdoptionFixture.migrate(flyway, Map.of(
                        "AI_ENABLED", "true", "AI_PROVIDER", AI_PROVIDER, "AI_OPENAI_COMPATIBLE_BASE_URL", AI_BASE_URL,
                        "AI_OPENAI_COMPATIBLE_API_KEY", "synthetic-two-environment-fixture"));
            };
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StorageConfiguration {
        @Bean ObjectStoragePort independentByteStorage() { return new ByteStorage(); }
    }
    static final class ByteStorage implements ObjectStoragePort {
        private final Map<String, GetObjectResponse> objects = new ConcurrentHashMap<>();
        public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) { throw new UnsupportedOperationException("Use streamed upload"); }
        public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) { throw new UnsupportedOperationException("No public fixture URLs"); }
        public void putObject(PutObjectRequest request) {
            try {
                if (request.sizeBytes() == null || request.sizeBytes() < 0 || request.sizeBytes() > 10_485_760L)
                    throw new IllegalArgumentException("Bounded fixture object required");
                byte[] bytes = request.inputStream().readNBytes(Math.toIntExact(request.sizeBytes()) + 1);
                if (bytes.length != request.sizeBytes()) throw new IllegalArgumentException("Object size mismatch");
                String checksum = io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
                if (!checksum.equals(request.checksumSha256())) throw new IllegalArgumentException("Object checksum mismatch");
                objects.put(request.objectKey(), new GetObjectResponse(request.objectKey(), request.contentType(), request.sizeBytes(), checksum, bytes));
            } catch (IOException failure) { throw new IllegalStateException("Object upload failed", failure); }
        }
        public GetObjectResponse getObject(String key) {
            var object = objects.get(key);
            if (object == null) throw new IllegalArgumentException("Object missing");
            return object;
        }
        public GetObjectResponse getObjectBounded(String key, int maximum) {
            var object = getObject(key);
            if (maximum < 0 || object.sizeBytes() > maximum) throw new IllegalArgumentException("Object exceeds bound");
            return object;
        }
        public InputStream openObjectBounded(String key, int maximum) { return new ByteArrayInputStream(getObjectBounded(key, maximum).content()); }
        public ObjectMetadata getObjectMetadata(String key) {
            var object = getObject(key);
            return new ObjectMetadata(key, object.contentType(), object.sizeBytes(), object.checksumSha256());
        }
        public void deleteObject(String key) { objects.remove(key); }
    }
    @Override public void close() { target.close(); source.close(); }
}
