package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.reporting.application.compilation.ReportDependencySelections;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportNativeApplicationService;
import io.saasforge.reporting.application.release.ReportPublicationDisposition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportNativePublicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired private ReportNativeApplicationService nativeReports;
    @Autowired private java.util.List<io.saasforge.metadatarelease.port.MetadataApplicationContributor> contributors;


    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void ownedApplicationAdapterHonorsPinnedReportActionsAndRevertsWithoutMovingTheCurrentHead(long appId) {
        var fixture = install(appId, 99_950_000L + appId * 10_000, "report_adapter_pin_" + appId);
        var receipt = apply(fixture, "report-adapter-pin-" + appId);
        var preview = applications.previewApply(access(appId), fixture.installationId());
        var original = preview.items().stream().filter(item -> item.key().resourceType().equals("REPORT_VERSION"))
                .findFirst().orElseThrow();
        var pin = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan(
                original.preparation(), original.dependencies(), original.expectedHead(),
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.PUBLISH_PINNED,
                original.semanticDigest(), original.dependenciesDigest(), original.bindingDigest(),
                original.currentHeadDependencies(), null, original.findings());
        var selected = new java.util.LinkedHashMap<io.saasforge.metadatarelease.core.model.ArtifactRef,
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion>();
        receipt.items().forEach(item -> selected.put(item.plan().source(), item.nativeVersion()));
        var contributor = contributors.stream().filter(item -> item.resourceType().equals("REPORT_VERSION")).findFirst().orElseThrow();
        var applied = transactions.execute(status -> contributor.apply(access(appId), fixture.installationId(), pin,
                pin.expectedHead(), java.util.Map.copyOf(selected)));
        var actual = nativeReports.describeVersion(context(appId), applied.nativeVersion().versionId());
        assertThat(actual.status()).isEqualTo(ReportVersionStatus.ARCHIVED);
        assertThat(applied.after()).isEqualTo(applied.before());
        assertThat(contributor.inspectHead(access(appId), pin)).isEqualTo(pin.expectedHead());
        selected.put(pin.source(), applied.nativeVersion());
        var view = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY,
                java.util.Map.of(pin.source(), pin), java.util.Map.of(), java.util.Map.copyOf(selected),
                java.util.Map.of(pin.key(), applied.after()));
        assertThat(transactions.execute(status -> contributor.validateFinalState(access(appId), view)).valid()).isTrue();
        var revert = contributor.previewRevert(access(appId), applied, applied.after(), java.util.Map.of(), java.util.Map.of());
        assertThat(revert.restoredDependencies()).allMatch(dependency -> !dependency.requiresCurrent());
        var reverted = transactions.execute(status -> contributor.revert(access(appId), fixture.installationId(), revert,
                applied.after(), java.util.Map.of()));
        assertThat(reverted.after()).isEqualTo(pin.expectedHead());
        assertThat(nativeReports.describeVersion(context(appId), applied.nativeVersion().versionId()).status()).isEqualTo(ReportVersionStatus.WITHDRAWN);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void pinsReusesOnlyNamedVersionsAndWithdrawsWithoutChangingAuthorOrCurrentHeads(long appId) {
        var fixture = install(appId, 99_930_000L + appId * 10_000, "report_native_pin_" + appId);
        var receipt = apply(fixture, "report-providers-" + appId);
        var source = versions.findInstalled(appId, fixture.installationId(), fixture.versionIds()[3]).orElseThrow();
        var original = source.payload();
        var payload = new ReportDefinitionPayload(original.schemaVersion(), "固定版本报表", original.parameters(),
                original.datasets(), original.workbook(), original.resultSlots(), original.presentation(), original.zoneId(), original.locale());
        var compilation = compiler.compileForInstallation(context(appId), payload, fixture.installationId());
        var reference = new NativeInstallationReference(fixture.installationId(), 1, "c".repeat(64));
        var candidate = reportReleases.seal(context(appId), reportReleases.installedParent(context(appId),
                fixture.installationId(), source.id()), payload, reference, "report-pinned",
                new ReportMetadataReleaseService.CompilerContract(compilation.plan().compilerVersion(),
                        compilation.plan().schemaVersion()), compilation.dependencies(), access(context(appId).appId()).requireExecutionFence());
        var selected = candidate.dependencies().stream().filter(dependency -> java.util.Set.of("BI_DATASET_VERSION", "BI_METRIC_VERSION")
                .contains(dependency.dependencyType().name())).map(dependency -> {
            var provider = receipt.items().stream().filter(item -> item.plan().key().resourceType()
                    .equals(dependency.dependencyType().name())).findFirst().orElseThrow().nativeVersion();
            return new ReportNativeApplicationService.NativeDependency(dependency.dependencyType().name(),
                    dependency.resourceId(), provider.resourceId(), provider.versionId(), provider.contentDigest(),
                    ReportDependencySelections.Selection.PINNED);
        }).toList();
        var before = nativeReports.inspect(context(appId), fixture.reportId());
        var pinned = transactions.execute(status -> nativeReports.finalizeInstallation(context(appId), reference,
                candidate.id(), selected, before, ReportPublicationDisposition.PINNED, null, false));
        assertThat(pinned.version().status()).isEqualTo(ReportVersionStatus.ARCHIVED);
        assertThat(pinned.version().payload().title()).isEqualTo("固定版本报表");
        assertThat(pinned.before()).isEqualTo(before);
        assertThat(pinned.after()).isEqualTo(before);
        assertThat(nativeReports.inspect(context(appId), fixture.reportId())).isEqualTo(before);
        var reused = transactions.execute(status -> nativeReports.finalizeInstallation(context(appId), reference,
                candidate.id(), selected, before, ReportPublicationDisposition.PINNED, pinned.version().id(), false));
        assertThat(reused.version()).isEqualTo(pinned.version());
        assertThat(jdbc.queryForObject("select count(*) from report_native_publication where app_id=? and candidate_version_id=?",
                Long.class, appId, candidate.id())).isOne();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> nativeReports.finalizeInstallation(
                context(appId), reference, candidate.id(), selected, before, ReportPublicationDisposition.PINNED,
                before.currentPublishedVersionId(), false))).hasMessage("REPORT_NATIVE_REUSE_VERSION_CHANGED");

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> nativeReports.withdrawInstallation(
                context(appId), new NativeInstallationReference(reference.installationId(), 2, reference.materialDigest()),
                pinned.version().id(), before, "wrong plan"))).hasMessage("REPORT_NATIVE_PUBLICATION_OWNERSHIP_MISSING");
        transactions.executeWithoutResult(status -> nativeReports.withdrawInstallation(context(appId), reference,
                pinned.version().id(), before, "撤销固定版本发布"));
        var withdrawn = nativeReports.describeVersion(context(appId), pinned.version().id());
        assertThat(withdrawn.status()).isEqualTo(ReportVersionStatus.WITHDRAWN);
        assertThat(withdrawn.versionNo()).isEqualTo(pinned.version().versionNo() + 1);
        assertThat(withdrawn.audit().publishedBy()).isEqualTo(pinned.version().audit().publishedBy());
        assertThat(versions.findForRuntime(appId, withdrawn.id())).isEmpty();
        assertThat(nativeReports.inspect(context(appId), fixture.reportId())).isEqualTo(before);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> nativeReports.finalizeInstallation(
                context(appId), reference, candidate.id(), selected, before, ReportPublicationDisposition.PINNED,
                withdrawn.id(), false))).hasMessage("REPORT_NATIVE_REUSE_VERSION_CHANGED");
        assertThatThrownBy(() -> jdbc.update("update report_version set status='ARCHIVED' where app_id=? and id=?", appId, withdrawn.id()))
                .hasMessageContaining("REPORT_WITHDRAWN_VERSION_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("delete from report_native_publication_withdrawal where app_id=? and version_id=?", appId, withdrawn.id()))
                .hasMessageContaining("REPORT_NATIVE_PUBLICATION_IMMUTABLE");
    }
}
