package io.saasforge.metadatarelease.core;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference;
import io.saasforge.metadatarelease.core.routing.RouteModels.Origin;
import io.saasforge.metadatarelease.core.routing.RoutePermissions;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository.InstallationRecord;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository.PublicationSummary;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Installation-qualified routing options. Native publication/application remain separate owner transactions. */
public final class ReleaseActivationContextService {
    private final ReleasePreflightService preflights;
    private final ReleaseInstallationRepository installations;
    private final RouteRegistry registry;
    private final String environment;
    public ReleaseActivationContextService(ReleasePreflightService preflights,ReleaseInstallationRepository installations,RouteRegistry registry,String environment) {
        this.preflights=preflights;this.installations=installations;this.registry=registry;this.environment=environment;
    }
    public ActivationContext get(ReleaseAccess access,Long installationId) {
        var installation=preflights.installation(access,installationId);var bundle=installations.loadBundle(access.appId(),installation.bundleId());
        var installed=installations.findInstalled(access.appId(),installationId);
        var targets=bundle.roots().stream().filter(r->registry.registered(r.key().resourceType())).map(r->{
            var artifact=installed.stream().filter(i->i.source().equals(r)).findFirst().orElse(null);
            var owner=artifact==null?null:artifact.preparation().owner();
            var scope=MetadataScope.valueOf(r.key().metadataScope());
            MetadataIdentity identity=owner==null?new MetadataIdentity(scope,scope==MetadataScope.GLOBAL?null:access.appId(),scope==MetadataScope.TENANT?access.operationTenantId():null,r.key().resourceType(),r.key().resourceCode()):new MetadataIdentity(owner.scope(),owner.appId(),owner.tenantId(),r.key().resourceType(),r.key().resourceCode());
            var resource=registry.require(identity.resourceType());resource.requireAccess(access.securityContext(),identity,io.saasforge.metadatarelease.core.routing.RouteModels.Action.READ);
            VersionReference prepared=artifact==null?null:new VersionReference(Origin.PREPARED,artifact.localVersionId().toString(),artifact.preparation());
            return new RouteTarget(identity,prepared);
        }).toList();
        var requirements = bundle.artifacts().stream().flatMap(artifact -> {
            var source = artifact.ref().key();
            return artifact.environmentRequirements().stream().map(requirement -> new EnvironmentDependency(
                    requirement.logicalKey(), requirement.kind(),
                    requirement.kind().equals(source.resourceType()) ? source.resourceCode() : null));
        }).distinct().sorted(Comparator.comparing(EnvironmentDependency::logicalKey)).toList();
        var summaries=installations.findPublicationSummaries(access.appId(),List.of(installationId),environment,access.securityContext().hasPermission(RoutePermissions.READ));
        return new ActivationContext(installation,bundle.roots(),requirements,targets,installations.hasFormalApplication(access.appId(),installationId),summaries.get(installationId));
    }
    public InstallationPage installationPage(ReleaseAccess access,int pageNo,int pageSize) {
        var page=preflights.installationPage(access,pageNo,pageSize);var summaries=page.items().isEmpty()?Map.<Long,PublicationSummary>of():installations.findPublicationSummaries(access.appId(),page.items().stream().map(InstallationRecord::id).toList(),environment,access.securityContext().hasPermission(RoutePermissions.READ));
        return new InstallationPage(page.items(),page.total(),summaries);
    }
    public record InstallationPage(List<InstallationRecord> items,long total,Map<Long,PublicationSummary> summaries) { }
    public record ActivationContext(InstallationRecord installation,List<ArtifactRef> roots,List<EnvironmentDependency> environmentRequirements,
            List<RouteTarget> routes,boolean releaseCompleted,PublicationSummary publicationSummary) { }
    public record RouteTarget(MetadataIdentity identity,VersionReference candidate) { }
    public record EnvironmentDependency(String logicalKey, String kind, String sourceResourceCode) { }
}
