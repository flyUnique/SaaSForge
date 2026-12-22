package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Exact native publication content and current environment contracts remain separate facts. */
public final class IamInitializationPortableArtifactExporter {
    private final IamInitializationInstallationService service;
    private final IamAccessRepository permissions;
    private final PortableArtifactJson json;
    public IamInitializationPortableArtifactExporter(IamInitializationInstallationService service,IamAccessRepository permissions,PortableArtifactJson json) {
        this.service=Objects.requireNonNull(service);this.permissions=Objects.requireNonNull(permissions);this.json=Objects.requireNonNull(json);
    }
    public PortableArtifact export(ReleaseAccess access,ExportRequest request) {
        return artifact(access,request.key(),request.originDomain(),service.export(access.securityContext(),owner(access,request.key()),request.key().resourceCode(),request.localVersionId()));
    }
    public PortableArtifact exportDependency(ReleaseAccess access,ArtifactRef reference) {
        if(!reference.version().matches("[1-9][0-9]{0,18}")) throw invalid();
        long ordinal;try{ordinal=Long.parseLong(reference.version());}catch(NumberFormatException failure){throw invalid();}
        var result=artifact(access,reference.key(),reference.originDomain(),service.exportVersion(access.securityContext(),owner(access,reference.key()),reference.key().resourceCode(),ordinal));
        if(!result.ref().equals(reference)) throw invalid();return result;
    }
    private PortableArtifact artifact(ReleaseAccess access,ArtifactKey key,String origin,IamInitializationInstallationService.Source source) {
        var content=IamInitializationPortableContent.from(source.content()); var payload=json.canonicalJson(content);List<EnvironmentRequirement> requirements=new ArrayList<>();
        var codes=source.content().rolePermissionGrants().stream().map(value->value.permissionCode()).distinct().toList();
        for(int index=0;index<codes.size();index++) {
            var permission=permissions.findPermissionByCode(access.operationTenantId(),access.appId(),codes.get(index)).orElseThrow(IamInitializationPortableArtifactExporter::invalid);
            if(permission.status()!=IamPermissionStatus.ACTIVE || permission.metadataScope()==MetadataScope.TENANT
                    || permission.appId()!=null && !permission.appId().equals(access.appId())) throw invalid();
            var contract=json.canonicalJson(Map.of("schemaVersion",1,"resourceCode",permission.resourceCode(),"actionCode",permission.actionCode(),"permissionType",permission.permissionType()));
            requirements.add(new EnvironmentRequirement("iam.permission."+index,"PERMISSION",contract,json.digest(contract)));
        }
        for(var scope:content.dataScopes()) if(scope.bindingLogicalKey()!=null) {
            var contract=json.canonicalJson(Map.of("schemaVersion",1,"namespace",scope.bindingType(),"schemaDigest",IamInitializationPortableContent.scopeSchema(scope)));
            requirements.add(new EnvironmentRequirement(scope.bindingLogicalKey(),"BUSINESS_REFERENCE",contract,json.digest(contract)));
        }
        var version=Long.toString(source.version().versionNo());
        requirements=ArtifactBindingKeys.qualifyRequirements(key,origin,version,requirements);
        var digest=json.artifactDigest(key,origin,version,1,payload,List.of(),requirements,List.of(),List.of());
        return new PortableArtifact(new ArtifactRef(key,origin,version,digest),1,payload,List.of(),requirements,List.of(),List.of());
    }
    private static NativeMetadataOwner owner(ReleaseAccess access,ArtifactKey key) {
        if(!key.resourceType().equals("IAM_INITIALIZATION_TEMPLATE") || !key.metadataScope().equals("APP")
                || !key.appCode().equals(access.appCode()) || key.tenantCode()!=null) throw invalid();
        return new NativeMetadataOwner(MetadataScope.APP,access.appId(),null);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("IAM_INITIALIZATION_SOURCE_INVALID"); }
}
