package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.routing.RouteChecks;
import io.saasforge.metadatarelease.core.routing.RouteModels.Action;
import io.saasforge.metadatarelease.core.routing.RouteModels.Dependency;
import io.saasforge.metadatarelease.core.routing.RouteModels.Descriptor;
import io.saasforge.metadatarelease.core.routing.RouteModels.Dimension;
import io.saasforge.metadatarelease.core.routing.RouteModels.ExactVersion;
import io.saasforge.metadatarelease.core.routing.RouteModels.Operator;
import io.saasforge.metadatarelease.core.routing.RouteModels.Origin;
import io.saasforge.metadatarelease.core.routing.RouteModels.Purpose;
import io.saasforge.metadatarelease.core.routing.RouteModels.ValueType;
import io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.routing.RouteResource;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** REPORT's native authority and authorization adapter. Policy interpretation remains business-neutral. */
public final class ReportRouteResource implements RouteResource {
    private final ReportDefinitionRepository definitions;
    private final ReportVersionRepository versions;
    private final ReportNativeRouteAdapter nativeVersions;
    private final ReleaseInstallationRepository installations;
    private final ReleaseAdmissionService admissions;
    private final ReportAccessPolicy permissions;
    private final io.saasforge.iam.port.IamTenantRepository tenants;
    public ReportRouteResource(ReportDefinitionRepository definitions,ReportVersionRepository versions,ReportNativeRouteAdapter nativeVersions,
            ReleaseInstallationRepository installations,ReleaseAdmissionService admissions,ReportAccessPolicy permissions, io.saasforge.iam.port.IamTenantRepository tenants) {
        this.definitions=Objects.requireNonNull(definitions);this.versions=Objects.requireNonNull(versions);this.nativeVersions=Objects.requireNonNull(nativeVersions);
        this.installations=Objects.requireNonNull(installations);this.admissions=Objects.requireNonNull(admissions);this.permissions=Objects.requireNonNull(permissions);this.tenants=Objects.requireNonNull(tenants);
    }
    public Descriptor descriptor() { return new Descriptor("REPORT_VERSION","Report",true,
            List.of(new Dimension("tenant","Tenant",ValueType.STRING,List.of(Operator.EQ,Operator.IN))),List.of("tenant"),Set.of(MetadataScope.APP)); }
    public void requireAccess(SecurityContext context,MetadataIdentity identity,Action action) { checkIdentity(context,identity); permissions.requireRouteMaintenance(context,ReportingPermissionCodes.DEFINITION_READ); }
    public void validatePolicy(SecurityContext context,MetadataIdentity identity,io.saasforge.metadatarelease.core.routing.RouteModels.Policy policy,Map<String,List<String>> snapshots) {
        requireAccess(context,identity,Action.SAVE);
        var audience=snapshots.containsKey("tenant") ? Set.copyOf(snapshots.get("tenant")) : tenants.findActiveTenantIdsByAppId(context.appId()).stream().map(Object::toString).collect(java.util.stream.Collectors.toSet());
        requireAudience(policy.excluded(),audience); policy.rules().forEach(rule->requireAudience(rule.condition(),audience));
    }
    private static void requireAudience(io.saasforge.metadatarelease.core.routing.RouteModels.Condition condition,Set<String> audience) {
        if(condition==null) return;
        if(condition.kind()==io.saasforge.metadatarelease.core.routing.RouteModels.Kind.PREDICATE) {
            if(!"tenant".equals(condition.dimension()) || condition.values().stream().anyMatch(value->!audience.contains(value))) throw RouteChecks.bad("REPORT_AUDIENCE_NOT_ACTIVE_IN_APP");
        } else condition.children().forEach(child->requireAudience(child,audience));
    }
    public void requireExecute(SecurityContext context,MetadataIdentity identity) { checkIdentity(context,identity); if(context.actor().actorType()!=io.saasforge.security.PrincipalType.SYS_USER || context.authMethod()!=io.saasforge.security.AuthenticationMethod.BEARER || !context.hasPermission(ReportingPermissionCodes.EXECUTION_RUN)) throw RouteChecks.forbidden("REPORT_EXECUTION_DENIED"); }
    public void requireFixed(SecurityContext context,MetadataIdentity identity) { requireExecute(context,identity); }
    public Optional<VersionReference> currentVersion(SecurityContext context,MetadataIdentity identity) {
        requireExecute(context,identity); return definitions.findByCode(context.appId(),identity.resourceKey()).filter(d->d.canExecute())
                .map(d->VersionReference.nativeVersion(d.currentPublishedVersionId().toString()));
    }
    public ExactVersion exactVersion(SecurityContext context,MetadataIdentity identity,VersionReference reference,Purpose purpose) {
        requireExecute(context,identity); Long versionId=positive(reference.version());
        var definition=definitions.findByCode(context.appId(),identity.resourceKey()).orElseThrow(()->RouteChecks.unavailable("REPORT_NOT_FOUND"));
        var access=new ReleaseAccess(context.appId(),context.appCode(),context.tenantId(),new ReleaseActor(context.actor().actorType(),context.actor().actorId(),null),context);
        if(reference.origin()==Origin.NATIVE) {
            var version=versions.findById(context.appId(),versionId).filter(v->v.reportDefinitionId().equals(definition.id())).orElseThrow(()->RouteChecks.unavailable("REPORT_VERSION_MISMATCH"));
            if(purpose!=Purpose.EXECUTE && (!definition.canExecute() || !versionId.equals(definition.currentPublishedVersionId()) || version.status()!=ReportVersionStatus.PUBLISHED)) throw RouteChecks.unavailable("NATIVE_CURRENT_CHANGED");
            var nativeRef=nativeVersions.snapshot(access,versionId);
            nativeVersions.verify(access,identity.resourceKey(),nativeRef,purpose==Purpose.ACTIVATE);
            var admission=new LinkedHashMap<String,String>(); admission.put("dependenciesDigest",nativeRef.dependenciesDigest());
            nativeRef.dependencySnapshot().forEach(d->{ if(d.configurationOrigin()!=ReportNativeRouteSnapshot.ConfigurationOrigin.NONE){
                admission.put("query:"+d.versionId()+":configurationOrigin",d.configurationOrigin().name());
                admission.put("query:"+d.versionId()+":dataSource",d.dataSourceVersionId().toString());
                admission.put("query:"+d.versionId()+":dataSourceDigest",d.dataSourceDigest());
                if(d.configurationOrigin()==ReportNativeRouteSnapshot.ConfigurationOrigin.CONFIGURATION_BINDING) {
                    admission.put("query:"+d.versionId()+":config",d.configRevisionId().toString());admission.put("query:"+d.versionId()+":binding",d.bindingDigest());
                }
            } });
            var dependencies=nativeRef.dependencySnapshot().stream().map(d->new Dependency(new MetadataIdentity(MetadataScope.APP,context.appId(),d.resourceType(),d.resourceCode()),d.versionId().toString(),d.versionId().toString(),d.contentDigest())).toList();
            return new ExactVersion(reference,Integer.toString(version.revisionNo()),nativeRef.contentDigest(),dependencies,admission,nativeRef.expectedResourceStates());
        }
        var prepared=reference.preparation();
        if(!prepared.owner().equals(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,context.appId(),null)) || !prepared.source().key().resourceCode().equals(identity.resourceKey()) || !prepared.source().key().resourceType().equals(identity.resourceType())) throw RouteChecks.unavailable("PREPARED_OWNER_MISMATCH");
        var installed=installations.findInstalled(context.appId(),prepared.installationId());
        InstalledArtifact root=installed.stream().filter(a->a.preparation().equals(prepared) && versionId.equals(a.localVersionId())).findFirst().orElseThrow(()->RouteChecks.unavailable("PREPARED_REFERENCE_MISSING"));
        admissions.requireExact(access,prepared.installationId(),identity.resourceType(),versionId,root.installedDigest());
        versions.findInstalled(context.appId(),prepared.installationId(),versionId).filter(v->v.reportDefinitionId().equals(definition.id()) && v.status()==ReportVersionStatus.SEALED && prepared.candidate().contentDigest().equals(v.installedDigest())).orElseThrow(()->RouteChecks.unavailable("PREPARED_NATIVE_CHANGED"));
        var closure=installed.stream().filter(a->a.preparation().planRevision()==prepared.planRevision()).sorted(java.util.Comparator.comparing(a->a.source().key().toString())).toList();
        closure.forEach(a->admissions.requireExact(access,prepared.installationId(),a.source().key().resourceType(),a.localVersionId(),a.installedDigest()));
        var dependencies=closure.stream().filter(a->!a.preparation().equals(prepared)).map(a->new Dependency(new MetadataIdentity(MetadataScope.APP,context.appId(),a.source().key().resourceType(),a.source().key().resourceCode()),a.localVersionId().toString(),a.preparation().candidate().revision().toString(),a.preparation().candidate().contentDigest())).toList();
        return new ExactVersion(reference,prepared.candidate().revision().toString(),prepared.candidate().contentDigest(),dependencies,Map.of("installedDigest",root.installedDigest()),Map.of());
    }
    public java.util.Optional<List<String>> trustedAudience(SecurityContext context,MetadataIdentity identity,String dimension) {
        requireAccess(context,identity,Action.SAVE);
        if (!"tenant".equals(dimension)) return java.util.Optional.empty();
        return java.util.Optional.of(tenants.findActiveTenantIdsByAppId(context.appId()).stream().sorted().map(Object::toString).toList());
    }
    public Map<String,Object> trustedDimensions(SecurityContext context,MetadataIdentity identity) { requireExecute(context,identity); return Map.of("tenant",context.tenantId().toString()); }
    private static Long positive(String value) { try {return io.saasforge.common.json.LongValueContract.positiveString(value,"version");}catch(IllegalArgumentException failure){throw RouteChecks.bad("Canonical native version ID is required");} }
    private static void checkIdentity(SecurityContext context,MetadataIdentity identity) { RouteChecks.context(context,identity); if(identity.scope()!=MetadataScope.APP || !"REPORT_VERSION".equals(identity.resourceType())) throw RouteChecks.forbidden("REPORT_OWNER_UNSUPPORTED"); }
}
