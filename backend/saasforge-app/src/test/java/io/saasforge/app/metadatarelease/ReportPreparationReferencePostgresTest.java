package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportNativeApplicationService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportPreparationReferencePostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired private ReportNativeApplicationService nativeReports;
    @Autowired private io.saasforge.bi.application.release.BiDimensionInstallationService dimensions;
    @Autowired private io.saasforge.bi.application.release.BiChartInstallationService charts;
    @Autowired private io.saasforge.bi.application.release.BiDashboardInstallationService dashboards;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void requiresTheExactNativeMaterialAndPlanBeforePublication(long appId) {
        assertThat(org.springframework.aop.support.AopUtils.isAopProxy(dimensions)).isTrue();
        assertThat(org.springframework.aop.support.AopUtils.isAopProxy(charts)).isTrue();
        assertThat(org.springframework.aop.support.AopUtils.isAopProxy(dashboards)).isTrue();
        var fixture = install(appId, 99_910_000L + appId * 10_000, "report_preparation_" + appId);
        String materialDigest = jdbc.queryForObject(
                "select material_digest from report_version_seal where app_id=? and report_version_id=?",
                String.class, appId, fixture.versionIds()[3]);
        var reference = new NativeInstallationReference(fixture.installationId(), 1, materialDigest);
        var original = reportReleases.verifyPrepared(context(appId), reference, fixture.versionIds()[3]);
        assertThat(original.id()).isEqualTo(fixture.versionIds()[3]);
        assertThat(versions.findPrepared(appId, reference, original.id())).contains(original);

        for (var changed : List.of(new NativeInstallationReference(reference.installationId(), 2, materialDigest),
                new NativeInstallationReference(reference.installationId(), 1, "b".repeat(64)))) {
            assertThat(versions.findPrepared(appId, changed, original.id())).isEmpty();
            assertThatThrownBy(() -> reportReleases.verifyPrepared(context(appId), changed, original.id()))
                    .hasMessage("REPORT_RELEASE_CANDIDATE_SUBJECT_CHANGED");
            assertThatThrownBy(() -> nativeReports.canReuse(context(appId), changed, original.id(), List.of()))
                    .hasMessage("REPORT_RELEASE_CANDIDATE_SUBJECT_CHANGED");
            var head = nativeReports.inspect(context(appId), fixture.reportId());
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> nativeReports.finalizeInstallation(
                    context(appId), changed, original.id(), List.of(), head, io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT, null, false)))
                    .hasMessage("REPORT_RELEASE_CANDIDATE_SUBJECT_CHANGED");
            assertThat(nativeReports.inspect(context(appId), fixture.reportId())).isEqualTo(head);
        }
        assertThat(versions.findPrepared(appId == 1 ? 2L : 1L, reference, original.id())).isEmpty();

        var compilation = compiler.compileForInstallation(context(appId), original.payload(), fixture.installationId());
        var changedPlan = new NativeInstallationReference(reference.installationId(), 2, materialDigest);
        var next = reportReleases.seal(context(appId), reportReleases.installedParent(
                        context(appId), fixture.installationId(), original.id()), original.payload(), changedPlan,
                "report", new ReportMetadataReleaseService.CompilerContract(compilation.plan().compilerVersion(),
                        compilation.plan().schemaVersion()), compilation.dependencies(), access(context(appId).appId()).requireExecutionFence());
        assertThat(next.id()).isNotEqualTo(original.id());
        assertThat(next.installedDigest()).isNotEqualTo(original.installedDigest());
        assertThat(reportReleases.verifyPrepared(context(appId), changedPlan, next.id())).isEqualTo(next);
        assertThat(versions.findPrepared(appId, reference, next.id())).isEmpty();
        assertThat(definitions.findById(appId, fixture.reportId()).orElseThrow().currentPublishedVersionId()).isNull();
    }
}
