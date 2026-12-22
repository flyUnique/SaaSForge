package io.saasforge.iam.application;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.initialization.CreateTenantAppInitializationTemplateCommand;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDataScopeGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplate;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateStatus;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateVersion;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationVersionStatus;
import io.saasforge.iam.core.initialization.PublishTenantAppInitializationVersionCommand;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Full portable definitions; publication and selection remain native IAM actions and never run initialization. */
public final class IamInitializationInstallationService {
    private static final ObjectMapper JSON=JsonContractSupport.strictMapper().rebuild().findAndAddModules().build();
    public record Content(String templateCode, String templateName, String description, String versionDescription,
            List<IamTenantAppInitializationRoleDefinition> roles, List<IamTenantAppInitializationDataScopeDefinition> dataScopes,
            List<IamTenantAppInitializationRolePermissionGrantDefinition> rolePermissionGrants,
            List<IamTenantAppInitializationRoleDataScopeGrantDefinition> roleDataScopeGrants) {
        public Content {
            text(templateCode,120); text(templateName,120);
            roles=List.copyOf(roles); dataScopes=List.copyOf(dataScopes); rolePermissionGrants=List.copyOf(rolePermissionGrants);
            roleDataScopeGrants=List.copyOf(roleDataScopeGrants);
            if (roles.size()>512 || dataScopes.size()>2048 || rolePermissionGrants.size()>4096 || roleDataScopeGrants.size()>4096) throw changed();
            var codes=new HashSet<String>(); for(var role:roles) if(!codes.add(role.roleCode())) throw changed();
            var scopes=new HashSet<List<Object>>(); for(var scope:dataScopes) if(!scopes.add(scopeKey(scope.resourceCode(),scope.scopeType(),scope.bindingType(),scope.bindingId()))) throw changed();
            var permissions=new HashSet<List<String>>();
            for(var grant:rolePermissionGrants) if(!codes.contains(grant.roleCode()) || !permissions.add(List.of(grant.roleCode(),grant.permissionCode()))) throw changed();
            var grants=new HashSet<String>();
            for(var grant:roleDataScopeGrants) {
                var key=scopeKey(grant.resourceCode(),grant.scopeType(),grant.bindingType(),grant.bindingId());
                if(!codes.contains(grant.roleCode()) || !scopes.contains(key) || !grants.add(encode(List.of(grant.roleCode(),key)))) throw changed();
            }
        }
        public static Content from(IamTenantAppInitializationTemplate root,IamTenantAppInitializationTemplateVersion version) {
            return new Content(root.templateCode(),root.templateName(),root.description(),version.description(),version.roles(),version.dataScopes(),version.rolePermissionGrants(),version.roleDataScopeGrants());
        }
    }
    public record Root(String code,String name,String description,IamTenantAppInitializationTemplateStatus status,Long selectedVersionId) { }
    public record Projection(Root root,Root otherActive) { }
    public record State(IamTenantAppInitializationTemplate root,List<IamTenantAppInitializationTemplateVersion> versions,
            IamTenantAppInitializationTemplate otherActive,List<IamTenantAppInitializationTemplateVersion> otherVersions) {
        public State { versions=List.copyOf(versions); otherVersions=List.copyOf(otherVersions); }
    }
    public record Prepared(NativeMetadataOwner owner,NativeInstallationReference reference,Content content,String baselineDigest,
            Long entryAppId,Long operationTenantId,Long sessionId,Long requestedBy) { }
    public record Source(IamTenantAppInitializationTemplateVersion version,Content content) { }
    public record Applied(Prepared prepared,State before,State after,IamTenantAppInitializationTemplateVersion version) { }
    private final IamTenantAppInitializationRepository repository;
    private final IamAccessRepository access;
    private final IamTenantAppInitializationService management;
    private final NativeInstallationJournal journal;
    private final Clock clock;
    public IamInitializationInstallationService(IamTenantAppInitializationRepository repository,IamAccessRepository access,
            IamTenantAppInitializationService management,NativeInstallationJournal journal,Clock clock) {
        this.repository=Objects.requireNonNull(repository);this.access=Objects.requireNonNull(access);this.management=Objects.requireNonNull(management);
        this.journal=Objects.requireNonNull(journal);this.clock=Objects.requireNonNull(clock);
    }
    /** Pure native definition and database checks; safe to repeat while the final namespace lock is held. */
    public void validateDefinition(SecurityContext original,NativeMetadataOwner owner,Content content) {
        requireOwner(original,owner,"write"); validate(original,owner,content);
    }
    public Prepared prepare(SecurityContext original,NativeMetadataOwner owner,NativeInstallationReference reference,Content content) {
        requireOwner(original,owner,"write"); Objects.requireNonNull(reference); Objects.requireNonNull(content); validate(original,owner,content);
        var before=inspect(original,owner,content.templateCode());
        return new Prepared(owner,reference,content,stateDigest(before),original.appId(),original.tenantId(),original.sessionId(),original.actor().actorId());
    }
    public State inspect(SecurityContext original,NativeMetadataOwner owner,String code) {
        requireOwner(original,owner,"read"); text(code,120);
        var root=repository.findTemplateByAppIdAndCode(owner.appId(),code).orElse(null);
        var other=repository.findActiveTemplateByAppId(owner.appId()).filter(value->!value.templateCode().equals(code)).orElse(null);
        return new State(root,versions(owner.appId(),root),other,versions(owner.appId(),other));
    }
    public State lock(SecurityContext original,Prepared prepared) {
        requirePrepared(original,prepared); transaction(); repository.lockApp(prepared.owner().appId()); journal.lock(key(prepared));
        return inspect(original,prepared.owner(),prepared.content().templateCode());
    }
    public Applied publish(SecurityContext original,Prepared prepared,State expected) {
        var before=lock(original,prepared);
        if(!before.equals(expected) || !prepared.baselineDigest().equals(stateDigest(before))) throw changed();
        validate(original,prepared.owner(),prepared.content()); var content=prepared.content();
        var root=before.root();
        if(root==null) root=management.createTemplate(new CreateTenantAppInitializationTemplateCommand(original,prepared.owner().appId(),content.templateCode(),content.templateName(),content.description()));
        if(!root.templateName().equals(content.templateName()) || !Objects.equals(root.description(),content.description())) {
            root=replace(root,new Root(root.templateCode(),content.templateName(),content.description(),root.status(),root.activeVersionId()),original);
            repository.saveTemplate(root);
        }
        var version=management.publishVersionOnly(new PublishTenantAppInitializationVersionCommand(original,root.templateId(),content.versionDescription(),
                content.roles(),content.dataScopes(),content.rolePermissionGrants(),content.roleDataScopeGrants()));
        management.activateTemplateVersion(original,root.templateId(),version.versionId());
        var after=inspect(original,prepared.owner(),content.templateCode());
        if(!export(original,prepared.owner(),content.templateCode(),version.versionId()).content().equals(content)) throw changed();
        journal.append(original,new NativeInstallationJournal.Fact(key(prepared),prepared.reference(),version.versionId(),NativeInstallationJournal.Action.INSTALL,
                encode(projection(before)),encode(projection(after)),stateDigest(after)));
        return new Applied(prepared,before,after,version);
    }
    public Source export(SecurityContext original,NativeMetadataOwner owner,String code,Long versionId) {
        requireOwner(original,owner,"read");
        var root=repository.findTemplateByAppIdAndCode(owner.appId(),code).orElseThrow(IamInitializationInstallationService::changed);
        var version=repository.findExactVersion(owner.appId(),root.templateId(),versionId).orElseThrow(IamInitializationInstallationService::changed);
        var publication=repository.findPublication(owner.appId(),root.templateId(),versionId).orElseThrow(IamInitializationInstallationService::changed);
        if(version.status()!=IamTenantAppInitializationVersionStatus.PUBLISHED || version.publishedAt()==null || !version.publishedAt().equals(publication.publishedAt())) throw changed();
        var content=decode(publication.snapshotJson(),Content.class);
        if(!digest(content).equals(publication.digest()) || !code.equals(content.templateCode())
                || !Content.from(new IamTenantAppInitializationTemplate(root.templateId(),owner.appId(),code,content.templateName(),root.status(),root.activeVersionId(),
                        content.description(),root.createdByType(),root.createdById(),root.updatedByType(),root.updatedById(),root.createdAt(),root.updatedAt(),root.versionNo()),version).equals(content)) throw changed();
        return new Source(version,content);
    }
    public Source exportVersion(SecurityContext original,NativeMetadataOwner owner,String code,long ordinal) {
        var state=inspect(original,owner,code);
        var version=state.versions().stream().filter(value->value.versionNo()==ordinal).findFirst().orElseThrow(IamInitializationInstallationService::changed);
        return export(original,owner,code,version.versionId());
    }
    public void validateRestoration(SecurityContext original,Prepared prepared,Long installedId,State current,Projection desired) {
        requirePrepared(original,prepared);
        var fact=journal.findInstallation(key(prepared),prepared.reference(),installedId).orElseThrow(IamInitializationInstallationService::changed);
        if(!fact.afterStateDigest().equals(stateDigest(current)) || !fact.beforeProjectionJson().equals(encode(desired))
                || current.root()==null || !Objects.equals(current.root().activeVersionId(),installedId)) throw changed();
        validateRoot(original,prepared.owner(),desired.root()); validateRoot(original,prepared.owner(),desired.otherActive());
    }
    public State restore(SecurityContext original,Prepared prepared,Long installedId,State expected,Projection desired) {
        var current=lock(original,prepared);
        if(!current.equals(expected)) throw changed(); validateRestoration(original,prepared,installedId,current,desired);
        var installed=current.root();
        var withdrawn=new Root(installed.templateCode(),installed.templateName(),installed.description(),IamTenantAppInitializationTemplateStatus.WITHDRAWN,null);
        repository.saveTemplate(replace(installed,desired.root()==null?withdrawn:desired.root(),original));
        if(desired.otherActive()!=null) {
            var old=repository.findTemplateByAppIdAndCode(prepared.owner().appId(),desired.otherActive().code()).orElseThrow(IamInitializationInstallationService::changed);
            repository.saveTemplate(replace(old,desired.otherActive(),original));
        }
        var after=inspect(original,prepared.owner(),prepared.content().templateCode());
        if(!projection(after).equals(desired)) throw changed();
        journal.append(original,new NativeInstallationJournal.Fact(key(prepared),prepared.reference(),installedId,NativeInstallationJournal.Action.RESTORE,
                encode(projection(current)),encode(projection(after)),stateDigest(after)));
        return after;
    }
    public Projection projection(State state) {
        return new Projection(state.root()==null || state.root().status()==IamTenantAppInitializationTemplateStatus.WITHDRAWN?null:root(state.root()),
                state.otherActive()==null?null:root(state.otherActive()));
    }
    public String stateDigest(State state) { return digest(state); }
    public String contentDigest(Content content) { return digest(content); }
    private void validateRoot(SecurityContext original,NativeMetadataOwner owner,Root selected) {
        if(selected==null || selected.selectedVersionId()==null) return;
        var actual=repository.findTemplateByAppIdAndCode(owner.appId(),selected.code()).orElseThrow(IamInitializationInstallationService::changed);
        var version=repository.findExactVersion(owner.appId(),actual.templateId(),selected.selectedVersionId()).orElseThrow(IamInitializationInstallationService::changed);
        if(version.status()!=IamTenantAppInitializationVersionStatus.PUBLISHED || version.publishedAt()==null) throw changed();
        validate(original,owner,export(original,owner,selected.code(),version.versionId()).content());
    }
    private void validate(SecurityContext original,NativeMetadataOwner owner,Content content) {
        if(encode(content).getBytes(StandardCharsets.UTF_8).length>1024*1024) throw changed();
        for(var grant:content.rolePermissionGrants()) {
            var permission=access.findPermissionByCode(original.tenantId(),owner.appId(),grant.permissionCode()).orElseThrow(IamInitializationInstallationService::changed);
            if(permission.status()!=IamPermissionStatus.ACTIVE || permission.appId()!=null && !permission.appId().equals(owner.appId())) throw changed();
        }
    }
    private List<IamTenantAppInitializationTemplateVersion> versions(Long app,IamTenantAppInitializationTemplate root) {
        if(root==null) return List.of();
        var versions=repository.listExactVersions(app,root.templateId());
        if(versions.size()>4096) throw changed();
        return versions;
    }
    private IamTenantAppInitializationTemplate replace(IamTenantAppInitializationTemplate current,Root desired,SecurityContext original) {
        if(!current.templateCode().equals(desired.code())) throw changed();
        return new IamTenantAppInitializationTemplate(current.templateId(),current.appId(),current.templateCode(),desired.name(),desired.status(),desired.selectedVersionId(),desired.description(),
                current.createdByType(),current.createdById(),original.actor().actorType(),original.actor().actorId(),current.createdAt(),clock.instant(),current.versionNo()+1);
    }
    private static Root root(IamTenantAppInitializationTemplate template) { return new Root(template.templateCode(),template.templateName(),template.description(),template.status(),template.activeVersionId()); }
    private static void requireOwner(SecurityContext original,NativeMetadataOwner owner,String action) {
        if(owner==null || !owner.scope().equals(MetadataScope.APP) || original==null || original.sessionId()==null || original.actor()==null
                || original.actor().actorType()!=PrincipalType.SYS_USER) throw changed();
        IamInitializationTargetAccess.require(original,owner.appId(),action);
    }
    private static void requirePrepared(SecurityContext original,Prepared prepared) {
        requireOwner(original,prepared.owner(),"write");
        if(!Objects.equals(original.appId(),prepared.entryAppId()) || !Objects.equals(original.tenantId(),prepared.operationTenantId())
                || !Objects.equals(original.sessionId(),prepared.sessionId()) || !Objects.equals(original.actor().actorId(),prepared.requestedBy())) throw changed();
    }
    private static NativeInstallationJournal.Key key(Prepared prepared) { return new NativeInstallationJournal.Key("IAM_INITIALIZATION_TEMPLATE",prepared.owner(),prepared.content().templateCode()); }
    public static String encode(Object value) { return JsonContractSupport.canonicalJson(JSON.valueToTree(value)); }
    public static String digest(Object value) { return Sha256Digests.bytes(encode(value).getBytes(StandardCharsets.UTF_8)); }
    public static <T> T decode(String value,Class<T> type) {
        try { return JSON.readValue(value,type); } catch(tools.jackson.core.JacksonException failure) { throw changed(); }
    }
    private static List<Object> scopeKey(String resource,Object type,String bindingType,String bindingId) {
        return java.util.Arrays.asList(resource,type,bindingType,bindingId);
    }
    private static void transaction() { if(!TransactionSynchronizationManager.isActualTransactionActive()) throw changed(); }
    private static void text(String value,int maximum) { if(value==null || value.isBlank() || !value.equals(value.trim()) || value.length()>maximum) throw changed(); }
    private static IllegalStateException changed() { return new IllegalStateException("IAM_INITIALIZATION_INSTALLATION_CHANGED"); }
}
