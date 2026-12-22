package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatachange.adapter.bi.BiDatasetMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.bi.BiMetricMetadataVersionProvider;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import io.saasforge.bi.application.release.BiNativePublication;
import io.saasforge.bi.application.release.BiPublicationKind;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual application commands, native action facts, repositories, DDL and readers in two Apps. */
class BiVersionMaintenanceAuditPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired private BiDatasetApplicationService datasetApplication;
    @Autowired private BiSemanticApplicationService semanticApplication;
    @Autowired private BiNativeApplicationService nativeService;
    @Autowired private BiNativePublicationRepository publications;

    @Test
    void allFiveMutableNativeVersionTablesDeclareIndependentMaintainerColumns() {
        assertAuditColumns();
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void authorValidationAndPublicationUseTheCurrentActorAndPreserveOriginalPublisher(long appId) {
        var fixture = install(appId, 99_920_000L + appId * 10_000, "bi_row_author_" + appId);
        var receipt = apply(fixture, "bi-row-author-" + appId);
        assertAuditColumns();
        var originalMetric = receiptItem(receipt, "BI_METRIC_VERSION").nativeVersion();
        var metricDraft = semanticApplication.createMetricDraft(actor(appId, 701L), originalMetric.resourceId());
        assertMaintainer("bi_metric_version", appId, metricDraft.versionId(), 701L);
        assertThat(semanticApplication.validateMetric(actor(appId, 703L), metricDraft.versionId(), metricDraft.versionNo()).valid()).isTrue();
        var validatedMetric = metrics.findPinnedMetric(appId, metricDraft.versionId()).orElseThrow();
        assertMaintainer("bi_metric_version", appId, metricDraft.versionId(), 703L);
        var metric = semanticApplication.publishMetric(actor(appId, 704L), validatedMetric.versionId(), validatedMetric.versionNo());
        assertMaintainer("bi_metric_version", appId, metric.versionId(), 704L);
        assertMaintainer("bi_metric_version", appId, originalMetric.versionId(), 704L);
        assertThat(metrics.findPinnedMetric(appId, originalMetric.versionId()).orElseThrow().audit().publishedBy()).isEqualTo(1L);
        assertThat(metric.audit().createdBy()).isEqualTo(701L);
        assertThat(metric.audit().publishedBy()).isEqualTo(704L);
        var metricIdentity = new MetadataIdentity(MetadataScope.APP, appId, null, "BI_METRIC", metric.metricId().toString());
        var metricReader = new BiMetricMetadataVersionProvider(metrics, new MetadataSnapshotCodec());
        assertThat(metricReader.get(actor(appId, 704L), metricIdentity, metric.versionId()).changedBy()).isEqualTo(704L);

        var originalDataset = receiptItem(receipt, "BI_DATASET_VERSION").nativeVersion();
        var datasetDraft = datasetApplication.createDraft(actor(appId, 701L), originalDataset.resourceId());
        assertMaintainer("bi_dataset_version", appId, datasetDraft.versionId(), 701L);
        assertThat(datasetApplication.validate(actor(appId, 703L), datasetDraft.versionId(), datasetDraft.versionNo()).valid()).isTrue();
        var validatedDataset = datasets.findPinnedAggregate(appId, datasetDraft.versionId()).orElseThrow();
        assertMaintainer("bi_dataset_version", appId, datasetDraft.versionId(), 703L);
        var dataset = datasetApplication.publish(actor(appId, 704L), validatedDataset.versionId(), validatedDataset.versionNo());
        assertMaintainer("bi_dataset_version", appId, dataset.versionId(), 704L);
        assertMaintainer("bi_dataset_version", appId, originalDataset.versionId(), 704L);
        assertThat(datasets.findPinnedAggregate(appId, originalDataset.versionId()).orElseThrow().audit().publishedBy()).isEqualTo(1L);
        assertThat(dataset.audit().createdBy()).isEqualTo(701L);
        assertThat(dataset.audit().publishedBy()).isEqualTo(704L);
        assertThat(dataset.contentDigest()).isEqualTo(datasetDraft.contentDigest());
        assertThat(datasets.findPinnedAggregate(appId == 1 ? 2L : 1L, dataset.versionId())).isEmpty();
        var datasetIdentity = new MetadataIdentity(MetadataScope.APP, appId, null, "BI_DATASET", dataset.datasetId().toString());
        var datasetReader = new BiDatasetMetadataVersionProvider(datasets, new MetadataSnapshotCodec());
        assertThat(datasetReader.get(actor(appId, 704L), datasetIdentity, dataset.versionId()).changedBy()).isEqualTo(704L);
        assertThatThrownBy(() -> datasetReader.get(actor(appId == 1 ? 2 : 1, 704L), datasetIdentity, dataset.versionId()))
                .isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void nativeRestoreAndWithdrawalKeepIndependentMaintainerAndImmutableActionFacts(long appId) {
        var fixture = install(appId, 99_950_000L + appId * 10_000, "bi_row_native_" + appId);
        var datasetBefore = nativeService.inspectDataset(context(appId), fixture.resourceIds()[1]);
        var metricBefore = nativeService.inspectMetric(context(appId), fixture.resourceIds()[2]);
        var receipt = apply(fixture, "bi-row-native-" + appId);
        assertAuditColumns();
        var datasetVersion = receiptItem(receipt, "BI_DATASET_VERSION").nativeVersion();
        var metricVersion = receiptItem(receipt, "BI_METRIC_VERSION").nativeVersion();
        var datasetFact = publications.find(appId, BiPublicationKind.DATASET, datasetVersion.versionId()).orElseThrow();
        var metricFact = publications.find(appId, BiPublicationKind.METRIC, metricVersion.versionId()).orElseThrow();
        assertMaintainer("bi_dataset_version", appId, datasetVersion.versionId(), 1L);
        assertMaintainer("bi_metric_version", appId, metricVersion.versionId(), 1L);

        var metricCurrent = nativeService.inspectMetric(context(appId), metricVersion.resourceId());
        transactions.executeWithoutResult(status -> nativeService.restoreMetric(actor(appId, 705L), metricCurrent, metricBefore));
        var datasetCurrent = nativeService.inspectDataset(context(appId), datasetVersion.resourceId());
        transactions.executeWithoutResult(status -> nativeService.restoreDataset(actor(appId, 705L), datasetCurrent, datasetBefore));
        assertMaintainer("bi_dataset_version", appId, datasetVersion.versionId(), 705L);
        assertMaintainer("bi_metric_version", appId, metricVersion.versionId(), 705L);
        var metricRestored = nativeService.inspectMetric(context(appId), metricVersion.resourceId());
        var datasetRestored = nativeService.inspectDataset(context(appId), datasetVersion.resourceId());
        transactions.executeWithoutResult(status -> nativeService.withdrawMetric(actor(appId, 706L), reference(metricFact),
                metricVersion.versionId(), metricRestored, "Actual maintainer withdrawal"));
        transactions.executeWithoutResult(status -> nativeService.withdrawDataset(actor(appId, 706L), reference(datasetFact),
                datasetVersion.versionId(), datasetRestored, "Actual maintainer withdrawal"));
        assertMaintainer("bi_dataset_version", appId, datasetVersion.versionId(), 706L);
        assertMaintainer("bi_metric_version", appId, metricVersion.versionId(), 706L);
        assertThat(publications.find(appId, BiPublicationKind.DATASET, datasetVersion.versionId())).contains(datasetFact);
        assertThat(publications.find(appId, BiPublicationKind.METRIC, metricVersion.versionId())).contains(metricFact);
        assertThat(jdbc.queryForList("select withdrawn_by from bi_native_publication_withdrawal where app_id=? and version_id in (?,?) order by version_id",
                Long.class, appId, datasetVersion.versionId(), metricVersion.versionId())).containsExactly(706L, 706L);
        assertThat(datasets.findPinnedAggregate(appId, datasetVersion.versionId()).orElseThrow().contentDigest()).isEqualTo(datasetVersion.contentDigest());
        var identity = new MetadataIdentity(MetadataScope.APP, appId, null, "BI_DATASET", datasetVersion.resourceId().toString());
        var reader = new BiDatasetMetadataVersionProvider(datasets, new MetadataSnapshotCodec());
        var history = reader.get(actor(appId, 706L), identity, datasetVersion.versionId());
        assertThat(history.changedBy()).isEqualTo(706L);
        assertThat(history.snapshot().canonicalJson()).contains("\"updatedBy\":\"706\"");
        assertThatThrownBy(() -> jdbc.update("update bi_native_publication set published_by=706 where app_id=? and version_id=?",
                appId, datasetVersion.versionId())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> jdbc.update("update bi_dataset_version set updated_by=0 where app_id=? and id=?",
                appId, datasetVersion.versionId())).isInstanceOf(RuntimeException.class);
    }

    private void assertAuditColumns() {
        for (String table : List.of("bi_dataset_version", "bi_dimension_version", "bi_metric_version", "bi_chart_version", "bi_dashboard_version")) {
            assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_schema='public' and table_name=?",
                    String.class, table)).as("%s independent row maintenance actor", table).contains("updated_by_type", "updated_by");
        }
    }

    private void assertMaintainer(String table, long appId, Long versionId, long expectedActor) {
        var row = jdbc.queryForMap("select updated_by_type, updated_by from " + table + " where app_id=? and id=?", appId, versionId);
        assertThat(row.get("updated_by_type")).isEqualTo("SYS_USER");
        assertThat(row.get("updated_by")).isEqualTo(expectedActor);
    }

    private SecurityContext actor(long appId, long actorId) {
        return BiMaintenanceTestContexts.withActor(context(appId), actorId);
    }

    private static NativeInstallationReference reference(BiNativePublication fact) {
        return new NativeInstallationReference(fact.installationId(), fact.planRevision(), fact.materialDigest());
    }
}
