package io.saasforge.app.metadatarelease;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiDimensionInstallationService;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.metadata.installation.NativeInstallationReference;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiDimensionInstallationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired private BiDatasetRepository datasets;
    @Autowired private BiSemanticRepository semantics;
    @Autowired private BiSemanticValidator validator;
    @Autowired private Clock clock;
    @Autowired private io.saasforge.bi.application.semantic.BiSemanticApplicationService authorService;
    @Autowired private io.saasforge.bi.application.port.BiNativePublicationRepository publications;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void freezesCompleteOwnedContentWithRealSealsAndRejectsMutationAndCrossAppReads(long appId) {
        var fixture = install(appId, 99_100_000L + appId * 10_000, "dimension_install_" + appId);
        var provider = jdbc.queryForObject("select plan_revision, material_digest from bi_dataset_version_seal"
                        + " where app_id=? and installation_id=? and dataset_version_id=?",
                (row, index) -> new NativeInstallationReference(fixture.installationId(), row.getLong("plan_revision"),
                        row.getString("material_digest")), appId, fixture.installationId(), fixture.versionIds()[1]);
        var datasetContent = datasets.findInstalledDatasetContent(appId, fixture.installationId(), fixture.versionIds()[1]).orElseThrow();
        var content = new BiPortableContent.Dimension(new BiPortableContent.Parent("AMOUNT", "金额分组", "完整维度安装", true), 7,
                new BiPortableContent.Reference("BI_DATASET_VERSION", datasetContent.parent().code(), datasetContent.sourceRevision()),
                "amount", DimensionValueType.DECIMAL, DimensionSemanticType.CATEGORY, List.of(), null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.BETWEEN), "未提供", "#,##0.00", "DESC");
        var installation = new NativeInstallationReference(fixture.installationId(), 1, "9".repeat(64));
        var service = new BiDimensionInstallationService(datasets, semantics, publications, validator, transactions, clock, IdWorker::getId);
        var first = service.prepareInstallation(context(appId), installation, content, provider, fixture.versionIds()[1], access(context(appId).appId()).requireExecutionFence());
        var second = service.prepareInstallation(context(appId), installation, content, provider, fixture.versionIds()[1], access(context(appId).appId()).requireExecutionFence());
        assertThat(second).isEqualTo(first);
        assertThat(first.status()).isEqualTo(BiVersionStatus.SEALED);
        assertThat(service.validateInstallation(context(appId), installation, first.versionId(), provider).valid()).isTrue();
        assertThat(semantics.findInstalledDimensionContent(appId, fixture.installationId(), first.versionId())).contains(content);
        assertThat(semantics.findInstalledDimension(3L, fixture.installationId(), first.versionId())).isEmpty();
        assertThat(semantics.pageDimensionVersions(appId, first.dimensionId(), 0, 20)).isEmpty();
        assertThat(semantics.findDimensionDraftAggregate(appId, first.dimensionId())).isEmpty();
        assertThat(semantics.findDimension(appId, first.dimensionId()).orElseThrow().currentPublishedVersionId()).isNull();
        assertThat(datasets.find(appId, first.datasetId()).orElseThrow().currentPublishedVersionId()).isNull();
        var receipt = apply(fixture, "enable-dimension-provider-" + appId);
        var nativeDataset = receipt.items().stream().filter(item -> item.plan().key().resourceType().equals("BI_DATASET_VERSION"))
                .findFirst().orElseThrow().nativeVersion();
        var before = service.inspectHead(context(appId), first.dimensionId());
        var selection = new BiDimensionInstallationService.NativeDatasetSelection(nativeDataset.versionId(),
                io.saasforge.bi.application.common.BiDependencySelection.PINNED);
        var pinned = transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L), installation, first.versionId(),
                selection, before, io.saasforge.bi.application.release.BiPublicationDisposition.PINNED, false, null));
        assertThat(pinned.version().status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(pinned.version().audit().updatedBy()).isEqualTo(704L);
        assertThat(pinned.version().audit().publishedBy()).isEqualTo(704L);
        assertThat(pinned.before()).isEqualTo(before);
        assertThat(pinned.after()).isEqualTo(before);
        assertThat(semantics.findPinnedDimension(appId, pinned.version().versionId())).contains(pinned.version());
        var reused = transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L), installation, first.versionId(),
                selection, before, io.saasforge.bi.application.release.BiPublicationDisposition.PINNED, false, pinned.version().versionId()));
        assertThat(reused.version().versionId()).isEqualTo(pinned.version().versionId());
        var anotherPin = transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L), installation, first.versionId(),
                selection, before, io.saasforge.bi.application.release.BiPublicationDisposition.PINNED, false, null));
        assertThat(anotherPin.version().versionId()).isNotEqualTo(pinned.version().versionId());
        assertThat(anotherPin.after()).isEqualTo(before);
        var exactAgain = transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L), installation, first.versionId(),
                selection, before, io.saasforge.bi.application.release.BiPublicationDisposition.PINNED, false,
                pinned.version().versionId()));
        assertThat(exactAgain.version()).isEqualTo(pinned.version());
        for (long invalid : java.util.List.of(0L, Long.MAX_VALUE, first.versionId())) {
            assertThatThrownBy(() -> transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L), installation,
                    first.versionId(), selection, before, io.saasforge.bi.application.release.BiPublicationDisposition.PINNED,
                    false, invalid))).hasMessageContaining("REUSE_VERSION_INVALID");
        }

        var currentSelection = new BiDimensionInstallationService.NativeDatasetSelection(nativeDataset.versionId(),
                io.saasforge.bi.application.common.BiDependencySelection.CURRENT);
        assertThat(service.canReuse(context(appId), installation, first.versionId(), currentSelection)).isFalse();
        assertThat(service.inspectHead(context(appId), first.dimensionId())).isEqualTo(before);
        var published = transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L), installation, first.versionId(),
                currentSelection, before, io.saasforge.bi.application.release.BiPublicationDisposition.CURRENT, false, null));
        assertThat(published.version().status()).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThat(published.after().currentPublishedVersionId()).isEqualTo(published.version().versionId());
        assertThat(published.after().name()).isEqualTo(content.parent().name());
        assertThat(published.after().description()).isEqualTo(content.parent().description());
        assertThat(semantics.pageDimensionVersions(appId, first.dimensionId(), 0, 20)).hasSize(3);
        assertThat(service.canReuse(context(appId), installation, first.versionId(), currentSelection)).isTrue();
        authorService.updateDimensionMetadata(context(appId), new io.saasforge.bi.application.semantic.BiSemanticApplicationService.UpdateMetadataCommand(
                first.dimensionId(), "改动维度名称", "改动说明", published.after().versionNo()));
        var changedPresentation = service.inspectHead(context(appId), first.dimensionId());
        var presentationRestored = transactions.execute(status -> service.restoreInstallation(BiMaintenanceTestContexts.withActor(context(appId), 705L), changedPresentation, published.after()));
        assertThat(presentationRestored.name()).isEqualTo(published.after().name());
        assertThat(semantics.findPinnedDimension(appId, published.version().versionId())).contains(published.version());

        var qualifiedCode = content.dataset().resourceCode() + "." + content.parent().code();
        var exportedPinned = service.exportExact(context(appId), qualifiedCode, pinned.version().revisionNo());
        assertThat(exportedPinned.sourceRevision()).isEqualTo(pinned.version().revisionNo());
        assertThat(exportedPinned.allowedFilterOperators()).isEqualTo(content.allowedFilterOperators());
        assertThat(exportedPinned.defaultSort()).isEqualTo("DESC");
        assertThatThrownBy(() -> service.exportExact(context(appId), qualifiedCode, first.revisionNo()))
                .hasMessageContaining("DIMENSION_UNAVAILABLE");
        assertThatThrownBy(() -> service.exportExact(context(appId == 1L ? 2L : 1L), qualifiedCode, pinned.version().revisionNo()))
                .hasMessageContaining("DATASET_UNAVAILABLE");
        var restored = transactions.execute(status -> service.restoreInstallation(BiMaintenanceTestContexts.withActor(context(appId), 705L), presentationRestored, before));
        assertThat(restored.currentPublishedVersionId()).isNull();
        assertThat(semantics.findPinnedDimension(appId, published.version().versionId()).orElseThrow().audit().updatedBy()).isEqualTo(705L);
        assertThat(restored.name()).isEqualTo(before.name());
        assertThat(restored.enabled()).isEqualTo(before.enabled());
        transactions.executeWithoutResult(status -> service.withdrawInstallation(BiMaintenanceTestContexts.withActor(context(appId), 706L), installation,
                published.version().versionId(), restored, "撤销本次当前发布"));
        transactions.executeWithoutResult(status -> service.withdrawInstallation(BiMaintenanceTestContexts.withActor(context(appId), 706L), installation,
                pinned.version().versionId(), restored, "撤销本次固定版本发布"));
        assertThat(semantics.findPinnedDimension(appId,pinned.version().versionId()).orElseThrow().status()).isEqualTo(BiVersionStatus.WITHDRAWN);
        assertThat(semantics.findPinnedDimension(appId,published.version().versionId()).orElseThrow().status()).isEqualTo(BiVersionStatus.WITHDRAWN);
        assertThat(service.inspectHead(context(appId),first.dimensionId())).isEqualTo(restored);
        assertThat(semantics.pageDimensionVersions(appId,first.dimensionId(),0,20)).hasSize(3);
        var withdrawn = semantics.findPinnedDimension(appId, published.version().versionId()).orElseThrow();
        assertThat(withdrawn.audit().updatedBy()).isEqualTo(706L);
        assertThat(withdrawn.audit().publishedBy()).isEqualTo(704L);
        assertThat(publications.find(appId, io.saasforge.bi.application.release.BiPublicationKind.DIMENSION, withdrawn.versionId()).orElseThrow().publishedBy()).isEqualTo(704L);
        assertThat(jdbc.queryForObject("select updated_by from bi_dimension_version where app_id=? and id=?", Long.class, appId, withdrawn.versionId())).isEqualTo(706L);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> service.withdrawInstallation(context(appId == 1L ? 2L : 1L), installation,
                pinned.version().versionId(), restored, "非法跨 App 操作"))).hasMessageContaining("DIMENSION_UNAVAILABLE");
        assertThatThrownBy(() -> jdbc.update("update bi_dimension_version set status='ARCHIVED' where app_id=? and id=?",appId,pinned.version().versionId()))
                .hasMessageContaining("BI_WITHDRAWN_VERSION_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("delete from bi_native_publication_withdrawal where app_id=? and version_id=?",appId,pinned.version().versionId()))
                .hasMessageContaining("BI version seal facts are immutable");

        assertThatThrownBy(() -> jdbc.update("update bi_dimension_version set source_column='changed' where app_id=? and id=?", appId, first.versionId()))
                .hasMessageContaining("SEALED BI versions are immutable");
        assertThatThrownBy(() -> jdbc.update("update bi_dimension_version_seal set portable_content='{}'::jsonb where app_id=? and dimension_version_id=?", appId, first.versionId()))
                .hasMessageContaining("BI version seal facts are immutable");
    }
}
