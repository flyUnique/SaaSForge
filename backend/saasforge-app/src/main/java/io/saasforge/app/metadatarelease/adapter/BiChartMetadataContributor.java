package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.release.BiChartInstallationService;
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

public final class BiChartMetadataContributor extends AbstractBiMetadataContributor<BiPortableContent.Chart> {
    private final BiChartInstallationService service;
    private final BiDatasetMetadataContributor datasets;
    private final BiDimensionMetadataContributor dimensions;
    private final BiMetricMetadataContributor metrics;

    public BiChartMetadataContributor(BiChartInstallationService service, BiDatasetMetadataContributor datasets,
            BiDimensionMetadataContributor dimensions, BiMetricMetadataContributor metrics,
            PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        super("BI_CHART", BiPortableContent.Chart.class, json, mapper, clock);
        this.service = Objects.requireNonNull(service);
        this.datasets = Objects.requireNonNull(datasets);
        this.dimensions = Objects.requireNonNull(dimensions);
        this.metrics = Objects.requireNonNull(metrics);
    }

    protected BiPortableContent.Chart exportContent(SecurityContext context, NativeMetadataSelection selection) {
        return service.exportExact(context, selection);
    }

    protected BiPortableContent.Chart exportContent(SecurityContext context, String code, int ordinal) {
        return service.exportExact(context, code, ordinal);
    }

    protected String resourceCode(BiPortableContent.Chart content) { return content.parent().code(); }
    protected int sourceRevision(BiPortableContent.Chart content) { return content.sourceRevision(); }

    protected List<BiPortableContent.Reference> sourceDependencies(BiPortableContent.Chart content) {
        var sources = new ArrayList<BiPortableContent.Reference>();
        sources.add(content.dataset());
        content.dimensionBindings().forEach(binding -> sources.add(binding.dimension()));
        content.metricBindings().forEach(binding -> sources.add(binding.metric()));
        return sources.stream().distinct().toList();
    }

    protected PortableArtifact exportProvider(ReleaseAccess access, BiPortableContent.Reference source, String origin) {
        var key = dependencyKey(access, source);
        return switch (source.resourceType()) {
            case "BI_DATASET_VERSION" -> datasets.exportIdentity(access, key, origin, source.revisionNo());
            case "BI_DIMENSION" -> dimensions.exportIdentity(access, key, origin, source.revisionNo());
            case "BI_METRIC_VERSION" -> metrics.exportIdentity(access, key, origin, source.revisionNo());
            default -> throw new IllegalArgumentException("BI_CHART_RELEASE_DEPENDENCY_UNSUPPORTED");
        };
    }

    protected OwnedCandidate prepareOwned(SecurityContext context, InstallInput input, BiPortableContent.Chart content,
            List<BiPreparedDependency> providers, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        var version = service.prepareInstallation(context, installation(input), content, providers, fence);
        return new OwnedCandidate(version.chartId(), version.versionId(), version.versionNo(), version.contentDigest(), version.validation());
    }

    protected OwnedCandidate verifyOwned(SecurityContext context, InstallInput input, NativeCandidateRef candidate,
            List<BiPreparedDependency> providers) {
        var version = service.describePrepared(context, installation(input), candidate.versionId());
        var validation = service.validateInstallation(context, installation(input), version.versionId(), providers);
        return new OwnedCandidate(version.chartId(), version.versionId(), version.versionNo(), version.contentDigest(), validation);
    }
}
