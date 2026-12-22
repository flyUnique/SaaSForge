package io.saasforge.app.metadatarelease.adapter;


import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.port.IamAccessRepository;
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

/** The selected native prompt is immutable; associated UseCase configuration is separately frozen at export time. */
public final class AiPromptPortableArtifactExporter {
    private final AiPromptInstallationService service;
    private final OwnedMetadataSourceOwnerResolver owners;
    private final AiModelProfileRegistry models;
    private final IamAccessRepository permissions;
    private final PortableArtifactJson json;
    public AiPromptPortableArtifactExporter(AiPromptInstallationService service,IamAuthenticationService authentication,AiModelProfileRegistry models,
            IamAccessRepository permissions,PortableArtifactJson json) {
        this.service=Objects.requireNonNull(service);this.owners=new OwnedMetadataSourceOwnerResolver(authentication);this.models=Objects.requireNonNull(models);
        this.permissions=Objects.requireNonNull(permissions);this.json=Objects.requireNonNull(json);
    }
    public PortableArtifact export(ReleaseAccess access,ExportRequest request) {
        requireKey(request.key());return artifact(access,request.key(),request.originDomain(),service.export(access.securityContext(),owners.resolve(access,request.key()),
                request.key().resourceCode(),request.localVersionId()));
    }
    public PortableArtifact exportDependency(ReleaseAccess access,ArtifactRef reference) {
        requireKey(reference.key());if(!reference.version().matches("[1-9][0-9]{0,9}")) throw invalid();
        int ordinal;try{ordinal=Integer.parseInt(reference.version());}catch(NumberFormatException failure){throw invalid();}
        var result=artifact(access,reference.key(),reference.originDomain(),service.exportVersion(access.securityContext(),owners.resolve(access,reference.key()),
                reference.key().resourceCode(),ordinal));if(!result.ref().equals(reference)) throw invalid();return result;
    }
    private PortableArtifact artifact(ReleaseAccess access,ArtifactKey key,String origin,AiPromptInstallationService.Source source) {
        var content=AiPromptPortableContent.from(source.content());var payload=json.canonicalJson(content);List<EnvironmentRequirement> requirements=new ArrayList<>();
        var profile=models.resolve(access.appId(), source.content().useCase().modelProfileCode());
        if(profile.maxOutputTokens()<content.prompt().maxOutputTokens()) throw invalid();
        var modelContract=json.canonicalJson(Map.of("schemaVersion",1,"inputModalities",profile.inputModalities().stream().map(Enum::name).sorted().toList(),"requiredCapabilities",List.of("MULTI_MESSAGE"),
                "minimumInputTokens",profile.maxInputTokens(),"minimumOutputTokens",content.prompt().maxOutputTokens()));
        requirements.add(new EnvironmentRequirement(content.modelLogicalKey(),"MODEL_PROFILE",modelContract,json.digest(modelContract)));
        if(content.sensitivePermissionLogicalKey()!=null) {
            var permission=permissions.findPermissionByCode(key.tenantCode()==null?access.operationTenantId():source.currentUseCase().tenantId(),access.appId(),
                    source.content().useCase().requiredSensitivePermission()).orElseThrow(AiPromptPortableArtifactExporter::invalid);
            if(permission.status()!=IamPermissionStatus.ACTIVE || permission.appId()!=null && !permission.appId().equals(access.appId())
                    || key.metadataScope().equals("APP") && permission.metadataScope()==io.saasforge.metadata.MetadataScope.TENANT) throw invalid();
            var contract=json.canonicalJson(Map.of("schemaVersion",1,"resourceCode",permission.resourceCode(),"actionCode",permission.actionCode(),"permissionType",permission.permissionType()));
            requirements.add(new EnvironmentRequirement(content.sensitivePermissionLogicalKey(),"PERMISSION",contract,json.digest(contract)));
        }
        if(key.metadataScope().equals("TENANT")) requirements.add(io.saasforge.metadatarelease.core.InstallationOwnerResolver.tenantRequirement(key));
        var version=Integer.toString(source.prompt().templateVersion());
        requirements=ArtifactBindingKeys.qualifyRequirements(key,origin,version,requirements);
        var digest=json.artifactDigest(key,origin,version,1,payload,List.of(),requirements,List.of(),List.of());
        return new PortableArtifact(new ArtifactRef(key,origin,version,digest),1,payload,List.of(),requirements,List.of(),List.of());
    }
    private static void requireKey(ArtifactKey key){if(!key.resourceType().equals("AI_PROMPT") || !key.metadataScope().equals("APP") && !key.metadataScope().equals("TENANT")) throw invalid();}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("AI_PROMPT_SOURCE_INVALID");}
}
