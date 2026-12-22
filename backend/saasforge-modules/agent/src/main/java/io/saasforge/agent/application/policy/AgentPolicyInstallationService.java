package io.saasforge.agent.application.policy;

import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyDefinitions;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.common.crypto.Sha256Digests;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Pure preparation followed by actual native policy publication. Retired policies remain immutable historical facts. */
public final class AgentPolicyInstallationService {
    public record Definition(String code,AgentPolicyTarget target,AgentPolicyContent content) {
        public Definition {
            if(!io.saasforge.agent.core.policy.AgentPolicyCodes.RUNTIME.equals(code)) throw changed();
            Objects.requireNonNull(target);Objects.requireNonNull(content);
        }
    }
    public record Projection(Definition definition) { }
    public record State(List<AgentPolicy> history,AgentPolicy active,String targetDigest) {
        public State {history=List.copyOf(history);Objects.requireNonNull(targetDigest);}
    }
    public record Prepared(NativeMetadataOwner owner,NativeInstallationReference reference,Definition definition,String baselineDigest,
            Long entryAppId,Long operationTenantId,Long sessionId,Long requestedBy) { }
    public record Source(AgentPolicy policy,Definition definition,String targetDigest) { }
    public record Applied(Prepared prepared,State before,State after,AgentPolicy policy) { }
    private static final tools.jackson.databind.ObjectMapper JSON=JsonContractSupport.strictMapper()
            ;
    private final AgentPolicyRepository policies;
    private final AgentReleaseRepository releases;
    private final AgentCapabilityRepository capabilities;
    private final PlatformHardPolicy limits;
    private final MetadataOwnerAuthorizationPort authority;
    private final NativeInstallationJournal journal;
    private final Clock clock;
    public AgentPolicyInstallationService(AgentPolicyRepository policies,AgentReleaseRepository releases,AgentCapabilityRepository capabilities,
            PlatformHardPolicy limits,MetadataOwnerAuthorizationPort authority,NativeInstallationJournal journal,Clock clock) {
        this.policies=Objects.requireNonNull(policies);this.releases=Objects.requireNonNull(releases);this.capabilities=Objects.requireNonNull(capabilities);
        this.limits=Objects.requireNonNull(limits);this.authority=Objects.requireNonNull(authority);this.journal=Objects.requireNonNull(journal);
        this.clock=Objects.requireNonNull(clock);
    }
    public Prepared prepare(SecurityContext original,NativeMetadataOwner owner,NativeInstallationReference reference,Definition definition) {
        validate(original,owner,definition);var before=inspect(original,owner,definition);
        return new Prepared(owner,Objects.requireNonNull(reference),definition,digest(before),original.appId(),original.tenantId(),original.sessionId(),original.actor().actorId());
    }
    public void validate(SecurityContext original,NativeMetadataOwner owner,Definition definition) {
        requireOwner(original,owner,"agent:policy:manage");Objects.requireNonNull(definition);
        if(definition.target().scope()==AgentPolicyScope.APP && !owner.scope().equals(MetadataScope.APP)
                || definition.target().scope()==AgentPolicyScope.TENANT && !owner.scope().equals(MetadataScope.TENANT)) throw changed();
        AgentPolicyDefinitions.validate(definition.content(),limits);targetDigest(owner,definition.target(),true);
    }
    public State inspect(SecurityContext original,NativeMetadataOwner owner,Definition definition) {
        requireOwner(original,owner,"agent:policy:read");var scope=scope(owner);List<AgentPolicy> history=new ArrayList<>();
        for(int offset=0;offset<=4096;offset+=100) {
            var page=policies.pageExactHistory(scope,definition.target(),definition.code(),offset,100);
            for(var row:page) if(!row.scope().equals(scope) || !row.target().equals(definition.target()) || !row.policyCode().equals(definition.code())) throw changed();
            history.addAll(page);if(history.size()>4096) throw changed();if(page.size()<100) break;
        }
        var active=history.stream().filter(value->value.status()==AgentPolicyStatus.ACTIVE).toList();if(active.size()>1) throw changed();
        return new State(history,active.isEmpty()?null:active.getFirst(),targetDigest(owner,definition.target(),false));
    }
    public Definition projection(State state) {
        return state.active()==null?null:new Definition(state.active().policyCode(),state.active().target(),state.active().content());
    }
    public State lock(SecurityContext original,Prepared prepared) {
        requirePrepared(original,prepared);transaction();policies.lockExactTarget(scope(prepared.owner()),prepared.definition().target(),prepared.definition().code());journal.lock(key(prepared));return inspect(original,prepared.owner(),prepared.definition());
    }
    public Applied publish(SecurityContext original,Prepared prepared,State expected) {
        var before=lock(original,prepared);if(!before.equals(expected) || !prepared.baselineDigest().equals(digest(before))) throw changed();
        validate(original,prepared.owner(),prepared.definition());requireSafeChange(original,prepared.owner(),projection(before),prepared.definition());
        var policy=publishContent(original,prepared.owner(),prepared.definition(),before);var after=inspect(original,prepared.owner(),prepared.definition());
        if(!prepared.definition().equals(projection(after))) throw changed();
        journal.append(original,new NativeInstallationJournal.Fact(key(prepared),prepared.reference(),policy.id(),NativeInstallationJournal.Action.INSTALL,
                projectionJson(projection(before)),projectionJson(projection(after)),digest(after)));
        return new Applied(prepared,before,after,policy);
    }
    public Source export(SecurityContext original, NativeMetadataOwner owner, String code, Long policyId) {
        requireOwner(original, owner, "agent:policy:read");
        var scope = scope(owner);
        var policy = policies.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), Objects.requireNonNull(policyId)).filter(row -> row.scope().equals(scope)
                && row.policyCode().equals(code)).orElseThrow(AgentPolicyInstallationService::changed);
        return export(original, owner, new Definition(policy.policyCode(), policy.target(), policy.content()), policyId);
    }
    public Source export(SecurityContext original,NativeMetadataOwner owner,Definition identity,Long policyId) {
        var state=inspect(original,owner,identity);var policy=state.history().stream().filter(value->value.id().equals(policyId)).findFirst().orElseThrow(AgentPolicyInstallationService::changed);
        return new Source(policy,new Definition(policy.policyCode(),policy.target(),policy.content()),state.targetDigest());
    }
    public Source exportVersion(SecurityContext original, NativeMetadataOwner owner, String code, AgentPolicyTarget target, int ordinal) {
        requireOwner(original, owner, "agent:policy:read");
        if (ordinal < 1) throw changed();
        for (int offset = 0; offset <= 4096; offset += 100) {
            var page = policies.pageExactHistory(scope(owner), target, code, offset, 100);
            var matches = page.stream().filter(row -> row.policyVersion() == ordinal).toList();
            if (matches.size() > 1) throw changed();
            if (matches.size() == 1) return export(original, owner, new Definition(code, target, matches.getFirst().content()), matches.getFirst().id());
            if (page.size() < 100) break;
        }
        throw changed();
    }
    public Source exportVersion(SecurityContext original, NativeMetadataOwner owner, Definition identity, int ordinal) {
        if (ordinal < 1) throw changed();
        var state = inspect(original, owner, identity);
        var exact = state.history().stream().filter(row -> row.policyVersion() == ordinal).toList();
        if (exact.size() != 1) throw changed();
        var policy = exact.getFirst();
        return new Source(policy, new Definition(policy.policyCode(), policy.target(), policy.content()), state.targetDigest());
    }
    public Definition installationBeforeProjection(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentPolicyInstallationService::changed);
        try { return JSON.readValue(fact.beforeProjectionJson(), Projection.class).definition(); }
        catch (tools.jackson.core.JacksonException exception) { throw changed(); }
    }
    public void validateRestoration(SecurityContext original,Prepared prepared,Long installedId,State current,Definition desired) {
        requirePrepared(original,prepared);var fact=journal.findInstallation(key(prepared),prepared.reference(),installedId).orElseThrow(AgentPolicyInstallationService::changed);
        if(current.active()==null || !current.active().id().equals(installedId) || !fact.afterStateDigest().equals(digest(current))
                || !fact.beforeProjectionJson().equals(projectionJson(desired))) throw changed();
        if(desired!=null) validate(original,prepared.owner(),desired);
        requireSafeChange(original,prepared.owner(),projection(current),desired);
    }
    public State restore(SecurityContext original,Prepared prepared,Long installedId,State expected,Definition desired) {
        var before=lock(original,prepared);if(!before.equals(expected)) throw changed();validateRestoration(original,prepared,installedId,before,desired);
        if(desired==null) retire(original,before.active());else publishContent(original,prepared.owner(),desired,before);
        var after=inspect(original,prepared.owner(),prepared.definition());if(!Objects.equals(projection(after),desired)) throw changed();
        journal.append(original,new NativeInstallationJournal.Fact(key(prepared),prepared.reference(),installedId,NativeInstallationJournal.Action.RESTORE,
                projectionJson(projection(before)),projectionJson(projection(after)),digest(after)));
        return after;
    }
    private AgentPolicy publishContent(SecurityContext original,NativeMetadataOwner owner,Definition definition,State before) {
        retire(original,before.active());Instant at=clock.instant();long actor=original.actor().actorId();
        int ordinal=Math.addExact(before.history().stream().mapToInt(AgentPolicy::policyVersion).max().orElse(0),1);
        var row=new AgentPolicy(MybatisPlusIdGenerator.nextId(),scope(owner),definition.target(),definition.code(),ordinal,definition.content(),
                AgentPolicyDefinitions.contentHash(definition.content()),AgentPolicyStatus.ACTIVE,actor,at,actor,at,null,null,1L);
        policies.insert(row);return row;
    }
    private void retire(SecurityContext original,AgentPolicy active) {
        if (active == null) return;
        var next = active.retire(original.actor().actorId(), clock.instant());
        if(!policies.updateStatusIfVersionMatches(next,active.versionNo())) throw changed();
    }
    private String targetDigest(NativeMetadataOwner owner, AgentPolicyTarget target, boolean requireActive) {
        if (target.scope() == AgentPolicyScope.APP || target.scope() == AgentPolicyScope.TENANT) return digest(target);
        var access = scope(owner);
        return switch (target.scope()) {
            case AGENT_RELEASE -> {
                var row = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), target.scopeRefId()).filter(value -> visible(access, value.scope()))
                        .orElseThrow(AgentPolicyInstallationService::changed);
                if (row.status() != io.saasforge.agent.core.definition.AgentReleaseStatus.ACTIVE
                        && (requireActive || row.status() != io.saasforge.agent.core.definition.AgentReleaseStatus.RETIRED)) throw changed();
                yield digest(io.saasforge.agent.core.definition.AgentReleaseSnapshot.from(row));
            }
            case CAPABILITY -> {
                var row = capabilities.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), target.scopeRefId()).filter(value -> visible(access, value.scope()))
                        .orElseThrow(AgentPolicyInstallationService::changed);
                if (row.status() != io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE
                        && (requireActive || row.status() != io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.RETIRED)) throw changed();
                yield digest(row);
            }
            default -> throw changed();
        };
    }

    private static boolean visible(MetadataOwner access, MetadataOwner target) {
        return target.appId().equals(access.appId()) && (target.tenantId() == null || target.tenantId().equals(access.tenantId()));
    }
    private void requireSafeChange(SecurityContext original,NativeMetadataOwner owner,Definition previous,Definition desired) {
        if (AgentPolicyDefinitions.isRelaxation(previous == null ? null : previous.content(), desired == null ? null : desired.content())) {
            requireOwner(original, owner, "agent:policy:relax");
        }
    }
    private void requireOwner(SecurityContext original,NativeMetadataOwner owner,String permission) {
        if(original==null || original.sessionId()==null || original.actor()==null || original.actor().actorType()!=PrincipalType.SYS_USER
                || !Objects.equals(original.appId(),owner.appId()) || !java.util.Set.of(MetadataScope.APP,MetadataScope.TENANT).contains(owner.scope())) throw changed();
        AgentCallerContexts.requireAuthenticated(original);
        var granted=authority.requireAllowed(original,owner,permission);
        if(!granted.owner().equals(owner) || owner.scope().equals(MetadataScope.APP) && !granted.superAdministrator()) throw changed();
    }
    private void requirePrepared(SecurityContext original,Prepared prepared) {
        requireOwner(original,prepared.owner(),"agent:policy:manage");
        if(!Objects.equals(original.appId(),prepared.entryAppId()) || !Objects.equals(original.tenantId(),prepared.operationTenantId())
                || !Objects.equals(original.sessionId(),prepared.sessionId()) || !Objects.equals(original.actor().actorId(),prepared.requestedBy())) throw changed();
    }
    private static MetadataOwner scope(NativeMetadataOwner owner) {return io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(),owner.tenantId());}
    private static NativeInstallationJournal.Key key(Prepared prepared) {
        var target=prepared.definition().target();String code=prepared.definition().code()+":"+target.scope().name()+(target.scopeRefId()==null?"":":"+target.scopeRefId());
        return new NativeInstallationJournal.Key("AGENT_POLICY",prepared.owner(),code);
    }
    public static String projectionJson(Definition definition) { return encode(new Projection(definition)); }
    public static String encode(Object value) {return JsonContractSupport.canonicalJson(JSON.valueToTree(value));}
    public static String digest(Object value) {return Sha256Digests.bytes(encode(value).getBytes(StandardCharsets.UTF_8));}
    private static void transaction() {if(!TransactionSynchronizationManager.isActualTransactionActive()) throw changed();}
    private static IllegalStateException changed() {return new IllegalStateException("AGENT_POLICY_INSTALLATION_CHANGED");}
}
