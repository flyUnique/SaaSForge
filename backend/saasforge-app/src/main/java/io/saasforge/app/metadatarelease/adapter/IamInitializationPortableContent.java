package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDataScopeGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.security.DataScopeType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Native roles and scopes with explicit target bindings; no source environment object identifiers. */
public record IamInitializationPortableContent(String templateCode,String templateName,String description,String versionDescription,
        List<IamTenantAppInitializationRoleDefinition> roles,List<Scope> dataScopes,List<PermissionGrant> permissionGrants,List<ScopeGrant> scopeGrants) {
    public record Scope(String resourceCode,DataScopeType scopeType,String bindingType,String bindingLogicalKey,String description) {
        public Scope { Objects.requireNonNull(resourceCode); Objects.requireNonNull(scopeType);
            if(bindingLogicalKey!=null && (bindingType==null || !bindingLogicalKey.matches("iam\\.scope\\.binding\\.[0-9]+"))) throw invalid(); }
    }
    public record PermissionGrant(String roleCode,String permissionLogicalKey) {
        public PermissionGrant { if(roleCode==null || permissionLogicalKey==null || !permissionLogicalKey.matches("iam\\.permission\\.[0-9]+")) throw invalid(); }
    }
    public record ScopeGrant(String roleCode,int scopeIndex) { public ScopeGrant { if(roleCode==null || scopeIndex<0) throw invalid(); } }
    public IamInitializationPortableContent {
        Objects.requireNonNull(templateCode); Objects.requireNonNull(templateName);
        roles=List.copyOf(roles);dataScopes=List.copyOf(dataScopes);permissionGrants=List.copyOf(permissionGrants);scopeGrants=List.copyOf(scopeGrants);
        for(int index=0;index<dataScopes.size();index++) if(dataScopes.get(index).bindingLogicalKey()!=null
                && !dataScopes.get(index).bindingLogicalKey().equals("iam.scope.binding."+index)) throw invalid();
        for(var grant:scopeGrants) if(grant.scopeIndex()>=dataScopes.size()) throw invalid();
        var keys=permissionGrants.stream().map(PermissionGrant::permissionLogicalKey).distinct().toList();
        for(int index=0;index<keys.size();index++) if(!keys.get(index).equals("iam.permission."+index)) throw invalid();
    }
    public static IamInitializationPortableContent from(IamInitializationInstallationService.Content source) {
        Map<String,String> permissions=new LinkedHashMap<>();
        var grants=source.rolePermissionGrants().stream().map(grant->new PermissionGrant(grant.roleCode(),
                permissions.computeIfAbsent(grant.permissionCode(),key->"iam.permission."+permissions.size()))).toList();
        var scopes=java.util.stream.IntStream.range(0,source.dataScopes().size()).mapToObj(index->{ var scope=source.dataScopes().get(index);
            return new Scope(scope.resourceCode(),scope.scopeType(),scope.bindingType(),scope.bindingId()==null?null:"iam.scope.binding."+index,scope.description()); }).toList();
        var scopeGrants=source.roleDataScopeGrants().stream().map(grant->{
            int index=java.util.stream.IntStream.range(0,source.dataScopes().size()).filter(i->{var scope=source.dataScopes().get(i);
                return scope.resourceCode().equals(grant.resourceCode()) && scope.scopeType()==grant.scopeType()
                        && Objects.equals(scope.bindingType(),grant.bindingType()) && Objects.equals(scope.bindingId(),grant.bindingId());}).findFirst().orElseThrow(IamInitializationPortableContent::invalid);
            return new ScopeGrant(grant.roleCode(),index);
        }).toList();
        return new IamInitializationPortableContent(source.templateCode(),source.templateName(),source.description(),source.versionDescription(),source.roles(),scopes,grants,scopeGrants);
    }
    public Map<String,BindingValue.Kind> bindingSlots() {
        Map<String,BindingValue.Kind> result=new LinkedHashMap<>();
        permissionGrants.forEach(grant->result.put(grant.permissionLogicalKey(),BindingValue.Kind.PERMISSION));
        dataScopes.stream().filter(scope->scope.bindingLogicalKey()!=null).forEach(scope->result.put(scope.bindingLogicalKey(),BindingValue.Kind.BUSINESS_REFERENCE));
        return Map.copyOf(result);
    }
    public IamInitializationInstallationService.Content toDefinition(Map<String,BindingValue> bindings) {
        if(!bindings.keySet().equals(bindingSlots().keySet())) throw invalid();
        var scopes=dataScopes.stream().map(scope->{ String bindingId=null;
            if(scope.bindingLogicalKey()!=null) {
                if(!(bindings.get(scope.bindingLogicalKey()) instanceof BindingValue.BusinessReference selected)
                        || !selected.namespace().equals(scope.bindingType()) || !selected.schemaDigest().equals(scopeSchema(scope))) throw invalid();
                bindingId=selected.key();
            }
            return new IamTenantAppInitializationDataScopeDefinition(scope.resourceCode(),scope.scopeType(),scope.bindingType(),bindingId,scope.description());
        }).toList();
        var permissions=permissionGrants.stream().map(grant->{
            if(!(bindings.get(grant.permissionLogicalKey()) instanceof BindingValue.PermissionReference selected)
                    || selected.kind()!=BindingValue.Kind.PERMISSION || selected.owner().scope().equals(MetadataScope.TENANT)) throw invalid();
            return new IamTenantAppInitializationRolePermissionGrantDefinition(grant.roleCode(),selected.code());
        }).toList();
        var grants=scopeGrants.stream().map(grant->{var scope=scopes.get(grant.scopeIndex());
            return new IamTenantAppInitializationRoleDataScopeGrantDefinition(grant.roleCode(),scope.resourceCode(),scope.scopeType(),scope.bindingType(),scope.bindingId());}).toList();
        return new IamInitializationInstallationService.Content(templateCode,templateName,description,versionDescription,roles,scopes,permissions,grants);
    }
    public static String scopeSchema(Scope scope) {
        return new PortableArtifactJson().digestValue(Map.of("schemaVersion",1,"resourceCode",scope.resourceCode(),"scopeType",scope.scopeType(),"bindingType",scope.bindingType()));
    }
    public static IamInitializationPortableContent decode(String value) { return IamInitializationInstallationService.decode(value,IamInitializationPortableContent.class); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("IAM_INITIALIZATION_PORTABLE_INVALID"); }
}
