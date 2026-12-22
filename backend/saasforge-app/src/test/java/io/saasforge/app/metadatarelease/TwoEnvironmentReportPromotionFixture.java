package io.saasforge.app.metadatarelease;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialAuthority;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.metadatarelease.adapter.http.HttpReleaseTransport;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.port.ReleaseAttachmentContentPort;
import io.saasforge.metadatarelease.port.ReleaseReceiverProtocol;
import io.saasforge.metadatarelease.port.ReleaseTransportPort;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import io.saasforge.app.metadatarelease.adapter.ReportReleaseObservationAdapter;
import io.saasforge.app.metadatarelease.config.MetadataReleaseProperties;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.iam.application.ApiKeyApplicationService;
import io.saasforge.iam.application.ApiKeyCreationResult;
import io.saasforge.iam.application.CreateApiKeyCommand;
import io.saasforge.iam.core.apikey.IamApiKeyType;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.ReleaseInstallationService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.port.routing.RouteResource;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.Receipt;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.reporting.application.operations.ReportOperationsQueryService;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Arrays;
import java.util.Base64;

final class TwoEnvironmentReportPromotionFixture implements AutoCloseable {

    static final long SOURCE_APP_ID = 91_001L;
    static final long TARGET_APP_ID = 92_001L;
    static final long SOURCE_TENANT_A = 91_101L;
    static final long SOURCE_TENANT_B = 91_102L;
    static final long TARGET_TENANT_A = 92_101L;
    static final long TARGET_TENANT_B = 92_102L;
    static final long BASELINE_REPORT_VERSION_ID = 92_700L;
    static final String APP_CODE = "reporting-app";
    static final String REPORT_CODE = "monthly-sales";
    static final String ORIGIN_DOMAIN = "reporting";

    private static final long SOURCE_USER_ID = 91_201L;
    private static final long TARGET_USER_ID = 92_201L;
    private static final Set<String> ALL_RELEASE_PERMISSIONS = Set.of(
            "metadata-release:bundle:write",
            "metadata-release:bundle:read",
            "metadata-release:bundle:push",
            "metadata-release:target:read",
            "metadata-release:target:write",
            "metadata-release:installation:read",
            "metadata-release:installation:install",
            "metadata-release:binding:read",
            "metadata-release:binding:write",
            "metadata:version-route:read",
            "metadata:version-route:write",
            "metadata:version-route:activate",
            "metadata:version-route:pause",
            "metadata:version-route:rollback"
    );

    private final ConfigurableApplicationContext source;
    private final ConfigurableApplicationContext target;
    private final JdbcTemplate sourceJdbc;
    private final JdbcTemplate targetJdbc;
    private final ControlledHttpsIdentity tls;
    private final ReleaseReceiverTlsRelay receiver;
    static final byte[] ATTACHMENT = {3, 1, 4, 1, 5, 9};
    static final String ATTACHMENT_ORIGIN = "fixture-attachment";
    private static final PortableAttachment ATTACHMENT_DESCRIPTOR = new PortableAttachment("wire", "STATIC_ATTACHMENT",
            "attachment.bin", "application/octet-stream", ATTACHMENT.length,
            io.saasforge.common.crypto.Sha256Digests.bytes(ATTACHMENT));
    private final String sourceEnvironment;
    private final ReleaseAccess sourceAccess;
    private final ReleaseAccess targetAccess;
    private String receiverApiKey;

    private Long bundleId;
    private Long installationId;
    private Long firstConfigRevisionId;
    private Long firstCandidateSetId;
    private RouteModels.VersionReference firstCandidate;
    private Long currentCandidateInstallationId;
    private long currentRouteVersion;

    TwoEnvironmentReportPromotionFixture(
            PostgreSQLContainer sourceDatabase,
            PostgreSQLContainer targetDatabase
    ) {
        this(sourceDatabase, targetDatabase, "source-test", "target-test");
    }

    TwoEnvironmentReportPromotionFixture(PostgreSQLContainer sourceDatabase, PostgreSQLContainer targetDatabase,
            String sourceEnvironment, String targetEnvironment) {
        this.sourceEnvironment = sourceEnvironment;
        tls = ControlledHttpsIdentity.create(List.of("localhost"));
        source = start(sourceDatabase, sourceEnvironment, tls);
        target = start(targetDatabase, targetEnvironment, tls);
        receiver = new ReleaseReceiverTlsRelay(tls, URI.create("http://127.0.0.1:" + targetPort()));
        sourceJdbc = source.getBean(JdbcTemplate.class);
        targetJdbc = target.getBean(JdbcTemplate.class);
        seedEnvironment(sourceJdbc, SOURCE_APP_ID, SOURCE_TENANT_A, SOURCE_TENANT_B,
                91_002L, 91_103L, 91_104L, SOURCE_USER_ID);
        seedEnvironment(targetJdbc, TARGET_APP_ID, TARGET_TENANT_A, TARGET_TENANT_B,
                92_002L, 92_103L, 92_104L, TARGET_USER_ID);
        registerActualRoleGrants(source, sourceJdbc, SOURCE_APP_ID, SOURCE_TENANT_A, SOURCE_USER_ID);
        registerActualRoleGrants(target, targetJdbc, TARGET_APP_ID, TARGET_TENANT_A, TARGET_USER_ID);
        createFixtureTables(sourceJdbc);
        createFixtureTables(targetJdbc);
        sourceAccess = access(source, SOURCE_APP_ID, SOURCE_TENANT_A, SOURCE_USER_ID);
        targetAccess = access(target, TARGET_APP_ID, TARGET_TENANT_A, TARGET_USER_ID);
        registerTransport(targetEnvironment);
    }

    Long publishSourceReport() {
        var root = new ExportRequest(
                new ArtifactKey("REPORT_VERSION", "APP", APP_CODE, null, REPORT_CODE),
                1L,
                ORIGIN_DOMAIN);
        var record = source.getBean(ReleasePromotionService.class)
                .createBundle(sourceAccess, List.of(root));
        bundleId = record.id();
        List<String> types = record.bundle().artifacts().stream()
                .map(value -> value.ref().key().resourceType())
                .toList();
        if (!types.containsAll(List.of(
                "EXCHANGE_QUERY_VERSION", "BI_DATASET_VERSION",
                "BI_METRIC_VERSION", "REPORT_VERSION"))) {
            throw new IllegalStateException("fixture bundle dependency closure is incomplete");
        }
        return bundleId;
    }

    Receipt push(String requestKey) {
        if (bundleId == null) {
            throw new IllegalStateException("publishSourceReport must run first");
        }
        TargetRecord registered = source.getBean(ReleasePromotionService.class)
                .targets(sourceAccess).getFirst();
        Receipt receipt = source.getBean(ReleasePromotionService.class)
                .push(sourceAccess, bundleId, registered.id(), requestKey);
        installationId = receipt.installationId();
        currentCandidateInstallationId = installationId;
        return receipt;
    }

    ReleasePreflightService.PreflightResult preflight(Long targetInstallationId) {
        return target.getBean(ReleasePreflightService.class)
                .preflight(targetAccess, targetInstallationId);
    }

    List<BindingSnapshot> bindings(Long targetInstallationId) {
        return target.getBean(EnvironmentBindingService.class)
                .bindings(targetAccess, targetInstallationId);
    }

    EnvironmentBindingService.BindingUpdate bindTargetDataSource() {
        DataSourceBinding binding = seedDataSourceRevision(93_001L, 93_002L, 93_003L, "target-a");
        firstConfigRevisionId = binding.configRevisionId();
        return target.getBean(EnvironmentBindingService.class).bind(
                targetAccess, installationId, "warehouse",
                new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(binding.dataSourceVersionId(), binding.configRevisionId()), 0L);
    }

    EnvironmentBindingService.BindingUpdate bindRecoveredInstallation(Long id) {
        DataSourceBinding binding = seedDataSourceRevision(93_001L, 93_002L, 93_003L, "target-a");
        return target.getBean(EnvironmentBindingService.class).bind(
                targetAccess, id, "warehouse",
                new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(binding.dataSourceVersionId(), binding.configRevisionId()), 0L);
    }

    EnvironmentBindingService.BindingUpdate changeTargetDataSourceBinding() {
        var update = changeTargetDataSourceBinding(currentCandidateInstallationId);
        currentCandidateInstallationId = update.installationId();
        return update;
    }

    EnvironmentBindingService.BindingUpdate changeTargetDataSourceBinding(Long installation) {
        DataSourceBinding binding = seedDataSourceRevision(93_001L, 93_002L, 93_004L, "target-b");
        return target.getBean(EnvironmentBindingService.class).bind(
                targetAccess, installation, "warehouse",
                new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(binding.dataSourceVersionId(), binding.configRevisionId()), 1L);
    }

    InstallationState install(Long targetInstallationId) {
        ReleasePreflightService.PreflightResult checked = preflight(targetInstallationId);
        if (checked.state() != InstallationState.READY_TO_INSTALL) {
            throw new IllegalStateException("fixture installation is not ready: " + checked.state());
        }
        ReleaseInstallationService service = target.getBean(ReleaseInstallationService.class);
        InstallationState state = checked.state();
        for (long jobId = 94_001L; jobId < 94_020L && state != InstallationState.READY; jobId++) {
            var execution = PreparationTestData.runningJob(target,targetAccess,targetInstallationId,checked.planRevision());
            state = service.installNext(targetAccess,targetInstallationId,checked.planRevision(),execution.jobId(),execution.attempts());
        }
        if (state != InstallationState.READY) {
            throw new IllegalStateException("fixture installation did not reach READY: " + state);
        }
        currentCandidateInstallationId = targetInstallationId;
        return state;
    }

    RouteModels.State activateWhitelist() {
        firstCandidateSetId = releaseSetId(installationId);
        firstCandidate = preparedReference(installationId);
        var routes=target.getBean(RouteService.class);
        var draft=routes.save(targetAccess.securityContext(),routeIdentity(),0,policy(RouteModels.VersionReference.nativeVersion(Long.toString(BASELINE_REPORT_VERSION_ID)),firstCandidate),"explicit pilot");
        var active=routes.activate(targetAccess.securityContext(),routeIdentity(),draft.versionNo(),"activate pilot");
        currentRouteVersion=active.versionNo();return active;
    }

    RouteModels.State activateCurrentVariant() {
        var routes=target.getBean(RouteService.class);
        var draft=routes.save(targetAccess.securityContext(),routeIdentity(),currentRouteVersion,policy(firstCandidate,preparedReference(currentCandidateInstallationId)),"install target binding variant");
        var active=routes.activate(targetAccess.securityContext(),routeIdentity(),draft.versionNo(),"activate variant");
        currentRouteVersion=active.versionNo();return active;
    }

    ExecutionResult executeTarget(Long tenantId,String requestKey) {
        var caller=runtimeContext(tenantId);
        var transactions=new TransactionTemplate(target.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        return transactions.execute(status->{
            var binding=target.getBean(RouteService.class).bind(caller,routeIdentity(),RouteModels.Mode.FOLLOW,null,requestKey,"a".repeat(64));
            var exact=binding.decision().version();Long reportVersionId=Long.valueOf(exact.version());
            Long selectedInstallationId=exact.reference().origin()==RouteModels.Origin.PREPARED ? exact.reference().preparation().installationId():null;
            Long readySet=selectedInstallationId==null?null:releaseSetId(selectedInstallationId);
            Long configBinding=selectedInstallationId==null?null:bindingRevision(selectedInstallationId);
            targetJdbc.update("""
                    insert into metadata_release_fixture_execution(app_id,tenant_id,request_key,report_version_id,release_set_id,installation_id,binding_revision_id,route_binding_id,created_at)
                    values(?,?,?,?,?,?,?,?,now()) on conflict(app_id,tenant_id,request_key) do nothing
                    """,TARGET_APP_ID,tenantId,requestKey,reportVersionId,readySet,selectedInstallationId,configBinding,binding.id());
            return new ExecutionResult(reportVersionId,readySet,selectedInstallationId,configBinding);
        });
    }

    long rollback() {
        var restored=target.getBean(RouteService.class).rollback(targetAccess.securityContext(),routeIdentity(),currentRouteVersion,2,"fixture rollback");
        currentRouteVersion=restored.versionNo();return restored.currentRevision();
    }
    private SecurityContext runtimeContext(Long tenantId) {
        // Controlled registered runtime principal; both tenant contexts carry the independently checked run permission.
        return new SecurityContext(new io.saasforge.security.TenantContext(tenantId,"tenant", "ORGANIZATION","Tenant",1L),targetAccess.securityContext().appContext(),java.util.Set.of(tenantId),
                targetAccess.securityContext().actor(),Set.of(),Set.of(io.saasforge.reporting.application.common.ReportingPermissionCodes.EXECUTION_RUN),List.of(),null,Set.of(),Set.of(),"protocol-runtime",io.saasforge.security.AuthenticationMethod.BEARER,null);
    }
    private static MetadataIdentity routeIdentity() { return new MetadataIdentity(MetadataScope.APP,TARGET_APP_ID,"REPORT_VERSION",REPORT_CODE); }
    private RouteModels.VersionReference preparedReference(Long id) {
        var root=target.getBean(io.saasforge.metadatarelease.port.ReleaseInstallationRepository.class).findInstalled(TARGET_APP_ID,id).stream().filter(item->"REPORT_VERSION".equals(item.source().key().resourceType())).findFirst().orElseThrow();
        return new RouteModels.VersionReference(RouteModels.Origin.PREPARED,root.localVersionId().toString(),root.preparation());
    }
    private static RouteModels.Policy policy(RouteModels.VersionReference stable,RouteModels.VersionReference candidate) {
        return new RouteModels.Policy(stable,"tenant","tenant-stable-salt",null,List.of(new RouteModels.Rule("pilot",new RouteModels.Condition(RouteModels.Kind.PREDICATE,List.of(),"tenant",RouteModels.Operator.EQ,List.of(Long.toString(TARGET_TENANT_A))),List.of(new RouteModels.Candidate(candidate,10000)))),null);
    }

    void revokeFirstDependency() {
        targetJdbc.update("""
                update exchange_data_source_config_revision
                set revoked_at = now()
                where app_id = ? and id = ?
                """, TARGET_APP_ID, firstConfigRevisionId);
    }

    Long installationId() {
        return installationId;
    }

    Long currentCandidateInstallationId() {
        return currentCandidateInstallationId;
    }

    Long firstCandidateSetId() {
        return firstCandidateSetId;
    }

    int sourcePort() {
        return port(source);
    }

    int targetPort() {
        return port(target);
    }

    JdbcTemplate targetJdbc() {
        return targetJdbc;
    }

    JdbcTemplate sourceJdbc() {
        return sourceJdbc;
    }

    ReleasePromotionRepository sourcePromotionRepository() {
        return source.getBean(ReleasePromotionRepository.class);
    }

    String receiverApiKey() {
        return receiverApiKey;
    }

    TargetRecord rotateReceiverApiKey() {
        var replacement = issueReceiverKey();
        var updated = replace(targetRecord().versionNo(), saveReceiverKey(replacement.rawApiKey()));
        receiverApiKey = replacement.rawApiKey();
        return updated;
    }

    @Override
    public void close() {
        receiver.close();
        target.close();
        source.close();
        tls.close();
    }

    ApiKeyCreationResult issueReceiverKey() {
        return target.getBean(ApiKeyApplicationService.class).createApiKey(
                new CreateApiKeyCommand(TARGET_APP_ID, TARGET_TENANT_A, TARGET_USER_ID,
                        "Metadata receiver", IamApiKeyType.SHORT_TERM, "TEMPORARY_INTEGRATION", null,
                        Set.of(ReleasePromotionService.RECEIVER_RECEIVE, ReleasePromotionService.RECEIVER_READ,
                                io.saasforge.metadatarelease.core.ReleaseAttachmentService.RECEIVE_PERMISSION),
                        Set.of(), Instant.now().plusSeconds(3600), TARGET_USER_ID));
    }

    private void registerTransport(String targetEnvironment) {
        var key = issueReceiverKey();
        receiverApiKey = key.rawApiKey();
        createTarget(sourceAccess, "target-test", targetEnvironment, saveReceiverKey(key.rawApiKey()));
    }

    URI mirrorReceiverKeyInSource(ApiKeyCreationResult key) throws Exception {
        var stored = targetJdbc.queryForMap("""
                select key_prefix,key_last4,key_hash,expires_at from sys_api_key where app_id=? and id=?
                """, TARGET_APP_ID, key.apiKey().apiKeyId());
        Long id = io.saasforge.common.id.MybatisPlusIdGenerator.nextId();
        sourceJdbc.update("""
                insert into sys_api_key(id,app_id,tenant_id,user_id,key_name,key_prefix,key_last4,key_hash,key_type,scenario_code,
                    status,expires_at,created_by,created_at,updated_at)
                values (?,?,?,?, 'Controlled alternative receiver',?,?,?,'SHORT_TERM','TEMPORARY_INTEGRATION','ACTIVE',?,?,now(),now())
                """, id, SOURCE_APP_ID, SOURCE_TENANT_A, SOURCE_USER_ID, stored.get("key_prefix"), stored.get("key_last4"),
                stored.get("key_hash"), stored.get("expires_at"), SOURCE_USER_ID);
        for (String permission : List.of(ReleasePromotionService.RECEIVER_RECEIVE, ReleasePromotionService.RECEIVER_READ,
                io.saasforge.metadatarelease.core.ReleaseAttachmentService.RECEIVE_PERMISSION)) {
            sourceJdbc.update("""
                    insert into sys_api_key_permission(id,tenant_id,api_key_id,permission_code,created_by,created_at)
                    values (?,?,?,?,?,now())
                    """, io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), SOURCE_TENANT_A, id, permission, SOURCE_USER_ID);
        }
        URI origin = URI.create("http://127.0.0.1:" + sourcePort());
        var diagnostic = java.net.http.HttpRequest.newBuilder(origin.resolve("/api/v1/metadata-releases/receiver/identity"))
                .header("X-Api-Key", key.rawApiKey()).GET().build();
        var response = java.net.http.HttpClient.newHttpClient().send(diagnostic, java.net.http.HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200 || !response.body().contains(sourceEnvironment)) {
            throw new AssertionError("Alternative receiver must authenticate the exact synthetic key");
        }
        return origin;
    }

    Long saveReceiverKey(String key) {
        return saveReceiverKey(sourceAccess, key);
    }

    Long saveReceiverKey(ReleaseAccess writer, String key) {
        return source.getBean(CredentialManagementService.class).create(writer.securityContext(),
                new CreateCredentialCommand(CredentialScope.app(writer.appId()), "report-receiver-" + java.util.UUID.randomUUID(),
                        "Report receiver", new CredentialMaterial.ApiKey(key), null)).id();
    }

    TargetRecord createTarget(ReleaseAccess writer, String code, String expectedEnvironment, Long credentialId) {
        return promotions().createTarget(writer, code, expectedEnvironment, receiver.origin(), credentialId);
    }

    TargetRecord replace(long expectedVersion, Long credentialId) {
        return replace(targetRecord(), expectedVersion, credentialId);
    }

    TargetRecord replace(TargetRecord target, long expectedVersion, Long credentialId) {
        return promotions().replaceTargetCredential(sourceAccess, target.id(), expectedVersion, credentialId);
    }

    ReleaseReceiverTlsRelay siblingReceiver() {
        return new ReleaseReceiverTlsRelay(tls, URI.create("http://127.0.0.1:" + targetPort()));
    }

    Long credentialFor(TargetRecord target) {
        return sourceJdbc.queryForObject("""
                select s.selected_credential_id from metadata_release_target t join metadata_release_target_credential s
                on s.app_id=t.app_id and s.id=t.credential_slot_id where t.app_id=? and t.id=?
                """, Long.class, target.appId(), target.id());
    }

    Long bindingFor(TargetRecord target) {
        return sourceJdbc.queryForObject("""
                select s.binding_id from metadata_release_target t join metadata_release_target_credential s
                on s.app_id=t.app_id and s.id=t.credential_slot_id where t.app_id=? and t.id=?
                """, Long.class, target.appId(), target.id());
    }

    TargetRecord targetRecord() {
        return promotions().targets(sourceAccess).stream().filter(record -> record.targetCode().equals("target-test")).findFirst().orElseThrow();
    }

    ReleasePromotionService promotions() { return source.getBean(ReleasePromotionService.class); }
    ReleaseAccess sourceAccess() { return sourceAccess; }
    ReleaseReceiverTlsRelay receiver() { return receiver; }
    CredentialManagementService vault() { return source.getBean(CredentialManagementService.class); }

    void revokeCredential(Long id) {
        var owner = CredentialScope.app(SOURCE_APP_ID);
        var user = sourceAccess.securityContext();
        var record = vault().get(user, owner, id);
        vault().changeStatus(user, owner, id, record.versionNo(), io.saasforge.credential.core.model.CredentialStatus.REVOKED);
    }

    ReleaseTargetCredentialAuthority targetAuthority() { return source.getBean(ReleaseTargetCredentialAuthority.class); }
    ReleaseTransportPort transport() { return source.getBean(ReleaseTransportPort.class); }

    java.net.http.HttpResponse<String> pushOverHttp(Long bundleId, Long targetId, String key) throws Exception {
        String token = source.getBean(io.saasforge.app.auth.token.AuthTokenService.class)
                .issueToken(sourceAccess.securityContext()).accessToken();
        var endpoint = URI.create("http://127.0.0.1:" + sourcePort() + "/api/v1/metadata-releases/bundles/" + bundleId + "/push");
        var request = java.net.http.HttpRequest.newBuilder(endpoint).timeout(java.time.Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .header("Idempotency-Key", key)
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"targetId\":\"" + targetId + "\"}")).build();
        return java.net.http.HttpClient.newHttpClient().send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
    }

    java.net.http.HttpResponse<String> receiverReceipt(String key, String requestKey, boolean guarded) throws Exception {
        var endpoint = receiver.origin().resolve("/api/v1/metadata-releases/receiver/"
                + (guarded ? "v2/" : "") + "receipts/" + requestKey);
        var request = java.net.http.HttpRequest.newBuilder(endpoint).timeout(java.time.Duration.ofSeconds(15))
                .header("X-Api-Key", key);
        if (guarded) {
            request.header(ReleaseReceiverProtocol.VERSION_HEADER,
                            ReleaseReceiverProtocol.VERSION)
                    .header(ReleaseReceiverProtocol.ENVIRONMENT_HEADER,
                            ReleaseReceiverProtocol.destinationHeader(targetRecord().targetEnvironmentId()))
                    .header(ReleaseReceiverProtocol.APP_HEADER,
                            ReleaseReceiverProtocol.destinationHeader(APP_CODE));
        }
        return java.net.http.HttpClient.newBuilder().sslContext(tls.sslContext()).build()
                .send(request.GET().build(), java.net.http.HttpResponse.BodyHandlers.ofString());
    }

    void revokeSourceSession() {
        source.getBean(io.saasforge.authsession.application.RefreshSessionService.class).revokeByPrincipal(
                SOURCE_TENANT_A, PrincipalType.SYS_USER, SOURCE_USER_ID,
                io.saasforge.authsession.domain.RefreshClientType.ADMIN_WEB,
                "report-protocol-" + SOURCE_APP_ID, "controlled-revoke-before-push");
    }

    io.saasforge.app.credential.web.CredentialBindingReferenceReader targetReferenceReader() {
        return source.getBean(ReleaseTargetCredentialAuthority.class);
    }

    Long attachmentBundle() {
        var root = new ExportRequest(new ArtifactKey("REPORT_VERSION", "APP", APP_CODE, null, REPORT_CODE), 1L, ATTACHMENT_ORIGIN);
        return promotions().createBundle(sourceAccess, List.of(root)).id();
    }

    ReleaseAccess otherAppWriter() {
        long app = 91_002L;
        sourceJdbc.update("""
                insert into sys_app_client(id,app_id,client_code,client_name,client_type,status,allowed_origins,config_payload,created_at,updated_at,version)
                values(?,?,?,'Other App writer','ADMIN_WEB','ACTIVE','[]'::jsonb,'{}'::jsonb,now(),now(),0)
                on conflict do nothing
                """, app * 100 + 1, app, "report-protocol-" + app);
        link(sourceJdbc, 919881L, SOURCE_TENANT_A, app);
        var appContext = source.getBean(io.saasforge.security.AppContextResolver.class).requireAppContext(app);
        var auth = source.getBean(io.saasforge.iam.application.IamAuthenticationService.class)
                .createSecurityContext(SOURCE_USER_ID, SOURCE_TENANT_A, appContext);
        var session = source.getBean(io.saasforge.authsession.application.RefreshSessionService.class)
                .create(new io.saasforge.authsession.application.CreateRefreshSessionCommand(auth,
                        io.saasforge.authsession.domain.RefreshClientType.ADMIN_WEB, "report-protocol-" + app,
                        io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        return new ReleaseAccess(app, appContext.appCode(), SOURCE_TENANT_A,
                new ReleaseActor(PrincipalType.SYS_USER, SOURCE_USER_ID, null), auth.withSessionId(session.sessionId()));
    }

    private DataSourceBinding seedDataSourceRevision(
            Long dataSourceId,
            Long versionId,
            Long configRevisionId,
            String host
    ) {
        String digest = io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion.draft(
                versionId, dataSourceId, 1, io.saasforge.dataexchange.domain.common.ExchangeConfigSource.ONLINE,
                "POSTGRESQL", io.saasforge.dataexchange.domain.datasource.CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.current", "{}", "{}", io.saasforge.dataexchange.domain.datasource.TenantIsolationMode.SQL_GUARD,
                TARGET_USER_ID, java.time.Instant.now()).contentDigest();
        targetJdbc.update("""
                insert into exchange_data_source (
                    id, data_source_code, metadata_scope, tenant_id, current_published_version_id,
                    enabled, created_at, updated_at, app_id, state_version
                ) values (?, 'warehouse', 'APP', null, null, true, now(), now(), ?, 0)
                on conflict (id) do nothing
                """, dataSourceId, TARGET_APP_ID);
        targetJdbc.update("""
                insert into exchange_data_source_version (
                    id, data_source_id, version_no, source, database_type, credential_mode,
                    config_ref, connection_config, resource_policy, tenant_isolation_mode,
                    content_digest, status, created_by, last_edited_by, submitted_by,
                    approved_by, created_at, submitted_at, decided_at,
                    archive_reason, pinned_execution_allowed
                ) values (
                    ?, ?, 1, 'ONLINE', 'POSTGRESQL', 'CONFIG_REF', 'saasforge.data-exchange.sources.current',
                    '{}'::jsonb, '{}'::jsonb, 'SQL_GUARD', ?, 'PUBLISHED',
                    ?, ?, ?, ?, now(), now(), now(), null, true
                ) on conflict (id) do nothing
                """, versionId, dataSourceId, digest, TARGET_USER_ID, TARGET_USER_ID,
                TARGET_USER_ID, TARGET_USER_ID);
        targetJdbc.update("""
                update exchange_data_source
                set current_published_version_id = ?, updated_at = now()
                where id = ? and app_id = ?
                """, versionId, dataSourceId, TARGET_APP_ID);
        for (Long tenantId : List.of(TARGET_TENANT_A, TARGET_TENANT_B)) {
            targetJdbc.update("insert into exchange_data_source_tenant_grant(id,data_source_id,tenant_id,granted_by,created_at) values(?,?,?,?,now()) on conflict (data_source_id,tenant_id) do nothing",
                    com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), dataSourceId, tenantId, TARGET_USER_ID);
        }
        Long actualRevisionId = target.getBean(io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService.class)
                .capture(targetAccess.securityContext(), versionId);
        return new DataSourceBinding(versionId, actualRevisionId);
    }

    private Long releaseSetId(Long targetInstallationId) {
        return targetJdbc.queryForObject(
                "select id from metadata_release_set where app_id = ? and installation_id = ?",
                Long.class, TARGET_APP_ID, targetInstallationId);
    }

    private Long bindingRevision(Long selectedInstallationId) {
        return targetJdbc.queryForList("""
                select current_revision_id from metadata_environment_binding
                where app_id = ? and installation_id = ? and logical_key = 'warehouse'
                """, Long.class, TARGET_APP_ID, selectedInstallationId)
                .stream().findFirst().orElse(null);
    }

    private boolean revoked(Long bindingRevisionId) {
        Boolean revoked = targetJdbc.queryForObject("""
                select config.revoked_at is not null
                from metadata_environment_binding_revision binding
                join exchange_data_source_config_revision config
                  on config.app_id = binding.app_id and config.id = (binding.value_json->>'configRevisionId')::bigint
                 and binding.value_json->>'kind' = 'EXCHANGE_DATA_SOURCE'
                where binding.app_id = ? and binding.id = ?
                """, Boolean.class, TARGET_APP_ID, bindingRevisionId);
        return Boolean.TRUE.equals(revoked);
    }

    private static ExecutionResult execution(Map<String, Object> row) {
        return new ExecutionResult(
                number(row.get("report_version_id")), number(row.get("release_set_id")),
                number(row.get("installation_id")), number(row.get("binding_revision_id")));
    }

    private static Long number(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static ConfigurableApplicationContext start(
            PostgreSQLContainer database,
            String environmentId,
            ControlledHttpsIdentity tls
    ) {
        byte[] credentialKey = new byte[32];
        Arrays.fill(credentialKey, (byte) 7);
        List<String> properties = new ArrayList<>(List.of(
                "spring.datasource.url=" + database.getJdbcUrl(),
                "spring.datasource.username=" + database.getUsername(),
                "spring.datasource.password=" + database.getPassword(),
                "server.address=127.0.0.1",
                "server.port=0",
                "spring.main.banner-mode=off",
                "saasforge.auth.token-secret=two-environment-report-promotion-secret-32-bytes",
                "spring.autoconfigure.exclude=io.saasforge.app.metadatarelease.config.BiMetadataContributorConfiguration",
                "saasforge.env=" + environmentId,
                "saasforge.security.api-key.pepper=release-fixture-api-key-pepper",
                "saasforge.metadata-release.allow-loopback-http=true",
                "saasforge.credential.keyring.active-version=v1",
                "saasforge.credential.keyring.keys.v1="
                        + Base64.getEncoder().encodeToString(credentialKey),
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false",
                "saasforge.ocr.enabled=false",
                "saasforge.sandbox.enabled=false",
                "saasforge.ai.enabled=false",
                "saasforge.external-automation.enabled=false",
                "saasforge.scheduled-task.bootstrap-enabled=false"
        ));
        return new SpringApplicationBuilder(SaaSForgeApplication.class, FixtureConfiguration.class)
                .initializers(context -> context.getBeanFactory().registerSingleton("releaseReceiverTestTls", tls.sslContext()))
                .web(WebApplicationType.SERVLET)
                .run(properties.stream().map(value -> "--" + value).toArray(String[]::new));
    }

    private static int port(ConfigurableApplicationContext context) {
        return ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    }

    private static ReleaseAccess access(ConfigurableApplicationContext environment, Long appId, Long tenantId, Long userId) {
        var registered = environment.getBean(io.saasforge.security.AppContextResolver.class).requireAppContext(appId);
        var authenticated = environment.getBean(io.saasforge.iam.application.IamAuthenticationService.class)
                .createSecurityContext(userId, tenantId, registered);
        var issued = environment.getBean(io.saasforge.authsession.application.RefreshSessionService.class)
                .create(new io.saasforge.authsession.application.CreateRefreshSessionCommand(authenticated,
                        io.saasforge.authsession.domain.RefreshClientType.ADMIN_WEB, "report-protocol-" + appId, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        SecurityContext context = authenticated.withSessionId(issued.sessionId());
        return new ReleaseAccess(
                appId, APP_CODE, tenantId,
                new ReleaseActor(PrincipalType.SYS_USER, userId, null), context);
    }

    private static void registerActualRoleGrants(ConfigurableApplicationContext environment, JdbcTemplate jdbc,
            long appId, long tenantId, long userId) {
        var permissions = jdbc.queryForList("select id from sys_permission where status='ACTIVE' and (metadata_scope='GLOBAL' or app_id=?)", Long.class, appId);
        environment.getBean(io.saasforge.iam.application.IamAccessManagementService.class).replaceRolePermissions(
                new io.saasforge.iam.application.ReplaceRolePermissionsCommand(tenantId, appId, userId + 2, permissions));
    }

    private static void seedEnvironment(
            JdbcTemplate jdbc,
            long appId,
            long tenantA,
            long tenantB,
            long secondaryAppId,
            long secondaryTenantA,
            long secondaryTenantB,
            long userId
    ) {
        insertApp(jdbc, appId, APP_CODE, "Reporting App");
        jdbc.update("""
                insert into sys_app_client(id,app_id,client_code,client_name,client_type,status,allowed_origins,config_payload,created_at,updated_at,version)
                values(?,?,?,'Actual protocol caller','ADMIN_WEB','ACTIVE','[]'::jsonb,'{}'::jsonb,now(),now(),0)
                """, appId * 100 + 1, appId, "report-protocol-" + appId);
        insertApp(jdbc, secondaryAppId, "secondary-app", "Secondary App");
        insertTenant(jdbc, tenantA, "tenant-a");
        if (appId == SOURCE_APP_ID) jdbc.update("update sys_tenant set tenant_type='ADMIN' where id=?", tenantA);
        insertTenant(jdbc, tenantB, "tenant-b");
        insertTenant(jdbc, secondaryTenantA, "secondary-tenant-a");
        insertTenant(jdbc, secondaryTenantB, "secondary-tenant-b");
        long id = appId * 10;
        link(jdbc, id++, tenantA, appId);
        link(jdbc, id++, tenantB, appId);
        link(jdbc, id++, secondaryTenantA, secondaryAppId);
        link(jdbc, id, secondaryTenantB, secondaryAppId);
        jdbc.update("""
                insert into sys_user (
                    id, user_type, username, password_hash, display_name, status,
                    mfa_enabled, created_at, updated_at
                ,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no) values (?, 'INTERNAL', ?, 'fixture-only', 'Release Admin', 'ACTIVE', false, now(), now(),'SYSTEM',null,'test:TwoEnvironmentReportPromotionFixture','SYSTEM',null,'test:TwoEnvironmentReportPromotionFixture',0)
                """, userId, "release-admin-" + userId);
        jdbc.update("""
                insert into sys_user_tenant (id, user_id, tenant_id, status, created_at, updated_at)
                values (?, ?, ?, 'ACTIVE', now(), now())
                """, userId + 1, userId, tenantA);
        jdbc.update("""
                insert into sys_role (
                    id, tenant_id, role_code, role_name, user_type, status, created_at, updated_at
                ) values (?, ?, 'SUPER_ADMIN', 'Fixture Super Admin', 'INTERNAL', 'ACTIVE', now(), now())
                """, userId + 2, tenantA);
        jdbc.update("""
                insert into sys_user_role (id, tenant_id, user_id, role_id, created_at)
                values (?, ?, ?, ?, now())
                """, userId + 3, tenantA, userId, userId + 2);
    }

    private static void insertApp(JdbcTemplate jdbc, long id, String code, String name) {
        jdbc.update("""
                insert into sys_app (
                    id, app_code, app_name, app_type, status, config_payload,
                    created_at, updated_at, version_no
                ) values (?, ?, ?, 'BUSINESS', 'ACTIVE', '{}'::jsonb, now(), now(), 0)
                """, id, code, name);
    }

    private static void insertTenant(JdbcTemplate jdbc, long id, String code) {
        jdbc.update("""
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status,
                    isolation_mode, created_at, updated_at
                ) values (?, ?, ?, 'ORGANIZATION', 'ACTIVE', 'SHARED_SCHEMA', now(), now())
                """, id, code, code);
    }

    private static void link(JdbcTemplate jdbc, long id, long tenantId, long appId) {
        jdbc.update("""
                insert into sys_tenant_app (
                    id, tenant_id, app_id, status, config_payload,
                    enabled_at, created_at, updated_at, version_no
                ) values (?, ?, ?, 'ACTIVE', '{}'::jsonb, now(), now(), now(), 0)
                """, id, tenantId, appId);
    }

    private static void createFixtureTables(JdbcTemplate jdbc) {
        jdbc.execute("""
                create table if not exists metadata_release_fixture_resource (
                    id bigint primary key,
                    app_id bigint not null,
                    installation_id bigint not null,
                    resource_type varchar(64) not null,
                    resource_code varchar(200) not null,
                    binding_revision_id bigint,
                    installed_digest varchar(64) not null,
                    created_at timestamptz not null
                )
                """);
        jdbc.execute("""
                create table if not exists metadata_release_fixture_execution (
                    app_id bigint not null,
                    tenant_id bigint not null,
                    request_key varchar(128) not null,
                    report_version_id bigint not null,
                    release_set_id bigint,
                    installation_id bigint,
                    binding_revision_id bigint,
                    route_binding_id bigint not null,
                    created_at timestamptz not null,
                    primary key (app_id, tenant_id, request_key)
                )
                """);
    }

    record ExecutionResult(
            Long reportVersionId,
            Long releaseSetId,
            Long installationId,
            Long bindingRevisionId
    ) {
    }

    private record DataSourceBinding(Long dataSourceVersionId, Long configRevisionId) {
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(MetadataReleaseProperties.class)
    static class FixtureConfiguration {

        @Bean
        ReleaseTransportPort controlledReleaseTransport(ReleaseTargetCredentialAuthority authority,
                MetadataReleaseProperties properties, javax.net.ssl.SSLContext releaseReceiverTestTls) {
            return new HttpReleaseTransport(authority, new BoundedPinnedHttpTransport(releaseReceiverTestTls),
                    properties.getConnectTimeout(), properties.getRequestTimeout(), properties.getMaxBundleBytes(), true);
        }

        @Bean
        ReleaseAttachmentContentPort controlledAttachmentSource() {
            return new ReleaseAttachmentContentPort() {
                @Override
                public PortableAttachment describeSource(ReleaseAccess access, ArtifactRef source, String logicalKey) {
                    if (!source.originDomain().equals(ATTACHMENT_ORIGIN) || !"wire".equals(logicalKey))
                        throw new IllegalArgumentException("Test attachment coordinate mismatch");
                    return ATTACHMENT_DESCRIPTOR;
                }

                @Override
                public java.io.InputStream openSource(ReleaseAccess access, ArtifactRef source, PortableAttachment expected, int maxBytes) {
                    if (!describeSource(access, source, expected.logicalKey()).equals(expected) || ATTACHMENT.length > maxBytes)
                        throw new IllegalArgumentException("Test attachment checksum mismatch");
                    return new java.io.ByteArrayInputStream(ATTACHMENT);
                }
            };
        }

        @Bean
        PortableArtifactJson portableArtifactJson() {
            return new PortableArtifactJson();
        }

        @Bean
        ReportReleaseObservationAdapter reportReleaseObservationAdapter(
                DataSource dataSource,
                ReportOperationsQueryService operations
        ) {
            return new ReportReleaseObservationAdapter(dataSource, operations);
        }

        @Bean("reportRouteResource")
        RouteResource fixtureReportRouteResource(JdbcTemplate jdbc,io.saasforge.metadatarelease.port.ReleaseInstallationRepository installations) {
            return new RouteResource() {
                public RouteModels.Descriptor descriptor(){return new RouteModels.Descriptor("REPORT_VERSION","Protocol report",true,List.of(new RouteModels.Dimension("tenant","Tenant",RouteModels.ValueType.STRING,List.of(RouteModels.Operator.EQ,RouteModels.Operator.IN))),List.of("tenant"),Set.of(MetadataScope.APP));}
                public void requireAccess(SecurityContext c,MetadataIdentity i,RouteModels.Action action){check(c,i);if(!c.hasPermission("metadata:version-route:read"))throw io.saasforge.metadatarelease.core.routing.RouteChecks.forbidden("PROTOCOL_MANAGEMENT_DENIED");}
                public void validatePolicy(SecurityContext c,MetadataIdentity i,RouteModels.Policy p,Map<String,List<String>> snapshots){requireAccess(c,i,RouteModels.Action.SAVE);}
                public void requireExecute(SecurityContext c,MetadataIdentity i){check(c,i);if(!c.hasPermission(io.saasforge.reporting.application.common.ReportingPermissionCodes.EXECUTION_RUN))throw io.saasforge.metadatarelease.core.routing.RouteChecks.forbidden("PROTOCOL_EXECUTION_DENIED");}
                public void requireFixed(SecurityContext c,MetadataIdentity i){requireExecute(c,i);}
                public Optional<RouteModels.VersionReference> currentVersion(SecurityContext c,MetadataIdentity i){requireExecute(c,i);return Optional.of(RouteModels.VersionReference.nativeVersion(Long.toString(BASELINE_REPORT_VERSION_ID)));}
                public Map<String,Object> trustedDimensions(SecurityContext c,MetadataIdentity i){requireExecute(c,i);return Map.of("tenant",c.tenantId().toString());}
                public Optional<List<String>> trustedAudience(SecurityContext c,MetadataIdentity i,String d){requireAccess(c,i,RouteModels.Action.SAVE);return "tenant".equals(d)?Optional.of(List.of(Long.toString(TARGET_TENANT_A),Long.toString(TARGET_TENANT_B))):Optional.empty();}
                public RouteModels.ExactVersion exactVersion(SecurityContext c,MetadataIdentity i,RouteModels.VersionReference r,RouteModels.Purpose purpose){
                    requireExecute(c,i);
                    if(r.origin()==RouteModels.Origin.NATIVE){if(!r.version().equals(Long.toString(BASELINE_REPORT_VERSION_ID)))throw new IllegalStateException("PROTOCOL_NATIVE_VERSION_MISMATCH");return new RouteModels.ExactVersion(r,"1","b".repeat(64),List.of(),Map.of(),Map.of());}
                    var installed=installations.findInstalled(c.appId(),r.preparation().installationId());
                    var root=installed.stream().filter(a->a.preparation().equals(r.preparation()) && a.localVersionId().toString().equals(r.version())).findFirst().orElseThrow();
                    var access=new ReleaseAccess(c.appId(),c.appCode(),c.tenantId(),new ReleaseActor(c.actor().actorType(),c.actor().actorId(),null),c);
                    var admissions=new io.saasforge.metadatarelease.core.ReleaseAdmissionService(installations);
                    installed.forEach(a->admissions.requireExact(access,r.preparation().installationId(),a.source().key().resourceType(),a.localVersionId(),a.installedDigest()));
                    var revoked=jdbc.queryForObject("select count(*) from metadata_environment_binding head join metadata_environment_binding_revision b on b.app_id=head.app_id and b.id=head.current_revision_id join exchange_data_source_config_revision x on x.app_id=b.app_id and x.id=(b.value_json->>'configRevisionId')::bigint where head.app_id=? and head.installation_id=? and b.value_json->>'kind'='EXCHANGE_DATA_SOURCE' and x.revoked_at is not null",Integer.class,c.appId(),r.preparation().installationId());
                    if(revoked>0)throw new IllegalStateException("REPORT_RELEASE_DEPENDENCY_REVOKED");
                    var dependencies=installed.stream().filter(a->!a.preparation().equals(root.preparation())).map(a->new RouteModels.Dependency(new MetadataIdentity(MetadataScope.APP,c.appId(),a.source().key().resourceType(),a.source().key().resourceCode()),a.localVersionId().toString(),a.preparation().candidate().revision().toString(),a.preparation().candidate().contentDigest())).toList();
                    return new RouteModels.ExactVersion(r,r.preparation().candidate().revision().toString(),r.preparation().candidate().contentDigest(),dependencies,Map.of("installedDigest",root.installedDigest()),Map.of());
                }
                private void check(SecurityContext c,MetadataIdentity i){io.saasforge.metadatarelease.core.routing.RouteChecks.context(c,i);if(c.actor().actorType()!=PrincipalType.SYS_USER || c.authMethod()!=io.saasforge.security.AuthenticationMethod.BEARER || i.scope()!=MetadataScope.APP || !i.resourceType().equals("REPORT_VERSION"))throw io.saasforge.metadatarelease.core.routing.RouteChecks.forbidden("PROTOCOL_OWNER_DENIED");}
            };
        }

        @Bean("exchangeQueryMetadataContributor")
        MetadataContributor exchangeQueryMetadataContributor(
                PortableArtifactJson json,
                JdbcTemplate jdbc, java.time.Clock clock
        ) {
            return new FixtureContributor("EXCHANGE_QUERY_VERSION", json, jdbc,clock);
        }

        @Bean("biDatasetMetadataContributor")
        MetadataContributor biDatasetMetadataContributor(
                PortableArtifactJson json,
                JdbcTemplate jdbc, java.time.Clock clock
        ) {
            return new FixtureContributor("BI_DATASET_VERSION", json, jdbc,clock);
        }

        @Bean("biMetricMetadataContributor")
        MetadataContributor biMetricMetadataContributor(
                PortableArtifactJson json,
                JdbcTemplate jdbc, java.time.Clock clock
        ) {
            return new FixtureContributor("BI_METRIC_VERSION", json, jdbc,clock);
        }

        @Bean("reportVersionMetadataContributor")
        MetadataContributor reportVersionMetadataContributor(
                PortableArtifactJson json,
                JdbcTemplate jdbc, java.time.Clock clock
        ) {
            return new FixtureContributor("REPORT_VERSION", json, jdbc,clock);
        }

        @Bean
        ObjectStoragePort twoEnvironmentObjectStoragePort() {
            return new ObjectStoragePort() {
                private final Map<String, byte[]> objects = new java.util.concurrent.ConcurrentHashMap<>();

                @Override
                public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
                    return new PresignedUploadResponse(
                            URI.create("https://storage.test/upload"), "PUT", Map.of(), request.expiresAt());
                }

                @Override
                public void putObject(PutObjectRequest request) {
                    try {
                        objects.put(request.objectKey(), request.inputStream().readAllBytes());
                    } catch (java.io.IOException unavailable) {
                        throw new IllegalStateException("Test object read unavailable");
                    }
                }

                @Override
                public GetObjectResponse getObject(String objectKey) {
                    byte[] content = objects.getOrDefault(objectKey, new byte[0]);
                    return new GetObjectResponse(objectKey, "application/octet-stream", (long) content.length, null, content);
                }

                @Override
                public java.io.InputStream openObjectBounded(String objectKey, int maxBytes) {
                    byte[] content = objects.get(objectKey);
                    if (content == null || content.length > maxBytes) {
                        throw new IllegalStateException("Test object missing or exceeds the requested bound");
                    }
                    return new java.io.ByteArrayInputStream(content);
                }

                @Override
                public ObjectMetadata getObjectMetadata(String objectKey) {
                    return new ObjectMetadata(objectKey, "application/octet-stream",
                            (long) objects.getOrDefault(objectKey, new byte[0]).length, null);
                }

                @Override
                public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) {
                    return new PresignedAccessResponse(
                            URI.create("https://storage.test/download"), "GET", Map.of(), request.expiresAt());
                }

                @Override
                public void deleteObject(String objectKey) {
                    objects.remove(objectKey);
                }
            };
        }
    }

    private static final class FixtureContributor implements MetadataContributor {
        @Override
        public io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor descriptor() {
            return new io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor(
                    resourceType(), resourceType(), java.util.Set.of("APP"), 1, "2",
                    io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                    io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
        }

        private final String type;
        private final PortableArtifactJson json;
        private final JdbcTemplate jdbc;
        private final java.time.Clock clock;

        private FixtureContributor(
                String type,
                PortableArtifactJson json,
                JdbcTemplate jdbc, java.time.Clock clock
        ) {
            this.type = type;
            this.json = json;
            this.jdbc = jdbc;
            this.clock = clock;
        }

        @Override
        public String resourceType() {
            return type;
        }

        @Override
        public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
            if (!type.equals(request.key().resourceType())) {
                throw new IllegalArgumentException("FIXTURE_RESOURCE_TYPE_MISMATCH");
            }
            return artifacts(access.appCode(), request.originDomain()).get(type);
        }

        @Override
        public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
            PortableArtifact artifact = artifacts(access.appCode(), reference.originDomain()).get(type);
            if (artifact == null || !artifact.ref().equals(reference)) {
                throw new IllegalArgumentException("FIXTURE_DEPENDENCY_IDENTITY_MISMATCH");
            }
            return artifact;
        }

        @Override
        public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
            List<ValidationIssue> issues = new ArrayList<>();
            if ("EXCHANGE_QUERY_VERSION".equals(type)) {
                BindingSnapshot binding = input.bindings().get("warehouse");
                if (binding == null || !validBinding(scope.access().appId(), binding)) {
                    issues.add(new ValidationIssue(
                            "METADATA_RELEASE_BINDING_INVALID",
                            input.artifact().ref().versionIdentity(), "$.bindings.warehouse"));
                }
            } else if (input.dependencies().size() != input.artifact().dependencies().size()) {
                issues.add(new ValidationIssue(
                        "METADATA_RELEASE_DEPENDENCY_INCOMPLETE",
                        input.artifact().ref().versionIdentity(), "$.dependencies"));
            }
            return new ValidationReport(issues, evidence(input));
        }

        @Override
        public io.saasforge.metadatarelease.core.model.PreparedArtifact prepare(InstallScope scope,
                io.saasforge.metadatarelease.core.model.InstallInput materialInput) {
            var previous = materialInput.previous();
            var prepared = previous.orElseGet(() -> new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()))
                    .execute(ignored -> createNativeCandidate(scope,materialInput)));
            verify(scope,prepared);
            return prepared;
        }

        private io.saasforge.metadatarelease.core.model.PreparedArtifact createNativeCandidate(InstallScope scope,
                io.saasforge.metadatarelease.core.model.InstallInput materialInput) {
            var input = materialInput.nativeValidationInput();
            Long resourceId = io.saasforge.common.id.MybatisPlusIdGenerator.nextId();
            Long versionId = io.saasforge.common.id.MybatisPlusIdGenerator.nextId();
            Long bindingRevisionId = input.bindings().values().stream()
                    .findFirst().map(BindingSnapshot::id).orElse(null);
            String installedDigest = json.digestValue(Map.of(
                    "portableDigest", input.artifact().ref().portableDigest(),
                    "dependencies", input.dependencies().values().stream()
                            .map(InstalledArtifact::installedDigest).sorted().toList(),
                    "bindings", input.bindings()));
            jdbc.update("""
                    insert into metadata_release_fixture_resource (
                        id, app_id, installation_id, resource_type, resource_code,
                        binding_revision_id, installed_digest, created_at
                    ) values (?, ?, ?, ?, ?, ?, ?, now())
                    """, versionId, scope.access().appId(), scope.installationId(), type,
                    input.artifact().ref().key().resourceCode(), bindingRevisionId, installedDigest);
            return PreparationTestData.prepared(scope,materialInput,resourceId,versionId,
                    new io.saasforge.metadata.installation.NativeMetadataRevision.StateDigest(installedDigest),
                    installedDigest,validate(scope,input),clock);
        }

        @Override
        public ValidationReport verify(InstallScope scope, io.saasforge.metadatarelease.core.model.PreparedArtifact prepared) {
            var artifact = new InstalledArtifact(prepared.reference());
            Integer count = jdbc.queryForObject("""
                    select count(*) from metadata_release_fixture_resource
                    where app_id = ? and installation_id = ? and id = ?
                      and resource_type = ? and installed_digest = ?
                    """, Integer.class, scope.access().appId(), scope.installationId(),
                    artifact.localVersionId(), type,prepared.candidate().contentDigest());
            if (!Integer.valueOf(1).equals(count)) {
                throw new IllegalStateException("FIXTURE_INSTALLED_RESOURCE_MISSING");
            }
            return new ValidationReport(List.of(),json.digestValue(prepared.reference()));
        }

        private boolean validBinding(Long appId, BindingSnapshot binding) {
            Long configRevisionId;
            try {
                configRevisionId = binding.dataSource().configRevisionId();
            } catch (NumberFormatException exception) {
                return false;
            }
            Integer count = jdbc.queryForObject("""
                    select count(*) from exchange_data_source_config_revision
                    where app_id = ? and id = ? and data_source_version_id = ?
                      and revoked_at is null and current_reference and secret_ciphertext is null
                    """, Integer.class, appId, configRevisionId,
                    binding.dataSource().versionId());
            return Integer.valueOf(1).equals(count);
        }

        private String evidence(MetadataValidationInput input) {
            return json.digestValue(Map.of(
                    "artifact", input.artifact().ref(),
                    "dependencies", input.dependencies(),
                    "bindings", input.bindings()));
        }

        private Map<String, PortableArtifact> artifacts(String appCode, String originDomain) {
            LinkedHashMap<String, PortableArtifact> result = new LinkedHashMap<>();
            PortableArtifact query = artifact(
                    "EXCHANGE_QUERY_VERSION", "sales-query", appCode, originDomain,
                    List.of(), true);
            result.put(query.ref().key().resourceType(), query);
            PortableArtifact dataset = artifact(
                    "BI_DATASET_VERSION", "sales", appCode, originDomain,
                    List.of(query.ref()), false);
            result.put(dataset.ref().key().resourceType(), dataset);
            PortableArtifact metric = artifact(
                    "BI_METRIC_VERSION", "sales.revenue", appCode, originDomain,
                    List.of(dataset.ref()), false);
            result.put(metric.ref().key().resourceType(), metric);
            PortableArtifact report = artifact(
                    "REPORT_VERSION", REPORT_CODE, appCode, originDomain,
                    List.of(dataset.ref(), metric.ref()), false);
            result.put(report.ref().key().resourceType(), report);
            return Map.copyOf(result);
        }

        private PortableArtifact artifact(
                String resourceType,
                String resourceCode,
                String appCode,
                String originDomain,
                List<ArtifactRef> dependencies,
                boolean environmentBound
        ) {
            ArtifactKey key = new ArtifactKey(resourceType, "APP", appCode, null, resourceCode);
            String payload = json.canonicalJson(Map.of(
                    "resourceType", resourceType,
                    "resourceCode", resourceCode,
                    "semanticVersion", "1"));
            List<EnvironmentRequirement> requirements = environmentBound
                    ? List.of(new EnvironmentRequirement(
                            "warehouse", "EXCHANGE_DATA_SOURCE",
                            "{\"databaseType\":\"POSTGRESQL\",\"tenantIsolationMode\":\"SQL_GUARD\"}",
                            json.digest("{\"databaseType\":\"POSTGRESQL\",\"tenantIsolationMode\":\"SQL_GUARD\"}")))
                    : List.of();
            List<PortableAttachment> attachments = "REPORT_VERSION".equals(resourceType) && ATTACHMENT_ORIGIN.equals(originDomain)
                    ? List.of(ATTACHMENT_DESCRIPTOR) : List.of();
            String digest = json.artifactDigest(
                    key, originDomain, "1", 1, payload, dependencies, requirements, List.of(), attachments);
            return new PortableArtifact(
                    new ArtifactRef(key, originDomain, "1", digest), 1, payload,
                    dependencies.stream().sorted(ArtifactRef.IDENTITY_COMPARATOR).toList(),
                    requirements, List.of(), attachments);
        }
    }
}
