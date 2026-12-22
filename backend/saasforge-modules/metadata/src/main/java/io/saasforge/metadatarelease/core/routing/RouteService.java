package io.saasforge.metadatarelease.core.routing;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.routing.RouteModels.Action;
import io.saasforge.metadatarelease.core.routing.RouteModels.Binding;
import io.saasforge.metadatarelease.core.routing.RouteModels.Decision;
import io.saasforge.metadatarelease.core.routing.RouteModels.ExactVersion;
import io.saasforge.metadatarelease.core.routing.RouteModels.Mode;
import io.saasforge.metadatarelease.core.routing.RouteModels.Policy;
import io.saasforge.metadatarelease.core.routing.RouteModels.Purpose;
import io.saasforge.metadatarelease.core.routing.RouteModels.Revision;
import io.saasforge.metadatarelease.core.routing.RouteModels.Selection;
import io.saasforge.metadatarelease.core.routing.RouteModels.State;
import io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference;
import io.saasforge.metadatarelease.core.routing.RouteModels.View;
import io.saasforge.metadatarelease.port.routing.RouteLifecycle;
import io.saasforge.metadatarelease.port.routing.RouteManagementAccess;
import io.saasforge.metadatarelease.port.routing.RouteResource;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** One selection authority. Bindings join the business-insert transaction and never drift on retry. */
public final class RouteService {
    private final RouteRegistry registry;
    private final RouteStore store;
    private final RouteManagementAccess access;
    private final RouteLifecycle lifecycle;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final String environment;
    private final RouteSelector selector = new RouteSelector();
    private final PortableArtifactJson json = new PortableArtifactJson();
    public RouteService(RouteRegistry registry, RouteStore store, RouteManagementAccess access, TransactionTemplate transactions, Clock clock, String environment, RouteLifecycle lifecycle) {
        this.registry = Objects.requireNonNull(registry); this.store = Objects.requireNonNull(store);
        this.access = Objects.requireNonNull(access);
        this.transactions = Objects.requireNonNull(transactions); this.clock = Objects.requireNonNull(clock);
        this.environment = RouteChecks.text(environment, 100, "environment"); this.lifecycle=Objects.requireNonNull(lifecycle);
    }
    public View get(SecurityContext context, MetadataIdentity identity) {
        RouteResource resource = manager(context, identity, Action.READ);
        return new View(resource.descriptor(), store.find(identity, environment).orElse(null));
    }
    public boolean managed(SecurityContext context, MetadataIdentity identity) {
        resource(context, identity).requireExecute(context, identity);
        return store.find(identity, environment).filter(s->s.activeRevision()!=null || s.current()==null || s.current().action()!=Action.NATIVE_CURRENT).isPresent();
    }
    public List<Revision> revisions(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        manager(context, identity, Action.READ);
        if (pageNo < 1 || pageSize < 1 || pageSize > 100 || pageNo > Integer.MAX_VALUE / pageSize) throw RouteChecks.bad("Invalid revision page");
        return store.revisions(identity, environment, (pageNo - 1) * pageSize, pageSize);
    }
    public long countRevisions(SecurityContext context, MetadataIdentity identity) {
        manager(context, identity, Action.READ); return store.countRevisions(identity, environment);
    }
    public State save(SecurityContext context, MetadataIdentity identity, long expectedVersion, Policy policy, String reason) {
        return save(context,identity,expectedVersion,policy,reason,Map.of());
    }
    private State save(SecurityContext context,MetadataIdentity identity,long expectedVersion,Policy policy,String reason,Map<String,List<String>> audienceSnapshots) {
        RouteResource resource = manager(context, identity, Action.SAVE); Objects.requireNonNull(policy);
        return transactions.execute(status -> {
            State current = lock(context, identity, expectedVersion, true);
            List<ExactVersion> versions = validate(context, identity, resource, policy, Purpose.POLICY,audienceSnapshots);
            if (current.current() != null && current.current().policy() != null && (!current.current().policy().salt().equals(policy.salt())
                    || !current.current().policy().bucketDimension().equals(policy.bucketDimension()))) throw RouteChecks.bad("Salt and bucket dimension cannot change within a routing identity");
            return append(context, current, policy, versions, Action.SAVE, current.activeRevision(), current.paused(), reason, null);
        });
    }
    public State saveFullAudience(SecurityContext context,MetadataIdentity identity,long expectedVersion,
            VersionReference stable,VersionReference candidate,String dimension,String salt,RouteModels.HealthPolicy health,String reason) {
        var resource=manager(context,identity,Action.SAVE);
        var audience=resource.trustedAudience(context,identity,dimension).orElseThrow(()->RouteChecks.unavailable("AUDIENCE_UNSUPPORTED"));
        if(audience.isEmpty()) throw RouteChecks.unavailable("AUDIENCE_EMPTY");
        var condition=new RouteModels.Condition(RouteModels.Kind.PREDICATE,List.of(),dimension,RouteModels.Operator.IN,audience);
        return save(context,identity,expectedVersion,new Policy(stable,dimension,salt,null,List.of(new RouteModels.Rule("full-audience",condition,List.of(new RouteModels.Candidate(candidate,10000)))),health),reason,Map.of(dimension,List.copyOf(audience)));
    }
    public State activate(SecurityContext context, MetadataIdentity identity, long expectedVersion, String reason) {
        RouteResource resource = manager(context, identity, Action.ACTIVATE);
        return transactions.execute(status -> {
            State current = lock(context, identity, expectedVersion, false);
            if (current.current().policy() == null) throw RouteChecks.unavailable("POLICY_MISSING");
            List<ExactVersion> versions = validate(context, identity, resource, current.current().policy(), Purpose.ACTIVATE,Map.of());
            if (!versions.equals(current.current().versions())) throw RouteChecks.unavailable("DRAFT_CONTENT_CHANGED");
            return append(context, current, current.current().policy(), versions, Action.ACTIVATE, current.currentRevision() + 1, false, reason, null);
        });
    }
    public State pause(SecurityContext context, MetadataIdentity identity, long expectedVersion, String reason) {
        RouteResource resource = manager(context, identity, Action.PAUSE);
        return transactions.execute(status -> {
            State current = lock(context, identity, expectedVersion, false);
            if (current.active() == null) throw RouteChecks.unavailable("ACTIVE_POLICY_MISSING");
            return append(context, current, current.current().policy(), current.current().versions(), Action.PAUSE, current.activeRevision(), true, reason, null);
        });
    }
    public State rollback(SecurityContext context, MetadataIdentity identity, long expectedVersion, long revision, String reason) {
        RouteResource resource = manager(context, identity, Action.ROLLBACK);
        return transactions.execute(status -> {
            State current = lock(context, identity, expectedVersion, false);
            if (revision <= 0 || revision >= current.currentRevision()) throw RouteChecks.bad("Rollback requires an earlier policy revision");
            Revision target = store.revision(identity, environment, revision).orElseThrow(() -> RouteChecks.unavailable("REVISION_NOT_FOUND"));
            if (target.policy() == null) throw RouteChecks.unavailable("POLICY_MISSING");
            List<ExactVersion> versions = validate(context, identity, resource, target.policy(), Purpose.ACTIVATE,Map.of());
            if (!versions.equals(target.versions())) throw RouteChecks.unavailable("REVISION_CONTENT_CHANGED");
            return append(context, current, target.policy(), versions, Action.ROLLBACK, current.currentRevision() + 1, false, reason, null);
        });
    }
    /** Native-current transition is joined to the caller's native apply transaction, including absent-root CAS. */
    public State nativeCurrent(SecurityContext context, MetadataIdentity identity, long expectedVersion, String executionReference) {
        RouteChecks.writableTransaction(); RouteChecks.manager(context,identity); resource(context,identity).requireAccess(context,identity,Action.NATIVE_CURRENT);
        State current = lock(context, identity, expectedVersion, true);
        return append(context, current, null, List.of(), Action.NATIVE_CURRENT, null, false, "Native application", RouteChecks.text(executionReference, 200, "executionReference"));
    }
    public Decision resolve(SecurityContext context, MetadataIdentity identity, Mode mode, VersionReference reference) {
        RouteResource resource = execution(context, identity, mode, reference);
        if (mode == Mode.FIXED) return new Decision(identity, exact(context, identity, resource, reference, Purpose.EXECUTE), null, mode, null, "FIXED", null);
        State state = store.find(identity, environment).orElse(null);
        if (state == null || (state.active() == null && state.current() != null && state.current().action() == Action.NATIVE_CURRENT)) {
            VersionReference current = resource.currentVersion(context, identity).orElseThrow(() -> RouteChecks.unavailable("NATIVE_CURRENT_MISSING"));
            return new Decision(identity, exact(context, identity, resource, current, Purpose.EXECUTE), null, mode, null, "NATIVE_CURRENT", null);
        }
        if (state.active() == null) throw RouteChecks.unavailable("ACTIVE_POLICY_MISSING");
        Policy policy = state.active().policy();
        Selection selected = state.paused() ? new Selection(policy.stableVersion(), null, "PAUSED_STABLE", null)
                : selector.select(resource.descriptor(), policy, identity, environment, context.tenantId(), resource.trustedDimensions(context, identity));
        if (selected.reference() == null) throw RouteChecks.unavailable("BASELINE_MISSING");
        ExactVersion frozen = state.active().versions().stream().filter(v -> v.reference().equals(selected.reference())).findFirst().orElseThrow(() -> RouteChecks.unavailable("POLICY_REFERENCE_MISSING"));
        ExactVersion admitted = exact(context, identity, resource, frozen.reference(), Purpose.EXECUTE);
        if (!frozen.sameContent(admitted)) throw RouteChecks.unavailable("POLICY_CONTENT_CHANGED");
        return new Decision(identity, frozen, state.activeRevision(), mode, selected.ruleKey(), selected.reason(), selected.bucket());
    }
    public Binding bind(SecurityContext context, MetadataIdentity identity, Mode mode, VersionReference reference, String key, String requestDigest) {
        RouteChecks.writableTransaction(); execution(context, identity, mode, reference);
        RouteChecks.text(key, 200, "idempotencyKey"); RouteChecks.digest(requestDigest);
        String fingerprint = RouteRequestFingerprint.of(identity, context.appId(), context.tenantId(),
                context.actor().actorType().name(), context.actor().actorId(), environment, mode, reference, requestDigest);
        var existing = store.lockBinding(identity, environment, context.appId(), context.tenantId(), key);
        if (existing.isPresent()) {
            Binding binding = existing.get(); if (!binding.requestFingerprint().equals(fingerprint)) throw RouteChecks.conflict();
            verify(context, binding); return binding;
        }
        Decision decision = resolve(context, identity, mode, reference);
        Binding binding = new Binding(MybatisPlusIdGenerator.nextId(), context.appId(), context.tenantId(), environment, key, fingerprint,
                context.actor().actorType().name(), context.actor().actorId(), decision, clock.instant());
        store.insertBinding(identity, binding); return binding;
    }
    public Binding binding(SecurityContext context, Long id) {
        Binding binding = store.binding(context.appId(), context.tenantId(), RouteChecks.positive(id,"bindingId")).orElseThrow(() -> RouteChecks.unavailable("BINDING_MISSING"));
        verify(context, binding); return binding;
    }
    public void verify(SecurityContext context, Binding binding) {
        if (!context.appId().equals(binding.sourceAppId()) || !context.tenantId().equals(binding.tenantId())) throw RouteChecks.forbidden("BINDING_SCOPE_MISMATCH");
        Decision decision = binding.decision(); RouteResource resource = execution(context, decision.identity(), decision.mode(), decision.mode() == Mode.FIXED ? decision.version().reference() : null);
        if (!decision.version().sameContent(exact(context, decision.identity(), resource, decision.version().reference(), Purpose.EXECUTE))) throw RouteChecks.unavailable("BOUND_CONTENT_CHANGED");
    }
    /** A stale observation never changes a newer active revision. A newer draft is retained. */
    public boolean pauseByObservation(SecurityContext context,MetadataIdentity identity,long expectedActive,String executionReference,boolean rollback) {
        manager(context,identity,Action.PAUSE); RouteChecks.text(executionReference,200,"executionReference");
        return Boolean.TRUE.equals(transactions.execute(status->{
            store.lockRoot(identity,environment); State current=store.lock(identity,environment,context.actor().actorId(),clock.instant(),false);
            if(!Objects.equals(current.activeRevision(),expectedActive) || current.paused()) return false;
            boolean withdraw=rollback && current.active().policy().stableVersion()!=null && current.currentRevision()==expectedActive;
            Policy policy=current.current().policy(); List<ExactVersion> versions=current.current().versions();
            Action action=Action.PAUSE;Long active=current.activeRevision();boolean paused=true;
            if(withdraw) { var baseline=current.active().policy();policy=new Policy(baseline.stableVersion(),baseline.bucketDimension(),baseline.salt(),baseline.excluded(),List.of(),null);
                versions=current.active().versions().stream().filter(v->v.reference().equals(baseline.stableVersion())).toList();
                action=Action.WITHDRAW_CANDIDATES;active=current.currentRevision()+1;paused=false; }
            var now=clock.instant();var revision=new Revision(current.currentRevision()+1,action,policy,null,now,"Health threshold exceeded",versions,executionReference);
            store.append(identity,environment,current.versionNo(),revision,active,paused,null,now);return true;
        }));
    }
    public void lockRoot(MetadataIdentity identity) { RouteChecks.writableTransaction(); store.lockRoot(identity, environment); }
    public long rootVersion(MetadataIdentity identity) { return store.find(identity, environment).map(State::versionNo).orElse(0L); }
    private RouteResource resource(SecurityContext context, MetadataIdentity identity) {
        RouteChecks.context(context, identity); RouteResource resource = registry.require(identity.resourceType());
        if (!resource.descriptor().scopes().contains(identity.scope())) throw RouteChecks.forbidden("SCOPE_UNSUPPORTED"); return resource;
    }
    private RouteResource manager(SecurityContext context, MetadataIdentity identity, Action action) {
        RouteChecks.manager(context, identity); access.require(context, identity, action);
        RouteResource resource = resource(context, identity); resource.requireAccess(context, identity, action); return resource;
    }
    private RouteResource execution(SecurityContext context, MetadataIdentity identity, Mode mode, VersionReference reference) {
        Objects.requireNonNull(mode); RouteResource resource = resource(context, identity); resource.requireExecute(context, identity);
        if (mode == Mode.FIXED) { Objects.requireNonNull(reference, "reference"); if (!resource.descriptor().fixedSupported()) throw RouteChecks.forbidden("FIXED_UNSUPPORTED"); resource.requireFixed(context, identity); }
        else if (reference != null) throw RouteChecks.bad("FOLLOW cannot specify a fixed reference"); return resource;
    }
    private State lock(SecurityContext context, MetadataIdentity identity, long expected, boolean create) {
        if (expected < 0) throw RouteChecks.bad("Expected version must not be negative"); store.lockRoot(identity, environment);
        State state = store.lock(identity, environment, context.actor().actorId(), clock.instant(), create); if (state.versionNo() != expected) throw RouteChecks.conflict(); return state;
    }
    private State append(SecurityContext context, State current, Policy policy, List<ExactVersion> versions, Action action, Long active, boolean paused, String reason, String executionReference) {
        var now = clock.instant(); Revision revision = new Revision(current.currentRevision()+1, action, policy, context.actor().actorId(), now, RouteChecks.text(reason,500,"reason"), versions, executionReference);
        State result = store.append(current.identity(),environment,current.versionNo(),revision,active,paused,context.actor().actorId(),now); if(action==Action.ACTIVATE || action==Action.ROLLBACK) lifecycle.activated(context,result); return result;
    }
    private List<ExactVersion> validate(SecurityContext context, MetadataIdentity identity, RouteResource resource, Policy policy, Purpose purpose, Map<String,List<String>> audienceSnapshots) {
        selector.validate(resource.descriptor(),policy); resource.validatePolicy(context,identity,policy,audienceSnapshots); var references = new LinkedHashSet<VersionReference>(); if (policy.stableVersion()!=null) references.add(policy.stableVersion());
        policy.rules().forEach(r -> r.candidates().forEach(c -> references.add(c.reference()))); var result = new ArrayList<ExactVersion>();
        references.forEach(r -> result.add(exact(context,identity,resource,r,purpose))); return List.copyOf(result);
    }
    private ExactVersion exact(SecurityContext context, MetadataIdentity identity, RouteResource resource, VersionReference reference, Purpose purpose) {
        ExactVersion exact = Objects.requireNonNull(resource.exactVersion(context,identity,reference,purpose)); if (!reference.equals(exact.reference())) throw RouteChecks.unavailable("EXACT_VERSION_MISMATCH"); return exact;
    }
}
