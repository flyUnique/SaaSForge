package io.saasforge.app.metadatarelease;

import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** Real native repositories, connection inference and compilers; no generic fixture contributor. */
class NativeMetadataPreparationRetryPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired private ReportMetadataReleaseService reportReleases;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void retriesReuseOwnedSealsWithoutChangingRuntimeHeads(long appId) {
        var fixture = install(appId, 98_500_000L + appId * 10_000, "native_retry_" + appId);
        // install() repeats the actual Query, Dataset and Metric owned preparation contracts.
        for (String table : new String[]{"bi_dataset_version_seal", "bi_metric_version_seal"}) {
            assertThat(jdbc.queryForObject("select count(*) from " + table + " where app_id=? and installation_id=?",
                    Long.class, appId, fixture.installationId())).isOne();
        }
        assertThat(jdbc.queryForObject("select count(*) from exchange_installation_candidate where app_id=? and installation_id=? and resource_type='QUERY'", Long.class, appId, fixture.installationId())).isOne();
        var caller = context(appId);
        var payload = versions.findInstalled(appId, fixture.installationId(), fixture.versionIds()[3]).orElseThrow().payload();
        var compilation = compiler.compileForInstallation(caller, payload, fixture.installationId());
        var contract = new ReportMetadataReleaseService.CompilerContract(compilation.plan().compilerVersion(), compilation.plan().schemaVersion());
        var first = reportReleases.seal(caller, new ReportMetadataReleaseService.ParentContent("native_retry_" + appId, "重试报表", "完整资源说明", true), payload, new io.saasforge.metadata.installation.NativeInstallationReference(fixture.installationId(), 1, "a".repeat(64)),
                "native-report-retry", contract, compilation.dependencies(), access(caller.appId()).requireExecutionFence());
        var second = reportReleases.seal(caller, new ReportMetadataReleaseService.ParentContent("native_retry_" + appId, "重试报表", "完整资源说明", true), payload, new io.saasforge.metadata.installation.NativeInstallationReference(fixture.installationId(), 1, "a".repeat(64)),
                "native-report-retry", contract, compilation.dependencies(), access(caller.appId()).requireExecutionFence());
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.installedDigest()).isEqualTo(first.installedDigest());
        assertThat(jdbc.queryForObject("select count(*) from report_version_seal where app_id=? and installation_id=? and step_key=?",
                Long.class, appId, fixture.installationId(), "native-report-retry")).isOne();
        assertThat(definitions.findById(appId, fixture.reportId()).orElseThrow().currentPublishedVersionId()).isNull();
        assertThat(definitions.findById(appId, fixture.reportId()).orElseThrow().enabled()).isFalse();
        assertThat(jdbc.queryForObject("select current_published_version_id from bi_dataset where app_id=? and id=?",
                Long.class, appId, fixture.resourceIds()[1])).isNull();
        assertThat(jdbc.queryForObject("select current_published_version_id from exchange_query where app_id=? and id=?",
                Long.class, appId, fixture.resourceIds()[0])).isNull();
    }
}
