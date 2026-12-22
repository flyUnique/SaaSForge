package io.saasforge.sandbox.application.config;

import io.saasforge.metadata.MetadataScope;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Fixed native business versions stay immutable. Preparation validates definitions without publishing or enabling them. */
public final class SandboxConfigurationInstallationService {
    public enum Type { SANDBOX_TEMPLATE, SANDBOX_PROFILE, SANDBOX_PROVIDER_ROUTE }
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({@JsonSubTypes.Type(value=Template.class,name="TEMPLATE"),@JsonSubTypes.Type(value=Profile.class,name="PROFILE"),
            @JsonSubTypes.Type(value=ProviderRoute.class,name="PROVIDER_ROUTE")})
    public sealed interface Content permits Template, Profile, ProviderRoute {
        String code(); int version(); boolean enabled(); Type type(); Content enabled(boolean enabled);
    }
    public record Template(String code,int version,String templateSnapshot,boolean enabled) implements Content {
        public Template { identity(code,version);Objects.requireNonNull(templateSnapshot); }
        public Type type() { return Type.SANDBOX_TEMPLATE; }
        public Content enabled(boolean value) { return new Template(code,version,templateSnapshot,value); }
    }
    public record Profile(String code,int version,long ttlSeconds,boolean networkAllowed,boolean backgroundProcessAllowed,boolean enabled) implements Content {
        public Profile { identity(code,version);if(ttlSeconds<1) throw invalid(); }
        public Type type() { return Type.SANDBOX_PROFILE; }
        public Content enabled(boolean value) { return new Profile(code,version,ttlSeconds,networkAllowed,backgroundProcessAllowed,value); }
    }
    public record ProviderRoute(String code,int version,MetadataScope templateScope,String templateCode,int templateVersion,
            String providerCode,String protocolVersion,String routeSnapshot,boolean enabled) implements Content {
        public ProviderRoute { identity(code,version);identity(templateCode,templateVersion);Objects.requireNonNull(templateScope);
            Objects.requireNonNull(providerCode);Objects.requireNonNull(protocolVersion);Objects.requireNonNull(routeSnapshot); }
        public Type type() { return Type.SANDBOX_PROVIDER_ROUTE; }
        public Content enabled(boolean value) { return new ProviderRoute(code,version,templateScope,templateCode,templateVersion,providerCode,protocolVersion,routeSnapshot,value); }
    }
    public record Projection(Content content) { }
    public record State(Long id,long counter,Content content,String nativeRecordDigest,boolean withdrawn) { }
    public record Prepared(NativeMetadataOwner owner,NativeInstallationReference reference,Content content,String baselineDigest,String dependenciesDigest,
            Long entryAppId,Long operationTenantId,Long sessionId,Long requestedBy,Long credentialSourceRouteId) { }
    public record Applied(Prepared prepared,State before,State after) { }
    public record Source(Long id,long counter,Content content,String nativeRecordDigest) { }
    private static final ObjectMapper JSON=JsonContractSupport.strictMapper();
    private final SandboxConfigurationRepository repository;
    private final SandboxConfigurationService configurations;
    private final MetadataOwnerAuthorizationPort authority;
    private final NativeInstallationJournal journal;
    public SandboxConfigurationInstallationService(SandboxConfigurationRepository repository,SandboxConfigurationService configurations,
            MetadataOwnerAuthorizationPort authority,NativeInstallationJournal journal) {
        this.repository=Objects.requireNonNull(repository);this.configurations=Objects.requireNonNull(configurations);
        this.authority=Objects.requireNonNull(authority);this.journal=Objects.requireNonNull(journal);
    }
    public Prepared prepare(SecurityContext original,NativeMetadataOwner owner,NativeInstallationReference reference,Content content) {
        return prepare(original,owner,reference,content,null);
    }
    public Prepared prepare(SecurityContext original,NativeMetadataOwner owner,NativeInstallationReference reference,Content content,
            Long credentialSourceRouteId) {
        var normalized=validate(original,owner,content,credentialSourceRouteId);var before=inspect(original,owner,normalized);
        return new Prepared(owner,Objects.requireNonNull(reference),normalized,digest(before),dependenciesDigest(owner,normalized),
                original.appId(),original.tenantId(),original.sessionId(),original.actor().actorId(),credentialSourceRouteId);
    }
    public Content validate(SecurityContext original,NativeMetadataOwner owner,Content content) {
        return validate(original,owner,content,null);
    }
    public Content validate(SecurityContext original,NativeMetadataOwner owner,Content content,Long credentialSourceRouteId) {
        requireOwner(original,owner,"sandbox:config:manage");Objects.requireNonNull(content);
        var actor=actor(original);var scope=scope(owner);
        return switch(content) {
            case Template template -> {
                var definition=configurations.validateTemplateDefinition(new SandboxConfigurationService.PublishTemplateCommand(original.appId(),scope,
                        template.code(),template.version(),template.templateSnapshot(),template.enabled(),0L,actor));
                yield new Template(definition.code(),definition.version(),definition.templateSnapshot(),definition.enabled());
            }
            case Profile profile -> {
                configurations.validateProfileDefinition(new SandboxConfigurationService.PublishProfileCommand(original.appId(),scope,profile.code(),profile.version(),
                        profile.ttlSeconds(),profile.networkAllowed(),profile.backgroundProcessAllowed(),profile.enabled(),0L,actor));yield profile;
            }
            case ProviderRoute route -> {
                var credential=selectCredential(original,owner,route,credentialSourceRouteId,false);
                var definition=configurations.validateProviderRouteDefinition(routeCommand(original,owner,route,0L,credential));
                yield new ProviderRoute(definition.code(),definition.version(),definition.templateScope(),definition.templateCode(),definition.templateVersion(),
                        definition.providerCode(),definition.protocolVersion(),definition.routeSnapshot(),definition.enabled());
            }
        };
    }
    public State inspect(SecurityContext original,NativeMetadataOwner owner,Content identity) {
        requireOwner(original,owner,"sandbox:config:read");Objects.requireNonNull(identity);
        var raw=rawState(owner,identity.type(),identity.code(),identity.version());
        boolean withdrawn=raw.id()!=null && journal.findRestorationByState(key(owner,identity),raw.nativeRecordDigest())
                .map(fact->readProjection(fact.afterProjectionJson()).content()==null).orElse(false);
        return new State(raw.id(),raw.counter(),raw.content(),raw.nativeRecordDigest(),withdrawn);
    }
    public Projection projection(State state) { return new Projection(state.withdrawn()?null:state.content()); }
    public State lock(SecurityContext original,Prepared prepared) {
        requirePrepared(original,prepared);transaction();journal.lock(key(prepared.owner(),prepared.content()));
        if(prepared.content() instanceof ProviderRoute route) {
            Long templateApp=route.templateScope()==MetadataScope.APP?prepared.owner().appId():null;
            repository.lockTemplate(route.templateScope(),templateApp,route.templateCode(),route.templateVersion()).orElseThrow(SandboxConfigurationInstallationService::invalid);
        }
        if(!prepared.dependenciesDigest().equals(dependenciesDigest(prepared.owner(),prepared.content()))) throw invalid();
        return inspect(original,prepared.owner(),prepared.content());
    }
    public Applied publish(SecurityContext original,Prepared prepared,State expected) {
        var before=lock(original,prepared);
        if(!before.equals(expected) || !prepared.baselineDigest().equals(digest(before))) throw invalid();
        var content=validate(original,prepared.owner(),prepared.content(),prepared.credentialSourceRouteId());
        publishContent(original,prepared.owner(),content,before.id()==null?0L:before.counter(),prepared.credentialSourceRouteId());
        var after=inspect(original,prepared.owner(),content);if(!projection(after).equals(new Projection(content))) throw invalid();
        journal.append(original,new NativeInstallationJournal.Fact(key(prepared.owner(),content),prepared.reference(),after.id(),NativeInstallationJournal.Action.INSTALL,
                encode(projection(before)),encode(projection(after)),after.nativeRecordDigest()));
        return new Applied(prepared,before,after);
    }
    public Projection installationBeforeProjection(SecurityContext original,Prepared prepared,Long installedId) {
        requirePrepared(original,prepared);return readProjection(journal.findInstallation(key(prepared.owner(),prepared.content()),prepared.reference(),installedId)
                .orElseThrow(SandboxConfigurationInstallationService::invalid).beforeProjectionJson());
    }
    public void validateRestoration(SecurityContext original,Prepared prepared,Long installedId,State current,Projection desired) {
        requirePrepared(original,prepared);Objects.requireNonNull(desired);
        var fact=journal.findInstallation(key(prepared.owner(),prepared.content()),prepared.reference(),installedId).orElseThrow(SandboxConfigurationInstallationService::invalid);
        if(!Objects.equals(current.id(),installedId) || !fact.afterStateDigest().equals(current.nativeRecordDigest())
                || !fact.beforeProjectionJson().equals(encode(desired))) throw invalid();
        if(desired.content()!=null) {
            if(!sameIdentity(desired.content(),prepared.content())) throw invalid();
            validate(original,prepared.owner(),desired.content());
        }
    }
    public State restore(SecurityContext original,Prepared prepared,Long installedId,State expected,Projection desired) {
        var before=lock(original,prepared);if(!before.equals(expected)) throw invalid();
        validateRestoration(original,prepared,installedId,before,desired);
        var content=desired.content()==null?Objects.requireNonNull(before.content()).enabled(false):desired.content();
        publishContent(original,prepared.owner(),content,before.counter(),null);
        var after=rawState(prepared.owner(),content.type(),content.code(),content.version());
        journal.append(original,new NativeInstallationJournal.Fact(key(prepared.owner(),content),prepared.reference(),installedId,NativeInstallationJournal.Action.RESTORE,
                encode(projection(before)),encode(desired),after.nativeRecordDigest()));
        var selected=inspect(original,prepared.owner(),content);if(!projection(selected).equals(desired)) throw invalid();return selected;
    }
    public Source export(SecurityContext original,NativeMetadataOwner owner,Type type,String code,Long id) {
        requireOwner(original,owner,"sandbox:config:read");Objects.requireNonNull(type);Objects.requireNonNull(id);
        var state=switch(type) {
            case SANDBOX_TEMPLATE -> repository.findTemplateHistory(scope(owner),owner.appId(),code,id).map(SandboxConfigurationInstallationService::state);
            case SANDBOX_PROFILE -> repository.findProfileHistory(scope(owner),owner.appId(),code,id).map(SandboxConfigurationInstallationService::state);
            case SANDBOX_PROVIDER_ROUTE -> repository.findProviderRouteHistory(scope(owner),owner.appId(),code,id).map(SandboxConfigurationInstallationService::state);
        };
        var row=state.orElseThrow(SandboxConfigurationInstallationService::invalid);return new Source(row.id(),row.counter(),row.content(),row.nativeRecordDigest());
    }
    public Source exportVersion(SecurityContext original,NativeMetadataOwner owner,Type type,String code,int version) {
        requireOwner(original,owner,"sandbox:config:read");identity(code,version);var row=rawState(owner,type,code,version);
        if(row.id()==null) throw invalid();return new Source(row.id(),row.counter(),row.content(),row.nativeRecordDigest());
    }
    private State rawState(NativeMetadataOwner owner,Type type,String code,int version) {
        identity(code,version);return switch(type) {
            case SANDBOX_TEMPLATE -> repository.findTemplate(scope(owner),owner.appId(),code,version).map(SandboxConfigurationInstallationService::state).orElseGet(SandboxConfigurationInstallationService::absent);
            case SANDBOX_PROFILE -> repository.findProfile(scope(owner),owner.appId(),code,version).map(SandboxConfigurationInstallationService::state).orElseGet(SandboxConfigurationInstallationService::absent);
            case SANDBOX_PROVIDER_ROUTE -> repository.findProviderRoute(scope(owner),owner.appId(),code,version).map(SandboxConfigurationInstallationService::state).orElseGet(SandboxConfigurationInstallationService::absent);
        };
    }
    private String dependenciesDigest(NativeMetadataOwner owner,Content content) {
        if(!(content instanceof ProviderRoute route)) return digest("NO_CONFIGURATION_DEPENDENCIES");
        Long templateApp=route.templateScope()==MetadataScope.APP?owner.appId():null;
        var template=repository.findTemplate(route.templateScope(),templateApp,route.templateCode(),route.templateVersion()).orElseThrow(SandboxConfigurationInstallationService::invalid);
        return digest(java.util.Map.of("template",template,"provider",configurations.providerDeclarationDigest(route.providerCode(),route.protocolVersion())));
    }
    private void publishContent(SecurityContext original,NativeMetadataOwner owner,Content content,long counter,Long credentialSourceRouteId) {
        requireOwner(original,owner,"sandbox:config:manage");var actor=actor(original);var scope=scope(owner);
        switch(content) {
            case Template template -> configurations.publishTemplate(new SandboxConfigurationService.PublishTemplateCommand(original.appId(),scope,
                    template.code(),template.version(),template.templateSnapshot(),template.enabled(),counter,actor));
            case Profile profile -> configurations.publishProfile(new SandboxConfigurationService.PublishProfileCommand(original.appId(),scope,profile.code(),profile.version(),
                    profile.ttlSeconds(),profile.networkAllowed(),profile.backgroundProcessAllowed(),profile.enabled(),counter,actor));
            case ProviderRoute route -> configurations.publishProviderRoute(routeCommand(original,owner,route,counter,
                    selectCredential(original,owner,route,credentialSourceRouteId,true)));
        }
    }
    private Long selectCredential(SecurityContext manager,NativeMetadataOwner owner,ProviderRoute route,Long sourceRouteId,boolean lock) {
        return sourceRouteId==null ? null : configurations.selectCredentialFromPublishedRoute(manager,scope(owner),sourceRouteId,
                route.providerCode(),route.protocolVersion(),route.routeSnapshot(),lock);
    }
    private static SandboxConfigurationService.PublishProviderRouteCommand routeCommand(SecurityContext original,NativeMetadataOwner owner,
            ProviderRoute route,long counter,Long credentialId) {
        return new SandboxConfigurationService.PublishProviderRouteCommand(original.appId(),scope(owner),route.code(),route.version(),route.templateScope(),route.templateCode(),
                route.templateVersion(),route.providerCode(),route.protocolVersion(),route.routeSnapshot(),route.enabled(),counter,actor(original),original,credentialId);
    }
    private static State state(SandboxConfigurationRepository.SandboxTemplateRow row) {
        return new State(row.id(),row.versionNo(),new Template(row.code(),row.version(),row.templateSnapshot(),row.enabled()),digest(row),false);
    }
    private static State state(SandboxConfigurationRepository.SandboxProfileRow row) {
        return new State(row.id(),row.versionNo(),new Profile(row.code(),row.version(),row.ttlSeconds(),row.networkAllowed(),row.backgroundProcessAllowed(),row.enabled()),digest(row),false);
    }
    private static State state(SandboxConfigurationRepository.SandboxProviderRouteRow row) {
        return new State(row.id(),row.versionNo(),new ProviderRoute(row.code(),row.version(),row.templateScope(),row.templateCode(),row.templateVersion(),row.providerCode(),row.protocolVersion(),row.routeSnapshot(),row.enabled()),digest(row),false);
    }
    private static State absent() { return new State(null,0L,null,digest("ABSENT_NATIVE_CONFIGURATION"),false); }
    private void requireOwner(SecurityContext original,NativeMetadataOwner owner,String permission) {
        if(original==null || original.actor()==null || original.actor().actorType()!=PrincipalType.SYS_USER || original.sessionId()==null
                || !java.util.Set.of(MetadataScope.APP,MetadataScope.GLOBAL).contains(owner.scope()) || owner.appId()!=null && !owner.appId().equals(original.appId())) throw invalid();
        var allowed=authority.requireAllowed(original,owner,permission);if(!allowed.owner().equals(owner) || !allowed.superAdministrator()) throw invalid();
    }
    private void requirePrepared(SecurityContext original,Prepared prepared) {
        requireOwner(original,prepared.owner(),"sandbox:config:manage");
        if(!Objects.equals(original.appId(),prepared.entryAppId()) || !Objects.equals(original.tenantId(),prepared.operationTenantId())
                || !Objects.equals(original.sessionId(),prepared.sessionId()) || !Objects.equals(original.actor().actorId(),prepared.requestedBy())) throw invalid();
    }
    private static NativeInstallationJournal.Key key(NativeMetadataOwner owner,Content content) {
        return new NativeInstallationJournal.Key(content.type().name(),owner,content.code()+":"+content.version());
    }
    private static MetadataScope scope(NativeMetadataOwner owner) { return owner.scope(); }
    private static SandboxConfigurationService.SandboxConfigActor actor(SecurityContext original) { return new SandboxConfigurationService.SandboxConfigActor(original.actor().actorType(),original.actor().actorId()); }
    private static boolean sameIdentity(Content left,Content right) {return left.type()==right.type() && left.code().equals(right.code()) && left.version()==right.version();}
    private static void identity(String code,int version) { if(code==null || !code.matches("[A-Za-z][A-Za-z0-9._-]{0,127}") || version<1) throw invalid(); }
    public static String encode(Object value) { return JsonContractSupport.canonicalJson(JSON.valueToTree(value)); }
    public static String digest(Object value) { return Sha256Digests.bytes(encode(value).getBytes(StandardCharsets.UTF_8)); }
    private static Projection readProjection(String value) {
        try { return JSON.readValue(value,Projection.class); }
        catch(tools.jackson.core.JacksonException exception) { throw invalid(); }
    }
    private static void transaction() { if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw invalid(); }
    private static IllegalStateException invalid() { return new IllegalStateException("SANDBOX_CONFIGURATION_INSTALLATION_INVALID"); }
}
