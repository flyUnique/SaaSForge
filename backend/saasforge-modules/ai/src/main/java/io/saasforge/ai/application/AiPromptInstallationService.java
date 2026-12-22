package io.saasforge.ai.application;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiPromptInstallationRepository;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated portable preparation and exact native dual-row publication; restoration creates a new prompt version. */
public final class AiPromptInstallationService {
    private static final ObjectMapper JSON=JsonContractSupport.strictMapper().rebuild().findAndAddModules().build();
    public enum ConfigurationBoundary { CURRENT_USE_CASE_AT_EXPORT }
    public record UseCaseDefinition(String useCaseCode,AiExecutionMode executionMode,boolean allowRawInput,
            String requiredSensitivePermission,String modelProfileCode,boolean enabled) {
        public UseCaseDefinition {
            text(useCaseCode,128);Objects.requireNonNull(executionMode);text(modelProfileCode,128);
            if(allowRawInput) text(requiredSensitivePermission,256);
            else if(requiredSensitivePermission!=null) text(requiredSensitivePermission,256);
        }
        public static UseCaseDefinition from(AiUseCase value){return new UseCaseDefinition(value.useCaseCode(),value.executionMode(),value.allowRawInput(),
                value.requiredSensitivePermission(),value.modelProfileCode(),value.enabled());}
    }
    public record PromptDefinition(String systemPromptTemplate,String userPromptTemplate,String variableSchemaJson,String outputJsonSchema,
            BigDecimal temperature,int maxOutputTokens) {
        public PromptDefinition {
            text(systemPromptTemplate,262144);text(userPromptTemplate,262144);
            variableSchemaJson=schema(variableSchemaJson);outputJsonSchema=schema(outputJsonSchema);Objects.requireNonNull(temperature);
            if(temperature.compareTo(BigDecimal.ZERO)<0 || temperature.compareTo(new BigDecimal("2"))>0 || maxOutputTokens<1) throw changed();
        }
        public static PromptDefinition from(AiPromptTemplate value){return new PromptDefinition(value.systemPromptTemplate(),value.userPromptTemplate(),
                value.variableSchemaJson(),value.outputJsonSchema(),value.temperature(),value.maxOutputTokens());}
    }
    public record Content(UseCaseDefinition useCase,PromptDefinition prompt) { public Content {Objects.requireNonNull(useCase);Objects.requireNonNull(prompt);} }
    public record UnpublishedConfiguration(UseCaseDefinition definition,int selectedOrdinal) {
        public UnpublishedConfiguration {Objects.requireNonNull(definition);if(selectedOrdinal<1) throw changed();}
    }
    public record Projection(Content content,UnpublishedConfiguration unpublishedConfiguration,String modelDigest) {
        public Projection {
            if(content!=null && unpublishedConfiguration!=null || (content!=null || unpublishedConfiguration!=null)!=(modelDigest!=null)) throw changed();
        }
    }
    public record State(AiUseCase useCase,AiPromptInstallationRepository.History history,AiPromptTemplate selectedPrompt,boolean withdrawn,String modelDigest) { }
    public record Prepared(NativeMetadataOwner owner,NativeInstallationReference reference,Content content,String baselineDigest,String targetModelDigest,
            Long entryAppId,Long operationTenantId,Long sessionId,Long requestedBy) { }
    public record Source(AiPromptTemplate prompt,AiUseCase currentUseCase,Content content,ConfigurationBoundary boundary,String promptDigest,String configurationDigest) { }
    public record Applied(Prepared prepared,State before,State after,AiPromptTemplate prompt) { }
    private final AiUseCaseRepository useCases;
    private final AiPromptTemplateRepository templates;
    private final AiPromptInstallationRepository installation;
    private final AiModelProfileRegistry models;
    private final MetadataOwnerAuthorizationPort authorization;
    private final NativeInstallationJournal journal;
    private final Clock clock;
    public AiPromptInstallationService(AiUseCaseRepository useCases,AiPromptTemplateRepository templates,AiPromptInstallationRepository installation,
            AiModelProfileRegistry models,MetadataOwnerAuthorizationPort authorization,NativeInstallationJournal journal,Clock clock){
        this.useCases=Objects.requireNonNull(useCases);this.templates=Objects.requireNonNull(templates);this.installation=Objects.requireNonNull(installation);
        this.models=Objects.requireNonNull(models);this.authorization=Objects.requireNonNull(authorization);this.journal=Objects.requireNonNull(journal);this.clock=Objects.requireNonNull(clock);
    }
    public void validateDefinition(SecurityContext original,NativeMetadataOwner owner,Content content){
        Objects.requireNonNull(content);
        if(encode(content).getBytes(StandardCharsets.UTF_8).length>1024*1024) throw changed();
        var model=validateConfiguration(original,owner,content.useCase());
        if(content.prompt().maxOutputTokens()>model.maxOutputTokens()) throw changed();

    }
    private io.saasforge.ai.core.AiModelProfile validateConfiguration(SecurityContext original,NativeMetadataOwner owner,UseCaseDefinition configuration){
        requireOwner(original,owner,"ai:use-case:publish");
        if(configuration.allowRawInput() && !original.hasExplicitPermission(configuration.requiredSensitivePermission())) throw changed();
        return models.resolve(owner.appId(), configuration.modelProfileCode());
    }
    public Prepared prepare(SecurityContext original,NativeMetadataOwner owner,NativeInstallationReference reference,Content content){
        validateDefinition(original,owner,content);var before=inspect(original,owner,content.useCase().useCaseCode());
        return new Prepared(owner,Objects.requireNonNull(reference),content,stateDigest(before),modelDigest(owner.appId(), content.useCase()),original.appId(),original.tenantId(),original.sessionId(),original.actor().actorId());
    }
    public State inspect(SecurityContext original,NativeMetadataOwner owner,String code){
        requireOwner(original,owner,"ai:use-case:read");text(code,128);
        var root=useCases.findByScope(owner.appId(),owner.tenantId(),code).orElse(null);
        var history=installation.history(owner,code);boolean withdrawn=root!=null && installation.withdrawn(owner,code,root.id(),root.versionNo());
        var selected=root==null || withdrawn?null:templates.findByScope(owner.appId(),owner.tenantId(),code,root.activeTemplateVersion()).filter(value->value.status()==AiPromptTemplate.Status.ACTIVE).orElse(null);
        if(selected==null && root!=null && !withdrawn && owner.scope().equals(MetadataScope.TENANT)) {
            selected=templates.findByScope(owner.appId(),null,code,root.activeTemplateVersion()).filter(value->value.status()==AiPromptTemplate.Status.ACTIVE).orElse(null);
        }
        return new State(root,history,selected,withdrawn,root==null?null:modelDigest(owner.appId(), UseCaseDefinition.from(root)));
    }
    public State lock(SecurityContext original,Prepared prepared){
        requirePrepared(original,prepared);transaction();journal.lock(key(prepared));
        useCases.findByScopeForUpdate(prepared.owner().appId(),prepared.owner().tenantId(),prepared.content().useCase().useCaseCode());
        var current=inspect(original,prepared.owner(),prepared.content().useCase().useCaseCode());
        if(current.selectedPrompt()!=null && prepared.owner().scope().equals(MetadataScope.TENANT) && current.selectedPrompt().tenantId()==null) {
            installation.lockInheritedPrompt(prepared.owner().appId(),prepared.content().useCase().useCaseCode(),current.selectedPrompt().id());
            current=inspect(original,prepared.owner(),prepared.content().useCase().useCaseCode());
        }
        return current;
    }
    public Projection projection(State state){
        if(state.useCase()==null || state.withdrawn()) return new Projection(null,null,null);
        var selected=state.selectedPrompt();
        if(selected==null) return new Projection(null,new UnpublishedConfiguration(UseCaseDefinition.from(state.useCase()),state.useCase().activeTemplateVersion()),state.modelDigest());
        return new Projection(new Content(UseCaseDefinition.from(state.useCase()),PromptDefinition.from(selected)),null,state.modelDigest());
    }
    public Applied publish(SecurityContext original,Prepared prepared,State expected){
        var before=lock(original,prepared);
        if(!before.equals(expected) || !prepared.baselineDigest().equals(stateDigest(before)) || !prepared.targetModelDigest().equals(modelDigest(prepared.owner().appId(), prepared.content().useCase()))) throw changed();
        validateDefinition(original,prepared.owner(),prepared.content());var previous=projection(before);
        var prompt=publishContent(original,prepared.owner(),prepared.content(),before);
        var after=inspect(original,prepared.owner(),prepared.content().useCase().useCaseCode());
        if(!projection(after).content().equals(prepared.content())) throw changed();
        journal.append(original,new NativeInstallationJournal.Fact(key(prepared),prepared.reference(),prompt.id(),NativeInstallationJournal.Action.INSTALL,
                encode(previous),encode(projection(after)),stateDigest(after)));
        return new Applied(prepared,before,after,prompt);
    }
    public Source export(SecurityContext original,NativeMetadataOwner owner,String code,Long promptId){
        requireOwner(original,owner,"ai:use-case:read");
        var prompt=templates.findExactById(owner.appId(),owner.tenantId(),code,promptId).orElseThrow(AiPromptInstallationService::changed);
        if(prompt.status()!=AiPromptTemplate.Status.ACTIVE && prompt.status()!=AiPromptTemplate.Status.RETIRED) throw changed();
        var current=useCases.findByScope(owner.appId(),owner.tenantId(),code).orElseThrow(AiPromptInstallationService::changed);
        var config=UseCaseDefinition.from(current);var definition=PromptDefinition.from(prompt);
        return new Source(prompt,current,new Content(config,definition),ConfigurationBoundary.CURRENT_USE_CASE_AT_EXPORT,digest(definition),digest(config));
    }
    public Source exportVersion(SecurityContext original,NativeMetadataOwner owner,String code,int ordinal){
        requireOwner(original,owner,"ai:use-case:read");
        var prompt=templates.findByScope(owner.appId(),owner.tenantId(),code,ordinal).orElseThrow(AiPromptInstallationService::changed);
        return export(original,owner,code,prompt.id());
    }
    public void validateRestoration(SecurityContext original,Prepared prepared,Long installedId,State current,Projection desired){
        requirePrepared(original,prepared);var fact=journal.findInstallation(key(prepared),prepared.reference(),installedId).orElseThrow(AiPromptInstallationService::changed);
        if(!fact.afterStateDigest().equals(stateDigest(current)) || !fact.beforeProjectionJson().equals(encode(desired)) || current.useCase()==null
                || !Objects.equals(current.history().activeId(),installedId) || current.selectedPrompt()==null || !current.selectedPrompt().id().equals(installedId)) throw changed();
        if(desired.content()!=null){validateDefinition(original,prepared.owner(),desired.content());if(!desired.modelDigest().equals(modelDigest(prepared.owner().appId(), desired.content().useCase()))) throw changed();}
        if(desired.unpublishedConfiguration()!=null){var configuration=desired.unpublishedConfiguration().definition();validateConfiguration(original,prepared.owner(),configuration);
            if(!desired.modelDigest().equals(modelDigest(prepared.owner().appId(), configuration))) throw changed();}
    }
    public Projection installationBeforeProjection(SecurityContext original,Prepared prepared,Long installedId){
        requirePrepared(original,prepared);var fact=journal.findInstallation(key(prepared),prepared.reference(),installedId).orElseThrow(AiPromptInstallationService::changed);
        return decode(fact.beforeProjectionJson(),Projection.class);
    }
    public State restore(SecurityContext original,Prepared prepared,Long installedId,State expected,Projection desired){
        var current=lock(original,prepared);if(!current.equals(expected)) throw changed();validateRestoration(original,prepared,installedId,current,desired);
        State after;
        if(desired.unpublishedConfiguration()!=null){
            retireActive(original,current);var root=current.useCase();var author=desired.unpublishedConfiguration();var configuration=author.definition();
            useCases.update(new AiUseCase(root.id(),root.appId(),root.tenantId(),root.useCaseCode(),configuration.executionMode(),configuration.allowRawInput(),
                    configuration.requiredSensitivePermission(),configuration.modelProfileCode(),author.selectedOrdinal(),configuration.enabled(),root.createdBy(),original.actor().actorId(),root.createdAt(),clock.instant(),root.versionNo()));
            after=inspect(original,prepared.owner(),prepared.content().useCase().useCaseCode());
            if(!projection(after).equals(desired)) throw changed();
            journal.append(original,new NativeInstallationJournal.Fact(key(prepared),prepared.reference(),installedId,NativeInstallationJournal.Action.RESTORE,
                    encode(projection(current)),encode(projection(after)),stateDigest(after)));
        }else if(desired.content()==null){
            retireActive(original,current);var root=current.useCase();
            useCases.update(new AiUseCase(root.id(),root.appId(),root.tenantId(),root.useCaseCode(),root.executionMode(),root.allowRawInput(),root.requiredSensitivePermission(),
                    root.modelProfileCode(),root.activeTemplateVersion(),false,root.createdBy(),original.actor().actorId(),root.createdAt(),clock.instant(),root.versionNo()));
            var persisted=inspect(original,prepared.owner(),prepared.content().useCase().useCaseCode());
            after=new State(persisted.useCase(),persisted.history(),null,true,persisted.modelDigest());
            var actionId=journal.append(original,new NativeInstallationJournal.Fact(key(prepared),prepared.reference(),installedId,NativeInstallationJournal.Action.RESTORE,
                    encode(projection(current)),encode(desired),stateDigest(after)));
            installation.markWithdrawn(prepared.owner(),prepared.content().useCase().useCaseCode(),after.useCase().id(),after.useCase().versionNo(),actionId);
        }else{
            publishContent(original,prepared.owner(),desired.content(),current);
            after=inspect(original,prepared.owner(),prepared.content().useCase().useCaseCode());
            if(!projection(after).equals(desired)) throw changed();
            journal.append(original,new NativeInstallationJournal.Fact(key(prepared),prepared.reference(),installedId,NativeInstallationJournal.Action.RESTORE,
                    encode(projection(current)),encode(projection(after)),stateDigest(after)));
        }
        return inspect(original,prepared.owner(),prepared.content().useCase().useCaseCode());
    }
    private AiPromptTemplate publishContent(SecurityContext original,NativeMetadataOwner owner,Content content,State before){
        transaction();var definition=content.prompt();var configuration=content.useCase();var at=clock.instant();var actor=original.actor().actorId();
        int ordinal=Math.addExact(before.history().maximumOrdinal(),1);
        if(ordinal<1) throw changed();retireActive(original,before);
        var prompt=new AiPromptTemplate(MybatisPlusIdGenerator.nextId(),owner.appId(),owner.tenantId(),configuration.useCaseCode(),ordinal,definition.systemPromptTemplate(),
                definition.userPromptTemplate(),definition.variableSchemaJson(),definition.outputJsonSchema(),definition.temperature(),definition.maxOutputTokens(),AiPromptTemplate.Status.ACTIVE,
                actor,actor,at,at,0L);
        templates.insert(prompt);
        var old=before.useCase();
        var selected=new AiUseCase(old==null?MybatisPlusIdGenerator.nextId():old.id(),owner.appId(),owner.tenantId(),configuration.useCaseCode(),configuration.executionMode(),
                configuration.allowRawInput(),configuration.requiredSensitivePermission(),configuration.modelProfileCode(),ordinal,configuration.enabled(),old==null?actor:old.createdBy(),actor,
                old==null?at:old.createdAt(),at,old==null?0L:old.versionNo());
        if(old==null) useCases.insert(selected);else useCases.update(selected);
        return templates.findExactById(owner.appId(),owner.tenantId(),configuration.useCaseCode(),prompt.id()).orElseThrow(AiPromptInstallationService::changed);
    }
    private void retireActive(SecurityContext original,State state){
        if(state.history().activeId()==null) return;
        var owner=state.history().owner();
        var active=templates.findExactById(owner.appId(),owner.tenantId(),state.history().code(),state.history().activeId())
                .filter(value->value.status()==AiPromptTemplate.Status.ACTIVE).orElseThrow(AiPromptInstallationService::changed);
        templates.update(active.retire(original.actor().actorId(),clock.instant()));
    }
    private void requireOwner(SecurityContext original,NativeMetadataOwner owner,String permission){
        if(original==null || original.sessionId()==null || original.actor()==null || original.actor().actorType()!=PrincipalType.SYS_USER
                || owner==null || !owner.scope().equals(MetadataScope.APP) && !owner.scope().equals(MetadataScope.TENANT)) throw changed();
        authorization.requireAllowed(original,owner,permission);
    }
    private void requirePrepared(SecurityContext original,Prepared prepared){
        requireOwner(original,prepared.owner(),"ai:use-case:publish");
        if(!Objects.equals(original.appId(),prepared.entryAppId()) || !Objects.equals(original.tenantId(),prepared.operationTenantId())
                || !Objects.equals(original.sessionId(),prepared.sessionId()) || !Objects.equals(original.actor().actorId(),prepared.requestedBy())) throw changed();
    }
    private static NativeInstallationJournal.Key key(Prepared prepared){return new NativeInstallationJournal.Key("AI_PROMPT",prepared.owner(),prepared.content().useCase().useCaseCode());}
    private String modelDigest(Long appId,UseCaseDefinition configuration){return digest(models.resolve(appId, configuration.modelProfileCode()));}
    public String contentDigest(Content content){return digest(content);}
    public String stateDigest(State state){return digest(state);}
    public static String encode(Object value){return JsonContractSupport.canonicalJson(JSON.valueToTree(value));}
    public static String digest(Object value){return Sha256Digests.bytes(encode(value).getBytes(StandardCharsets.UTF_8));}
    public static <T> T decode(String value,Class<T> type){try{return JSON.readValue(value,type);}catch(tools.jackson.core.JacksonException failure){throw changed();}}
    private static String schema(String value){
        text(value,262144);try{var tree=JSON.readTree(value);if(!tree.isObject()) throw changed();return JsonContractSupport.canonicalJson(tree);}catch(tools.jackson.core.JacksonException failure){throw changed();}
    }
    private static void text(String value,int max){if(value==null || value.isBlank() || value.length()>max) throw changed();}
    private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive()) throw changed();}
    private static IllegalStateException changed(){return new IllegalStateException("AI_PROMPT_INSTALLATION_CHANGED");}
}
