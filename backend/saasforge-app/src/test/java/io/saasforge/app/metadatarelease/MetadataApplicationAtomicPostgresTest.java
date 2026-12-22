package io.saasforge.app.metadatarelease;

import io.saasforge.reporting.application.release.ReportNativeApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

class MetadataApplicationAtomicPostgresTest extends MetadataApplicationPostgresFixture {
    @MockitoSpyBean ReportNativeApplicationService nativeReports;
    @org.springframework.beans.factory.annotation.Autowired io.saasforge.iam.application.IamAccessManagementService accessManagement;

    @Test
    void appliesRealDependencyClosureAtomicallyAndReusesOnlyExactNativeHeadsInBothApps() {
        for (long app : new long[]{1,2}) {
            var fixture=install(app,96_000_000L+app*1000,"formal_atomic");
            var preview=applications.previewApply(access(app),fixture.installationId());
            assertThat(preview.items().stream().filter(i -> !i.action().reusesVersion())).allMatch(i -> ((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead)i.expectedHead()).stateJson().contains("\"currentPublishedVersionId\":null"));
            var tables = java.util.List.of("exchange_query", "bi_dataset", "bi_metric", "report_definition", "exchange_data_source");
            var originalHeads = new java.util.ArrayList<Long>();
            for (int index = 0; index < tables.size(); index++) {
                originalHeads.add(jdbc.queryForObject("select current_published_version_id from " + tables.get(index) + " where app_id=? and id=?",
                        Long.class, app, fixture.resourceIds()[index]));
            }
            assertThat(originalHeads.subList(0, 4)).containsOnlyNulls();
            assertThat(originalHeads.get(4)).isEqualTo(fixture.versionIds()[4]);
            Long originalActions = jdbc.queryForObject("select count(*) from metadata_native_installation_action where entry_app_id=? and installation_id=?",
                    Long.class, app, fixture.installationId());
            var original = context(app);
            var permissions = accessManagement;
            Long permissionId = jdbc.queryForObject("select id from sys_permission where metadata_scope='GLOBAL' and permission_code='data-exchange:query:approve'", Long.class);
            permissions.updatePermission(original, new io.saasforge.iam.application.UpdatePermissionCommand(
                    original.tenantId(), original.appId(), permissionId, "data-exchange:query:approve-revoked", null, null,
                    "data-exchange:query", "approve-revoked", null, null, null));
            try {
                assertThat(sessions.requireActiveSession(original.sessionId()).principalId()).isEqualTo(original.actor().actorId());
                assertThatThrownBy(() -> applications.apply(access(app), fixture.installationId(), confirm(preview, "denied-" + app)))
                        .hasMessage("METADATA_OWNER_ACCESS_DENIED");
                for (int index = 0; index < tables.size(); index++) {
                    assertThat(jdbc.queryForObject("select current_published_version_id from " + tables.get(index) + " where app_id=? and id=?",
                            Long.class, app, fixture.resourceIds()[index])).as(tables.get(index)).isEqualTo(originalHeads.get(index));
                }
                assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where entry_app_id=? and installation_id=?",
                        Long.class, app, fixture.installationId())).isEqualTo(originalActions);
                assertThat(applications.history(access(app), fixture.installationId(), 1, 20, null).total()).isZero();
            } finally {
                permissions.updatePermission(original, new io.saasforge.iam.application.UpdatePermissionCommand(
                        original.tenantId(), original.appId(), permissionId, "data-exchange:query:approve", null, null,
                        "data-exchange:query", "approve", null, null, null));
            }
            assertThat(definitions.findById(app,fixture.reportId()).orElseThrow().enabled()).isFalse();
            var receipt=applications.apply(access(app),fixture.installationId(),confirm(preview,"atomic-"+app));
            assertThat(receipt.items()).extracting(i -> i.plan().key().resourceType())
                    .containsExactly("EXCHANGE_DATA_SOURCE","EXCHANGE_QUERY_VERSION","BI_DATASET_VERSION","BI_METRIC_VERSION","REPORT_VERSION");
            var query=queries.findAppSharedVersion(app,receiptItem(receipt, "EXCHANGE_QUERY_VERSION").nativeVersion().versionId()).orElseThrow();
            var dataset=datasets.findPinnedAggregate(app,receiptItem(receipt, "BI_DATASET_VERSION").nativeVersion().versionId()).orElseThrow();
            var metric=metrics.findPinnedMetric(app,receiptItem(receipt, "BI_METRIC_VERSION").nativeVersion().versionId()).orElseThrow();
            var report=versions.findById(app,receiptItem(receipt, "REPORT_VERSION").nativeVersion().versionId()).orElseThrow();
            assertThat(dataset.exchangeQueryVersionId()).isEqualTo(query.versionId());
            assertThat(metric.datasetVersionId()).isEqualTo(dataset.versionId());
            assertThat(report.payload().datasets().getFirst().datasetVersionId()).isEqualTo(dataset.versionId());
            assertThat(jdbc.queryForObject("select r.action from metadata_version_route_policy p join metadata_version_route_revision r on r.policy_id=p.id and r.revision=p.current_revision where p.app_id=? and p.id=?",String.class,app,fixture.routePolicyId())).isEqualTo("NATIVE_CURRENT");
            assertThat(routes.managed(context(app),routeIdentity(app,"formal_atomic"))).isFalse();
            assertThat(versions.findInstalled(app,fixture.installationId(),fixture.versionIds()[3])).isPresent();
            assertThat(applications.apply(access(app),fixture.installationId(),confirm(preview,"atomic-"+app))).isEqualTo(receipt);
            var reuse=applications.previewApply(access(app),fixture.installationId());
            assertThat(reuse.items()).allMatch(i -> i.action().name().equals("REUSE"));
            var reused=applications.apply(access(app),fixture.installationId(),confirm(reuse,"reuse-"+app));
            assertThat(reused.items()).allMatch(i -> i.before().equals(i.after()));
            assertThat(applications.history(access(app),fixture.installationId(),1,20,null).total()).isEqualTo(2);
            assertThatThrownBy(() -> applications.previewApply(access(3-app),fixture.installationId())).hasMessageContaining("INSTALLATION_NOT_FOUND");
        }
    }

    @Test
    void failureAfterReportWriteRollsBackAllNativeVersionsAndFinalizationWithoutCentralAudit() {
        var fixture=install(1,96_010_000L,"formal_failure");
        var preview=applications.previewApply(access(1),fixture.installationId());
        ReportNativeApplicationService target = org.springframework.test.util.AopTestUtils.getUltimateTargetObject(nativeReports);
        doAnswer(call -> { call.callRealMethod(); throw new IllegalStateException("TEST_FINAL_PUBLICATION_FAILURE"); })
                .when(target).finalizeInstallation(any(),any(),any(),any(),any(),any(),any(),anyBoolean());
        try {
            assertThatThrownBy(() -> applications.apply(access(1),fixture.installationId(),confirm(preview,"fail")))
                    .hasMessageContaining("TEST_FINAL_PUBLICATION_FAILURE");
        } finally { doCallRealMethod().when(target).finalizeInstallation(any(),any(),any(),any(),any(),any(),any(),anyBoolean()); }
        assertThat(queries.findAppShared(1L,fixture.resourceIds()[0]).orElseThrow().currentPublishedVersionId()).isNull();
        assertThat(datasets.find(1L,fixture.resourceIds()[1]).orElseThrow().currentPublishedVersionId()).isNull();
        assertThat(metrics.findMetric(1L,fixture.resourceIds()[2]).orElseThrow().currentPublishedVersionId()).isNull();
        assertThat(definitions.findById(1L,fixture.reportId()).orElseThrow().currentPublishedVersionId()).isNull();
        assertThat(jdbc.queryForObject("select r.action from metadata_version_route_policy p join metadata_version_route_revision r on r.policy_id=p.id and r.revision=p.current_revision where p.id=?",String.class,fixture.routePolicyId())).isEqualTo("ACTIVATE");
        assertThat(applications.history(access(1),fixture.installationId(),1,20,null).total()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where resource_type like 'METADATA_RELEASE%'", Long.class)).isZero();
        assertThat(applications.apply(access(1),fixture.installationId(),confirm(preview,"fail")).items()).hasSize(5);
    }
}
