package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.BiChartMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiDashboardMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiDatasetMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiDimensionMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiMetricMetadataContributor;
import io.saasforge.bi.application.chart.BiChartValidator;
import io.saasforge.bi.application.dashboard.BiDashboardValidator;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.release.BiChartInstallationService;
import io.saasforge.bi.application.release.BiDashboardInstallationService;
import io.saasforge.bi.application.release.BiDimensionInstallationService;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Actual native seals and adapter validation; coordinator admission/persistence is tested after registry wiring. */
class BiMetadataPreparationPostgresTest extends MetadataApplicationPostgresFixture {
    @org.springframework.beans.factory.annotation.Autowired io.saasforge.bi.application.port.BiDashboardRendererCatalogPort renderers;
    @Autowired BiChartRepository charts;
    @Autowired BiDashboardRepository dashboards;
    @Autowired BiNativePublicationRepository publications;
    @Autowired BiSemanticValidator semanticValidator;
    @Autowired BiChartValidator chartValidator;
    @Autowired BiDashboardValidator dashboardValidator;
    @Autowired Clock clock;
    private final PortableArtifactJson portable = new PortableArtifactJson();

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void threeCompleteAdaptersSealRealCandidatesAndRejectInvalidOwnedContent(long appId) {
        var fixture = install(appId, 99_910_000L + appId * 10_000, "bi_adapter_preparation_" + appId);
        var materialScope = new InstallationMaterialRepository.Scope(appId, 1L, fixture.installationId(), 1);
        var dataMaterial = installationMaterials.list(materialScope).stream()
                .filter(value -> value.artifact().ref().key().resourceType().equals("BI_DATASET_VERSION")).findFirst().orElseThrow();
        var metricMaterial = installationMaterials.list(materialScope).stream()
                .filter(value -> value.artifact().ref().key().resourceType().equals("BI_METRIC_VERSION")).findFirst().orElseThrow();
        var dataPreparation = installationMaterials.prepared(materialScope, dataMaterial.id()).orElseThrow();
        var metricPreparation = installationMaterials.prepared(materialScope, metricMaterial.id()).orElseThrow();
        var dataSource = reference(dataPreparation);
        var metricSource = reference(metricPreparation);
        var dimensionService = new BiDimensionInstallationService(datasets, metrics, publications, semanticValidator,
                transactions, clock, IdWorker::getId);
        var chartService = new BiChartInstallationService(datasets, metrics, charts, publications, chartValidator,
                transactions, clock, IdWorker::getId);
        var dashboardService = new BiDashboardInstallationService(dashboards, charts, metrics, chartService, publications,
                dashboardValidator, transactions, clock, IdWorker::getId);
        var dimensions = new BiDimensionMetadataContributor(dimensionService, mock(BiDatasetMetadataContributor.class), portable, new tools.jackson.databind.json.JsonMapper(), clock);
        var chartAdapter = new BiChartMetadataContributor(chartService, mock(BiDatasetMetadataContributor.class), dimensions,
                mock(BiMetricMetadataContributor.class), portable, new tools.jackson.databind.json.JsonMapper(), clock);
        var dashboardAdapter = new BiDashboardMetadataContributor(dashboardService, chartAdapter, dimensions, renderers, portable, new tools.jackson.databind.json.JsonMapper(), clock);
        var scope = new InstallScope(access(appId), fixture.installationId(), 1);

        var dimensionContent = new BiPortableContent.Dimension(new BiPortableContent.Parent("GROUP", "金额分组", "完整语义", true), 7,
                dataSource, "amount", DimensionValueType.DECIMAL, DimensionSemanticType.CATEGORY, List.of(), null,
                TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.BETWEEN), "未提供", "#,##0.00", "DESC");
        var dimensionInput = input(fixture, "BI_DIMENSION", dataSource.resourceCode() + ".GROUP", 7, dimensionContent, List.of(dataPreparation));
        var dimension = dimensions.prepare(scope, dimensionInput);
        assertThat(dimension.state(clock.instant())).isEqualTo(PreparationState.READY);
        assertThat(dimensions.verify(scope, dimension).valid()).isTrue();
        var retried = dimensions.prepare(scope, new InstallInput(dimension.material(), Optional.of(dimension)));
        assertThat(retried.candidate()).isEqualTo(dimension.candidate());
        assertThat(retried.evidence()).hasSize(2);
        var dimensionSource = reference(dimension);

        var chartContent = new BiPortableContent.Chart(new BiPortableContent.Parent("TOTAL_CHART", "总金额", "完整图表", true), 9,
                dataSource, BiChartType.KPI, List.of(),
                List.of(new BiPortableContent.MetricBinding(metricSource, io.saasforge.bi.domain.chart.BiChartMetricRole.VALUE, 0)),
                null, null, BiChartStyle.defaults());
        var chartInput = input(fixture, "BI_CHART", "TOTAL_CHART", 9, chartContent, List.of(dataPreparation, metricPreparation));
        var chart = chartAdapter.prepare(scope, chartInput);
        assertThat(chart.validation().issues()).isEmpty();
        assertThat(chart.state(clock.instant())).isEqualTo(PreparationState.READY);
        assertThat(chartAdapter.verify(scope, chart).valid()).isTrue();
        var chartSource = reference(chart);

        var dashboardContent = new BiPortableContent.Dashboard(new BiPortableContent.Parent("TOTAL_BOARD", "总额看板", "完整导航", true), 11,
                false, 12, "总额", null, "看板说明", "bi:dashboard:view", BiDashboardRendererSpec.grid(), 12, 48, 16,
                List.of(new BiPortableContent.Widget("total", chartSource, 0, 0, 12, 4, 6, 2, "总金额", true, 120)), List.of(), List.of());
        var dashboardInput = input(fixture, "BI_DASHBOARD", "TOTAL_BOARD", 11, dashboardContent, List.of(chart));
        var dashboard = dashboardAdapter.prepare(scope, dashboardInput);
        assertThat(dashboard.validation().issues()).isEmpty();
        assertThat(dashboard.state(clock.instant())).isEqualTo(PreparationState.READY);
        assertThat(dashboardAdapter.verify(scope, dashboard).valid()).isTrue();
        assertThat(charts.find(appId, chart.candidate().resourceId()).orElseThrow().currentPublishedVersionId()).isNull();
        assertThat(dashboards.find(appId, dashboard.candidate().resourceId()).orElseThrow().currentPublishedVersionId()).isNull();
        assertThat(metrics.findDimension(appId, dimension.candidate().resourceId()).orElseThrow().currentPublishedVersionId()).isNull();
        assertThat(dimensionSource.resourceCode()).isEqualTo(dataSource.resourceCode() + ".GROUP");
        assertThat(metrics.findPreparedDimensionVersion(appId, dimension.candidate().resourceId(),
                new io.saasforge.metadata.installation.NativeInstallationReference(fixture.installationId(), 1, dimension.material().materialDigest())))
                .isPresent();
        assertThat(charts.findPreparedVersion(appId, chart.candidate().resourceId(),
                new io.saasforge.metadata.installation.NativeInstallationReference(fixture.installationId(), 1, chart.material().materialDigest())))
                .isPresent();
        assertThat(dashboards.findPreparedVersion(appId, dashboard.candidate().resourceId(),
                new io.saasforge.metadata.installation.NativeInstallationReference(fixture.installationId(), 1, dashboard.material().materialDigest())))
                .isPresent();

        var invalidContent = new BiPortableContent.Dimension(new BiPortableContent.Parent("INVALID", "无效列", null, true), 12,
                dataSource, "missing_column", DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(), null,
                TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ), null, null, null);
        var invalid = dimensions.prepare(scope, input(fixture, "BI_DIMENSION", dataSource.resourceCode() + ".INVALID", 12,
                invalidContent, List.of(dataPreparation)));
        assertThat(invalid.state(clock.instant())).isEqualTo(PreparationState.BLOCKED);
        assertThat(invalid.candidate()).isNull();
        assertThat(invalid.validation().issues()).anyMatch(issue -> issue.code().contains("BI_SEMANTIC_SOURCE_MISSING"));
        assertThat(metrics.findDimensionByCode(appId, dataPreparation.candidate().resourceId(), "INVALID")).isEmpty();

        // Isolated application adapter contracts; these source types are not admitted to the frozen four-type coordinator fixture.
        var receipt = apply(fixture, "activate-bi-adapter-providers-" + appId);
        var plans = new java.util.LinkedHashMap<ArtifactRef, io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan>();
        var nativeVersions = new java.util.LinkedHashMap<ArtifactRef, io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion>();
        var heads = new java.util.LinkedHashMap<io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey,
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead>();
        receipt.items().forEach(item -> {
            var original = item.plan();
            plans.put(original.source(), new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan(
                    original.preparation(), original.dependencies(), item.after(), io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.REUSE,
                    item.nativeVersion().contentDigest(), original.dependenciesDigest(), original.bindingDigest(), original.currentHeadDependencies(),
                    item.nativeVersion(), List.of()));
            nativeVersions.put(original.source(), item.nativeVersion());
            heads.put(original.key(), item.after());
        });
        var applications = List.<io.saasforge.metadatarelease.port.MetadataApplicationContributor>of(
                new io.saasforge.app.metadatarelease.adapter.BiDimensionApplicationContributor(dimensionService, datasets, metrics),
                new io.saasforge.app.metadatarelease.adapter.BiChartApplicationContributor(chartService, datasets, metrics, charts),
                new io.saasforge.app.metadatarelease.adapter.BiDashboardApplicationContributor(dashboardService, datasets, metrics, charts, dashboards));
        var preparations = List.of(dimension, chart, dashboard);
        var applied = new java.util.ArrayList<io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem>();
        for (int index = 0; index < applications.size(); index++) {
            var contributor = applications.get(index);
            var preparation = preparations.get(index);
            var plan = contributor.preview(access(appId), fixture.installationId(), preparation, plans);
            assertThat(plan.action()).isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.PUBLISH);
            var item = transactions.execute(status -> contributor.apply(access(appId), fixture.installationId(), plan,
                    contributor.lockHead(access(appId), plan), nativeVersions));
            applied.add(item);
            plans.put(plan.source(), plan);
            nativeVersions.put(plan.source(), item.nativeVersion());
            heads.put(plan.key(), item.after());
            var valid = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                    io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY, plans, Map.of(), nativeVersions, heads);
            assertThat(contributor.validateFinalState(access(appId), valid).valid()).isTrue();
            var value = item.nativeVersion();
            var forged = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion(value.source(), value.key(),
                    value.resourceId(), value.versionId(), new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(
                            ((io.saasforge.metadata.installation.NativeMetadataRevision.Counter) value.revision()).value() + 1),
                    value.contentDigest(), value.dependenciesDigest(), value.bindingDigest());
            nativeVersions.put(plan.source(), forged);
            assertThat(contributor.validateFinalState(access(appId), new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                    io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY, plans, Map.of(), nativeVersions, heads)).valid()).isFalse();
            nativeVersions.put(plan.source(), value);
            var reused = contributor.preview(access(appId), fixture.installationId(), preparation, plans);
            assertThat(reused.action()).isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.REUSE);
            assertThat(reused.reusedVersion()).isEqualTo(value);
            assertThat(contributor.inspectHead(access(appId), reused)).isEqualTo(item.after());
            plans.put(plan.source(), reused);
        }
        for (int index = applied.size() - 1; index >= 0; index--) {
            var contributor = applications.get(index);
            var item = applied.get(index);
            var restore = contributor.previewRevert(access(appId), item, item.after(), Map.of(), java.util.Map.of());
            var reverted = transactions.execute(status -> contributor.revert(access(appId), fixture.installationId(), restore,
                    contributor.lockRevertHead(access(appId), restore), nativeVersions));
            assertThat(((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead) reverted.after()).stateDigest())
                    .isEqualTo(((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead) item.before()).stateDigest());
            assertThat(jdbc.queryForObject("select count(*) from bi_native_publication_withdrawal where app_id=? and version_id=?",
                    Long.class, appId, item.nativeVersion().versionId())).isOne();
        }

    }

    private InstallInput input(Fixture fixture, String type, String code, int revision, Object content, List<PreparedArtifact> providers) {
        var caller = access(fixture.appId());
        var key = new ArtifactKey(type, "APP", caller.appCode(), null, code);
        var sources = providers.stream().map(value -> value.reference().source()).sorted(ArtifactRef.IDENTITY_COMPARATOR).toList();
        String body = portable.canonicalJson(content);
        String ordinal = Integer.toString(revision);
        String digest = portable.artifactDigest(key, "reporting", ordinal, 1, body, sources, List.of(), List.of(), List.of());
        var artifact = new PortableArtifact(new ArtifactRef(key, "reporting", ordinal, digest), 1, body, sources, List.of(), List.of(), List.of());
        var dependencies = providers.stream().collect(java.util.stream.Collectors.toMap(value -> value.reference().source(), PreparedArtifact::reference));
        var material = InstallationMaterial.create(IdWorker.getId(), fixture.appId(), 1L, fixture.installationId(), 1, artifact,
                new NativeMetadataOwner(MetadataScope.APP, fixture.appId(), null), dependencies, Map.of(), Map.of(), caller.actor(), caller.actor(), clock.instant());
        return new InstallInput(material, Optional.empty());
    }

    private static BiPortableContent.Reference reference(PreparedArtifact prepared) {
        var source = prepared.reference().source();
        return new BiPortableContent.Reference(source.key().resourceType(), source.key().resourceCode(), Integer.parseInt(source.version()));
    }
}
