package io.saasforge.app.metadatarelease;

import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.bi.application.release.BiPublicationDisposition;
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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportPinnedGraphPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired private BiNativeApplicationService nativeBi;
    @Autowired private ReportNativeApplicationService nativeReports;
    @Autowired private io.saasforge.reporting.application.definition.ReportDefinitionApplicationService reportAuthor;
    @Autowired private io.saasforge.reporting.application.port.ReportNativePublicationRepository nativePublications;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void repeatedDatasetBindingsRetainAliasesWithOneExactPersistedDependency(long appId) {
        var fixture = install(appId, 100_010_000L + appId * 10_000, "report_aliases_" + appId);
        var receipt = apply(fixture, "report-aliases-" + appId);
        var original = versions.findInstalled(appId, fixture.installationId(), fixture.versionIds()[3]).orElseThrow();
        var firstBinding = original.payload().datasets().getFirst();
        var secondBinding = new io.saasforge.reporting.domain.definition.ReportDatasetBinding("second",
                firstBinding.datasetVersionId(), firstBinding.parameterBindings(), firstBinding.selectedFields(),
                firstBinding.orderBy(), firstBinding.uniqueLookupFields(), firstBinding.maximumRows());
        var originalPayload = original.payload();
        var payload = new ReportDefinitionPayload(originalPayload.schemaVersion(), originalPayload.title(),
                originalPayload.parameters(), List.of(firstBinding, secondBinding), originalPayload.workbook(),
                originalPayload.resultSlots(), originalPayload.presentation(), originalPayload.zoneId(), originalPayload.locale());
        var reference = new NativeInstallationReference(fixture.installationId(), 1, "9".repeat(64));
        var candidate = seal(appId, fixture.installationId(), payload, reference, "dataset-aliases", "多个数据集别名");
        var nativeDataset = datasets.findPinnedAggregate(appId, receiptItem(receipt, "BI_DATASET_VERSION").nativeVersion().versionId()).orElseThrow();
        var nativeMetric = metrics.findPinnedMetric(appId, receiptItem(receipt, "BI_METRIC_VERSION").nativeVersion().versionId()).orElseThrow();
        var selected = List.of(
                new ReportNativeApplicationService.NativeDependency("BI_DATASET_VERSION", fixture.versionIds()[1],
                        nativeDataset.datasetId(), nativeDataset.versionId(), nativeDataset.contentDigest(), ReportDependencySelections.Selection.CURRENT),
                new ReportNativeApplicationService.NativeDependency("BI_METRIC_VERSION", fixture.versionIds()[2],
                        nativeMetric.metricId(), nativeMetric.versionId(), nativeMetric.contentDigest(), ReportDependencySelections.Selection.CURRENT));
        var published = transactions.execute(status -> nativeReports.finalizeInstallation(context(appId), reference, candidate.id(),
                selected, nativeReports.inspect(context(appId), fixture.reportId()), ReportPublicationDisposition.CURRENT, null, true));
        transactions.executeWithoutResult(status -> nativeReports.validatePublication(context(appId), published.version().id(), io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT));
        assertThat(published.version().payload().datasets())
                .extracting(io.saasforge.reporting.domain.definition.ReportDatasetBinding::datasetKey)
                .containsExactly(firstBinding.datasetKey(), "second");
        assertThat(published.version().payload().datasets())
                .extracting(io.saasforge.reporting.domain.definition.ReportDatasetBinding::datasetVersionId)
                .containsOnly(nativeDataset.versionId());
        assertThat(dependencies.findByVersion(appId, published.version().id()).stream()
                .filter(dependency -> dependency.resourceId() != null).toList()).hasSize(2);
        assertThat(jdbc.queryForObject("select count(*) from report_native_dependency_selection where app_id=? and report_version_id=?",
                Integer.class, appId, published.version().id())).isEqualTo(2);
        var exported = reportReleases.export(context(appId), published.version().id());
        assertThat(json.readDefinition(json.readTree(exported.payloadJson())).datasets())
                .extracting(io.saasforge.reporting.domain.definition.ReportDatasetBinding::datasetKey)
                .containsExactly(firstBinding.datasetKey(), "second");
        assertThat(exported.portableDependencies()).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void currentReportPreservesExplicitArchivedProvidersAcrossFinalValidationAndRestoration(long appId) {
        var fixture = install(appId, 99_980_000L + appId * 10_000, "report_pinned_graph_" + appId);
        var receipt = apply(fixture, "report-pinned-graph-" + appId);
        var reportPlan = applications.previewApply(access(appId), fixture.installationId()).items().stream()
                .filter(item -> item.key().resourceType().equals("REPORT_VERSION")).findFirst().orElseThrow();
        assertThat(reportPlan.currentHeadDependencies()).isEmpty();
        var publishedReportId = receipt.items().stream().filter(item -> item.plan().key().resourceType().equals("REPORT_VERSION"))
                .findFirst().orElseThrow().nativeVersion().versionId();
        assertThat(nativePublications.findSelections(appId, publishedReportId).orElseThrow().selections().values())
                .containsOnly(ReportDependencySelections.Selection.PINNED);
        var dataset = bi.installedDatasetContent(context(appId), fixture.installationId(), fixture.versionIds()[1]);
        var datasetContent = new BiPortableContent.Dataset(dataset.parent(), dataset.sourceRevision(), dataset.query(),
                dataset.parameterSchema(), dataset.outputSchema(), dataset.parameterBindings(), dataset.dataScopeResourceCode(),
                dataset.dataScopeEnforcement(), dataset.securityContractDigest(), dataset.maxRows(),
                dataset.timeoutSeconds(), dataset.cacheTtlSeconds() + 1);
        var datasetRef = new NativeInstallationReference(fixture.installationId(), 1, "d".repeat(64));
        var datasetCandidate = bi.sealDataset(context(appId), datasetContent, fixture.versionIds()[0], datasetRef, access(context(appId).appId()).requireExecutionFence());
        var datasetHead = nativeBi.inspectDataset(context(appId), datasetCandidate.datasetId());
        var pinnedDataset = transactions.execute(status -> nativeBi.finalizeDataset(context(appId), datasetRef,
                datasetCandidate.versionId(), receiptItem(receipt, "EXCHANGE_QUERY_VERSION").nativeVersion().versionId(), BiDependencySelection.PINNED,
                datasetHead, BiPublicationDisposition.PINNED, false, null)).version();

        var metric = bi.installedMetricContent(context(appId), fixture.installationId(), fixture.versionIds()[2]);
        var metricContent = new BiPortableContent.Metric(metric.parent(), metric.sourceRevision(), metric.dataset(),
                metric.sourceColumn(), metric.aggregation(), metric.resultType(), metric.displayFormat(), "USD", metric.emptyValuePolicy());
        var metricRef = new NativeInstallationReference(fixture.installationId(), 1, "e".repeat(64));
        var metricCandidate = bi.sealMetric(context(appId), metricContent, datasetCandidate.versionId(), metricRef, access(context(appId).appId()).requireExecutionFence());
        var metricHead = nativeBi.inspectMetric(context(appId), metricCandidate.metricId());
        var pinnedMetric = transactions.execute(status -> nativeBi.finalizeMetric(context(appId), metricRef,
                metricCandidate.versionId(), pinnedDataset.versionId(), BiDependencySelection.PINNED,
                metricHead, BiPublicationDisposition.PINNED, false, null)).version();

        var original = versions.findInstalled(appId, fixture.installationId(), fixture.versionIds()[3]).orElseThrow();
        var ref = new NativeInstallationReference(fixture.installationId(), 1, "f".repeat(64));
        var selected = List.of(
                new ReportNativeApplicationService.NativeDependency("BI_DATASET_VERSION", fixture.versionIds()[1],
                        pinnedDataset.datasetId(), pinnedDataset.versionId(), pinnedDataset.contentDigest(), ReportDependencySelections.Selection.PINNED),
                new ReportNativeApplicationService.NativeDependency("BI_METRIC_VERSION", fixture.versionIds()[2],
                        pinnedMetric.metricId(), pinnedMetric.versionId(), pinnedMetric.contentDigest(), ReportDependencySelections.Selection.PINNED));
        var candidate = seal(appId, fixture.installationId(), original.payload(), ref, "pinned-graph", "固定依赖报表");
        var remapped = new io.saasforge.reporting.application.release.ReportPortableReferenceCodec(json).remap(candidate.payload(),
                selected.stream().collect(java.util.stream.Collectors.toMap(dependency ->
                        new io.saasforge.reporting.application.release.ReportPortableReferenceCodec.ReferenceKey(dependency.resourceType(),
                                dependency.installedVersionId()), ReportNativeApplicationService.NativeDependency::versionId)));
        var selections = new ReportDependencySelections(selected.stream().collect(java.util.stream.Collectors.toMap(dependency ->
                new ReportDependencySelections.Reference(io.saasforge.reporting.domain.plan.ReportDependencyType.valueOf(dependency.resourceType()),
                        dependency.versionId()), ReportNativeApplicationService.NativeDependency::selection)));
        assertThat(compiler.previewSelectedPublication(context(appId), remapped, selections).issues()).isEmpty();
        var before = nativeReports.inspect(context(appId), fixture.reportId());
        var first = transactions.execute(status -> nativeReports.finalizeInstallation(context(appId), ref, candidate.id(),
                selected, before, ReportPublicationDisposition.CURRENT, null, true));
        transactions.executeWithoutResult(status -> nativeReports.validatePublication(context(appId), first.version().id(), io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT));
        assertThat(nativePublications.findSelections(appId, first.version().id())).contains(selections);
        assertThat(nativePublications.findSelections(appId == 1 ? 2L : 1L, first.version().id())).isEmpty();
        assertThatThrownBy(() -> jdbc.update("update report_native_dependency_selection set selection='CURRENT' where app_id=? and report_version_id=?",
                appId, first.version().id())).hasMessageContaining("REPORT_NATIVE_PUBLICATION_IMMUTABLE");
        var disabled = reportAuthor.archive(context(appId),
                new io.saasforge.reporting.application.definition.ReportDefinitionApplicationService.ArchiveReportCommand(
                        fixture.reportId(), first.after().versionNo()));
        var enabled = reportAuthor.enable(context(appId),
                new io.saasforge.reporting.application.definition.ReportDefinitionApplicationService.EnableReportCommand(
                        fixture.reportId(), disabled.versionNo()));
        assertThat(enabled.enabled()).isTrue();

        var otherRef = new NativeInstallationReference(fixture.installationId(), 1, "a".repeat(64));
        var other = seal(appId, fixture.installationId(), original.payload(), otherRef, "pinned-graph-next", "下一版本");
        var second = transactions.execute(status -> nativeReports.finalizeInstallation(context(appId), otherRef, other.id(),
                selected, nativeReports.inspect(context(appId), fixture.reportId()), ReportPublicationDisposition.CURRENT, null, true));
        transactions.executeWithoutResult(status -> nativeReports.restore(context(appId), second.after(), first.after()));
        assertThat(nativeReports.inspect(context(appId), fixture.reportId()).currentPublishedVersionId()).isEqualTo(first.version().id());
        assertThat(nativeReports.describeVersion(context(appId), first.version().id()).status()).isEqualTo(ReportVersionStatus.PUBLISHED);
        transactions.executeWithoutResult(status -> nativeReports.validatePublication(context(appId), first.version().id(), io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT));

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> nativeReports.validatePublication(context(appId == 1 ? 2 : 1),
                first.version().id(), io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT))).hasMessageContaining("UNAVAILABLE");
        transactions.executeWithoutResult(status -> nativeBi.withdrawDataset(context(appId), datasetRef,
                pinnedDataset.versionId(), datasetHead, "安全撤销固定依赖"));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> nativeReports.validatePublication(context(appId),
                first.version().id(), io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT))).hasMessageContaining("dependency is unavailable");
    }

    private io.saasforge.reporting.domain.definition.ReportVersion seal(long appId, Long installationId,
            ReportDefinitionPayload original, NativeInstallationReference reference, String step, String title) {
        var payload = new ReportDefinitionPayload(original.schemaVersion(), title, original.parameters(), original.datasets(),
                original.workbook(), original.resultSlots(), original.presentation(), original.zoneId(), original.locale());
        var compilation = compiler.compileForInstallation(context(appId), payload, installationId);
        var existing = versions.findInstalled(appId, installationId,
                jdbc.queryForObject("select report_version_id from report_version_seal where app_id=? and installation_id=? order by report_version_id limit 1",
                        Long.class, appId, installationId)).orElseThrow();
        return reportReleases.seal(context(appId), reportReleases.installedParent(context(appId), installationId, existing.id()),
                payload, reference, step, new ReportMetadataReleaseService.CompilerContract(compilation.plan().compilerVersion(),
                        compilation.plan().schemaVersion()), compilation.dependencies(), access(context(appId).appId()).requireExecutionFence());
    }
}
