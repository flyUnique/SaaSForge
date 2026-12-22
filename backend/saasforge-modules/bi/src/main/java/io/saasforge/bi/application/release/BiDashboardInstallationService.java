package io.saasforge.bi.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.common.BiPublicationDependencySelection;
import io.saasforge.bi.application.common.BiDependencyAdmission;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.dashboard.BiDashboardDependencies;
import io.saasforge.bi.application.dashboard.BiDashboardValidator;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;

import static io.saasforge.bi.application.release.BiInstallationSupport.failure;
import static io.saasforge.bi.application.release.BiInstallationSupport.require;
import static io.saasforge.bi.application.release.BiInstallationSupport.requireValid;

/** Dashboard owns layout, renderers, filters, bindings and parent navigation intent. */
public class BiDashboardInstallationService {
    private final BiDashboardRepository dashboards;
    private final BiChartRepository charts;
    private final BiSemanticRepository semantics;
    private final BiChartInstallationService chartService;
    private final BiNativePublicationRepository publications;
    private final BiDashboardValidator validator;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final LongSupplier ids;

    public BiDashboardInstallationService(BiDashboardRepository dashboards,BiChartRepository charts,BiSemanticRepository semantics,
            BiChartInstallationService chartService,BiNativePublicationRepository publications,BiDashboardValidator validator,
            TransactionOperations transactions,Clock clock,LongSupplier ids) {
        this.dashboards=Objects.requireNonNull(dashboards);
        this.charts=Objects.requireNonNull(charts);
        this.semantics=Objects.requireNonNull(semantics);
        this.chartService=Objects.requireNonNull(chartService);
        this.publications=Objects.requireNonNull(publications);
        this.validator=Objects.requireNonNull(validator);
        this.transactions=Objects.requireNonNull(transactions);
        this.clock=Objects.requireNonNull(clock);
        this.ids=Objects.requireNonNull(ids);
    }

    public BiPortableContent.Dashboard exportExact(SecurityContext context, String resourceCode, int revisionNo) {
        require(context, BiPermissionCodes.DASHBOARD_READ);
        var parent = dashboards.findByCode(context.appId(), resourceCode)
                .orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        var version = dashboards.findVersionByRevision(context.appId(), parent.id(), revisionNo)
                .orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        return exportExact(context, new NativeMetadataSelection(new NativeMetadataOwner(MetadataScope.APP, context.appId(), null),
                resourceCode, version.versionId()));
    }

    public BiPortableContent.Dashboard exportExact(SecurityContext context, NativeMetadataSelection selection) {
        require(context, BiPermissionCodes.DASHBOARD_READ);
        if (!new NativeMetadataOwner(MetadataScope.APP, context.appId(), null).equals(selection.owner())) {
            throw failure("OWNER_MISMATCH");
        }
        var version = dashboards.findPinnedAggregate(context.appId(), selection.versionId())
                .filter(value -> executable(value.status()) && value.contentDigest().equals(value.recalculateContentDigest()))
                .orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        var parent = dashboards.find(context.appId(), version.dashboardId())
                .orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        if (!parent.code().equals(selection.resourceCode())) throw failure("IDENTITY_MISMATCH");
        Map<Long, BiPortableContent.Reference> chartRefs = new LinkedHashMap<>();
        Map<Long, io.saasforge.bi.domain.chart.BiChartVersion> selectedCharts = new LinkedHashMap<>();
        var chartIds = new LinkedHashSet<Long>();
        version.widgets().forEach(widget -> chartIds.add(widget.chartVersionId()));
        version.filterBindings().forEach(binding -> chartIds.add(binding.chartVersionId()));
        for (var chartId : chartIds) {
            var chartVersion = charts.findPinnedAggregate(context.appId(), chartId)
                    .orElseThrow(() -> failure("CHART_UNAVAILABLE"));
            var chartParent = charts.find(context.appId(), chartVersion.chartId())
                    .orElseThrow(() -> failure("CHART_UNAVAILABLE"));
            var authored = chartService.exportExact(context, new NativeMetadataSelection(selection.owner(), chartParent.code(), chartId));
            chartRefs.put(chartId, new BiPortableContent.Reference("BI_CHART", authored.parent().code(), authored.sourceRevision()));
            selectedCharts.put(chartId, chartVersion);
        }
        var widgets = version.widgets().stream().map(widget -> new BiPortableContent.Widget(widget.widgetKey(),
                chartRefs.get(widget.chartVersionId()), widget.x(), widget.y(), widget.w(), widget.h(), widget.minW(), widget.minH(),
                widget.titleOverride(), widget.visible(), widget.refreshSeconds())).toList();
        var bindings = version.filterBindings().stream().map(binding -> {
            BiPortableContent.Reference dimensionRef = null;
            if (binding.dimensionVersionId() != null) {
                var chart = selectedCharts.get(binding.chartVersionId());
                if (chart.dimensionBindings().stream().noneMatch(value -> value.dimensionVersionId().equals(binding.dimensionVersionId()))) {
                    throw failure("DIMENSION_IDENTITY_MISMATCH");
                }
                var dimension = semantics.findPinnedDimension(context.appId(), binding.dimensionVersionId())
                        .filter(value -> executable(value.status()) && value.datasetVersionId().equals(chart.datasetVersionId())
                                && value.contentDigest().equals(value.recalculateContentDigest()))
                        .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
                var stable = semantics.findDimension(context.appId(), dimension.dimensionId())
                        .orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
                var chartContent = chartService.exportExact(context, new NativeMetadataSelection(selection.owner(),
                        chartRefs.get(binding.chartVersionId()).resourceCode(), binding.chartVersionId()));
                dimensionRef = new BiPortableContent.Reference("BI_DIMENSION",
                        chartContent.dataset().resourceCode() + "." + stable.code(), dimension.revisionNo());
            }
            return new BiPortableContent.FilterBinding(binding.filterKey(), binding.widgetKey(), chartRefs.get(binding.chartVersionId()),
                    dimensionRef, binding.queryParameterName());
        }).toList();
        return new BiPortableContent.Dashboard(new BiPortableContent.Parent(parent.code(), parent.name(), parent.description(), parent.enabled()),
                version.revisionNo(), parent.isDefault(), parent.displayOrder(), version.title(), version.subtitle(), version.description(),
                version.viewPermissionCode(), version.rendererSpec(), version.gridColumns(), version.rowHeight(), version.gridGap(), widgets,
                version.filters().stream().map(BiPortableContent.Filter::fromNative).toList(), bindings);
    }

    private static boolean executable(BiVersionStatus status) {
        return status == BiVersionStatus.PUBLISHED || status == BiVersionStatus.ARCHIVED;
    }

    public BiDashboardVersion prepareInstallation(SecurityContext context,NativeInstallationReference installation,
            BiPortableContent.Dashboard content,List<BiPreparedDependency> providers, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        authorize(context);
        var graph=preparedGraph(context,installation,content,providers);
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            graph.dependencies().charts().stream().map(value -> value.chart().id()).distinct().sorted()
                    .forEach(id -> charts.lock(context.appId(),id).orElseThrow(() -> failure("CHART_UNAVAILABLE")));
            var lockedGraph=preparedGraph(context,installation,content,providers);
            var now=clock.instant();
            var parent=dashboards.findByCode(context.appId(),content.parent().code()).orElseGet(() -> {
                var created=BiDashboard.create(ids.getAsLong(),context.appId(),content.parent().code(),content.parent().name(),content.parent().description(),context.actor().actorId(),now);
                dashboards.insert(created);
                return created;
            });
            var locked=dashboards.lock(context.appId(),parent.id()).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
            var previous=dashboards.findPreparedVersion(context.appId(),parent.id(),installation);
            var draft=draft(context,content,locked,lockedGraph.versions(),previous.map(BiDashboardVersion::versionId).orElseGet(ids::getAsLong),
                    previous.map(BiDashboardVersion::revisionNo).orElseGet(() -> dashboards.nextRevisionNo(context.appId(),parent.id())),now);
            if (previous.isPresent()) {
                if (dashboards.findInstalledContent(context.appId(),installation.installationId(),previous.get().versionId()).filter(content::equals).isEmpty()
                        || !previous.get().contentDigest().equals(draft.contentDigest()) || !previous.get().contentDigest().equals(previous.get().recalculateContentDigest()))
                    throw failure("RETRY_SUBJECT_CHANGED");
                return previous.get();
            }
            var validation=validator.validate(locked,draft,lockedGraph.dependencies(),BiDependencySelection.INSTALLATION);
            requireValid(validation);
            var sealedAt=clock.instant();
            var sealed=draft.seal(validation,context.actor().actorId(),sealedAt);
            dashboards.insertSealedAggregate(sealed,content,installation,context.actor().actorId(),sealedAt);
            return sealed;
        }));
    }

    public BiDashboardVersion describePrepared(SecurityContext context, NativeInstallationReference installation, Long versionId) {
        authorize(context);
        var version = dashboards.findInstalledAggregate(context.appId(), installation.installationId(), versionId)
                .orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        dashboards.findPreparedVersion(context.appId(), version.dashboardId(), installation)
                .filter(value -> value.equals(version) && value.status() == BiVersionStatus.SEALED
                        && value.contentDigest().equals(value.recalculateContentDigest()))
                .orElseThrow(() -> failure("PREPARATION_CHANGED"));
        return version;
    }

    public BiValidationResult validateInstallation(SecurityContext context,NativeInstallationReference installation,Long versionId,
            List<BiPreparedDependency> providers) {
        authorize(context);
        var version=dashboards.findInstalledAggregate(context.appId(),installation.installationId(),versionId).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        dashboards.findPreparedVersion(context.appId(),version.dashboardId(),installation).filter(value -> value.versionId().equals(versionId))
                .orElseThrow(() -> failure("PREPARATION_CHANGED"));
        var content=dashboards.findInstalledContent(context.appId(),installation.installationId(),versionId).orElseThrow(() -> failure("DASHBOARD_CONTENT_UNAVAILABLE"));
        var graph=preparedGraph(context,installation,content,providers);
        return validator.validate(dashboards.find(context.appId(),version.dashboardId()).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE")),
                version,graph.dependencies(),BiDependencySelection.INSTALLATION);
    }

    private Graph preparedGraph(SecurityContext context,NativeInstallationReference installation,BiPortableContent.Dashboard content,List<BiPreparedDependency> providers) {
        var exact=BiInstallationDependencies.exact(installation,providers);
        if (!required(content).equals(exact.keySet())) throw failure("DEPENDENCY_SET_MISMATCH");
        var chartRefs=chartReferences(content);
        var dependencies=chartRefs.stream().map(source -> {
            var selected=exact.get(source);
            var dependency=chartService.installationDependency(context,selected.preparation(),selected.versionId());
            var authored=charts.findInstalledContent(context.appId(),installation.installationId(),selected.versionId()).orElseThrow(() -> failure("CHART_CONTENT_UNAVAILABLE"));
            if (!dependency.chart().code().equals(source.resourceCode()) || authored.sourceRevision()!=source.revisionNo()) throw failure("CHART_IDENTITY_MISMATCH");
            return dependency;
        }).distinct().toList();
        for (var source:required(content)) {
            if (!source.resourceType().equals("BI_DIMENSION")) continue;
            var selected=exact.get(source);
            var dimension=semantics.findInstalledDimension(context.appId(),installation.installationId(),selected.versionId()).orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            semantics.findPreparedDimensionVersion(context.appId(),dimension.dimensionId(),selected.preparation())
                    .filter(value -> value.versionId().equals(dimension.versionId())).orElseThrow(() -> failure("DIMENSION_PREPARATION_MISMATCH"));
            var authored=semantics.findInstalledDimensionContent(context.appId(),installation.installationId(),dimension.versionId()).orElseThrow(() -> failure("DIMENSION_CONTENT_UNAVAILABLE"));
            if (authored.sourceRevision()!=source.revisionNo() || !source.resourceCode().equals(authored.dataset().resourceCode()+"."+authored.parent().code()))
                throw failure("DIMENSION_IDENTITY_MISMATCH");
        }
        return new Graph(new BiDashboardDependencies(dependencies,0),exact.entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey,entry -> entry.getValue().versionId())));
    }

    private static Set<BiPortableContent.Reference> required(BiPortableContent.Dashboard content) {
        var result=new LinkedHashSet<>(chartReferences(content));
        content.filterBindings().forEach(binding -> { if (binding.dimension()!=null) result.add(binding.dimension()); });
        return Set.copyOf(result);
    }

    private static List<BiPortableContent.Reference> chartReferences(BiPortableContent.Dashboard content) {
        var result=new LinkedHashSet<BiPortableContent.Reference>();
        content.widgets().forEach(widget -> result.add(widget.chart()));
        content.filterBindings().forEach(binding -> result.add(binding.chart()));
        return List.copyOf(result);
    }

    private BiDashboardVersion draft(SecurityContext context,BiPortableContent.Dashboard content,BiDashboard parent,
            Map<BiPortableContent.Reference,Long> versions,Long versionId,int revision,Instant now) {
        var widgets=content.widgets().stream().map(widget -> new BiDashboardWidget(widget.widgetKey(),
                Objects.requireNonNull(versions.get(widget.chart())),widget.x(),widget.y(),widget.w(),widget.h(),widget.minW(),widget.minH(),
                widget.titleOverride(),widget.visible(),widget.refreshSeconds())).toList();
        var bindings=content.filterBindings().stream().map(binding -> new BiDashboardFilterBinding(binding.filterKey(),binding.widgetKey(),
                Objects.requireNonNull(versions.get(binding.chart())),binding.dimension()==null?null:Objects.requireNonNull(versions.get(binding.dimension())),binding.queryParameterName())).toList();
        return BiDashboardVersion.draft(versionId,context.appId(),parent.id(),revision,content.title(),content.subtitle(),content.description(),content.viewPermissionCode(),
                content.rendererSpec(),new DashboardLayout(content.gridColumns(),content.rowHeight(),content.gridGap()),widgets,
                content.filters().stream().map(BiPortableContent.Filter::toNative).toList(),bindings,context.actor().actorId(),now);
    }

    public Head inspectHead(SecurityContext context,Long dashboardId) {
        authorize(context);
        return Objects.requireNonNull(transactions.execute(status -> head(dashboards.find(context.appId(),dashboardId)
                .orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE")))));
    }

    @Transactional(readOnly = true)
    public boolean canReuse(SecurityContext context, NativeInstallationReference installation, Long candidateVersionId,
            List<BiNativeDependency> providers) {
        authorize(context);
        var candidate = describePrepared(context, installation, candidateVersionId);
        var content = dashboards.findInstalledContent(context.appId(), installation.installationId(), candidateVersionId)
                .orElseThrow(() -> failure("DASHBOARD_CONTENT_UNAVAILABLE"));
        var parent = dashboards.find(context.appId(), candidate.dashboardId()).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        var selection = new BiPublicationDependencySelection(BiDependencySelection.CURRENT, content.parent().enabled());
        var graph = nativeGraph(context, content, providers, selection, false);
        var comparison = draft(context, content, parent, graph.versions(), candidateVersionId, candidate.revisionNo(), clock.instant());
        requireValid(validator.validate(parent, comparison, graph.dependencies(), selection));
        return parent.currentPublishedVersionId() != null && parent.enabled() == content.parent().enabled()
                && parent.name().equals(content.parent().name()) && Objects.equals(parent.description(), content.parent().description())
                && parent.isDefault() == content.isDefault() && parent.displayOrder() == content.displayOrder()
                && dashboards.findPinnedAggregate(context.appId(), parent.currentPublishedVersionId())
                    .filter(value -> value.status() == BiVersionStatus.PUBLISHED && value.contentDigest().equals(comparison.contentDigest())
                            && value.contentDigest().equals(value.recalculateContentDigest())).isPresent();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AppliedDashboard finalizeInstallation(SecurityContext context,NativeInstallationReference installation,Long candidateVersionId,
            List<BiNativeDependency> providers,Head expected,BiPublicationDisposition disposition,boolean replace,Long reuseVersionId) {
        authorize(context);
        BiInstallationSupport.requireTransaction();
        Objects.requireNonNull(disposition, "disposition");
        var candidate=dashboards.findInstalledAggregate(context.appId(),installation.installationId(),candidateVersionId)
                .orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        dashboards.findPreparedVersion(context.appId(),candidate.dashboardId(),installation).filter(value -> value.versionId().equals(candidateVersionId))
                .orElseThrow(() -> failure("PREPARATION_CHANGED"));
        var content=dashboards.findInstalledContent(context.appId(),installation.installationId(),candidateVersionId)
                .orElseThrow(() -> failure("DASHBOARD_CONTENT_UNAVAILABLE"));
        var selection = BiInstallationSupport.publicationSelection(
                disposition == BiPublicationDisposition.CURRENT ? BiDependencySelection.CURRENT : BiDependencySelection.PINNED,
                disposition, content.parent().enabled(), expected.enabled());
        var graph=nativeGraph(context,content,providers,selection,true);
        if (disposition==BiPublicationDisposition.CURRENT) dashboards.lockAppDefaults(context.appId());
        var parent=dashboards.lock(context.appId(),candidate.dashboardId()).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        var before=head(parent);
        if (!before.equals(expected)) throw failure("HEAD_CHANGED");
        if (!parent.code().equals(content.parent().code())) throw failure("IDENTITY_MISMATCH");
        var now=clock.instant();
        var comparison=draft(context,content,parent,graph.versions(),candidateVersionId,candidate.revisionNo(),now);
        requireValid(validator.validate(parent,comparison,graph.dependencies(),selection));
        if (reuseVersionId != null) {
            var reusable = BiInstallationSupport.requireNamedVersion(reuseVersionId,
                    () -> dashboards.findPinnedAggregate(context.appId(), reuseVersionId), value ->
                            value.appId().equals(context.appId()) && value.dashboardId().equals(parent.id())
                            && value.versionId().equals(reuseVersionId)
                            && BiInstallationSupport.publishedContentMatches(value.status(), value.contentDigest(),
                                    value.recalculateContentDigest(), comparison.contentDigest())
                            && (disposition == BiPublicationDisposition.PINNED
                                    || value.status() == BiVersionStatus.PUBLISHED
                                    && value.versionId().equals(parent.currentPublishedVersionId())
                                    && parent.name().equals(content.parent().name()) && Objects.equals(parent.description(), content.parent().description())
                                    && parent.enabled() == content.parent().enabled() && parent.isDefault() == content.isDefault()
                                    && parent.displayOrder() == content.displayOrder()));
            return new AppliedDashboard(reusable, before, before);
        }
        if (disposition==BiPublicationDisposition.CURRENT && parent.currentPublishedVersionId()!=null && !replace) throw failure("REPLACEMENT_REQUIRED");
        var draft=draft(context,content,parent,graph.versions(),ids.getAsLong(),dashboards.nextRevisionNo(context.appId(),parent.id()),now);
        var validation=validator.validate(parent,draft,graph.dependencies(),selection);
        requireValid(validation);
        var publishedAt=clock.instant();
        var published=draft.withValidation(validation, context.actor().actorId(), publishedAt).publish(context.actor().actorId(),publishedAt);
        var actual=disposition==BiPublicationDisposition.PINNED?published.archive(context.actor().actorId(), publishedAt):published;
        boolean saved=disposition==BiPublicationDisposition.PINNED?dashboards.insertPinned(actual,parent.versionNo())
                :dashboards.publishNative(actual,parent.withInstalledState(content.parent().name(),content.parent().description(),actual.versionId(),
                        content.parent().enabled(),content.isDefault(),content.displayOrder(),context.actor().actorId(),publishedAt),parent.currentPublishedVersionId(),parent.versionNo());
        if (!saved) throw failure("HEAD_CHANGED");
        publications.record(new BiNativePublication(context.appId(),installation.installationId(),installation.planRevision(),installation.materialDigest(),
                BiPublicationKind.DASHBOARD,parent.id(),actual.versionId(),candidateVersionId,actual.contentDigest(),disposition,context.actor().actorId(),publishedAt));
        return new AppliedDashboard(actual,before,inspectHead(context,parent.id()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Head restoreInstallation(SecurityContext context,Head expected,Head previous) {
        authorize(context);
        BiInstallationSupport.requireTransaction();
        var parent=dashboards.find(context.appId(),expected.resourceId()).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        var now=clock.instant();
        boolean sameVersion = Objects.equals(expected.currentPublishedVersionId(), previous.currentPublishedVersionId());
        var prior = previous.currentPublishedVersionId() == null ? null : dashboards.findPinnedAggregate(context.appId(), previous.currentPublishedVersionId())
                .orElseThrow(() -> failure("RESTORE_VERSION_MISSING"));
        if (prior != null && !sameVersion) prior = prior.restorePublished(context.actor().actorId(), now);
        if (prior != null && sameVersion && prior.status() != BiVersionStatus.PUBLISHED) throw failure("RESTORE_VERSION_UNAVAILABLE");
        if (prior != null) {
            var selection = new BiPublicationDependencySelection(BiDependencySelection.CURRENT, previous.enabled());
            requireValid(validator.validate(parent, prior, versionDependencies(context, prior, selection, true), selection));
        }
        dashboards.lockAppDefaults(context.appId());
        var locked=dashboards.lock(context.appId(),parent.id()).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        if (!head(locked).equals(expected) || !previous.resourceId().equals(locked.id())) throw failure("HEAD_CHANGED");
        if (sameState(expected,previous)) return expected;
        var departing = locked.currentPublishedVersionId() == null ? null : dashboards.findPinnedAggregate(context.appId(), locked.currentPublishedVersionId())
                .orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        if (departing != null && !sameVersion) departing = departing.archive(context.actor().actorId(), now);
        var target=locked.withInstalledState(previous.name(),previous.description(),previous.currentPublishedVersionId(),previous.enabled(),
                previous.isDefault(),previous.displayOrder(),context.actor().actorId(),now);
        if (!dashboards.restoreNative(target,departing,prior,locked.versionNo())) throw failure("HEAD_CHANGED");
        return inspectHead(context,parent.id());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void withdrawInstallation(SecurityContext context,NativeInstallationReference installation,Long versionId,Head expected,String reason) {
        authorize(context);
        BiInstallationSupport.requireTransaction();
        var version=dashboards.findPinnedAggregate(context.appId(),versionId).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        var parent=dashboards.lock(context.appId(),version.dashboardId()).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        if (!head(parent).equals(expected) || versionId.equals(parent.currentPublishedVersionId())) throw failure("HEAD_CHANGED");
        var publication=publications.find(context.appId(),BiPublicationKind.DASHBOARD,versionId)
                .filter(value -> value.belongsTo(installation) && value.resourceId().equals(parent.id()) && value.contentDigest().equals(version.contentDigest()))
                .orElseThrow(() -> failure("PUBLICATION_OWNERSHIP_MISSING"));
        var withdrawn=version.withdraw(context.actor().actorId(), clock.instant());
        publications.recordWithdrawal(new BiNativeWithdrawal(context.appId(),publication.kind(),versionId,context.actor().actorId(),withdrawn.audit().updatedAt(),reason));
        if (!dashboards.withdrawNative(withdrawn,version.versionNo())) throw failure("VERSION_CHANGED");
    }

    public BiValidationResult validateNative(SecurityContext context,Long versionId,BiDependencySelection selection) {
        authorize(context);
        if (selection==BiDependencySelection.INSTALLATION) throw failure("NATIVE_SELECTION_INVALID");
        var version=dashboards.findPinnedAggregate(context.appId(),versionId).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        var parent=dashboards.find(context.appId(),version.dashboardId()).orElseThrow(() -> failure("DASHBOARD_UNAVAILABLE"));
        if (!selection.accepts(true,parent.currentPublishedVersionId(),versionId,version.status())) throw failure("DASHBOARD_UNAVAILABLE");
        var admission = new BiPublicationDependencySelection(selection, parent.enabled());
        return validator.validate(parent, version, versionDependencies(context, version, admission, false), admission);
    }

    private Graph nativeGraph(SecurityContext context,BiPortableContent.Dashboard content,List<BiNativeDependency> providers,
            BiDependencyAdmission selection,boolean lock) {
        Map<BiPortableContent.Reference,Long> exact=new LinkedHashMap<>();
        for (var provider:List.copyOf(providers)) if (exact.putIfAbsent(provider.source(),provider.versionId())!=null) throw failure("DEPENDENCY_SET_MISMATCH");
        if (!required(content).equals(exact.keySet())) throw failure("DEPENDENCY_SET_MISMATCH");
        var dependencies=chartReferences(content).stream().map(source -> {
            var dependency=lock?chartService.lockNativeDependency(context,exact.get(source),selection):chartService.nativeDependency(context,exact.get(source),selection);
            if (!source.resourceCode().equals(dependency.chart().code())) throw failure("CHART_IDENTITY_MISMATCH");
            return dependency;
        }).distinct().toList();
        for (var source:required(content)) {
            if (!source.resourceType().equals("BI_DIMENSION")) continue;
            var match=dependencies.stream().filter(dependency -> dependency.chartDependencies().dimension(exact.get(source)).isPresent())
                    .findFirst().orElseThrow(() -> failure("DIMENSION_UNAVAILABLE"));
            var dimension=match.chartDependencies().dimension(exact.get(source)).orElseThrow();
            if (!source.resourceCode().equals(match.chartDependencies().dataset().code()+"."+dimension.stable().code())) throw failure("DIMENSION_IDENTITY_MISMATCH");
        }
        return new Graph(new BiDashboardDependencies(dependencies,0),exact);
    }

    private BiDashboardDependencies versionDependencies(SecurityContext context,BiDashboardVersion version,BiDependencyAdmission selection,boolean lock) {
        var charts=version.widgets().stream().map(BiDashboardWidget::chartVersionId).distinct().sorted()
                .map(id -> lock?chartService.lockNativeDependency(context,id,selection):chartService.nativeDependency(context,id,selection)).toList();
        return new BiDashboardDependencies(charts,0);
    }

    private Head head(BiDashboard parent) {
        return new Head(parent.id(),parent.currentPublishedVersionId(),parent.versionNo(),parent.name(),parent.description(),
                dashboards.findDraftAggregate(parent.appId(),parent.id()).map(io.saasforge.bi.domain.version.BiContentDigest::sha256).orElse(null),
                parent.enabled(),parent.isDefault(),parent.displayOrder());
    }

    private static boolean sameState(Head a,Head b) {
        return a.resourceId().equals(b.resourceId()) && Objects.equals(a.currentPublishedVersionId(),b.currentPublishedVersionId())
                && a.name().equals(b.name()) && Objects.equals(a.description(),b.description()) && a.enabled()==b.enabled()
                && a.isDefault()==b.isDefault() && a.displayOrder()==b.displayOrder() && Objects.equals(a.draftDigest(),b.draftDigest());
    }

    public record Head(Long resourceId,Long currentPublishedVersionId,long versionNo,String name,String description,String draftDigest,
            boolean enabled,boolean isDefault,int displayOrder) {
        public Head {
            io.saasforge.bi.domain.version.BiContractSupport.requirePositive(resourceId,"resourceId");
            if (currentPublishedVersionId!=null) io.saasforge.bi.domain.version.BiContractSupport.requirePositive(currentPublishedVersionId,"currentPublishedVersionId");
            io.saasforge.bi.domain.version.BiContractSupport.requireNonNegative(versionNo,"versionNo");
            io.saasforge.bi.domain.version.BiContractSupport.requireNonNegative(displayOrder,"displayOrder");
            io.saasforge.bi.domain.version.BiContractSupport.requireText(name,"name");
            if (draftDigest!=null) io.saasforge.bi.domain.version.BiContractSupport.requireDigest(draftDigest,"draftDigest");
            if ((enabled || isDefault) && currentPublishedVersionId==null || isDefault && !enabled) throw new IllegalArgumentException("invalid Dashboard native head");
        }
    }
    public record AppliedDashboard(BiDashboardVersion version,Head before,Head after) { }

    public void authorize(SecurityContext context) { require(context,BiPermissionCodes.DASHBOARD_WRITE,BiPermissionCodes.DASHBOARD_PUBLISH); }
    private record Graph(BiDashboardDependencies dependencies,Map<BiPortableContent.Reference,Long> versions) {
        private Graph { Objects.requireNonNull(dependencies); versions=Map.copyOf(versions); }
    }
}
