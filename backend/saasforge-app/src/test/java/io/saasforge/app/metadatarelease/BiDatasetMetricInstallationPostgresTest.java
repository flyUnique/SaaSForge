package io.saasforge.app.metadatarelease;

import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.bi.application.release.BiPublicationDisposition;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.metadata.installation.NativeInstallationReference;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiDatasetMetricInstallationPostgresTest extends MetadataApplicationPostgresFixture {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    @Autowired private io.saasforge.bi.application.dataset.BiDatasetApplicationService datasetApplication;
    @Autowired private io.saasforge.bi.application.semantic.BiSemanticApplicationService semanticApplication;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void restoresDatasetParentPresentationWithoutChangingCurrentVersionFacts(long appId) {
        var fixture = install(appId, 99_810_000L + appId * 10_000, "dataset_parent_restore_" + appId);
        var receipt = apply(fixture, "dataset-parent-" + appId);
        var nativeVersion = receipt.items().stream().filter(item -> item.plan().key().resourceType().equals("BI_DATASET_VERSION"))
                .findFirst().orElseThrow().nativeVersion();
        var before = nativeService.inspectDataset(context(appId), nativeVersion.resourceId());
        var immutable = datasets.findPinnedAggregate(appId, nativeVersion.versionId()).orElseThrow();
        datasetApplication.updateMetadata(context(appId), new io.saasforge.bi.application.dataset.BiDatasetApplicationService.UpdateMetadataCommand(
                before.resourceId(), "修改后的名称", "修改后的说明", before.versionNo()));
        var changed = nativeService.inspectDataset(context(appId), nativeVersion.resourceId());
        transactions.executeWithoutResult(status -> nativeService.restoreDataset(context(appId), changed, before));

        var after = nativeService.inspectDataset(context(appId), nativeVersion.resourceId());
        assertThat(after.name()).isEqualTo(before.name());
        assertThat(after.description()).isEqualTo(before.description());
        assertThat(after.currentPublishedVersionId()).isEqualTo(before.currentPublishedVersionId());
        assertThat(datasets.findPinnedAggregate(appId, nativeVersion.versionId())).contains(immutable);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void restoresMetricParentPresentationWithoutChangingCurrentVersionFacts(long appId) {
        var fixture = install(appId, 99_840_000L + appId * 10_000, "metric_parent_restore_" + appId);
        var receipt = apply(fixture, "metric-parent-" + appId);
        var nativeVersion = receipt.items().stream().filter(item -> item.plan().key().resourceType().equals("BI_METRIC_VERSION"))
                .findFirst().orElseThrow().nativeVersion();
        var before = nativeService.inspectMetric(context(appId), nativeVersion.resourceId());
        var immutable = metrics.findPinnedMetric(appId, nativeVersion.versionId()).orElseThrow();
        semanticApplication.updateMetricMetadata(context(appId), new io.saasforge.bi.application.semantic.BiSemanticApplicationService.UpdateMetadataCommand(
                before.resourceId(), "修改后的指标名", "修改后的说明", before.versionNo()));
        var changed = nativeService.inspectMetric(context(appId), nativeVersion.resourceId());
        transactions.executeWithoutResult(status -> nativeService.restoreMetric(context(appId), changed, before));

        var after = nativeService.inspectMetric(context(appId), nativeVersion.resourceId());
        assertThat(after.name()).isEqualTo(before.name());
        assertThat(after.description()).isEqualTo(before.description());
        assertThat(after.currentPublishedVersionId()).isEqualTo(before.currentPublishedVersionId());
        assertThat(metrics.findPinnedMetric(appId, nativeVersion.versionId())).contains(immutable);
    }
    @Autowired BiMetadataReleaseService releases;
    @Autowired BiNativeApplicationService nativeService;
    @Autowired java.util.List<io.saasforge.metadatarelease.port.MetadataApplicationContributor> contributors;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void finalNativeFenceRejectsReceiptRevisionThatDoesNotMatchTheActualOwnedVersion(long appId) {
        var fixture = install(appId, 99_600_000L + appId * 10_000, "dataset_metric_fence_" + appId);
        var receipt = apply(fixture, "native-fence-" + appId);
        var plans = receipt.items().stream().collect(java.util.stream.Collectors.toMap(item -> item.plan().source(), item -> item.plan()));
        var nativeVersions = new java.util.LinkedHashMap<io.saasforge.metadatarelease.core.model.ArtifactRef,
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion>();
        receipt.items().forEach(item -> nativeVersions.put(item.plan().source(), item.nativeVersion()));
        var heads = receipt.items().stream().collect(java.util.stream.Collectors.toMap(item -> item.plan().key(), item -> item.after()));
        for (var resourceIndex : java.util.List.of(1, 2, 3)) {
            var exact = receiptItem(receipt, java.util.List.of("EXCHANGE_QUERY_VERSION", "BI_DATASET_VERSION", "BI_METRIC_VERSION", "REPORT_VERSION").get(resourceIndex)).nativeVersion();
            var counter = (io.saasforge.metadata.installation.NativeMetadataRevision.Counter) exact.revision();
            var forged = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion(exact.source(), exact.key(),
                    exact.resourceId(), exact.versionId(), new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(counter.value() + 1),
                    exact.contentDigest(), exact.dependenciesDigest(), exact.bindingDigest());
            nativeVersions.put(exact.source(), forged);
            var view = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                    io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY, plans, java.util.Map.of(), nativeVersions, heads);
            var contributor = contributors.stream().filter(value -> value.resourceType().equals(exact.key().resourceType())).findFirst().orElseThrow();
            assertThat(transactions.execute(status -> contributor.validateFinalState(access(appId), view)).valid()).isFalse();
            nativeVersions.put(exact.source(), exact);
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void pinnedDisabledContentStillRequiresExecutableProvidersWhenPreservingAnEnabledMetricHead(long appId) {
        var fixture = install(appId, 99_870_000L + appId * 10_000, "pinned_metric_enabled_head_" + appId);
        var receipt = apply(fixture, "metric-enabled-head-" + appId);
        var nativeDataset = receipt.items().stream().filter(item -> item.plan().key().resourceType().equals("BI_DATASET_VERSION"))
                .findFirst().orElseThrow().nativeVersion();
        var source = releases.installedMetricContent(context(appId), fixture.installationId(), fixture.versionIds()[2]);
        var disabled = new BiPortableContent.Metric(new BiPortableContent.Parent(source.parent().code(), source.parent().name(),
                source.parent().description(), false), source.sourceRevision(), source.dataset(), source.sourceColumn(), source.aggregation(),
                source.resultType(), source.displayFormat(), source.currencyOrUnit(), source.emptyValuePolicy());
        var reference = new NativeInstallationReference(fixture.installationId(), 1, "c".repeat(64));
        var candidate = releases.sealMetric(context(appId), disabled, fixture.versionIds()[1], reference, TEST_EXECUTION_FENCE);
        var expected = nativeService.inspectMetric(context(appId), candidate.metricId());
        assertThat(expected.enabled()).isTrue();
        var datasetHead = nativeService.inspectDataset(context(appId), nativeDataset.resourceId());
        datasetApplication.disable(context(appId), nativeDataset.resourceId(), datasetHead.versionNo());
        var versionsBefore = metrics.pageMetricVersions(appId, candidate.metricId(), 0, 20);

        assertThatThrownBy(() -> transactions.execute(status -> nativeService.finalizeMetric(context(appId), reference,
                candidate.versionId(), nativeDataset.versionId(), BiDependencySelection.PINNED, expected,
                BiPublicationDisposition.PINNED, false, null))).hasMessageContaining("VALIDATION_FAILED");
        assertThat(nativeService.inspectMetric(context(appId), candidate.metricId())).isEqualTo(expected);
        assertThat(metrics.pageMetricVersions(appId, candidate.metricId(), 0, 20)).isEqualTo(versionsBefore);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void pinsExactDatasetAndMetricGraphsReusesAndWithdrawsWithRealOwnershipAndUnchangedHeads(long appId) {
        var fixture = install(appId, 99_500_000L + appId * 10_000, "dataset_metric_pin_" + appId);
        var receipt = apply(fixture, "dataset-metric-providers-" + appId);
        var queryVersionId = receiptItem(receipt, "EXCHANGE_QUERY_VERSION").nativeVersion().versionId();
        var originalDataset = releases.installedDatasetContent(context(appId), fixture.installationId(), fixture.versionIds()[1]);
        var content = new BiPortableContent.Dataset(originalDataset.parent(), originalDataset.sourceRevision(), originalDataset.query(),
                originalDataset.parameterSchema(), originalDataset.outputSchema(), originalDataset.parameterBindings(),
                originalDataset.dataScopeResourceCode(), originalDataset.dataScopeEnforcement(), originalDataset.securityContractDigest(),
                originalDataset.maxRows() - 1, originalDataset.timeoutSeconds(), originalDataset.cacheTtlSeconds());
        var datasetReference = new NativeInstallationReference(fixture.installationId(), 1, "e".repeat(64));
        var candidate = releases.sealDataset(context(appId), content, fixture.versionIds()[0], datasetReference, TEST_EXECUTION_FENCE);
        var before = nativeService.inspectDataset(context(appId), candidate.datasetId());
        var pinned = transactions.execute(status -> nativeService.finalizeDataset(context(appId), datasetReference, candidate.versionId(),
                queryVersionId, BiDependencySelection.PINNED, before, BiPublicationDisposition.PINNED, false, null));
        assertThat(pinned.version().status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(pinned.version().exchangeQueryVersionId()).isEqualTo(queryVersionId);
        assertThat(pinned.version().maxRows()).isEqualTo(content.maxRows());
        assertThat(pinned.before()).isEqualTo(before);
        assertThat(pinned.after()).isEqualTo(before);
        var reused = transactions.execute(status -> nativeService.finalizeDataset(context(appId), datasetReference, candidate.versionId(),
                queryVersionId, BiDependencySelection.PINNED, before, BiPublicationDisposition.PINNED, false, pinned.version().versionId()));
        assertThat(reused.version()).isEqualTo(pinned.version());
        var independentlyAllocated = transactions.execute(status -> nativeService.finalizeDataset(context(appId), datasetReference,
                candidate.versionId(), queryVersionId, BiDependencySelection.PINNED, before, BiPublicationDisposition.PINNED, false, null));
        assertThat(independentlyAllocated.version().versionId()).isNotEqualTo(pinned.version().versionId());
        assertThat(independentlyAllocated.after()).isEqualTo(before);
        var exactAgain = transactions.execute(status -> nativeService.finalizeDataset(context(appId), datasetReference,
                candidate.versionId(), queryVersionId, BiDependencySelection.PINNED, before, BiPublicationDisposition.PINNED,
                false, pinned.version().versionId()));
        assertThat(exactAgain.version()).isEqualTo(pinned.version());
        for (long invalid : java.util.List.of(0L, Long.MAX_VALUE, candidate.versionId())) {
            assertThatThrownBy(() -> transactions.execute(status -> nativeService.finalizeDataset(context(appId), datasetReference,
                    candidate.versionId(), queryVersionId, BiDependencySelection.PINNED, before, BiPublicationDisposition.PINNED,
                    false, invalid))).hasMessageContaining("REUSE_VERSION_INVALID");
        }

        assertThat(reused.after()).isEqualTo(before);

        var originalMetric = releases.installedMetricContent(context(appId), fixture.installationId(), fixture.versionIds()[2]);
        var metricContent = new BiPortableContent.Metric(originalMetric.parent(), originalMetric.sourceRevision(), originalMetric.dataset(),
                originalMetric.sourceColumn(), originalMetric.aggregation(), originalMetric.resultType(), originalMetric.displayFormat(),
                "USD", originalMetric.emptyValuePolicy());
        var metricReference = new NativeInstallationReference(fixture.installationId(), 1, "d".repeat(64));
        var metricCandidate = releases.sealMetric(context(appId), metricContent, candidate.versionId(), metricReference, TEST_EXECUTION_FENCE);
        var metricBefore = nativeService.inspectMetric(context(appId), metricCandidate.metricId());
        var metricPin = transactions.execute(status -> nativeService.finalizeMetric(context(appId), metricReference, metricCandidate.versionId(),
                pinned.version().versionId(), BiDependencySelection.PINNED, metricBefore, BiPublicationDisposition.PINNED, false, null));
        assertThat(metricPin.version().status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(metricPin.version().datasetVersionId()).isEqualTo(pinned.version().versionId());
        assertThat(metricPin.version().currencyOrUnit()).isEqualTo("USD");
        assertThat(metricPin.after()).isEqualTo(metricBefore);
        var anotherMetricPin = transactions.execute(status -> nativeService.finalizeMetric(context(appId), metricReference,
                metricCandidate.versionId(), pinned.version().versionId(), BiDependencySelection.PINNED, metricBefore,
                BiPublicationDisposition.PINNED, false, null));
        assertThat(anotherMetricPin.version().versionId()).isNotEqualTo(metricPin.version().versionId());
        var exactMetricAgain = transactions.execute(status -> nativeService.finalizeMetric(context(appId), metricReference,
                metricCandidate.versionId(), pinned.version().versionId(), BiDependencySelection.PINNED, metricBefore,
                BiPublicationDisposition.PINNED, false, metricPin.version().versionId()));
        assertThat(exactMetricAgain.version()).isEqualTo(metricPin.version());
        assertThat(exactMetricAgain.after()).isEqualTo(metricBefore);
        for (long invalid : java.util.List.of(0L, Long.MAX_VALUE, metricCandidate.versionId())) {
            assertThatThrownBy(() -> transactions.execute(status -> nativeService.finalizeMetric(context(appId), metricReference,
                    metricCandidate.versionId(), pinned.version().versionId(), BiDependencySelection.PINNED, metricBefore,
                    BiPublicationDisposition.PINNED, false, invalid))).hasMessageContaining("REUSE_VERSION_INVALID");
        }

        assertThatThrownBy(() -> transactions.execute(status -> nativeService.finalizeMetric(context(appId), metricReference,
                metricCandidate.versionId(), pinned.version().versionId(), BiDependencySelection.CURRENT, metricBefore,
                BiPublicationDisposition.CURRENT, true, null))).hasMessageContaining("BI_SEMANTIC_DATASET_CHANGED");
        assertThatThrownBy(() -> transactions.execute(status -> nativeService.finalizeDataset(context(appId),
                new NativeInstallationReference(fixture.installationId(), 1, "c".repeat(64)), candidate.versionId(),
                queryVersionId, BiDependencySelection.PINNED, before, BiPublicationDisposition.PINNED, false, null)))
                .hasMessageContaining("PREPARATION_CHANGED");

        transactions.executeWithoutResult(status -> nativeService.withdrawMetric(context(appId), metricReference,
                metricPin.version().versionId(), metricBefore, "撤销固定指标"));
        transactions.executeWithoutResult(status -> nativeService.withdrawDataset(context(appId), datasetReference,
                pinned.version().versionId(), before, "撤销固定数据集"));
        assertThat(metrics.findPinnedMetric(appId, metricPin.version().versionId()).orElseThrow().status()).isEqualTo(BiVersionStatus.WITHDRAWN);
        assertThat(datasets.findPinnedAggregate(appId, pinned.version().versionId()).orElseThrow().status()).isEqualTo(BiVersionStatus.WITHDRAWN);
        assertThat(nativeService.inspectDataset(context(appId), candidate.datasetId())).isEqualTo(before);
        assertThat(nativeService.inspectMetric(context(appId), metricCandidate.metricId())).isEqualTo(metricBefore);
        assertThatThrownBy(() -> jdbc.update("update bi_dataset_version set status='ARCHIVED' where app_id=? and id=?",
                appId, pinned.version().versionId())).hasMessageContaining("WITHDRAWN_VERSION_IMMUTABLE");
    }
}
