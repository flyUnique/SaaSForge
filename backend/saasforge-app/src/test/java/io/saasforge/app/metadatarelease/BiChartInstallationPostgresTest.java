package io.saasforge.app.metadatarelease;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.bi.application.chart.BiChartValidator;
import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.release.BiChartInstallationService;
import io.saasforge.bi.application.release.BiDimensionInstallationService;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.bi.application.release.BiPreparedDependency;
import io.saasforge.bi.application.release.BiPublicationDisposition;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartSort;
import io.saasforge.bi.domain.chart.BiChartSortTarget;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiNullOrder;
import io.saasforge.bi.domain.chart.BiSortDirection;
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

@org.springframework.context.annotation.Import(BiChartInstallationPostgresTest.RendererDeployment.class)
class BiChartInstallationPostgresTest extends MetadataApplicationPostgresFixture {
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class RendererDeployment {
        @org.springframework.context.annotation.Bean
        io.saasforge.bi.application.port.BiDashboardRendererDefinition amountRenderer() {
            return new io.saasforge.bi.application.port.BiDashboardRendererDefinition(
                    "AMOUNT_BOARD", "v1", java.util.Map.of("main", true), java.util.Map.of("theme", false));
        }
    }

    @Autowired BiChartRepository charts;
    @Autowired BiNativePublicationRepository publications;
    @Autowired BiSemanticValidator semanticValidator;
    @Autowired BiChartValidator chartValidator;
    @Autowired Clock clock;
    @Autowired io.saasforge.bi.application.chart.BiChartApplicationService chartAuthor;
    @Autowired io.saasforge.bi.application.dashboard.BiDashboardApplicationService dashboardAuthor;
    @Autowired io.saasforge.bi.application.port.BiDashboardRepository dashboards;
    @Autowired io.saasforge.bi.application.dashboard.BiDashboardValidator dashboardValidator;

    @ParameterizedTest
    @ValueSource(longs={1,2})
    void installsCompleteExactChartAndDashboardGraphsWithoutTouchingDraftAndPublishesAndWithdrawsRealVersions(long appId) {
        var fixture=install(appId,99_300_000L+appId*10_000,"chart_install_"+appId);
        var data= datasets.findInstalledDatasetContent(appId,fixture.installationId(),fixture.versionIds()[1]).orElseThrow();
        var metric= metrics.findInstalledMetricContent(appId,fixture.installationId(),fixture.versionIds()[2]).orElseThrow();
        var datasetSource=new BiPortableContent.Reference("BI_DATASET_VERSION",data.parent().code(),data.sourceRevision());
        var metricSource=new BiPortableContent.Reference("BI_METRIC_VERSION",data.parent().code()+"."+metric.parent().code(),metric.sourceRevision());
        var provider=reference(fixture,"bi_dataset_version_seal","dataset_version_id",fixture.versionIds()[1]);
        var metricProvider=reference(fixture,"bi_metric_version_seal","metric_version_id",fixture.versionIds()[2]);
        var dimensionRef=new NativeInstallationReference(fixture.installationId(),1,"8".repeat(64));
        var dimensionSource=new BiPortableContent.Reference("BI_DIMENSION",data.parent().code()+".GROUP",7);
        var dimensionContent=new BiPortableContent.Dimension(new BiPortableContent.Parent("GROUP","金额组","完整分类",true),7,
                datasetSource,"amount",DimensionValueType.DECIMAL,DimensionSemanticType.CATEGORY,List.of(),null,TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ,DimensionFilterOperator.BETWEEN),"无","#,##0.00","DESC");
        var dimensionService=new BiDimensionInstallationService(datasets,metrics,publications,semanticValidator,transactions,clock,IdWorker::getId);
        var dimension=dimensionService.prepareInstallation(context(appId),dimensionRef,dimensionContent,provider,fixture.versionIds()[1], access(context(appId).appId()).requireExecutionFence());
        var installation=new NativeInstallationReference(fixture.installationId(),1,"7".repeat(64));
        var content=new BiPortableContent.Chart(new BiPortableContent.Parent("AMOUNT_CHART","金额图表","完整安装图表",true),9,
                datasetSource,BiChartType.BAR,List.of(new BiPortableContent.DimensionBinding(dimensionSource,BiChartDimensionRole.CATEGORY,0,null)),
                List.of(new BiPortableContent.MetricBinding(metricSource,BiChartMetricRole.VALUE,0)),
                new BiChartSort(BiChartSortTarget.METRIC,0,BiSortDirection.DESC,BiNullOrder.LAST),20,BiChartStyle.defaults());
        var dependencyList=List.of(new BiPreparedDependency(datasetSource,provider,fixture.versionIds()[1]),
                new BiPreparedDependency(dimensionSource,dimensionRef,dimension.versionId()),
                new BiPreparedDependency(metricSource,metricProvider,fixture.versionIds()[2]));
        var service=new BiChartInstallationService(datasets,metrics,charts,publications,chartValidator,transactions,clock,IdWorker::getId);
        var prepared=service.prepareInstallation(context(appId),installation,content,dependencyList, access(context(appId).appId()).requireExecutionFence());
        assertThat(prepared.status()).isEqualTo(BiVersionStatus.SEALED);
        assertThat(prepared.sort()).isEqualTo(content.sort());
        assertThat(prepared.style()).isEqualTo(content.style());
        assertThat(service.prepareInstallation(context(appId),installation,content,dependencyList, access(context(appId).appId()).requireExecutionFence())).isEqualTo(prepared);
        assertThat(service.validateInstallation(context(appId),installation,prepared.versionId(),dependencyList).valid()).isTrue();
        assertThat(charts.findInstalledContent(appId,fixture.installationId(),prepared.versionId())).contains(content);
        assertThat(charts.pageVersions(appId,prepared.chartId(),0,20)).isEmpty();
        assertThat(charts.findDraftAggregate(appId,prepared.chartId())).isEmpty();
        assertThat(charts.find(appId,prepared.chartId()).orElseThrow().currentPublishedVersionId()).isNull();
        assertThatThrownBy(() -> service.prepareInstallation(context(appId == 1L ? 2L : 1L),installation,content,dependencyList, access(context(appId == 1L ? 2L : 1L).appId()).requireExecutionFence())).hasMessageContaining("DATASET_UNAVAILABLE");
        assertThatThrownBy(() -> service.validateInstallation(context(appId),installation,prepared.versionId(),dependencyList.subList(0,2)))
                .hasMessageContaining("DEPENDENCY_SET_MISMATCH");
        var dashboardSource=new BiPortableContent.Reference("BI_CHART",content.parent().code(),content.sourceRevision());
        var dashboardRef=new NativeInstallationReference(fixture.installationId(),1,"6".repeat(64));
        var renderer=io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec.custom("AMOUNT_BOARD",
                "{\"slots\":{\"main\":\"amount\"},\"options\":{\"theme\":\"standard\"}}");
        var dashboardContent=new BiPortableContent.Dashboard(new BiPortableContent.Parent("AMOUNT_DASHBOARD","金额看板","完整导航说明",true),11,true,12,
                "金额概览","子标题","完整说明","bi:dashboard:view",renderer,12,48,16,
                List.of(new BiPortableContent.Widget("amount",dashboardSource,0,0,12,4,6,2,"金额组件",true,120)),
                List.of(new BiPortableContent.Filter("amount_filter","金额筛选",DimensionValueType.DECIMAL,
                        DimensionFilterOperator.EQ,false,new BiPortableContent.Scalar(io.saasforge.bi.application.port.BiScalarType.DECIMAL,"12.50"))),
                List.of(new BiPortableContent.FilterBinding("amount_filter","amount",dashboardSource,dimensionSource,null)));
        var dashboardService=new io.saasforge.bi.application.release.BiDashboardInstallationService(dashboards,charts,metrics,service,
                publications,dashboardValidator,transactions,clock,IdWorker::getId);
        var dashboardProviders=List.of(new BiPreparedDependency(dashboardSource,installation,prepared.versionId()),
                new BiPreparedDependency(dimensionSource,dimensionRef,dimension.versionId()));
        var dashboardCandidate=dashboardService.prepareInstallation(context(appId),dashboardRef,dashboardContent,dashboardProviders, access(context(appId).appId()).requireExecutionFence());
        assertThat(dashboardCandidate.status()).isEqualTo(BiVersionStatus.SEALED);
        assertThat(dashboardCandidate.rendererSpec()).isEqualTo(renderer);
        assertThat(dashboards.findInstalledContent(appId,fixture.installationId(),dashboardCandidate.versionId())).contains(dashboardContent);
        assertThat(dashboardService.validateInstallation(context(appId),dashboardRef,dashboardCandidate.versionId(),dashboardProviders).valid()).isTrue();
        assertThat(dashboards.pageVersions(appId,dashboardCandidate.dashboardId(),0,20)).isEmpty();
        var authorDraft = transactions.execute(status -> dashboards.findDraftAggregate(appId,dashboardCandidate.dashboardId()));
        assertThat(authorDraft).isEmpty();
        assertThatThrownBy(() -> dashboardService.prepareInstallation(context(appId == 1L ? 2L : 1L),dashboardRef,dashboardContent,dashboardProviders, access(context(appId == 1L ? 2L : 1L).appId()).requireExecutionFence()))
                .hasMessageContaining("CHART_UNAVAILABLE");
        var receipt=apply(fixture,"chart-provider-"+appId);
        var nativeDataset=receipt.items().stream().filter(item -> item.plan().key().resourceType().equals("BI_DATASET_VERSION")).findFirst().orElseThrow().nativeVersion();
        var nativeMetric=receipt.items().stream().filter(item -> item.plan().key().resourceType().equals("BI_METRIC_VERSION")).findFirst().orElseThrow().nativeVersion();
        var dimHead=dimensionService.inspectHead(context(appId),dimension.dimensionId());
        var nativeDimension=transactions.execute(status -> dimensionService.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),dimensionRef,dimension.versionId(),
                new BiDimensionInstallationService.NativeDatasetSelection(nativeDataset.versionId(),BiDependencySelection.CURRENT),dimHead,BiPublicationDisposition.CURRENT,false, null));
        var nativeGraph=List.of(new io.saasforge.bi.application.release.BiNativeDependency(datasetSource,nativeDataset.versionId()),
                new io.saasforge.bi.application.release.BiNativeDependency(dimensionSource,nativeDimension.version().versionId()),
                new io.saasforge.bi.application.release.BiNativeDependency(metricSource,nativeMetric.versionId()));
        var before=service.inspectHead(context(appId),prepared.chartId());
        assertThat(service.canReuse(context(appId), installation, prepared.versionId(), nativeGraph)).isFalse();
        assertThat(service.inspectHead(context(appId), prepared.chartId())).isEqualTo(before);
        var pinned=transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),installation,prepared.versionId(),nativeGraph,
                before,BiPublicationDisposition.PINNED,false, null));
        assertThat(pinned.version().status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(pinned.version().audit().updatedBy()).isEqualTo(704L);
        assertThat(pinned.version().audit().publishedBy()).isEqualTo(704L);
        assertThat(pinned.after()).isEqualTo(before);
        var reused=transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),installation,prepared.versionId(),nativeGraph,
                before,BiPublicationDisposition.PINNED,false, pinned.version().versionId()));
        assertThat(reused.version().versionId()).isEqualTo(pinned.version().versionId());
        var anotherChartPin=transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),installation,prepared.versionId(),nativeGraph,
                before,BiPublicationDisposition.PINNED,false, null));
        assertThat(anotherChartPin.version().versionId()).isNotEqualTo(pinned.version().versionId());
        assertThat(anotherChartPin.after()).isEqualTo(before);
        var exactChartAgain=transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),installation,prepared.versionId(),nativeGraph,
                before,BiPublicationDisposition.PINNED,false,pinned.version().versionId()));
        assertThat(exactChartAgain.version()).isEqualTo(pinned.version());
        for (long invalid : List.of(0L, Long.MAX_VALUE, prepared.versionId())) {
            assertThatThrownBy(() -> transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),installation,
                    prepared.versionId(),nativeGraph,before,BiPublicationDisposition.PINNED,false,invalid)))
                    .hasMessageContaining("REUSE_VERSION_INVALID");
        }

        var current=transactions.execute(status -> service.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),installation,prepared.versionId(),nativeGraph,
                before,BiPublicationDisposition.CURRENT,false, null));
        assertThat(service.canReuse(context(appId), installation, prepared.versionId(), nativeGraph)).isTrue();
        chartAuthor.updateMetadata(context(appId), new io.saasforge.bi.application.chart.BiChartApplicationService.UpdateMetadataCommand(
                prepared.chartId(), "改动图表名", "改动图表说明", current.after().versionNo()));
        var chartPresentation = service.inspectHead(context(appId), prepared.chartId());
        var chartPresentationRestored = transactions.execute(status -> service.restoreInstallation(BiMaintenanceTestContexts.withActor(context(appId), 705L), chartPresentation, current.after()));
        assertThat(chartPresentationRestored.name()).isEqualTo(current.after().name());
        assertThat(charts.findPinnedAggregate(appId, current.version().versionId())).contains(current.version());
        assertThat(current.version().datasetVersionId()).isEqualTo(nativeDataset.versionId());
        assertThat(current.version().dimensionBindings().getFirst().dimensionVersionId()).isEqualTo(nativeDimension.version().versionId());
        assertThat(current.version().metricBindings().getFirst().metricVersionId()).isEqualTo(nativeMetric.versionId());
        assertThat(current.after().name()).isEqualTo(content.parent().name());
        var exactChart = service.exportExact(context(appId), content.parent().code(), pinned.version().revisionNo());
        assertThat(exactChart.sourceRevision()).isEqualTo(pinned.version().revisionNo());
        assertThat(exactChart.style()).isEqualTo(content.style());
        assertThatThrownBy(() -> service.exportExact(context(appId), content.parent().code(), prepared.revisionNo()))
                .hasMessageContaining("CHART_UNAVAILABLE");
        var dashboardBefore=dashboardService.inspectHead(context(appId),dashboardCandidate.dashboardId());
        var nativeDashboardProviders=List.of(new io.saasforge.bi.application.release.BiNativeDependency(dashboardSource,current.version().versionId()),
                new io.saasforge.bi.application.release.BiNativeDependency(dimensionSource,nativeDimension.version().versionId()));
        assertThat(dashboardService.canReuse(context(appId), dashboardRef, dashboardCandidate.versionId(), nativeDashboardProviders)).isFalse();
        assertThat(dashboardService.inspectHead(context(appId), dashboardCandidate.dashboardId())).isEqualTo(dashboardBefore);
        var pinnedDashboard = transactions.execute(status -> dashboardService.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),dashboardRef,dashboardCandidate.versionId(),
                nativeDashboardProviders,dashboardBefore,BiPublicationDisposition.PINNED,false, null));
        assertThat(pinnedDashboard.version().status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(pinnedDashboard.version().audit().updatedBy()).isEqualTo(704L);
        assertThat(pinnedDashboard.version().audit().publishedBy()).isEqualTo(704L);
        assertThat(pinnedDashboard.after()).isEqualTo(dashboardBefore);
        var reusedDashboard = transactions.execute(status -> dashboardService.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),dashboardRef,dashboardCandidate.versionId(),
                nativeDashboardProviders,dashboardBefore,BiPublicationDisposition.PINNED,false, pinnedDashboard.version().versionId()));
        assertThat(reusedDashboard.version().versionId()).isEqualTo(pinnedDashboard.version().versionId());
        assertThat(reusedDashboard.after()).isEqualTo(dashboardBefore);
        var anotherDashboardPin=transactions.execute(status -> dashboardService.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),dashboardRef,dashboardCandidate.versionId(),
                nativeDashboardProviders,dashboardBefore,BiPublicationDisposition.PINNED,false, null));
        assertThat(anotherDashboardPin.version().versionId()).isNotEqualTo(pinnedDashboard.version().versionId());
        assertThat(anotherDashboardPin.after()).isEqualTo(dashboardBefore);
        var exactDashboardAgain=transactions.execute(status -> dashboardService.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),dashboardRef,
                dashboardCandidate.versionId(),nativeDashboardProviders,dashboardBefore,BiPublicationDisposition.PINNED,false,
                pinnedDashboard.version().versionId()));
        assertThat(exactDashboardAgain.version()).isEqualTo(pinnedDashboard.version());
        for (long invalid : List.of(0L, Long.MAX_VALUE, dashboardCandidate.versionId())) {
            assertThatThrownBy(() -> transactions.execute(status -> dashboardService.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),dashboardRef,
                    dashboardCandidate.versionId(),nativeDashboardProviders,dashboardBefore,BiPublicationDisposition.PINNED,false,invalid)))
                    .hasMessageContaining("REUSE_VERSION_INVALID");
        }

        var nativeDashboard=transactions.execute(status -> dashboardService.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),dashboardRef,dashboardCandidate.versionId(),
                nativeDashboardProviders,dashboardBefore,BiPublicationDisposition.CURRENT,false, null));
        assertThat(dashboardService.canReuse(context(appId), dashboardRef, dashboardCandidate.versionId(), nativeDashboardProviders)).isTrue();
        dashboardAuthor.updateMetadata(context(appId), new io.saasforge.bi.application.dashboard.BiDashboardApplicationService.UpdateMetadataCommand(
                dashboardCandidate.dashboardId(), "改动看板名", "改动看板说明", nativeDashboard.after().versionNo()));
        var dashboardPresentation = dashboardService.inspectHead(context(appId), dashboardCandidate.dashboardId());
        var dashboardPresentationRestored = transactions.execute(status -> dashboardService.restoreInstallation(BiMaintenanceTestContexts.withActor(context(appId), 705L), dashboardPresentation, nativeDashboard.after()));
        assertThat(dashboardPresentationRestored.name()).isEqualTo(nativeDashboard.after().name());
        assertThat(dashboardPresentationRestored.isDefault()).isEqualTo(nativeDashboard.after().isDefault());
        assertThat(dashboardPresentationRestored.displayOrder()).isEqualTo(nativeDashboard.after().displayOrder());
        assertThat(dashboards.findPinnedAggregate(appId, nativeDashboard.version().versionId())).contains(nativeDashboard.version());
        var exactDashboard = dashboardService.exportExact(context(appId), dashboardContent.parent().code(), pinnedDashboard.version().revisionNo());
        assertThat(exactDashboard.sourceRevision()).isEqualTo(pinnedDashboard.version().revisionNo());
        assertThat(exactDashboard.rendererSpec()).isEqualTo(renderer);
        assertThatThrownBy(() -> dashboardService.exportExact(context(appId), dashboardContent.parent().code(), dashboardCandidate.revisionNo()))
                .hasMessageContaining("DASHBOARD_UNAVAILABLE");
        assertThat(nativeDashboard.after().isDefault()).isTrue();
        assertThat(nativeDashboard.after().displayOrder()).isEqualTo(12);
        assertThat(nativeDashboard.version().filterBindings().getFirst().dimensionVersionId()).isEqualTo(nativeDimension.version().versionId());
        assertThat(nativeDashboard.version().widgets().getFirst().chartVersionId()).isEqualTo(current.version().versionId());
        assertThat(dashboardService.validateNative(context(appId),nativeDashboard.version().versionId(),BiDependencySelection.CURRENT).valid()).isTrue();
        var exportedDashboard = dashboardService.exportExact(context(appId),new io.saasforge.metadata.installation.NativeMetadataSelection(
                new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,appId,null),dashboardContent.parent().code(),nativeDashboard.version().versionId()));
        assertThat(exportedDashboard.parent()).isEqualTo(dashboardContent.parent());
        assertThat(exportedDashboard.isDefault()).isTrue();
        assertThat(exportedDashboard.displayOrder()).isEqualTo(12);
        assertThat(exportedDashboard.rendererSpec()).isEqualTo(renderer);
        assertThat(exportedDashboard.filters()).isEqualTo(dashboardContent.filters());
        assertThat(exportedDashboard.widgets().getFirst().chart().revisionNo()).isEqualTo(current.version().revisionNo());
        assertThat(exportedDashboard.filterBindings().getFirst().dimension().revisionNo()).isEqualTo(nativeDimension.version().revisionNo());
        assertThatThrownBy(() -> dashboardService.exportExact(context(appId == 1L ? 2L : 1L),new io.saasforge.metadata.installation.NativeMetadataSelection(
                new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,appId,null),dashboardContent.parent().code(),nativeDashboard.version().versionId())))
                .hasMessageContaining("OWNER_MISMATCH");
        var conflictingContent = new BiPortableContent.Dashboard(new BiPortableContent.Parent("OTHER_DASHBOARD","第二默认看板",null,true),
                dashboardContent.sourceRevision(),true,0,dashboardContent.title(),dashboardContent.subtitle(),dashboardContent.description(),
                dashboardContent.viewPermissionCode(),renderer,dashboardContent.gridColumns(),dashboardContent.rowHeight(),dashboardContent.gridGap(),
                dashboardContent.widgets(),dashboardContent.filters(),dashboardContent.filterBindings());
        var conflictingRef = new NativeInstallationReference(fixture.installationId(),1,"5".repeat(64));
        var conflictingCandidate = dashboardService.prepareInstallation(context(appId),conflictingRef,conflictingContent,dashboardProviders, access(context(appId).appId()).requireExecutionFence());
        var conflictingBefore = dashboardService.inspectHead(context(appId),conflictingCandidate.dashboardId());
        assertThatThrownBy(() -> transactions.execute(status -> dashboardService.finalizeInstallation(BiMaintenanceTestContexts.withActor(context(appId), 704L),conflictingRef,conflictingCandidate.versionId(),
                nativeDashboardProviders,conflictingBefore,BiPublicationDisposition.CURRENT,false, null))).hasMessageContaining("DEFAULT_CONFLICT");
        assertThat(dashboardService.inspectHead(context(appId),conflictingCandidate.dashboardId())).isEqualTo(conflictingBefore);
        assertThat(dashboardService.inspectHead(context(appId),dashboardCandidate.dashboardId())).isEqualTo(dashboardPresentationRestored);
        var dashboardRestored=transactions.execute(status -> dashboardService.restoreInstallation(BiMaintenanceTestContexts.withActor(context(appId), 705L),dashboardPresentationRestored,dashboardBefore));
        assertThat(dashboardRestored.isDefault()).isFalse();
        assertThat(dashboards.findPinnedAggregate(appId, nativeDashboard.version().versionId()).orElseThrow().audit().updatedBy()).isEqualTo(705L);
        assertThat(dashboardRestored.displayOrder()).isEqualTo(dashboardBefore.displayOrder());
        transactions.executeWithoutResult(status -> dashboardService.withdrawInstallation(BiMaintenanceTestContexts.withActor(context(appId), 706L),dashboardRef,nativeDashboard.version().versionId(),dashboardRestored,"撤销看板发布"));
        transactions.executeWithoutResult(status -> dashboardService.withdrawInstallation(BiMaintenanceTestContexts.withActor(context(appId), 706L),dashboardRef,pinnedDashboard.version().versionId(),dashboardRestored,"撤销看板固定发布"));
        assertThat(dashboards.findPinnedAggregate(appId,nativeDashboard.version().versionId()).orElseThrow().status()).isEqualTo(BiVersionStatus.WITHDRAWN);
        assertThatThrownBy(() -> jdbc.update("update bi_dashboard_widget set title_override='修改' where app_id=? and dashboard_version_id=?",appId,dashboardCandidate.versionId()))
                .hasMessageContaining("BI_DASHBOARD_CHILDREN_IMMUTABLE");
        var restored=transactions.execute(status -> service.restoreInstallation(BiMaintenanceTestContexts.withActor(context(appId), 705L),chartPresentationRestored,before));
        transactions.executeWithoutResult(status -> service.withdrawInstallation(BiMaintenanceTestContexts.withActor(context(appId), 706L),installation,current.version().versionId(),restored,"撤销图表当前发布"));
        transactions.executeWithoutResult(status -> service.withdrawInstallation(BiMaintenanceTestContexts.withActor(context(appId), 706L),installation,pinned.version().versionId(),restored,"撤销图表固定发布"));
        assertThat(charts.findPinnedAggregate(appId,pinned.version().versionId()).orElseThrow().status()).isEqualTo(BiVersionStatus.WITHDRAWN);
        assertThat(charts.pageVersions(appId,prepared.chartId(),0,20)).hasSize(3);
        for (var version : List.of(charts.findPinnedAggregate(appId, current.version().versionId()).orElseThrow().audit(),
                dashboards.findPinnedAggregate(appId, nativeDashboard.version().versionId()).orElseThrow().audit())) {
            assertThat(version.updatedBy()).isEqualTo(706L);
            assertThat(version.publishedBy()).isEqualTo(704L);
        }
        assertThat(publications.find(appId, io.saasforge.bi.application.release.BiPublicationKind.CHART, current.version().versionId()).orElseThrow().publishedBy()).isEqualTo(704L);
        assertThat(publications.find(appId, io.saasforge.bi.application.release.BiPublicationKind.DASHBOARD, nativeDashboard.version().versionId()).orElseThrow().publishedBy()).isEqualTo(704L);
        assertThat(jdbc.queryForObject("select updated_by from bi_chart_version where app_id=? and id=?", Long.class, appId, current.version().versionId())).isEqualTo(706L);
        assertThat(jdbc.queryForObject("select updated_by from bi_dashboard_version where app_id=? and id=?", Long.class, appId, nativeDashboard.version().versionId())).isEqualTo(706L);
        assertThat(service.inspectHead(context(appId),prepared.chartId())).isEqualTo(restored);
        assertThatThrownBy(() -> jdbc.update("update bi_chart_dimension_binding set binding_role='SERIES' where app_id=? and chart_version_id=?",appId,prepared.versionId()))
                .hasMessageContaining("BI_CHART_CHILDREN_IMMUTABLE");
    }

    private NativeInstallationReference reference(Fixture fixture,String table,String column,Long versionId) {
        return jdbc.queryForObject("select plan_revision,material_digest from "+table+" where app_id=? and installation_id=? and "+column+"=?",
                (row,index) -> new NativeInstallationReference(fixture.installationId(),row.getLong("plan_revision"),row.getString("material_digest")),
                fixture.appId(),fixture.installationId(),versionId);
    }
}
