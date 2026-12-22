package io.saasforge.app.metadatarelease;

import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.execution.ReportExecutionWorkerService;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataFormalApplicationFlowTest extends MetadataApplicationPostgresFixture {
    @Autowired org.springframework.context.ApplicationContext context;
    @Autowired ReportDefinitionApplicationService reports;
    @Autowired io.saasforge.metadatarelease.core.ReleasePromotionService promotions;
    @Autowired io.saasforge.metadatarelease.core.ReleasePreflightService preflights;
    @Autowired io.saasforge.metadatarelease.core.ReleaseInstallationService installer;
    @Autowired io.saasforge.metadatarelease.core.EnvironmentBindingService environmentBindings;
    @Autowired io.saasforge.dataexchange.application.port.QueryVersionBindingRepository queryBindings;
    @Autowired ReportExecutionApplicationService executions;
    @Autowired io.saasforge.reporting.application.port.ReportBiReadPort biReader;
    @Autowired ReportExecutionWorkerService worker;
    @Autowired ReportSnapshotApplicationService snapshots;

    @BeforeEach
    void registerTheRealSecondTenant() {
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)"
                + " values(2,'formal-tenant-two','Formal Tenant Two','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict(id) do nothing");
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)"
                + " values(99001,1,2,'ACTIVE',now(),now()) on conflict(user_id,tenant_id) do nothing");
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)"
                + " values(99002,2,'SUPER_ADMIN','Formal native administrator','INTERNAL','ACTIVE',now(),now()) on conflict(id) do nothing");
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at)"
                + " values(99003,2,1,99002,now()) on conflict(tenant_id,user_id,role_id) do nothing");
        for (long app : java.util.List.of(1L, 2L)) {
            jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)"
                    + " values(?,2,?,'ACTIVE',now(),now(),now()) on conflict(tenant_id,app_id) do nothing", 99010 + app, app);
        }
    }

    @Test
    void appliesReusesLocallyRollsOutNextVersionAndRevertsWithoutChangingBoundExecution() {
        for (long app : new long[]{1, 2}) {
            var fixture = install(app, 98_000_000L + app * 1000, "formal_flow");
            grantSecondTenant(fixture);
            var queued = submit(context(app), command("formal_flow", "before-formal"));
            var binding = routes.binding(context(app),queued.routeBindingId());
            var receipt = apply(fixture, "flow-apply-" + app);
            assertResult(queued, "20.00");
            assertThat(routes.binding(context(app),queued.routeBindingId())).isEqualTo(binding);
            var nativeReport = versions.findById(app, receiptItem(receipt, "REPORT_VERSION").nativeVersion().versionId()).orElseThrow();
            var reused = publish(context(app), "local_reuse_flow", nativeReport.payload());
            assertResult(submit(tenant(app, 2), command("local_reuse_flow", "local-reuse")), "99.00");
            var root = definitions.findById(app, fixture.reportId()).orElseThrow();
            var draft = reports.createDraft(context(app), new ReportDefinitionApplicationService.CreateDraftCommand(root.id(), nativeReport.id(), root.versionNo()));
            var latest = publishDraft(context(app), draft);
            assertThat(latest.id()).isNotEqualTo(nativeReport.id());
            long nextSetId = installPublished(app, latest, receiptItem(receipt, "EXCHANGE_QUERY_VERSION").nativeVersion().versionId());
            var identity=routeIdentity(app,"formal_flow");
            Long nextInstallation=jdbc.queryForObject("select installation_id from metadata_release_set where app_id=? and id=?",Long.class,app,nextSetId);
            var prepared=installations.findInstalled(app,nextInstallation).stream().filter(i->i.source().key().resourceType().equals("REPORT_VERSION")).findFirst().orElseThrow().preparation();
            var candidate=new RouteModels.VersionReference(RouteModels.Origin.PREPARED,prepared.candidate().versionId().toString(),prepared);
            var nativeRef=RouteModels.VersionReference.nativeVersion(latest.id().toString());
            var policy=new RouteModels.Policy(nativeRef,"tenant","formal-test",null,java.util.List.of(new RouteModels.Rule("pilot",new RouteModels.Condition(RouteModels.Kind.PREDICATE,java.util.List.of(),"tenant",RouteModels.Operator.IN,java.util.List.of("1")),java.util.List.of(new RouteModels.Candidate(candidate,10000)))),null);
            var saved=routes.save(context(app),identity,routes.rootVersion(identity),policy,"next candidate");
            routes.activate(context(app),identity,saved.versionNo(),"activate");
            var selected=routes.resolve(tenant(app,2),identity,RouteModels.Mode.FOLLOW,null);
            assertThat(selected.version().reference().origin()).isEqualTo(RouteModels.Origin.NATIVE);
            assertThat(selected.version().version()).isEqualTo(latest.id().toString());
            var stable = submit(tenant(app, 2), command("formal_flow", "local-baseline"));
            assertResult(stable, "99.00");
            assertThatThrownBy(() -> applications.previewRevert(access(app), receipt.id())).hasMessageContaining("HEAD_CHANGED");
            assertThat(reused.payload().datasets().getFirst().datasetVersionId()).isEqualTo(receiptItem(receipt, "BI_DATASET_VERSION").nativeVersion().versionId());
        }
    }

    @Test
    void keepsOldBindingAfterFinalizeAndSafeRevert() {
        var fixture = install(1, 98_010_000L, "formal_old_binding");
        var queued = submit(context(1), command("formal_old_binding", "queued"));
        var binding = routes.binding(context(1),queued.routeBindingId());
        var receipt = apply(fixture, "old-binding-apply");
        var preview = applications.previewRevert(access(1), receipt.id());
        applications.revert(access(1), receipt.id(), confirm(preview, "old-binding-revert"));
        var query = queries.findAppSharedVersion(1L, receiptItem(receipt, "EXCHANGE_QUERY_VERSION").nativeVersion().versionId()).orElseThrow();
        assertThat(query.archiveReason()).isEqualTo(io.saasforge.dataexchange.domain.common.ExchangeArchiveReason.RETIRED);
        assertThat(query.isExecutableWhenPinned()).isTrue();
        assertResult(queued, "20.00");
        assertThat(routes.binding(context(1),queued.routeBindingId())).isEqualTo(binding);
        assertThat(definitions.findById(1L, fixture.reportId()).orElseThrow().enabled()).isFalse();
    }

    @Test
    void keepsLocalOnlyReportWorking() {
        var fixture = install(1, 98_020_000L, "formal_local_independent");
        var receipt = apply(fixture, "independent-apply");
        var original = versions.findById(1L, receiptItem(receipt, "REPORT_VERSION").nativeVersion().versionId()).orElseThrow();
        publish(context(1), "independent_native_report", original.payload());
        assertThat(routes.managed(context(1),routeIdentity(1,"independent_native_report"))).isFalse();
        assertResult(submit(context(1), command("independent_native_report", "independent-local")), "20.00");
    }

    @Test
    void rejectsRevokedGrantAfterCacheWarmup() {
        var fixture = install(1, 98_030_000L, "formal_cache_grant");
        apply(fixture, "cache-apply");
        assertResult(submit(context(1), command("formal_cache_grant", "warm")), "20.00");
        var denied = submit(context(1), command("formal_cache_grant", "revoked"));
        assertThat(sources.deleteGrant(1L, 98_030_008L, 1L)).isTrue();
        var result = execute(denied);
        assertThat(result.succeeded()).as(result.errorCode()).isFalse();
        assertThat(result.snapshotId()).isNull();
    }

    private long installPublished(long app, ReportVersion published, Long queryVersionId) {
        var caller = context(app);
        var bundle = promotions.createBundle(access(app), java.util.List.of(new io.saasforge.metadatarelease.core.model.ExportRequest(
                new io.saasforge.metadatarelease.core.model.ArtifactKey("REPORT_VERSION", "APP", caller.appCode(), null, "formal_flow"), published.id(), "reporting")));
        assertThat(bundle.bundle().artifacts()).hasSize(5);
        var receiverContext = new SecurityContext(caller.tenantContext(), caller.appContext(), caller.actor(), caller.roleCodes(),
                caller.permissionCodes(), caller.dataScopes(), null, Set.of(), Set.of(), "fixture-receiver", io.saasforge.security.AuthenticationMethod.API_KEY);
        var receiver = new io.saasforge.metadatarelease.core.model.ReleaseAccess(app, caller.appCode(), 1L, access(app).actor(), receiverContext);
        var received = promotions.receive(receiver, bundle.bundle(), "flow-received-" + app);
        var binding = queryBindings.find(app, queryVersionId).orElseThrow();
        bundle.bundle().artifacts().stream().flatMap(artifact -> artifact.environmentRequirements().stream()).distinct().forEach(requirement ->
                environmentBindings.bind(access(app), received.installationId(), requirement.logicalKey(), new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(binding.dataSourceVersionId(), binding.configRevisionId()), 0));
        var plan = preflights.preflight(access(app), received.installationId());
        assertThat(plan.state().name()).as(plan.validationReport().toString()).isEqualTo("READY_TO_INSTALL");
        io.saasforge.metadatarelease.core.model.InstallationState state = plan.state();
        for (int step = 0; step < bundle.bundle().artifacts().size() + 2 && state != io.saasforge.metadatarelease.core.model.InstallationState.READY; step++) {
            var execution = PreparationTestData.runningJob(context,access(app),received.installationId(),plan.planRevision());
            state = installer.installNext(access(app),received.installationId(),plan.planRevision(),execution.jobId(),execution.attempts());
        }
        if (state == io.saasforge.metadatarelease.core.model.InstallationState.APPROVAL_REQUIRED) {
            var installedQueries = context.getBean(io.saasforge.metadatarelease.port.ReleaseInstallationRepository.class)
                    .findInstalled(app, received.installationId()).stream()
                    .filter(item -> item.source().key().resourceType().equals("EXCHANGE_QUERY_VERSION")).toList();
            assertThat(installedQueries).hasSize(1);
            for (var item : installedQueries) {
                var ref = io.saasforge.app.metadatarelease.adapter.ExchangeMetadataContributor.nativeReference(access(app), item.preparation());
                var candidate = exchangeCandidates.find(ref).orElseThrow();
                exchangeApprovals.submitCandidate(caller, ref, candidate.subjectDigest());
                exchangeApprovals.recordCandidateDecision(caller, ref, candidate.subjectDigest(),
                        new io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService.DecisionRequest(
                                io.saasforge.dataexchange.application.release.ExchangeCandidateReview.Outcome.APPROVED, true, "Actual next installation administrator review"));
            }
        }
        var execution = PreparationTestData.runningJob(context,access(app),received.installationId(),plan.planRevision());
        state = installer.installNext(access(app),received.installationId(),plan.planRevision(),execution.jobId(),execution.attempts());
        assertThat(state.name()).isEqualTo("READY");
        return context.getBean(io.saasforge.metadatarelease.port.ReleaseInstallationRepository.class).findReadySet(app,received.installationId()).orElseThrow().id();
    }

    private SecurityContext tenant(long app, long tenant) {
        return tenant == 1L ? context(app) : newSession(app, tenant);
    }

    private void grantSecondTenant(Fixture fixture) {
        long sourceId = jdbc.queryForObject("select data_source_id from exchange_data_source_version where id=(select data_source_version_id from exchange_query_version where id=?)",
                Long.class, fixture.versionIds()[0]);
        sources.saveGrant(new io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant(
                com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), sourceId, 2L, 1L, java.time.Instant.now()));
    }

    private ReportVersion publish(SecurityContext caller, String code, ReportDefinitionPayload payload) {
        var definition = reports.create(caller, new ReportDefinitionApplicationService.CreateReportCommand(code, code, null, payload));
        return publishDraft(caller, reports.currentDraft(caller, definition.id()));
    }

    private ReportVersion publishDraft(SecurityContext caller, ReportVersion draft) {
        var validated = reports.validate(caller, new ReportDefinitionApplicationService.ValidateReportCommand(draft.reportDefinitionId(), draft.id(), draft.versionNo()));
        return reports.publish(caller, new ReportDefinitionApplicationService.PublishReportCommand(draft.reportDefinitionId(), validated.versionNo()));
    }

    private ReportExecution submit(SecurityContext caller, ReportExecutionApplicationService.SubmitReportCommand command) {
        return executions.submit(caller,command);
    }

    private ReportExecutionApplicationService.SubmitReportCommand command(String code, String key) {
        return new ReportExecutionApplicationService.SubmitReportCommand(code, null, Map.of(), key, ReportTriggerType.API);
    }

    private ReportExecutionWorkerService.WorkerResult execute(ReportExecution execution) {
        return worker.execute(execution.sourceAppId(), execution.tenantId(), execution.id(), execution.asyncJobId(), context(execution.sourceAppId()).appCode());
    }

    private void assertResult(ReportExecution execution, String amount) {
        var report = versions.findForRuntime(execution.sourceAppId(), execution.reportVersionId()).orElseThrow();

        var loaded = biReader.loadPinnedDataset(tenant(execution.sourceAppId(), execution.tenantId()).withSessionId(null),
                new io.saasforge.reporting.application.port.ReportDatasetLoadRequest(report.payload().datasets().getFirst().datasetVersionId(),
                        Map.of(), false, 100, execution.routeBindingId()));
        assertThat(loaded.table().rows()).isNotEmpty();
        var result = execute(execution);
        assertThat(result.succeeded()).as(result.errorCode()).isTrue();
        var payload = snapshots.getPayload(tenant(execution.sourceAppId(), execution.tenantId()), result.snapshotId());
        assertThat(payload.cellValues()).containsEntry("total", ReportScalar.number(amount));
    }
}
