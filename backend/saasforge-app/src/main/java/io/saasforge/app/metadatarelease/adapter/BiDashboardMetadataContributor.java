package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.release.BiDashboardInstallationService;
import io.saasforge.bi.application.port.BiDashboardRendererCatalogPort;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.bi.application.release.BiPreparedDependency;
import io.saasforge.metadata.installation.NativeMetadataSelection;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class BiDashboardMetadataContributor extends AbstractBiMetadataContributor<BiPortableContent.Dashboard> {
    private final BiDashboardInstallationService service;
    private final BiDashboardRendererCatalogPort renderers;
    private final BiChartMetadataContributor charts;
    private final BiDimensionMetadataContributor dimensions;

    public BiDashboardMetadataContributor(BiDashboardInstallationService service, BiChartMetadataContributor charts,
            BiDimensionMetadataContributor dimensions, BiDashboardRendererCatalogPort renderers, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        super("BI_DASHBOARD", BiPortableContent.Dashboard.class, json, mapper, clock);
        this.service = Objects.requireNonNull(service);
        this.renderers = Objects.requireNonNull(renderers);
        this.charts = Objects.requireNonNull(charts);
        this.dimensions = Objects.requireNonNull(dimensions);
    }

    @Override
    protected List<CapabilityRequirement> capabilities(BiPortableContent.Dashboard content) {
        if (content.rendererSpec().gridRenderer()) return List.of();
        var definition = renderers.find(content.rendererSpec().rendererKey())
                .orElseThrow(() -> new IllegalStateException("BI_RELEASE_RENDERER_UNAVAILABLE"));
        return List.of(new CapabilityRequirement("BI_DASHBOARD_RENDERER_FRONTEND", definition.rendererKey(),
                definition.contractVersion(), json.digestValue(definition)));
    }

    protected BiPortableContent.Dashboard exportContent(SecurityContext context, NativeMetadataSelection selection) {
        return service.exportExact(context, selection);
    }

    protected BiPortableContent.Dashboard exportContent(SecurityContext context, String code, int ordinal) {
        return service.exportExact(context, code, ordinal);
    }

    protected String resourceCode(BiPortableContent.Dashboard content) { return content.parent().code(); }
    protected int sourceRevision(BiPortableContent.Dashboard content) { return content.sourceRevision(); }

    protected List<BiPortableContent.Reference> sourceDependencies(BiPortableContent.Dashboard content) {
        var sources = new ArrayList<BiPortableContent.Reference>();
        content.widgets().forEach(widget -> sources.add(widget.chart()));
        content.filterBindings().forEach(binding -> {
            sources.add(binding.chart());
            if (binding.dimension() != null) sources.add(binding.dimension());
        });
        return sources.stream().distinct().toList();
    }

    protected PortableArtifact exportProvider(ReleaseAccess access, BiPortableContent.Reference source, String origin) {
        var key = dependencyKey(access, source);
        return switch (source.resourceType()) {
            case "BI_CHART" -> charts.exportIdentity(access, key, origin, source.revisionNo());
            case "BI_DIMENSION" -> dimensions.exportIdentity(access, key, origin, source.revisionNo());
            default -> throw new IllegalArgumentException("BI_DASHBOARD_RELEASE_DEPENDENCY_UNSUPPORTED");
        };
    }

    protected OwnedCandidate prepareOwned(SecurityContext context, InstallInput input, BiPortableContent.Dashboard content,
            List<BiPreparedDependency> providers, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        var version = service.prepareInstallation(context, installation(input), content, providers, fence);
        return new OwnedCandidate(version.dashboardId(), version.versionId(), version.versionNo(), version.contentDigest(), version.validation());
    }

    protected OwnedCandidate verifyOwned(SecurityContext context, InstallInput input, NativeCandidateRef candidate,
            List<BiPreparedDependency> providers) {
        var version = service.describePrepared(context, installation(input), candidate.versionId());
        var validation = service.validateInstallation(context, installation(input), version.versionId(), providers);
        return new OwnedCandidate(version.dashboardId(), version.versionId(), version.versionNo(), version.contentDigest(), validation);
    }
}
