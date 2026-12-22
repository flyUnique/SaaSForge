package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.release.BiDimensionInstallationService;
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
import java.util.List;
import java.util.Objects;

public final class BiDimensionMetadataContributor extends AbstractBiMetadataContributor<BiPortableContent.Dimension> {
    private final BiDimensionInstallationService service;
    private final BiDatasetMetadataContributor datasets;

    public BiDimensionMetadataContributor(BiDimensionInstallationService service, BiDatasetMetadataContributor datasets,
            PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        super("BI_DIMENSION", BiPortableContent.Dimension.class, json, mapper, clock);
        this.service = Objects.requireNonNull(service);
        this.datasets = Objects.requireNonNull(datasets);
    }

    protected BiPortableContent.Dimension exportContent(SecurityContext context, NativeMetadataSelection selection) {
        return service.exportExact(context, selection);
    }

    protected BiPortableContent.Dimension exportContent(SecurityContext context, String code, int ordinal) {
        return service.exportExact(context, code, ordinal);
    }

    protected String resourceCode(BiPortableContent.Dimension content) {
        return content.dataset().resourceCode() + "." + content.parent().code();
    }

    protected int sourceRevision(BiPortableContent.Dimension content) { return content.sourceRevision(); }

    protected List<BiPortableContent.Reference> sourceDependencies(BiPortableContent.Dimension content) { return List.of(content.dataset()); }

    protected PortableArtifact exportProvider(ReleaseAccess access, BiPortableContent.Reference source, String origin) {
        return datasets.exportIdentity(access, dependencyKey(access, source), origin, source.revisionNo());
    }

    protected OwnedCandidate prepareOwned(SecurityContext context, InstallInput input, BiPortableContent.Dimension content,
            List<BiPreparedDependency> providers, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        var provider = providers.getFirst();
        var version = service.prepareInstallation(context, installation(input), content, provider.preparation(), provider.versionId(), fence);
        return new OwnedCandidate(version.dimensionId(), version.versionId(), version.versionNo(), version.contentDigest(), version.validation());
    }

    protected OwnedCandidate verifyOwned(SecurityContext context, InstallInput input, NativeCandidateRef candidate,
            List<BiPreparedDependency> providers) {
        var version = service.describePrepared(context, installation(input), candidate.versionId());
        var validation = service.validateInstallation(context, installation(input), version.versionId(), providers.getFirst().preparation());
        return new OwnedCandidate(version.dimensionId(), version.versionId(), version.versionNo(), version.contentDigest(), validation);
    }
}
