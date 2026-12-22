package io.saasforge.app.credential.storage;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.bi.adapter.file.BiCsvStorageProof;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.export.BiExportBindingRef;
import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.StorageOperationFixture;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.iam.application.AssignOrgMemberCommand;
import io.saasforge.iam.application.CreateOrgUnitCommand;
import io.saasforge.iam.application.IamAccessManagementService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamEmployeeManagementService;
import io.saasforge.iam.application.IamOrganizationManagementService;
import io.saasforge.iam.application.RemoveOrgMemberCommand;
import io.saasforge.iam.application.ReplaceRolePermissionsCommand;
import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgMemberStatus;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.spy;

class BiCsvStoragePostgresTest {
    private static final String DASHBOARD = "CSV_STORAGE_DASHBOARD";
    private static final String TABLE = "public.bi_csv_storage_fact";
    private static final String EXPECTED_CSV = "Metric,Value\r\nTOTAL,37\r\n";
    private static final long OTHER_APP = 806L;
    private static final long VIEWER = 80601L;
    private static final long VIEWER_ROLE = 80602L;
    private static final long OTHER_VIEWER = 80611L;
    private static final long THIRD_VIEWER = 80612L;

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void normalBearerCsvExportsOneOwnedObject(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image); var minio = new OwnedMinioFixture();
                var peer = new NotificationStorageApplicationPostgresTest.CountingStoragePeer(URI.create(minio.endpoint()));
                var http = HttpClient.newHttpClient()) {
            database.start();
            var target = new Target(MybatisPlusIdGenerator.nextId(), "MINIO", minio.bucket(),
                    peer.endpoint(), "us-east-1", "us-east-1");
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class,
                    NotificationStorageApplicationPostgresTest.FixtureConfiguration.class, IamWriterFixture.class)
                    .initializers(context -> context.getBeanFactory().registerSingleton("storageFixture",
                            new NotificationStorageApplicationPostgresTest.StorageFixture(target)))
                    .web(WebApplicationType.SERVLET).run("--server.port=0",
                            "--spring.datasource.url=" + database.getJdbcUrl(),
                            "--spring.datasource.username=" + database.getUsername(),
                            "--spring.datasource.password=" + database.getPassword(),
                            "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                            "--saasforge.sandbox.enabled=false", "--saasforge.apollo.enabled=false",
                            "--saasforge.scheduled-task.xxl-job.enabled=false",
                            "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=bi-csv-storage-fixture",
                            "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-BI-CSV-Storage",
                            "--saasforge.credential.keyring.active-version=test",
                            "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                            "--saasforge.verification.code-secret=synthetic-bi-csv-verification-code-secret")) {
                var user = session(app);
                var jdbc = app.getBean(JdbcTemplate.class);
                var credentials = app.getBean(CredentialManagementService.class);
                app.getBean(StorageWriteLifecycle.class).registerTarget(target, Execution.platform(user.tenantId(), "bi-csv-storage-registration"));
                var storage = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), "bi-csv-storage",
                        "BI CSV storage", new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                app.getBean(ManagedStorageCredentials.class).bind(user, target.revisionId(), storage.id());
                jdbc.execute("create table " + TABLE + "(tenant_id bigint,source_app_id bigint,amount numeric)");
                jdbc.update("insert into " + TABLE + " values (?,?,37)", user.tenantId(), user.appId());
                var dashboard = publishDashboard(app, user, publishQuery(app, database, user));
                seedViewer(jdbc);
                var viewer = session(app, VIEWER, user.appId(), "platform-admin-web");
                var foreign = session(app, VIEWER, OTHER_APP, "bi-csv-other-app");
                var nativePort = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
                doAnswer(call -> {
                    FileStorageOperation operation = call.getArgument(0);
                    rejectWrongProofs(app, user, foreign, operation, peer);
                    return call.callRealMethod();
                }).when(nativePort).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
                int before = peer.connections();
                var response = export(app, http, user, dashboard.revisionNo());
                doCallRealMethod().when(nativePort).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
                assertThat(response.statusCode()).as("normal BI CSV response %s", response.body()).isEqualTo(200);
                var result = app.getBean(ObjectMapper.class).readTree(response.body()).path("data");
                var binding = BiExportBindingRef.decode(result.path("bizId").asText());
                assertThat(binding.dashboardVersionId()).isEqualTo(dashboard.versionId());
                assertThat(binding.principalId()).isEqualTo(user.actor().actorId());
                assertThat(peer.connections()).as("one exact native CSV PUT").isEqualTo(before + 1);
                var object = jdbc.queryForMap("""
                        select f.object_key,f.content_type,f.created_by_type,f.created_by_id,b.bound_by_type,b.bound_by_id,
                            b.bound_execution_reference,w.wire_result,w.ownership
                        from file_asset f join file_binding b on b.file_id=f.id and b.tenant_id=f.tenant_id
                        join file_storage_write_obligation w on w.file_id=f.id and w.tenant_id=f.tenant_id and w.binding_id=b.id
                        where f.tenant_id=? and b.source_app_id=? and f.file_code=? and b.biz_type='BI_DASHBOARD_EXPORT'
                          and b.biz_role='csv' and b.biz_id=?
                        """, user.tenantId(), user.appId(), result.path("fileCode").asText(), result.path("bizId").asText());
                assertThat(object).containsEntry("content_type", "text/csv").containsEntry("created_by_type", "SYSTEM")
                        .containsEntry("created_by_id", null).containsEntry("bound_by_type", "SYSTEM").containsEntry("bound_by_id", null)
                        .containsEntry("bound_execution_reference", "bi-export:" + result.path("bizId").asText())
                        .containsEntry("wire_result", "RETURNED").containsEntry("ownership", "ADOPTED");
                assertThat(jdbc.queryForMap("""
                        select actor_type,actor_id,source_app_id,execution_tenant_id from credential_use_log
                        where consumer_type='FILE_STORAGE_TARGET' and admission_phase='DISPATCH_ADMITTED' and execution_reference=?
                        """, "bi-export:" + result.path("bizId").asText()))
                        .containsEntry("actor_type", "SYS_USER").containsEntry("actor_id", user.actor().actorId())
                        .containsEntry("source_app_id", user.appId()).containsEntry("execution_tenant_id", user.tenantId());
                var minioClient = MinioClient.builder().endpoint(minio.endpoint()).credentials(minio.access(), minio.secret()).build();
                try (var csv = minioClient.getObject(GetObjectArgs.builder().bucket(minio.bucket())
                        .object((String) object.get("object_key")).build())) {
                    assertThat(new String(csv.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(EXPECTED_CSV);
                }
                assertThat(export(app, http, foreign, dashboard.revisionNo()).statusCode()).isEqualTo(404);
                assertThat(export(app, http, viewer, dashboard.revisionNo(), "wrong-widget").statusCode()).isGreaterThanOrEqualTo(400);
                assertThat(export(app, http, viewer, dashboard.revisionNo(), "hidden").body()).contains("FILE_STORAGE_AUTHORITY_DENIED");
                assertThat(peer.connections()).isEqualTo(before + 1);
                verifyFinalAdmissionAndReplay(app, http, user, viewer, dashboard, peer);
                var current = app.getBean(BiDashboardApplicationService.class).get(user, dashboard.dashboardId());
                int revision = app.getBean(BiDashboardApplicationService.class)
                        .getVersion(user, current.currentPublishedVersionId()).revisionNo();
                verifyOrganizationWriters(app, http, user, revision, peer);
            }
        }
    }

    private static void rejectWrongProofs(ConfigurableApplicationContext app, SecurityContext viewer, SecurityContext foreign,
            FileStorageOperation operation, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) {
        var proof = (BiCsvStorageProof) operation.systemProof();
        int before = peer.connections();
        var managed = app.getBean(ManagedStorageCredentials.class);
        var authority = app.getBean(StorageExecutionAuthority.class);
        var wrongReference = Execution.from(SecurityContext.systemExecution(viewer.tenantContext(), viewer.appContext(),
                viewer.traceId(), proof.reference() + "-wrong"));
        var wrongApp = Execution.from(SecurityContext.systemExecution(viewer.tenantContext(), foreign.appContext(),
                viewer.traceId(), proof.reference()));
        for (var entry : Map.of(
                "raw SYSTEM", StorageOperationFixture.copy(operation, operation.action(), operation.execution(), null, operation.internalPurpose()),
                "wrong reference", StorageOperationFixture.copy(operation, operation.action(), wrongReference, proof, operation.internalPurpose()),
                "wrong App", StorageOperationFixture.copy(operation, operation.action(), wrongApp, proof, operation.internalPurpose())).entrySet()) {
            var invalid = entry.getValue();
            assertThatThrownBy(() -> managed.authorize(authority.resolve(invalid), invalid, invalid.target()))
                    .as(entry.getKey()).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        }
        byte[] changed = EXPECTED_CSV.getBytes(StandardCharsets.UTF_8);
        changed[0] ^= 1;
        var id = operation.identity();
        var context = SecurityContext.systemExecution(viewer.tenantContext(), viewer.appContext(), viewer.traceId(), proof.reference());
        assertThatThrownBy(() -> app.getBean(FileApplicationService.class).directUpload(new DirectFileUploadCommand(
                context, "forged.csv", id.contentType(), id.sizeBytes(), id.checksumSha256(), operation.internalPurpose(),
                id.bizType(), id.bizId(), id.bizRole(), FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                id.idempotencyKey(), new ByteArrayInputStream(changed), proof))).hasMessageContaining("checksum mismatch");
        assertThat(peer.connections()).as("unowned or mismatched proof and incorrect actual bytes").isEqualTo(before);
    }

    private static void verifyFinalAdmissionAndReplay(ConfigurableApplicationContext app, HttpClient http, SecurityContext author,
            SecurityContext viewer, BiDashboardVersion dashboard, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        var iam = app.getBean(IamAccessManagementService.class);
        var granted = permissionIds(jdbc);
        var viewOnly = jdbc.queryForList("select id from sys_permission where metadata_scope='GLOBAL' and permission_code='bi:dashboard:view'",
                Long.class);
        rejectAfterInitialAdmission(app, http, viewer, dashboard.revisionNo(), peer, "permission withdrawal",
                () -> iam.replaceRolePermissions(new ReplaceRolePermissionsCommand(viewer.tenantId(), viewer.appId(), VIEWER_ROLE, viewOnly)));
        iam.replaceRolePermissions(new ReplaceRolePermissionsCommand(viewer.tenantId(), viewer.appId(), VIEWER_ROLE, granted));
        int before = peer.connections();
        assertThat(export(app, http, viewer, dashboard.revisionNo()).statusCode()).isEqualTo(200);
        assertThat(peer.connections()).as("known no-wire denial permits a later authorized export").isEqualTo(before + 1);

        var sessions = app.getBean(RefreshSessionService.class);
        rejectAfterInitialAdmission(app, http, viewer, dashboard.revisionNo(), peer, "session revocation",
                () -> sessions.revokeByPrincipal(viewer.tenantId(), PrincipalType.SYS_USER, viewer.actor().actorId(),
                        RefreshClientType.ADMIN_WEB, "platform-admin-web", "BI_FIXTURE_REVOKE"));
        var nextViewer = session(app, VIEWER, viewer.appId(), "platform-admin-web");
        var next = new AtomicReference<BiDashboardVersion>();
        var dashboards = app.getBean(BiDashboardApplicationService.class);
        var draft = validatedDraft(dashboards, author, dashboard.dashboardId());
        rejectAfterInitialAdmission(app, http, nextViewer, dashboard.revisionNo(), peer, "dashboard publication",
                () -> next.set(publishDraft(dashboards, author, draft)));
        assertThat(export(app, http, nextViewer, dashboard.revisionNo()).statusCode()).isGreaterThanOrEqualTo(400);
        assertThat(peer.connections()).isEqualTo(before + 1);

        verifyInFlightWriteBlocksDuplicate(app, http, nextViewer, next.get().revisionNo(), peer);
        before = peer.connections();
        var nativePort = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
        var lost = new AtomicReference<FileStorageOperation>();
        doAnswer(call -> {
            lost.set(call.getArgument(0));
            call.callRealMethod();
            throw new IllegalStateException("fixture lost response after real MinIO PUT");
        }).when(nativePort).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        try {
            assertThat(export(app, http, nextViewer, next.get().revisionNo()).statusCode()).isGreaterThanOrEqualTo(400);
        } finally {
            doCallRealMethod().when(nativePort).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        }
        assertThat(peer.connections()).as("one actual lost-response PUT").isEqualTo(before + 1);
        var original = jdbc.queryForMap("""
                select id,object_key,dispatch_token,wire_started_at,wire_result,ownership,idempotency_key
                from file_storage_write_obligation where tenant_id=? and source_app_id=? and id=?
                """, viewer.tenantId(), viewer.appId(), lost.get().identity().obligationId());
        assertThat(original).containsEntry("wire_result", "UNKNOWN").containsEntry("ownership", "UNADOPTED");
        var retry = export(app, http, nextViewer, next.get().revisionNo());
        assertThat(retry.statusCode()).isEqualTo(403);
        assertThat(retry.body()).contains("FILE_STORAGE_AUTHORITY_DENIED");
        assertThat(peer.connections()).as("same viewer and publication cannot acquire a second native effect").isEqualTo(before + 1);
        assertThat(jdbc.queryForMap("""
                select id,object_key,dispatch_token,wire_started_at,wire_result,ownership,idempotency_key
                from file_storage_write_obligation where tenant_id=? and source_app_id=? and id=?
                """, viewer.tenantId(), viewer.appId(), lost.get().identity().obligationId())).isEqualTo(original);
        assertThat(export(app, http, author, next.get().revisionNo()).statusCode()).isEqualTo(200);
        assertThat(peer.connections()).as("other viewer can export the same publication").isEqualTo(before + 2);
        var finalPublication = publishDraft(dashboards, author, validatedDraft(dashboards, author, dashboard.dashboardId()));
        assertThat(export(app, http, nextViewer, finalPublication.revisionNo()).statusCode()).isEqualTo(200);
        assertThat(peer.connections()).as("same viewer can export a different publication").isEqualTo(before + 3);
    }

    private static void verifyInFlightWriteBlocksDuplicate(ConfigurableApplicationContext app, HttpClient http, SecurityContext viewer,
            int revision, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) throws Exception {
        var nativePort = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
        var first = new AtomicBoolean(true);
        var written = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        int before = peer.connections();
        doAnswer(call -> {
            boolean original = first.getAndSet(false);
            Object result = call.callRealMethod();
            if (original) {
                written.countDown();
                awaitLatch(finish);
            }
            return result;
        }).when(nativePort).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var accepted = threads.submit(() -> export(app, http, viewer, revision));
            try {
                awaitLatch(written);
                var duplicate = export(app, http, viewer, revision);
                assertThat(duplicate.statusCode()).isEqualTo(403);
                assertThat(duplicate.body()).contains("FILE_STORAGE_AUTHORITY_DENIED");
                assertThat(peer.connections()).as("one native effect while the first is awaiting its File result").isEqualTo(before + 1);
            } finally {
                finish.countDown();
            }
            assertThat(accepted.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        } finally {
            doCallRealMethod().when(nativePort).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        }
    }

    private static void verifyOrganizationWriters(ConfigurableApplicationContext app, HttpClient http, SecurityContext author,
            int revision, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        var organizations = app.getBean(IamOrganizationManagementService.class);
        var tenant = author.tenantId();
        var low = organizations.createOrgUnit(new CreateOrgUnitCommand(tenant, null, "CSV replacement organization", null, null));
        var high = organizations.createOrgUnit(new CreateOrgUnitCommand(tenant, null, "CSV primary organization", null, null));
        var replacement = organizations.assignOrgMember(new AssignOrgMemberCommand(tenant, low.orgId(), VIEWER, null, false, false));
        var primary = organizations.assignOrgMember(new AssignOrgMemberCommand(tenant, high.orgId(), VIEWER, null, true, false));
        assertThat(primary.memberId()).isGreaterThan(replacement.memberId());
        var viewer = session(app, VIEWER, author.appId(), "platform-admin-web");
        var removal = probeOrganizationWriter(app, http, viewer, revision, peer, primary.memberId(),
                () -> organizations.removeOrgMember(new RemoveOrgMemberCommand(tenant, VIEWER, high.orgId())));

        seedViewerActor(jdbc, OTHER_VIEWER);
        var employee = organizations.assignOrgMember(new AssignOrgMemberCommand(tenant, high.orgId(), OTHER_VIEWER, null, true, false));
        var employeeViewer = session(app, OTHER_VIEWER, author.appId(), "platform-admin-web");
        var deactivation = probeOrganizationWriter(app, http, employeeViewer, revision, peer, employee.memberId(),
                () -> app.getBean(IamEmployeeManagementService.class).deactivateEmployee(author, OTHER_VIEWER));

        seedViewerActor(jdbc, THIRD_VIEWER);
        organizations.assignOrgMember(new AssignOrgMemberCommand(tenant, high.orgId(), THIRD_VIEWER, null, true, false));
        var thirdViewer = session(app, THIRD_VIEWER, author.appId(), "platform-admin-web");
        var lateDeactivation = probeWriter(app, http, thirdViewer, revision, peer, pause -> {
            var gate = app.getBean(IamWriterGate.class);
            gate.afterMembershipSave.set(membership -> {
                if (membership.userId().equals(THIRD_VIEWER) && membership.status() == IamUserTenantStatus.DISABLED) pause.run();
            });
            try {
                app.getBean(IamEmployeeManagementService.class).deactivateEmployee(author, THIRD_VIEWER);
            } finally {
                gate.afterMembershipSave.remove();
            }
        });

        SoftAssertions.assertSoftly(checks -> {
            for (var entry : Map.of("primary organization removal", removal, "employee deactivation", deactivation).entrySet()) {
                var result = entry.getValue();
                checks.assertThat(result.waitedOnWriter()).as("%s blocked CSV while holding a conflicting lock", entry.getKey()).isFalse();
                checks.assertThat(result.writerFailure()).as("%s writer completed", entry.getKey()).isNull();
                checks.assertThat(result.response().statusCode()).as("%s HTTP response %s", entry.getKey(), result.response().body()).isEqualTo(403);
                checks.assertThat(result.response().body()).contains("FILE_STORAGE_AUTHORITY_DENIED");
                checks.assertThat(result.wireDelta()).as("%s MinIO connections", entry.getKey()).isZero();
            }
            checks.assertThat(lateDeactivation.waitedOnWriter()).as("CSV sees the later employee membership lock").isTrue();
            checks.assertThat(lateDeactivation.writerFailure()).as("employee acquires user lock after membership").isNull();
            checks.assertThat(lateDeactivation.response().statusCode()).as("late employee deactivation").isEqualTo(403);
            checks.assertThat(lateDeactivation.response().body()).contains("FILE_STORAGE_AUTHORITY_DENIED");
            checks.assertThat(lateDeactivation.wireDelta()).isZero();
        });
        var authority = app.getBean(StorageExecutionAuthority.class);
        for (var result : List.of(removal, deactivation, lateDeactivation)) {
            var operation = result.operation();
            assertNoWireStart(jdbc, operation);
            assertThat(jdbc.queryForList("""
                    select admission_phase from credential_use_log
                    where execution_tenant_id=? and source_app_id=? and execution_reference=? order by id
                    """, String.class, operation.ownerTenantId(), operation.originalSourceAppId(), operation.execution().executionReference()))
                    .containsExactly("ADMITTED", "DENIED");
            assertThatThrownBy(() -> authority.verify(authority.resolve(operation), operation, false))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        }
        assertThat(jdbc.queryForMap("select status,primary_member from sys_org_member where id=?", replacement.memberId()))
                .containsEntry("status", "ACTIVE").containsEntry("primary_member", true);
        assertThat(jdbc.queryForObject("select status from sys_user_tenant where tenant_id=? and user_id=?", String.class, tenant, OTHER_VIEWER))
                .isEqualTo("DISABLED");
        int before = peer.connections();
        assertThat(export(app, http, employeeViewer, revision).statusCode()).isGreaterThanOrEqualTo(400);
        assertThat(peer.connections()).isEqualTo(before);
        assertThat(export(app, http, viewer, revision).statusCode()).isEqualTo(200);
        assertThat(peer.connections()).as("fresh CSV uses the remaining authorized organization").isEqualTo(before + 1);
    }

    private static AdmissionRace probeOrganizationWriter(ConfigurableApplicationContext app, HttpClient http, SecurityContext viewer,
            int revision, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer, Long pausedMember, Runnable mutate) throws Exception {
        var gate = app.getBean(IamWriterGate.class);
        return probeWriter(app, http, viewer, revision, peer, pause -> {
            gate.afterSave.set(member -> {
                if (pausedMember.equals(member.memberId()) && member.status() == IamOrgMemberStatus.INACTIVE) pause.run();
            });
            try {
                mutate.run();
            } finally {
                gate.afterSave.remove();
            }
        });
    }

    private static AdmissionRace probeWriter(ConfigurableApplicationContext app, HttpClient http, SecurityContext viewer,
            int revision, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer, Consumer<Runnable> mutate) throws Exception {
        var credentialTransactions = app.getBean(ManagedStorageApplicationPostgresTest.FixtureCredentialTransactions.class);
        var nativePort = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
        var jdbc = app.getBean(JdbcTemplate.class);
        var initial = new CountDownLatch(1);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var writerPid = new AtomicReference<Integer>();
        var operation = new AtomicReference<FileStorageOperation>();
        int before = peer.connections();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var writer = threads.submit(() -> new TransactionTemplate(app.getBean(PlatformTransactionManager.class))
                    .executeWithoutResult(ignored -> {
                        awaitLatch(initial);
                        writerPid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
                        mutate.accept(() -> {
                            locked.countDown();
                            awaitLatch(release);
                        });
                    }));
            doAnswer(call -> {
                operation.set(call.getArgument(0));
                credentialTransactions.afterRequired.set(() -> {
                    initial.countDown();
                    awaitLatch(locked);
                });
                try {
                    return call.callRealMethod();
                } finally {
                    credentialTransactions.afterRequired.remove();
                }
            }).when(nativePort).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
            var export = threads.submit(() -> export(app, http, viewer, revision));
            boolean waitedOnWriter;
            try {
                awaitLatch(locked);
                await().atMost(Duration.ofSeconds(10)).until(() -> export.isDone() || Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from pg_stat_activity where ? = any(pg_blocking_pids(pid)))
                        """, Boolean.class, writerPid.get())));
                waitedOnWriter = !export.isDone();
            } finally {
                initial.countDown();
                release.countDown();
            }
            Throwable writerFailure = null;
            try {
                writer.get(10, TimeUnit.SECONDS);
            } catch (ExecutionException failed) {
                writerFailure = failed.getCause();
            }
            return new AdmissionRace(waitedOnWriter, writerFailure, export.get(10, TimeUnit.SECONDS),
                    operation.get(), peer.connections() - before);
        } finally {
            doCallRealMethod().when(nativePort).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
        }
    }

    private record AdmissionRace(boolean waitedOnWriter, Throwable writerFailure, HttpResponse<String> response,
                                 FileStorageOperation operation, int wireDelta) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class IamWriterFixture {
        @Bean
        static IamWriterGate iamWriterGate() {
            return new IamWriterGate();
        }
    }

    private static final class IamWriterGate implements BeanPostProcessor {
        private final ThreadLocal<Consumer<IamOrgMember>> afterSave = new ThreadLocal<>();
        private final ThreadLocal<Consumer<IamUserTenant>> afterMembershipSave = new ThreadLocal<>();

        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
            if (bean instanceof IamOrganizationRepository repository) {
                var instrumented = spy(repository);
                doAnswer(call -> {
                    call.callRealMethod();
                    var callback = afterSave.get();
                    if (callback != null) callback.accept(call.getArgument(0));
                    return null;
                }).when(instrumented).saveOrgMember(any(IamOrgMember.class));
                return instrumented;
            }
            if (bean instanceof IamUserTenantRepository repository) {
                var instrumented = spy(repository);
                doAnswer(call -> {
                    call.callRealMethod();
                    var callback = afterMembershipSave.get();
                    if (callback != null) callback.accept(call.getArgument(0));
                    return null;
                }).when(instrumented).save(any(IamUserTenant.class));
                return instrumented;
            }
            return bean;
        }
    }

    private static void rejectAfterInitialAdmission(ConfigurableApplicationContext app, HttpClient http, SecurityContext viewer,
            int revision, NotificationStorageApplicationPostgresTest.CountingStoragePeer peer, String reason, Runnable mutate) throws Exception {
        var result = probeWriter(app, http, viewer, revision, peer, pause -> {
            mutate.run();
            pause.run();
        });
        assertThat(result.waitedOnWriter()).as(reason + " locks current authority").isTrue();
        assertThat(result.writerFailure()).as(reason + " writer completed").isNull();
        assertThat(result.response().statusCode()).as(reason + ": " + result.response().body()).isEqualTo(403);
        assertThat(result.response().body()).contains("FILE_STORAGE_AUTHORITY_DENIED");
        assertNoWireStart(app.getBean(JdbcTemplate.class), result.operation());
        assertThat(result.wireDelta()).as(reason + " made no native request").isZero();
    }

    private static void assertNoWireStart(JdbcTemplate jdbc, FileStorageOperation operation) {
        assertThat(jdbc.queryForMap("""
                select wire_started_at,wire_result from file_storage_write_obligation
                where tenant_id=? and source_app_id=? and id=?
                """, operation.ownerTenantId(), operation.originalSourceAppId(), operation.identity().obligationId()))
                .containsEntry("wire_started_at", null).containsEntry("wire_result", "NONE");
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(12, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static HttpResponse<String> export(ConfigurableApplicationContext app, HttpClient http, SecurityContext user,
            int revision) throws Exception {
        return export(app, http, user, revision, "total");
    }

    private static HttpResponse<String> export(ConfigurableApplicationContext app, HttpClient http, SecurityContext user,
            int revision, String widgetKey) throws Exception {
        int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
        String token = app.getBean(AuthTokenService.class).issueToken(user).accessToken();
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/bi/dashboards/" + DASHBOARD + "/exports/csv"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json").timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"expectedRevision\":" + revision + ",\"widgetKeys\":[\"" + widgetKey + "\"]}"))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private static SecurityContext session(ConfigurableApplicationContext app) {
        Long admin = app.getBean(JdbcTemplate.class).queryForObject("select id from sys_user where username='admin'", Long.class);
        return session(app, admin, 1L, "platform-admin-web");
    }

    private static SecurityContext session(ConfigurableApplicationContext app, long actor, long appId, String clientCode) {
        var user = app.getBean(IamAuthenticationService.class).createSecurityContext(actor, 1L,
                app.getBean(AppContextResolver.class).requireAppContext(appId));
        var session = app.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(user,
                RefreshClientType.ADMIN_WEB, clientCode, SessionAuthenticationOrigin.nativeAuthentication()));
        return user.withSessionId(session.sessionId());
    }

    private static void seedViewer(JdbcTemplate jdbc) throws Exception {
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), OTHER_APP, 1L);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(80603,1,?,'ACTIVE',now(),now(),now())
                """, OTHER_APP);
        jdbc.update("""
                insert into sys_app_client(id,app_id,client_code,client_name,client_type,status,allowed_origins,
                    config_payload,created_at,updated_at,version)
                values(80604,?,'bi-csv-other-app','BI CSV fixture','ADMIN_WEB','ACTIVE','[]','{}',now(),now(),0)
                """, OTHER_APP);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(?,1,'BI_CSV_FIXTURE_VIEWER','BI CSV viewer','INTERNAL','ACTIVE',now(),now())
                """, VIEWER_ROLE);
        seedViewerActor(jdbc, VIEWER);
        for (var permission : permissionIds(jdbc)) {
            jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values(?,1,?,?,now())",
                    MybatisPlusIdGenerator.nextId(), VIEWER_ROLE, permission);
        }
        jdbc.update("""
                insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at)
                values(80607,1,'data-exchange:query','ALL',now(),now())
                """);
        jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) values(80608,1,?,80607,now())",
                VIEWER_ROLE);
    }

    private static void seedViewerActor(JdbcTemplate jdbc, long actor) {
        jdbc.update("""
                insert into sys_user(id,user_type,username,display_name,status,created_at,updated_at,created_by_type,
                    created_execution_reference,updated_by_type,updated_execution_reference)
                values(?,'INTERNAL',?,'CSV viewer','ACTIVE',now(),now(),
                    'SYSTEM','test:bi-csv','SYSTEM','test:bi-csv')
                """, actor, "bi-csv-viewer-" + actor);
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,?,1,'ACTIVE',now(),now())",
                MybatisPlusIdGenerator.nextId(), actor);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(?,1,?,?,now())",
                MybatisPlusIdGenerator.nextId(), actor, VIEWER_ROLE);
    }

    private static List<Long> permissionIds(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select id from sys_permission where metadata_scope='GLOBAL' and permission_code in ('bi:dashboard:view','bi:dashboard:export')
                """, Long.class);
    }

    private static BiDashboardVersion validatedDraft(BiDashboardApplicationService dashboards, SecurityContext author, Long dashboard) {
        var draft = dashboards.createDraft(author, dashboard);
        assertThat(dashboards.validate(author, new BiDashboardApplicationService.ValidateCommand(draft.versionId(), draft.versionNo())).valid()).isTrue();
        return dashboards.getVersion(author, draft.versionId());
    }

    private static BiDashboardVersion publishDraft(BiDashboardApplicationService dashboards, SecurityContext author, BiDashboardVersion draft) {
        return dashboards.publish(author, new BiDashboardApplicationService.PublishCommand(draft.versionId(), draft.versionNo(),
                dashboards.get(author, draft.dashboardId()).versionNo()));
    }

    private static long publishQuery(ConfigurableApplicationContext app, PostgreSQLContainer database, SecurityContext author) {
        var credentials = app.getBean(CredentialManagementService.class);
        var root = credentials.create(author, new CreateCredentialCommand(CredentialScope.app(author.appId()),
                "bi-csv-fixture-jdbc", "BI CSV fixture JDBC", new CredentialMaterial.UsernamePassword(
                        database.getUsername(), database.getPassword()), null));
        var sources = app.getBean(DataSourceApplicationService.class);
        var approvals = app.getBean(ExchangeApprovalService.class);
        var parent = sources.create(author, new DataSourceApplicationService.CreateDataSourceCommand("bi-csv-source", MetadataScope.APP));
        sources.grantPlatformDataSource(author, parent.dataSourceId(), author.tenantId());
        String connection = app.getBean(ObjectMapper.class).writeValueAsString(Map.of("host", database.getHost(),
                "port", database.getMappedPort(5432), "database", database.getDatabaseName(), "sslMode", "DISABLE"));
        var source = sources.createDraft(author, parent.dataSourceId(), new DataSourceApplicationService.CreateDataSourceDraft(
                "POSTGRESQL", CredentialMode.MANAGED, null, null, connection,
                "{\"schemas\":[\"public\"],\"tables\":[\"" + TABLE + "\"]}", TenantIsolationMode.SQL_GUARD), root.id());
        approvals.submit(author, ExchangeResourceType.DATA_SOURCE, source.versionId());
        approvals.approve(author, ExchangeResourceType.DATA_SOURCE, source.versionId());
        Long revision = app.getBean(DataSourceConfigurationRevisionService.class).capture(author, source.versionId());
        var queries = app.getBean(ExchangeQueryApplicationService.class);
        var query = queries.create(author, new ExchangeQueryApplicationService.CreateQueryCommand("bi-csv-query", MetadataScope.APP));
        var version = queries.createDraft(author, query.queryId(), new ExchangeQueryApplicationService.CreateQueryDraft("""
                select f.amount as amount from public.bi_csv_storage_fact f
                where f.tenant_id=:__tenantId and f.source_app_id=:__appId and :__allScope=true
                """, QueryDataScope.TENANT, source.versionId(), "{\"type\":\"object\",\"properties\":{}}",
                "[{\"name\":\"amount\",\"type\":\"number\"}]", 100, 10,
                new ExchangeQueryApplicationService.SecurityScopeContractDefinition("data-exchange:query", 1,
                        QueryScopeEnforcementMode.SQL_GUARD, Set.of(DataScopeType.ALL), List.of(TABLE),
                        Set.of(), "first-phase-v1", null), revision));
        approvals.submit(author, ExchangeResourceType.QUERY, version.versionId());
        approvals.approve(author, ExchangeResourceType.QUERY, version.versionId());
        return version.versionId();
    }

    private static BiDashboardVersion publishDashboard(ConfigurableApplicationContext app, SecurityContext author, long queryVersionId) {
        var datasets = app.getBean(BiDatasetApplicationService.class);
        var semantics = app.getBean(BiSemanticApplicationService.class);
        var charts = app.getBean(BiChartApplicationService.class);
        var dashboards = app.getBean(BiDashboardApplicationService.class);
        var dataset = datasets.create(author, new BiDatasetApplicationService.CreateDatasetCommand(
                "CSV_STORAGE_DATASET", "CSV storage dataset", null, queryVersionId, List.of(), 100, 10, 60));
        var datasetDraft = dataset.draft();
        assertThat(datasets.validate(author, datasetDraft.versionId(), datasetDraft.versionNo()).valid()).isTrue();
        var validatedDataset = datasets.getVersion(author, datasetDraft.versionId());
        long datasetId = datasetDraft.datasetId();
        datasets.publish(author, validatedDataset.versionId(), validatedDataset.versionNo(), datasets.get(author, datasetId).versionNo());
        datasets.enable(author, datasetId, datasets.get(author, datasetId).versionNo());

        var metric = semantics.createMetric(author, new BiSemanticApplicationService.CreateMetricCommand("TOTAL", "Total", null,
                datasetId, "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL, null, null, MetricEmptyValuePolicy.ZERO));
        var metricDraft = metric.draft();
        assertThat(semantics.validateMetric(author, metricDraft.versionId(), metricDraft.versionNo()).valid()).isTrue();
        var validatedMetric = semantics.getMetricVersion(author, metricDraft.versionId());
        long metricId = metricDraft.metricId();
        semantics.publishMetric(author, validatedMetric.versionId(), validatedMetric.versionNo(), semantics.getMetric(author, metricId).versionNo());
        semantics.enableMetric(author, metricId, semantics.getMetric(author, metricId).versionNo());

        var chart = charts.create(author, new BiChartApplicationService.CreateCommand("CSV_STORAGE_CHART", "CSV storage chart", null,
                validatedDataset.versionId(), BiChartType.KPI, List.of(),
                List.of(new BiChartApplicationService.MetricBindingCommand(validatedMetric.versionId(), BiChartMetricRole.VALUE)),
                null, null, BiChartStyle.defaults()));
        var chartDraft = chart.draft();
        assertThat(charts.validate(author, new BiChartApplicationService.ValidateCommand(chartDraft.versionId(), chartDraft.versionNo())).valid()).isTrue();
        var validatedChart = charts.getVersion(author, chartDraft.versionId());
        long chartId = chartDraft.chartId();
        var publishedChart = charts.publish(author, new BiChartApplicationService.PublishCommand(
                validatedChart.versionId(), validatedChart.versionNo(), charts.get(author, chartId).versionNo()));
        charts.enable(author, chartId, charts.get(author, chartId).versionNo());

        var dashboard = dashboards.create(author, new BiDashboardApplicationService.CreateCommand(DASHBOARD, "CSV storage", null,
                "CSV storage", null, null, null, DashboardLayout.standard(),
                List.of(new BiDashboardWidget("total", publishedChart.versionId(), 0, 0, 6, 4, 2, 2, null, true, null),
                        new BiDashboardWidget("hidden", publishedChart.versionId(), 6, 0, 6, 4, 2, 2, null, false, null)),
                List.of(), List.of()));
        var draft = dashboard.draft();
        assertThat(dashboards.validate(author, new BiDashboardApplicationService.ValidateCommand(draft.versionId(), draft.versionNo())).valid()).isTrue();
        var validated = dashboards.getVersion(author, draft.versionId());
        long dashboardId = draft.dashboardId();
        var published = dashboards.publish(author, new BiDashboardApplicationService.PublishCommand(
                validated.versionId(), validated.versionNo(), dashboards.get(author, dashboardId).versionNo()));
        dashboards.enable(author, dashboardId, dashboards.get(author, dashboardId).versionNo());
        return published;
    }

}
