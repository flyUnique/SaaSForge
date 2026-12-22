package io.saasforge.bi.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.bi.application.chart.BiChartDependencies;
import io.saasforge.bi.application.chart.BiChartValidator;
import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.common.BiPublicationDependencySelection;
import io.saasforge.bi.application.common.BiDependencyAdmission;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataSelection;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;

import static io.saasforge.bi.application.release.BiInstallationSupport.failure;
import static io.saasforge.bi.application.release.BiInstallationSupport.require;
import static io.saasforge.bi.application.release.BiInstallationSupport.requireValid;

/** Complete Chart content, with exact Dataset/Dimension/Metric candidate ownership. */
public class BiChartInstallationService {
    private final BiDatasetRepository datasets;
    private final BiSemanticRepository semantics;
    private final BiChartRepository charts;
    private final BiNativePublicationRepository publications;
    private final BiChartValidator validator;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final LongSupplier ids;
    private final BiInstallationDependencies dependencies;

    public BiChartInstallationService(BiDatasetRepository datasets,BiSemanticRepository semantics,BiChartRepository charts,
            BiNativePublicationRepository publications,BiChartValidator validator,TransactionOperations transactions,Clock clock,LongSupplier ids) {
        this.datasets=Objects.requireNonNull(datasets);
        this.semantics=Objects.requireNonNull(semantics);
        this.charts=Objects.requireNonNull(charts);
        this.publications=Objects.requireNonNull(publications);
        this.validator=Objects.requireNonNull(validator);
        this.transactions=Objects.requireNonNull(transactions);
        this.clock=Objects.requireNonNull(clock);
        this.ids=Objects.requireNonNull(ids);
        this.dependencies=new BiInstallationDependencies(datasets,semantics);
    }

    public BiPortableContent.Chart exportExact(SecurityContext context, String resourceCode, int revisionNo) {
        require(context, BiPermissionCodes.CHART_READ);
        var parent = charts.findByCode(context.appId(), resourceCode)
                .orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        var version = charts.findVersionByRevision(context.appId(), parent.id(), revisionNo)
                .orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        return exportExact(context, new NativeMetadataSelection(new NativeMetadataOwner(MetadataScope.APP, context.appId(), null),
                resourceCode, version.versionId()));
    }

    public BiPortableContent.Chart exportExact(SecurityContext context,NativeMetadataSelection selection) {
        require(context,BiPermissionCodes.CHART_READ);
        if (!new NativeMetadataOwner(MetadataScope.APP,context.appId(),null).equals(selection.owner())) throw failure("OWNER_MISMATCH");
        var version=charts.findPinnedAggregate(context.appId(),selection.versionId())
                .filter(value -> executable(value.status()) && value.contentDigest().equals(value.recalculateContentDigest()))
                .orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        var parent=charts.find(context.appId(),version.chartId()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        if (!parent.code().equals(selection.resourceCode())) throw failure("IDENTITY_MISMATCH");
        var dataset=datasets.findPinnedAggregate(context.appId(),version.datasetVersionId())
                .filter(value -> executable(value.status()) && value.contentDigest().equals(value.recalculateContentDigest()))
                .orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var datasetParent=datasets.find(context.appId(),dataset.datasetId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var dimensionBindings=version.dimensionBindings().stream().map(binding -> {
            var dim=semantics.findPinnedDimension(context.appId(),binding.dimensionVersionId())
                    .filter(value -> executable(value.status()) && value.datasetVersionId().equals(dataset.versionId())
                            && value.contentDigest().equals(value.recalculateContentDigest()))
                    .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            var stable=semantics.findDimension(context.appId(),dim.dimensionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            return new BiPortableContent.DimensionBinding(new BiPortableContent.Reference("BI_DIMENSION",datasetParent.code()+"."+stable.code(),dim.revisionNo()),
                    binding.role(),binding.orderNo(),binding.timeGranularity());
        }).toList();
        var metricBindings=version.metricBindings().stream().map(binding -> {
            var metric=semantics.findPinnedMetric(context.appId(),binding.metricVersionId())
                    .filter(value -> executable(value.status()) && value.datasetVersionId().equals(dataset.versionId())
                            && value.contentDigest().equals(value.recalculateContentDigest()))
                    .orElseThrow(() -> failure("METRIC_UNAVAILABLE"));
            var stable=semantics.findMetric(context.appId(),metric.metricId()).orElseThrow(() -> failure("METRIC_UNAVAILABLE"));
            return new BiPortableContent.MetricBinding(new BiPortableContent.Reference("BI_METRIC_VERSION",datasetParent.code()+"."+stable.code(),metric.revisionNo()),
                    binding.role(),binding.orderNo());
        }).toList();
        return new BiPortableContent.Chart(new BiPortableContent.Parent(parent.code(),parent.name(),parent.description(),parent.enabled()),version.revisionNo(),
                new BiPortableContent.Reference("BI_DATASET_VERSION",datasetParent.code(),dataset.revisionNo()),version.chartType(),dimensionBindings,metricBindings,
                version.sort(),version.topN(),version.style());
    }

    public BiChartVersion prepareInstallation(SecurityContext context,NativeInstallationReference installation,
            BiPortableContent.Chart content,List<BiPreparedDependency> providers, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        authorize(context);
        var graph=dependencies.chart(context,installation,content,providers);
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            lockDependencies(context,graph.graph());
            var lockedGraph=dependencies.chart(context,installation,content,providers);
            var now=clock.instant();
            var parent=charts.findByCode(context.appId(),content.parent().code()).orElseGet(() -> {
                var created=BiChart.create(ids.getAsLong(),context.appId(),content.parent().code(),content.parent().name(),content.parent().description(),context.actor().actorId(),now);
                charts.insert(created);
                return created;
            });
            var locked=charts.lock(context.appId(),parent.id()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
            var previous=charts.findPreparedVersion(context.appId(),parent.id(),installation);
            var draft=draft(context,content,locked,lockedGraph,previous.map(BiChartVersion::versionId).orElseGet(ids::getAsLong),
                    previous.map(BiChartVersion::revisionNo).orElseGet(() -> charts.nextRevisionNo(context.appId(),parent.id())),now);
            if (previous.isPresent()) {
                if (charts.findInstalledContent(context.appId(),installation.installationId(),previous.get().versionId()).filter(content::equals).isEmpty()
                        || !previous.get().contentDigest().equals(draft.contentDigest()) || !previous.get().contentDigest().equals(previous.get().recalculateContentDigest()))
                    throw failure("RETRY_SUBJECT_CHANGED");
                return previous.get();
            }
            var validation=validator.validate(locked,draft,lockedGraph.graph(),BiDependencySelection.INSTALLATION);
            requireValid(validation);
            var sealedAt=clock.instant();
            var sealed=draft.seal(validation,context.actor().actorId(),sealedAt);
            charts.insertSealedAggregate(sealed,content,installation,context.actor().actorId(),sealedAt);
            return sealed;
        }));
    }

    public BiChartVersion describePrepared(SecurityContext context, NativeInstallationReference installation, Long versionId) {
        authorize(context);
        var version = charts.findInstalledAggregate(context.appId(), installation.installationId(), versionId)
                .orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        charts.findPreparedVersion(context.appId(), version.chartId(), installation)
                .filter(value -> value.equals(version) && value.status() == BiVersionStatus.SEALED
                        && value.contentDigest().equals(value.recalculateContentDigest()))
                .orElseThrow(() -> failure("PREPARATION_CHANGED"));
        return version;
    }

    public BiValidationResult validateInstallation(SecurityContext context,NativeInstallationReference installation,
            Long versionId,List<BiPreparedDependency> providers) {
        authorize(context);
        var version=charts.findInstalledAggregate(context.appId(),installation.installationId(),versionId).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        charts.findPreparedVersion(context.appId(),version.chartId(),installation).filter(value -> value.versionId().equals(versionId))
                .orElseThrow(() -> failure("PREPARATION_CHANGED"));
        var content=charts.findInstalledContent(context.appId(),installation.installationId(),versionId).orElseThrow(() -> failure("CHART_CONTENT_UNAVAILABLE"));
        var graph=dependencies.chart(context,installation,content,providers);
        var parent=charts.find(context.appId(),version.chartId()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        return validator.validate(parent,version,graph.graph(),BiDependencySelection.INSTALLATION);
    }

    public BiNativeApplicationService.Head inspectHead(SecurityContext context,Long chartId) {
        authorize(context);
        return head(charts.find(context.appId(),chartId).orElseThrow(() -> failure("CHART_UNAVAILABLE")));
    }

    @Transactional(readOnly = true)
    public boolean canReuse(SecurityContext context, NativeInstallationReference installation, Long candidateVersionId,
            List<BiNativeDependency> providers) {
        authorize(context);
        var candidate = describePrepared(context, installation, candidateVersionId);
        var content = charts.findInstalledContent(context.appId(), installation.installationId(), candidateVersionId)
                .orElseThrow(() -> failure("CHART_CONTENT_UNAVAILABLE"));
        var parent = charts.find(context.appId(), candidate.chartId()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        var graph = dependencies.nativeChart(context, content, providers);
        var comparison = draft(context, content, parent, graph, candidateVersionId, candidate.revisionNo(), clock.instant());
        requireValid(validator.validate(parent, comparison, graph.graph(),
                new BiPublicationDependencySelection(BiDependencySelection.CURRENT, content.parent().enabled())));
        return parent.currentPublishedVersionId() != null && parent.enabled() == content.parent().enabled()
                && parent.name().equals(content.parent().name()) && Objects.equals(parent.description(), content.parent().description())
                && charts.findPinnedAggregate(context.appId(), parent.currentPublishedVersionId())
                    .filter(value -> value.status() == BiVersionStatus.PUBLISHED && value.contentDigest().equals(comparison.contentDigest())
                            && value.contentDigest().equals(value.recalculateContentDigest())).isPresent();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AppliedChart finalizeInstallation(SecurityContext context,NativeInstallationReference installation,Long candidateVersionId,
            List<BiNativeDependency> nativeProviders,BiNativeApplicationService.Head expected,BiPublicationDisposition disposition,boolean replace,Long reuseVersionId) {
        authorize(context);
        BiInstallationSupport.requireTransaction();
        Objects.requireNonNull(disposition, "disposition");
        var candidate=charts.findInstalledAggregate(context.appId(),installation.installationId(),candidateVersionId).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        charts.findPreparedVersion(context.appId(),candidate.chartId(),installation).filter(value -> value.versionId().equals(candidateVersionId))
                .orElseThrow(() -> failure("PREPARATION_CHANGED"));
        var content=charts.findInstalledContent(context.appId(),installation.installationId(),candidateVersionId).orElseThrow(() -> failure("CHART_CONTENT_UNAVAILABLE"));
        var graph=dependencies.nativeChart(context,content,nativeProviders);
        lockDependencies(context,graph.graph());
        var parent=charts.lock(context.appId(),candidate.chartId()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        var before=head(parent);
        if (!before.equals(expected)) throw failure("HEAD_CHANGED");
        if (!content.parent().code().equals(parent.code())) throw failure("IDENTITY_MISMATCH");
        var selection = BiInstallationSupport.publicationSelection(
                disposition == BiPublicationDisposition.CURRENT ? BiDependencySelection.CURRENT : BiDependencySelection.PINNED,
                disposition, content.parent().enabled(), before.enabled());
        var now=clock.instant();
        var comparison=draft(context,content,parent,graph,candidateVersionId,candidate.revisionNo(),now);
        requireValid(validator.validate(parent,comparison,graph.graph(),selection));
        if (reuseVersionId != null) {
            var reusable = BiInstallationSupport.requireNamedVersion(reuseVersionId,
                    () -> charts.findPinnedAggregate(context.appId(), reuseVersionId), value ->
                            value.appId().equals(context.appId()) && value.chartId().equals(parent.id())
                            && value.versionId().equals(reuseVersionId)
                            && BiInstallationSupport.publishedContentMatches(value.status(), value.contentDigest(),
                                    value.recalculateContentDigest(), comparison.contentDigest())
                            && (disposition == BiPublicationDisposition.PINNED
                                    || value.status() == BiVersionStatus.PUBLISHED
                                    && value.versionId().equals(parent.currentPublishedVersionId()) && parent.enabled() == content.parent().enabled() && parent.name().equals(content.parent().name()) && Objects.equals(parent.description(), content.parent().description())));
            return new AppliedChart(reusable, before, before);
        }
        if (disposition==BiPublicationDisposition.CURRENT && parent.currentPublishedVersionId()!=null && !replace) throw failure("REPLACEMENT_REQUIRED");
        var draft=draft(context,content,parent,graph,ids.getAsLong(),charts.nextRevisionNo(context.appId(),parent.id()),now);
        var validation=validator.validate(parent,draft,graph.graph(),selection);
        requireValid(validation);
        var publishedAt=clock.instant();
        var published=draft.withValidation(validation, context.actor().actorId(), publishedAt).publish(context.actor().actorId(),publishedAt);
        var actual=disposition==BiPublicationDisposition.PINNED?published.archive(context.actor().actorId(), publishedAt):published;
        boolean saved=disposition==BiPublicationDisposition.PINNED?charts.insertPinned(actual,parent.versionNo())
                :charts.publishNative(actual,parent.withInstalledState(content.parent().name(),content.parent().description(),actual.versionId(),
                        content.parent().enabled(),context.actor().actorId(),publishedAt),parent.currentPublishedVersionId(),parent.versionNo());
        if (!saved) throw failure("HEAD_CHANGED");
        publications.record(new BiNativePublication(context.appId(),installation.installationId(),installation.planRevision(),installation.materialDigest(),
                BiPublicationKind.CHART,parent.id(),actual.versionId(),candidateVersionId,actual.contentDigest(),disposition,context.actor().actorId(),publishedAt));
        return new AppliedChart(actual,before,inspectHead(context,parent.id()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BiNativeApplicationService.Head restoreInstallation(SecurityContext context,BiNativeApplicationService.Head expected,BiNativeApplicationService.Head previous) {
        authorize(context);
        BiInstallationSupport.requireTransaction();
        var parent=charts.find(context.appId(),expected.resourceId()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        var now=clock.instant();
        boolean sameVersion = Objects.equals(expected.currentPublishedVersionId(), previous.currentPublishedVersionId());
        var prior = previous.currentPublishedVersionId() == null ? null : charts.findPinnedAggregate(context.appId(), previous.currentPublishedVersionId())
                .orElseThrow(() -> failure("RESTORE_VERSION_MISSING"));
        if (prior != null && !sameVersion) prior = prior.restorePublished(context.actor().actorId(), now);
        if (prior != null && sameVersion && prior.status() != BiVersionStatus.PUBLISHED) throw failure("RESTORE_VERSION_UNAVAILABLE");
        if (prior!=null) {
            var graph=nativeGraph(context,prior);
            lockDependencies(context,graph);
            requireValid(validator.validate(parent, prior, graph,
                    new BiPublicationDependencySelection(BiDependencySelection.CURRENT, previous.enabled())));
        }
        var locked=charts.lock(context.appId(),parent.id()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        if (!head(locked).equals(expected) || !previous.resourceId().equals(locked.id())) throw failure("HEAD_CHANGED");
        if (sameState(expected,previous)) return expected;
        var departing = locked.currentPublishedVersionId() == null ? null : charts.findPinnedAggregate(context.appId(), locked.currentPublishedVersionId())
                .orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        if (departing != null && !sameVersion) departing = departing.archive(context.actor().actorId(), now);
        var target=locked.withInstalledState(previous.name(),previous.description(),previous.currentPublishedVersionId(),previous.enabled(),context.actor().actorId(),now);
        if (!charts.restoreNative(target,departing,prior,locked.versionNo())) throw failure("HEAD_CHANGED");
        return inspectHead(context,parent.id());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void withdrawInstallation(SecurityContext context,NativeInstallationReference installation,Long versionId,
            BiNativeApplicationService.Head expected,String reason) {
        authorize(context);
        BiInstallationSupport.requireTransaction();
        var version=charts.findPinnedAggregate(context.appId(),versionId).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        var parent=charts.lock(context.appId(),version.chartId()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        if (!head(parent).equals(expected) || versionId.equals(parent.currentPublishedVersionId())) throw failure("HEAD_CHANGED");
        var publication=publications.find(context.appId(),BiPublicationKind.CHART,versionId)
                .filter(value -> value.belongsTo(installation) && value.resourceId().equals(parent.id()) && value.contentDigest().equals(version.contentDigest()))
                .orElseThrow(() -> failure("PUBLICATION_OWNERSHIP_MISSING"));
        var withdrawn=version.withdraw(context.actor().actorId(), clock.instant());
        publications.recordWithdrawal(new BiNativeWithdrawal(context.appId(),publication.kind(),versionId,context.actor().actorId(),withdrawn.audit().updatedAt(),reason));
        if (!charts.withdrawNative(withdrawn,version.versionNo())) throw failure("VERSION_CHANGED");
    }

    public BiValidationResult validateNative(SecurityContext context,Long versionId,BiDependencySelection selection) {
        authorize(context);
        if (selection==BiDependencySelection.INSTALLATION) throw failure("NATIVE_SELECTION_INVALID");
        var version=charts.findPinnedAggregate(context.appId(),versionId).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        var parent=charts.find(context.appId(),version.chartId()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        if (!selection.accepts(true,parent.currentPublishedVersionId(),versionId,version.status())) throw failure("CHART_UNAVAILABLE");
        return validator.validate(parent,version,nativeGraph(context,version),
                new BiPublicationDependencySelection(selection, parent.enabled()));
    }

    private BiChartDependencies nativeGraph(SecurityContext context,BiChartVersion version) {
        var dataset=datasets.findPinnedAggregate(context.appId(),version.datasetVersionId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var parent=datasets.find(context.appId(),dataset.datasetId()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var dims=version.dimensionBindings().stream().map(binding -> {
            var dim=semantics.findPinnedDimension(context.appId(),binding.dimensionVersionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            return new io.saasforge.bi.application.chart.BiChartDimensionDependency(
                    semantics.findDimension(context.appId(),dim.dimensionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE")),dim);
        }).distinct().toList();
        var metrics=version.metricBindings().stream().map(binding -> {
            var metric=semantics.findPinnedMetric(context.appId(),binding.metricVersionId()).orElseThrow(() -> failure("METRIC_UNAVAILABLE"));
            return new io.saasforge.bi.application.chart.BiChartMetricDependency(
                    semantics.findMetric(context.appId(),metric.metricId()).orElseThrow(() -> failure("METRIC_UNAVAILABLE")),metric);
        }).distinct().toList();
        return new BiChartDependencies(parent,dataset,dims,metrics);
    }

    private BiNativeApplicationService.Head head(BiChart parent) {
        return new BiNativeApplicationService.Head(parent.id(),parent.currentPublishedVersionId(),parent.versionNo(),parent.name(),parent.description(),
                charts.findDraftAggregate(parent.appId(),parent.id()).map(io.saasforge.bi.domain.version.BiContentDigest::sha256).orElse(null),parent.enabled());
    }

    private static boolean sameState(BiNativeApplicationService.Head a,BiNativeApplicationService.Head b) {
        return a.resourceId().equals(b.resourceId()) && Objects.equals(a.currentPublishedVersionId(),b.currentPublishedVersionId())
                && a.name().equals(b.name()) && Objects.equals(a.description(),b.description()) && a.enabled()==b.enabled()
                && Objects.equals(a.draftDigest(),b.draftDigest());
    }

    public record AppliedChart(BiChartVersion version,BiNativeApplicationService.Head before,BiNativeApplicationService.Head after) { }

    public io.saasforge.bi.application.dashboard.BiDashboardDependencies.BiDashboardChartDependency installationDependency(
            SecurityContext context,NativeInstallationReference installation,Long versionId) {
        require(context,BiPermissionCodes.CHART_READ);
        var version=charts.findInstalledAggregate(context.appId(),installation.installationId(),versionId)
                .orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        charts.findPreparedVersion(context.appId(),version.chartId(),installation).filter(value -> value.versionId().equals(versionId))
                .orElseThrow(() -> failure("PREPARATION_CHANGED"));
        var content=charts.findInstalledContent(context.appId(),installation.installationId(),versionId)
                .orElseThrow(() -> failure("CHART_CONTENT_UNAVAILABLE"));
        var graph=nativeGraph(context,version);
        var parent=charts.find(context.appId(),version.chartId()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        var dataset=datasets.findInstalledAggregate(context.appId(),installation.installationId(),version.datasetVersionId())
                .orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        var dataContent=datasets.findInstalledDatasetContent(context.appId(),installation.installationId(),dataset.versionId())
                .orElseThrow(() -> failure("DATASET_CONTENT_UNAVAILABLE"));
        if (!content.dataset().resourceCode().equals(graph.dataset().code()) || !dataContent.parent().code().equals(graph.dataset().code())
                || dataContent.sourceRevision()!=content.dataset().revisionNo() || !content.parent().code().equals(parent.code())
                || content.dimensionBindings().size()!=version.dimensionBindings().size() || content.metricBindings().size()!=version.metricBindings().size())
            throw failure("DEPENDENCY_IDENTITY_MISMATCH");
        for (var binding:content.dimensionBindings()) {
            var actual=version.dimensionBindings().get(binding.orderNo());
            var dimension=semantics.findInstalledDimension(context.appId(),installation.installationId(),actual.dimensionVersionId())
                    .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            var authored=semantics.findInstalledDimensionContent(context.appId(),installation.installationId(),dimension.versionId())
                    .orElseThrow(() -> failure("DIMENSION_CONTENT_UNAVAILABLE"));
            if (actual.role()!=binding.role() || actual.timeGranularity()!=binding.timeGranularity()
                    || !binding.dimension().resourceCode().equals(graph.dataset().code()+"."+authored.parent().code())
                    || authored.sourceRevision()!=binding.dimension().revisionNo() || !authored.dataset().equals(content.dataset()))
                throw failure("DIMENSION_IDENTITY_MISMATCH");
        }
        for (var binding:content.metricBindings()) {
            var actual=version.metricBindings().get(binding.orderNo());
            var metric=semantics.findInstalledMetric(context.appId(),installation.installationId(),actual.metricVersionId())
                    .orElseThrow(() -> failure("METRIC_UNAVAILABLE"));
            var authored=semantics.findInstalledMetricContent(context.appId(),installation.installationId(),metric.versionId())
                    .orElseThrow(() -> failure("METRIC_CONTENT_UNAVAILABLE"));
            if (actual.role()!=binding.role() || !binding.metric().resourceCode().equals(graph.dataset().code()+"."+authored.parent().code())
                    || authored.sourceRevision()!=binding.metric().revisionNo() || !authored.dataset().equals(content.dataset()))
                throw failure("METRIC_IDENTITY_MISMATCH");
        }
        requireValid(validator.validate(parent,version,graph,BiDependencySelection.INSTALLATION));
        return new io.saasforge.bi.application.dashboard.BiDashboardDependencies.BiDashboardChartDependency(parent,version,graph);
    }

    public io.saasforge.bi.application.dashboard.BiDashboardDependencies.BiDashboardChartDependency nativeDependency(
            SecurityContext context,Long versionId,BiDependencyAdmission selection) {
        require(context,BiPermissionCodes.CHART_READ);
        if (selection==BiDependencySelection.INSTALLATION) throw failure("NATIVE_SELECTION_INVALID");
        var version=charts.findPinnedAggregate(context.appId(),versionId).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        var parent=charts.find(context.appId(),version.chartId()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        if (!selection.accepts(parent.enabled(),parent.currentPublishedVersionId(),versionId,version.status())) throw failure("CHART_UNAVAILABLE");
        var graph=nativeGraph(context,version);
        requireValid(validator.validate(parent,version,graph,selection));
        return new io.saasforge.bi.application.dashboard.BiDashboardDependencies.BiDashboardChartDependency(parent,version,graph);
    }

    public io.saasforge.bi.application.dashboard.BiDashboardDependencies.BiDashboardChartDependency lockNativeDependency(
            SecurityContext context,Long versionId,BiDependencyAdmission selection) {
        require(context,BiPermissionCodes.CHART_READ);
        BiInstallationSupport.requireTransaction();
        var version=charts.findPinnedAggregate(context.appId(),versionId).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        lockDependencies(context,nativeGraph(context,version));
        charts.lock(context.appId(),version.chartId()).orElseThrow(() -> failure("CHART_UNAVAILABLE"));
        return nativeDependency(context,versionId,selection);
    }

    private void lockDependencies(SecurityContext context,BiChartDependencies graph) {
        datasets.lock(context.appId(),graph.dataset().id()).orElseThrow(() -> failure("DATASET_UNAVAILABLE"));
        graph.dimensions().stream().map(value -> value.stable().id()).distinct().sorted()
                .forEach(id -> semantics.lockDimension(context.appId(),id).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE")));
        graph.metrics().stream().map(value -> value.stable().id()).distinct().sorted()
                .forEach(id -> semantics.lockMetric(context.appId(),id).orElseThrow(() -> failure("METRIC_UNAVAILABLE")));
    }

    private BiChartVersion draft(SecurityContext context,BiPortableContent.Chart content,BiChart parent,BiInstallationDependencies.ChartGraph resolved,
            Long id,int revision,Instant now) {
        var graph=resolved.graph();
        var dimensions=content.dimensionBindings().stream().map(binding -> new BiChartDimensionBinding(
                Objects.requireNonNull(resolved.versions().get(binding.dimension()),"exact Dimension binding"),
                binding.role(),binding.orderNo(),binding.timeGranularity())).toList();
        var metrics=content.metricBindings().stream().map(binding -> new BiChartMetricBinding(
                Objects.requireNonNull(resolved.versions().get(binding.metric()),"exact Metric binding"),binding.role(),binding.orderNo())).toList();
        return BiChartVersion.draft(id,context.appId(),parent.id(),revision,graph.datasetVersion().versionId(),content.chartType(),dimensions,metrics,
                content.sort(),content.topN(),content.style(),context.actor().actorId(),now);
    }

    public void authorize(SecurityContext context) { require(context,BiPermissionCodes.CHART_WRITE,BiPermissionCodes.CHART_PUBLISH); }
    private static boolean executable(BiVersionStatus status) { return status==BiVersionStatus.PUBLISHED || status==BiVersionStatus.ARCHIVED; }
}
