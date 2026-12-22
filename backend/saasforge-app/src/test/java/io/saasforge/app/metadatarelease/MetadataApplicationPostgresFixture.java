package io.saasforge.app.metadatarelease;

import io.saasforge.bi.application.release.BiPortableContent;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Preview;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.reporting.application.compilation.ReportCompiler;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportExecutionDispatchPort;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellPosition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.TenantContext;
import io.saasforge.security.DataScopeType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.junit.jupiter.api.BeforeEach;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.env=test",
                "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false"})
@Testcontainers(disabledWithoutDocker = true)
abstract class MetadataApplicationPostgresFixture {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            System.getProperty("saasforge.test.metadata-postgres-image", "postgres:16-alpine"));
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired io.saasforge.authsession.application.RefreshSessionService sessions;
    @Autowired io.saasforge.security.AppContextResolver registeredApplications;
    @Autowired io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort liveAuthorization;
    private final java.util.Map<Long, SecurityContext> authorSessions = new java.util.HashMap<>();
    @Autowired TransactionOperations transactions;
    @Autowired ExchangeDataSourceRepository sources;
    @Autowired ExchangeQueryRepository queries;
    @Autowired io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter exchangeExporter;
    @Autowired List<io.saasforge.app.metadatarelease.adapter.ExchangeMetadataContributor> exchangeContributors;
    @Autowired io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService exchangeApprovals;
    @Autowired io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer exchangeFinalizer;
    @Autowired io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository exchangeCandidates;
    @Autowired DataSourceConfigurationRevisionService configurations;
    @Autowired BiMetadataReleaseService bi;
    @Autowired BiDatasetRepository datasets;
    @Autowired BiSemanticRepository metrics;
    @Autowired ReportCompiler compiler;
    @Autowired ReportCanonicalJson json;
    @Autowired ReportDefinitionRepository definitions;
    @Autowired ReportVersionRepository versions;
    @Autowired io.saasforge.reporting.application.release.ReportMetadataReleaseService reportReleases;
    @Autowired ReportVersionDependencyRepository dependencies;
    @Autowired MetadataApplicationService applications;
    @Autowired io.saasforge.metadatarelease.port.InstallationMaterialRepository installationMaterials;
    @Autowired RouteService routes;
    @Autowired io.saasforge.metadatarelease.port.ReleaseInstallationRepository installations;
    @MockitoBean ObjectStoragePort storage;
    @MockitoBean ReportExecutionDispatchPort dispatch;

    @BeforeEach
    void setupApp() {
        org.mockito.Mockito.when(dispatch.submit(org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
            var request = call.getArgument(0, ReportExecutionDispatchPort.SubmitRequest.class);
            return new ReportExecutionDispatchPort.Submission(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), request.executionId());
        });
        jdbc.update("insert into sys_app (id, app_code, app_name, app_type, status, config_payload, created_at, updated_at, version_no) "
                + "values (2, 'formal-app', 'Formal App', 'BUSINESS', 'ACTIVE', '{}'::jsonb, now(), now(), 0) on conflict do nothing");
        jdbc.update("insert into sys_user(id,user_type,username,password_hash,display_name,status,created_at,updated_at,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)"
                + " values(90002,'INTERNAL','native_review_fixture','unusable-test-hash','Native Reviewer','ACTIVE',now(),now(),'SYSTEM',null,'test:MetadataApplicationPostgresFixture','SYSTEM',null,'test:MetadataApplicationPostgresFixture',0) on conflict do nothing");
        jdbc.update("update sys_user set status='ACTIVE',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:MetadataApplicationPostgresFixture',updated_at=now(),version_no=version_no+1 where id=1 and status<>'ACTIVE'");
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)"
                + " values(90003,1,2,'ACTIVE',now(),now(),now()) on conflict do nothing");
        for (long appId : List.of(1L, 2L)) {
            jdbc.update("""
                    insert into sys_app_client(id,app_id,client_code,client_name,client_type,status,allowed_origins,config_payload,created_at,updated_at,version)
                    values(?,?,?,'Formal native fixture','ADMIN_WEB','ACTIVE','[]'::jsonb,'{}'::jsonb,now(),now(),0)
                    on conflict (client_code) do nothing
                    """, 90010 + appId, appId, "formal-native-fixture-" + appId);
        }
        jdbc.execute("create schema if not exists reporting");
        jdbc.execute("create table if not exists reporting.formal_sales(tenant_id bigint not null, amount numeric(18,2) not null)");
        jdbc.update("delete from reporting.formal_sales");
        jdbc.update("insert into reporting.formal_sales values(1,12.50),(1,7.50),(2,99.00)");
    }

    Fixture install(long appId, long base, String code) {
        var caller = context(appId);
        var now = Instant.now();
        String hash = "%064x".formatted(base);
        long installationId = base + 1, setId = base + 2, reportId = base + 3;
        long sourceId = base + 8, sourceVersionId = base + 9;
        jdbc.update("""
                insert into metadata_release_bundle(id,app_id,schema_version,origin_bundle_key,bundle_digest,root_count,artifact_count,
                    payload_json,source_actor_type,source_actor_id,created_at) values(?,?,2,?,?,1,5,'{}'::jsonb,'SYS_USER',1,now())
                """, base, appId, code, hash);
        jdbc.update("""
                insert into metadata_release_installation(id,app_id,bundle_id,binding_set_digest,request_key,content_digest,state,plan_revision,
                    requested_by_type,requested_by_id,created_at,updated_at,version_no,operation_tenant_id) values(?,?,?,?,?,?,'INSTALLING',1,'SYS_USER',1,now(),now(),0,1)
                """, installationId, appId, base, hash, code, hash);
        var source = ExchangeDataSourceVersion.draft(sourceVersionId, sourceId, 1, ExchangeConfigSource.CODE,
                "POSTGRESQL", CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current", "{}",
                "{\"schemas\":[\"reporting\"],\"tables\":[\"reporting.formal_sales\"]}", TenantIsolationMode.SQL_GUARD, 1L, now)
                .submit(1L, now).approveByPrivilegedReviewer(1L, now);
        transactions.executeWithoutResult(status -> {
            sources.saveDataSource(appId, new ExchangeDataSource(sourceId, appId, "formal-source-" + base, MetadataScope.APP, null, null, false, now, now));
            sources.createPublishedCodeVersion(appId, source);
            sources.compareAndSetAppSharedCurrentPublishedVersion(appId, sourceId, null, sourceVersionId, now);
            sources.updateAppSharedEnabled(appId, sourceId, true, now);
            sources.saveGrant(new ExchangeDataSourceTenantGrant(base + 10, sourceId, 1L, 1L, now));
        });
        long configuration = configurations.capture(caller, sourceVersionId);
        var portableJson = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var sourceKey = new ArtifactKey("EXCHANGE_DATA_SOURCE", "APP", caller.appCode(), null, "formal-source-" + base);
        var sourceArtifact = exchangeExporter.export(access(appId), new io.saasforge.metadatarelease.core.model.ExportRequest(sourceKey, sourceVersionId, "reporting"));
        var bindingValue = new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(sourceVersionId, configuration);
        String bindingJson = new io.saasforge.metadatarelease.core.json.BindingValueJson().write(bindingValue);
        var bindingSnapshot = new io.saasforge.metadatarelease.core.model.BindingSnapshot(base + 71, 1, exchangeExporter.configurationKey(sourceKey),
                new io.saasforge.metadatarelease.core.model.ResolvedBinding(bindingValue, Long.toString(configuration), hash), hash);
        jdbc.update("insert into metadata_environment_binding(id,app_id,installation_id,logical_key,current_revision_id,version_no,created_at,updated_at,"
                + "created_by_type,created_by_id,updated_by_type,updated_by_id) values(?,?,?,?,null,0,now(),now(),'SYS_USER',1,'SYS_USER',1)",
                base + 70, appId, installationId, bindingSnapshot.logicalKey());
        jdbc.update("insert into metadata_environment_binding_revision(id,app_id,binding_id,revision_no,"
                + "binding_digest,value_json,target_config_revision,target_evidence_digest,created_by_type,created_by_id,created_at) "
                + "values(?,?,?,1,?,?::jsonb,?,?,'SYS_USER',1,now())", base + 71, appId, base + 70, hash, bindingJson, Long.toString(configuration), hash);
        jdbc.update("update metadata_environment_binding set current_revision_id=? where app_id=? and id=?",base+71,appId,base+70);
        var contract = new QuerySecurityScopeContract("bi:dataset", 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.ALL), List.of("reporting.formal_sales"),
                ExchangeDataSourceSecurityPolicyDigest.calculate(source), Set.of(), "first-phase-v1");
        var queryContent = new io.saasforge.dataexchange.application.release.ExchangePortableContent.Query(
                new io.saasforge.dataexchange.application.release.ExchangePortableContent.Parent(code + "_query", true), 1,
                ExchangeConfigSource.ONLINE, "select s.amount as amount from reporting.formal_sales s where s.tenant_id = :__tenantId and :__allScope = true", QueryDataScope.TENANT,
                "{\"type\":\"object\",\"properties\":{}}", "[{\"name\":\"amount\",\"type\":\"number\",\"sensitive\":false}]", contract,
                new io.saasforge.dataexchange.application.release.ExchangePortableContent.Reference("EXCHANGE_DATA_SOURCE", "APP", null, sourceKey.resourceCode(), 1), 100, 10);
        String datasetCode = code.toUpperCase(Locale.ROOT) + "_DATA";
        String[] types = {"EXCHANGE_QUERY_VERSION","BI_DATASET_VERSION","BI_METRIC_VERSION","REPORT_VERSION","EXCHANGE_DATA_SOURCE"};
        String[] codes = {code + "_query", datasetCode, datasetCode + "." + code.toUpperCase(Locale.ROOT) + "_TOTAL", code, sourceKey.resourceCode()};
        var artifacts = new java.util.ArrayList<io.saasforge.metadatarelease.core.model.PortableArtifact>();
        var refs = new java.util.ArrayList<ArtifactRef>();
        for (int i = 0; i < 4; i++) {
            var dependencyRefs = i == 0 ? List.of(sourceArtifact.ref()) : i == 3 ? List.of(refs.get(1), refs.get(2)) : List.of(refs.get(i - 1));
            var key = new ArtifactKey(types[i], "APP", caller.appCode(), null, codes[i]);
            var requirements = List.<io.saasforge.metadatarelease.core.model.EnvironmentRequirement>of();
            String payloadJson = i == 0 ? portableJson.canonicalJson(queryContent) : "{}";
            String digest = portableJson.artifactDigest(key, "reporting", "1", 1, payloadJson, dependencyRefs, requirements, List.of(), List.of());
            var ref = new ArtifactRef(key, "reporting", "1", digest);
            refs.add(ref);
            artifacts.add(new io.saasforge.metadatarelease.core.model.PortableArtifact(ref, 1, payloadJson, dependencyRefs, requirements, List.of(), List.of()));
        }
        artifacts.add(sourceArtifact); refs.add(sourceArtifact.ref());
        var sourceMaterial = material(base + 84, appId, installationId, sourceArtifact, Map.of(), bindingSnapshot, now);
        var installScope = new io.saasforge.metadatarelease.core.model.InstallScope(access(appId), installationId, 1);
        var preparedSource = exchangeContributor("EXCHANGE_DATA_SOURCE").prepare(installScope,
                new io.saasforge.metadatarelease.core.model.InstallInput(sourceMaterial, java.util.Optional.empty()));
        assertThat(preparedSource.state(Instant.now()).name()).as(preparedSource.validation().toString()).isEqualTo("READY");
        var queryMaterial = material(base + 80, appId, installationId, artifacts.getFirst(), Map.of(sourceArtifact.ref(), preparedSource.reference()), bindingSnapshot, now);
        var initialQuery = exchangeContributor("EXCHANGE_QUERY_VERSION").prepare(installScope,
                new io.saasforge.metadatarelease.core.model.InstallInput(queryMaterial, java.util.Optional.empty()));
        assertThat(initialQuery.state(Instant.now()).name()).as(initialQuery.validation().toString()).isEqualTo("APPROVAL_REQUIRED");
        var queryRef = io.saasforge.app.metadatarelease.adapter.ExchangeMetadataContributor.nativeReference(access(appId), initialQuery.reference());
        var selectedQuery = exchangeCandidates.find(queryRef).orElseThrow();
        exchangeApprovals.submitCandidate(caller, queryRef, selectedQuery.subjectDigest());
        exchangeApprovals.recordCandidateDecision(caller, queryRef, selectedQuery.subjectDigest(),
                new io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService.DecisionRequest(
                        io.saasforge.dataexchange.application.release.ExchangeCandidateReview.Outcome.APPROVED, true, "Actual fixture administrator review"));
        var preparedQuery = exchangeContributor("EXCHANGE_QUERY_VERSION").prepare(installScope,
                new io.saasforge.metadatarelease.core.model.InstallInput(queryMaterial, java.util.Optional.of(initialQuery)));
        assertThat(preparedQuery.state(Instant.now()).name()).as(preparedQuery.validation().toString()).isEqualTo("READY");
        var query = queries.findAppSharedVersion(appId, queryRef.versionId()).orElseThrow();
        var queryReference = preparedQuery.reference();
        var datasetMaterial = material(base + 81, appId, installationId, artifacts.get(1), Map.of(refs.getFirst(), queryReference), bindingSnapshot, now);
        var datasetContent = new BiPortableContent.Dataset(new BiPortableContent.Parent(datasetCode, "正式应用数据集", null, true), 1,
                new BiPortableContent.Reference("EXCHANGE_QUERY_VERSION", code + "_query", 1), query.parameterSchemaJson(), query.outputSchemaJson(), List.of(), "bi:dataset",
                BiDataScopeEnforcement.SQL_GUARD, query.securityScopeContractDigest(), 100, 10, 60);
        var datasetInstallation = new io.saasforge.metadata.installation.NativeInstallationReference(installationId, 1,
                datasetMaterial.materialDigest());
        var dataset = bi.sealDataset(caller, datasetContent, query.versionId(), datasetInstallation, access(caller.appId()).requireExecutionFence());
        assertThat(bi.sealDataset(caller, datasetContent, query.versionId(), datasetInstallation, access(caller.appId()).requireExecutionFence()).versionId()).isEqualTo(dataset.versionId());
        var metricContent = new BiPortableContent.Metric(new BiPortableContent.Parent(code.toUpperCase(Locale.ROOT) + "_TOTAL", "总金额", null, true),
                1, new BiPortableContent.Reference("BI_DATASET_VERSION", datasetCode, 1), "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL, null, "HKD", MetricEmptyValuePolicy.ZERO);
        var datasetReference = reference(datasetMaterial, dataset.datasetId(), dataset.versionId(), dataset.contentDigest());
        var metricMaterial = material(base + 82, appId, installationId, artifacts.get(2), Map.of(refs.get(1), datasetReference), bindingSnapshot, now);
        var metricInstallation = new io.saasforge.metadata.installation.NativeInstallationReference(installationId, 1,
                metricMaterial.materialDigest());
        var metric = bi.sealMetric(caller, metricContent, dataset.versionId(), metricInstallation, access(caller.appId()).requireExecutionFence());
        assertThat(bi.sealMetric(caller, metricContent, dataset.versionId(), metricInstallation, access(caller.appId()).requireExecutionFence()).versionId()).isEqualTo(metric.versionId());
        var payload = new ReportDefinitionPayload(1, "正式应用报表", List.of(), List.of(new ReportDatasetBinding("sales", dataset.versionId(), Map.of(), List.of("amount"), List.of(), Set.of(), 100)), new ReportWorkbook(List.of(new ReportSheetDefinition("sheet", "销售",
                List.of(new ReportCellDefinition("total", new ReportCellPosition("sheet", 0, 0), ReportCellKind.FORMULA, ReportValueType.NUMBER,
                        null, null, new ReportExpression.MetricRef(null, metric.versionId()),
                        new ReportCellStyle(null, null, false, false, null, null, null, null, true))), List.of(), List.of()))),
                List.of(), ReportPresentation.workbook(), ZoneId.of("UTC"), Locale.ROOT);
        var compilation = compiler.compileForInstallation(caller, payload, installationId);
        assertThat(compilation.valid()).as(compilation.issues().toString()).isTrue();
        var metricReference = reference(metricMaterial, metric.metricId(), metric.versionId(), metric.contentDigest());
        var reportMaterial = material(base + 83, appId, installationId, artifacts.get(3),
                Map.of(refs.get(1), datasetReference, refs.get(2), metricReference), bindingSnapshot, now);
        transactions.executeWithoutResult(status -> definitions.insert(
                ReportDefinition.sealedTarget(reportId, appId, code, "正式应用报表", null, 1L, now)));
        var report = reportReleases.seal(caller,
                new io.saasforge.reporting.application.release.ReportMetadataReleaseService.ParentContent(
                        code, "正式应用报表", null, true), payload,
                new io.saasforge.metadata.installation.NativeInstallationReference(
                        installationId, 1, reportMaterial.materialDigest()), "report",
                new io.saasforge.reporting.application.release.ReportMetadataReleaseService.CompilerContract(
                        compilation.plan().compilerVersion(), compilation.plan().schemaVersion()), compilation.dependencies(), access(caller.appId()).requireExecutionFence());
        Long[] resourceIds = {query.queryId(), dataset.datasetId(), metric.metricId(), reportId, sourceId};
        Long[] versionIds = {query.versionId(), dataset.versionId(), metric.versionId(), report.id(), sourceVersionId};
        // Protocol fixture with actual native seals. Full production export/content acceptance is tested separately.
        String origin = portableJson.digestValue(List.of(refs.get(3)));
        var body = Map.of("schemaVersion", 2, "originBundleKey", origin, "roots", List.of(refs.get(3)), "artifacts", artifacts);
        String bundleDigest = portableJson.digestValue(body);
        jdbc.update("update metadata_release_bundle set origin_bundle_key=?,bundle_digest=?,payload_json=?::jsonb where id=?",
                origin, bundleDigest, portableJson.canonicalJson(body), base);
        jdbc.update("""
                insert into metadata_release_set(id,app_id,installation_id,release_domain,set_digest,state,created_by_type,created_by_id,created_at)
                values(?,?,?,'reporting',?,'READY','SYS_USER',1,now())
                """, setId, appId, installationId, hash);
        var preparedReferences = new java.util.LinkedHashMap<ArtifactRef, io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference>();
        for (int i : new int[]{4, 0, 1, 2, 3}) {
            final int index = i;
            var artifact = artifacts.get(i);
            var ref = artifact.ref();
            jdbc.update("""
                    insert into metadata_release_artifact(id,app_id,bundle_id,resource_type,metadata_scope,source_app_code,resource_code,
                        origin_domain,source_version,portable_digest,schema_version,payload_json,created_at)
                    values(?,?,?,?,'APP',?,?,'reporting','1',?,1,?::jsonb,now())
                    """,base+20+i,appId,base,types[i],caller.appCode(),codes[i],ref.portableDigest(),artifact.payloadJson());
            var dependencyReferences = new java.util.LinkedHashMap<ArtifactRef, io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference>();
            artifact.dependencies().forEach(dependency -> dependencyReferences.put(dependency, preparedReferences.get(dependency)));
            var material = i == 4 ? sourceMaterial : i == 0 ? queryMaterial : material(base + 80 + i, appId, installationId, artifact, dependencyReferences, bindingSnapshot, now);
            String nativeDigest = i == 0 ? query.contentDigest() : i == 1 ? dataset.contentDigest() : i == 2 ? metric.contentDigest() : i == 3 ? report.installedDigest() : source.contentDigest();
            var candidate = new io.saasforge.metadatarelease.core.model.NativeCandidateRef(material.id(), installationId, 1, ref,
                    material.owner(), material.materialDigest(), resourceIds[i], versionIds[i],
                    new io.saasforge.metadata.installation.NativeMetadataRevision.StateDigest(nativeDigest), nativeDigest);
            var initial = new io.saasforge.metadatarelease.core.model.PreparedArtifact(material,
                    io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE, candidate,
                    i == 0 ? Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION,
                            io.saasforge.metadatarelease.core.model.GateEvidence.Kind.APPROVAL)
                            : Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION), List.of(),
                    new io.saasforge.metadatarelease.core.model.ValidationReport(List.of(), nativeDigest));
            var proof = new io.saasforge.metadatarelease.core.model.GateEvidence(base + 90 + i,
                    io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION, initial.subject(),
                    io.saasforge.metadatarelease.core.model.GateEvidence.Outcome.PASSED, "test:formal-native-fixture",
                    material.preparedBy(), now, now.plusSeconds(600), nativeDigest);
            var evidence = new java.util.ArrayList<io.saasforge.metadatarelease.core.model.GateEvidence>(); evidence.add(proof);
            var prepared = i == 0 ? preparedQuery : i == 4 ? preparedSource
                    : new io.saasforge.metadatarelease.core.model.PreparedArtifact(material, initial.mode(), candidate,
                            initial.requiredGates(), evidence, initial.validation());
            var installed = new io.saasforge.metadatarelease.core.model.InstalledArtifact(prepared.reference());
            transactions.executeWithoutResult(status -> {
                installationMaterials.create(material, prepared.mode());
                installationMaterials.recordPreparation(prepared, material.preparedBy(), now);
                jdbc.update("""
                        insert into metadata_release_resource_mapping(id,app_id,portable_identity,resource_type,metadata_scope,source_app_code,resource_code,
                            origin_domain,source_version,portable_digest,materialization_digest,local_resource_id,local_version_id,installed_digest,installed_at,
                            execution_reference,material_id,prepared_reference_json,reference_schema_version)
                        values(?,?,?,?,'APP',?,?,'reporting','1',?,?,?,?,?,now(),'test:formal',?,?::jsonb,2)
                        """,base+30+index,appId,ref.versionIdentity(),types[index],caller.appCode(),codes[index],ref.portableDigest(),
                        material.materialDigest(),resourceIds[index],versionIds[index],installed.installedDigest(),material.id(),
                        new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson().writeReference(prepared.reference()));
            });
            preparedReferences.put(ref, prepared.reference());
            jdbc.update("insert into metadata_release_step(id,app_id,installation_id,resource_type,resource_key,state,mapping_id) values(?,?,?,?,?,'SUCCEEDED',?)",
                    base+40+i,appId,installationId,types[i],ref.versionIdentity(),base+30+i);
            jdbc.update("""
                    insert into metadata_release_set_member(id,app_id,release_set_id,mapping_id,resource_type,portable_identity,portable_digest,
                        local_resource_id,local_version_id,installed_digest,created_at) values(?,?,?,?,?,?,?,?,?,?,now())
                    """,base+50+i,appId,setId,base+30+i,types[i],ref.versionIdentity(),ref.portableDigest(),resourceIds[i],versionIds[i],installed.installedDigest());
            for (var dependency : artifact.dependencies()) {
                int dependencyIndex = refs.indexOf(dependency);
                jdbc.update("""
                        insert into metadata_release_dependency(id,app_id,bundle_id,consumer_artifact_id,dependency_artifact_id,dependency_resource_type,
                            dependency_scope,dependency_app_code,dependency_resource_code,dependency_origin_domain,dependency_source_version,dependency_portable_digest,created_at)
                        values(?,?,?,?,?,?,'APP',?,?,'reporting','1',?,now())
                        """, base + 60 + i * 5 + dependencyIndex, appId, base, base + 20 + i, base + 20 + dependencyIndex,
                        types[dependencyIndex], caller.appCode(), codes[dependencyIndex], dependency.portableDigest());
            }
        }
        jdbc.update("update metadata_release_installation set state='READY' where id=?", installationId);
        var identity=routeIdentity(appId,code);
        var root=preparedReferences.get(refs.get(3));
        var ref=new RouteModels.VersionReference(RouteModels.Origin.PREPARED,root.candidate().versionId().toString(),root);
        var condition=new RouteModels.Condition(RouteModels.Kind.PREDICATE,List.of(),"tenant",RouteModels.Operator.IN,List.of("1"));
        var strategy=new RouteModels.Policy(null,"tenant","formal-test",null,List.of(new RouteModels.Rule("pilot",condition,List.of(new RouteModels.Candidate(ref,10000)))),null);
        var saved=routes.save(context(appId),identity,0,strategy,"formal test");
        var active=routes.activate(context(appId),identity,saved.versionNo(),"activate");
        return new Fixture(appId, installationId, active.id(), reportId, resourceIds, versionIds);
    }
    private io.saasforge.metadatarelease.core.model.InstallationMaterial material(long id, long appId, long installationId,
            io.saasforge.metadatarelease.core.model.PortableArtifact artifact,
            Map<ArtifactRef, io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference> dependencies,
            io.saasforge.metadatarelease.core.model.BindingSnapshot binding, Instant now) {
        return io.saasforge.metadatarelease.core.model.InstallationMaterial.create(id, appId, 1L, installationId, 1, artifact,
                new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, appId, null), dependencies,
                artifact.environmentRequirements().isEmpty() ? Map.of() : Map.of(binding.logicalKey(), binding), Map.of(), access(appId).actor(),
                access(appId).actor(), now);
    }

    private static io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference reference(
            io.saasforge.metadatarelease.core.model.InstallationMaterial material, Long resourceId, Long versionId, String nativeDigest) {
        var candidate = new io.saasforge.metadatarelease.core.model.NativeCandidateRef(material.id(), material.installationId(),
                material.planRevision(), material.artifact().ref(), material.owner(), material.materialDigest(), resourceId, versionId,
                new io.saasforge.metadata.installation.NativeMetadataRevision.StateDigest(nativeDigest), nativeDigest);
        return new io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference(material.id(), material.installationId(),
                material.planRevision(), material.artifact().ref(), material.owner(), material.materialDigest(),
                io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE, candidate);
    }

    io.saasforge.app.metadatarelease.adapter.ExchangeMetadataContributor exchangeContributor(String type) {
        return exchangeContributors.stream().filter(value -> type.equals(value.resourceType())).findFirst().orElseThrow();
    }
    io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem receiptItem(Receipt receipt, String type) {
        return receipt.items().stream().filter(value -> type.equals(value.plan().key().resourceType())).findFirst().orElseThrow();
    }
    SecurityContext context(long app) {
        return authorSessions.computeIfAbsent(app, selected -> newSession(selected, 1L));
    }
    SecurityContext newSession(long app, long tenant) {
        var authenticated = authentication.createSecurityContext(1L, tenant, registeredApplications.requireAppContext(app));
        var issued = sessions.create(new io.saasforge.authsession.application.CreateRefreshSessionCommand(authenticated,
                io.saasforge.authsession.domain.RefreshClientType.ADMIN_WEB, "formal-native-fixture-" + app, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        return authenticated.withSessionId(issued.sessionId());
    }
    ReleaseAccess access(long app) {
        var current = context(app);
        var original = new ReleaseAccess(app, current.appCode(), 1L, new ReleaseActor(PrincipalType.SYS_USER, 1L, null), current);
        return liveAuthorization.admit(original, io.saasforge.metadatarelease.core.ReleasePreflightService.INSTALL_PERMISSION);
    }
    Confirm confirm(Preview p, String key) { return new Confirm(p.id(),p.digest(),key,"正式应用测试",
            p.items().stream().filter(i -> i.action()==Action.REPLACE).map(i -> i.key()).collect(java.util.stream.Collectors.toSet())); }
    Receipt apply(Fixture f, String key) { var p=applications.previewApply(access(f.appId()),f.installationId());
        assertThat(p.items()).allMatch(i -> i.action()!=Action.BLOCKED); return applications.apply(access(f.appId()),f.installationId(),confirm(p,key)); }
    static MetadataIdentity routeIdentity(long app,String code){return new MetadataIdentity(MetadataScope.APP,app,"REPORT_VERSION",code);}
    record Fixture(long appId,long installationId,long routePolicyId,long reportId,Long[] resourceIds,Long[] versionIds) { }
}
