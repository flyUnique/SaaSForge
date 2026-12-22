package io.saasforge.metadatarelease.core.routing;

import io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference;
import io.saasforge.metadatarelease.core.routing.RouteModels.Action;
import io.saasforge.metadatarelease.core.routing.RouteModels.Binding;
import io.saasforge.metadatarelease.core.routing.RouteModels.Candidate;
import io.saasforge.metadatarelease.core.routing.RouteModels.Descriptor;
import io.saasforge.metadatarelease.core.routing.RouteModels.Dimension;
import io.saasforge.metadatarelease.core.routing.RouteModels.ExactVersion;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.routing.RouteModels.Mode;
import io.saasforge.metadatarelease.core.routing.RouteModels.Operator;
import io.saasforge.metadatarelease.core.routing.RouteModels.Policy;
import io.saasforge.metadatarelease.core.routing.RouteModels.Purpose;
import io.saasforge.metadatarelease.core.routing.RouteModels.Revision;
import io.saasforge.metadatarelease.core.routing.RouteModels.Rule;
import io.saasforge.metadatarelease.core.routing.RouteModels.State;
import io.saasforge.metadatarelease.core.routing.RouteModels.ValueType;
import io.saasforge.metadatarelease.port.routing.RouteResource;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RouteServiceTest {
    final MemoryStore store = new MemoryStore();
    final Resource resource = new Resource();
    final TransactionTemplate tx = new TransactionTemplate(new TestTransactions());
    final RouteService service = new RouteService(new RouteRegistry(List.of(resource)), store, (c, i, a) -> { }, tx, Clock.systemUTC(), "test", (c,s) -> { });
    final MetadataIdentity identity = new MetadataIdentity(MetadataScope.APP, 11L, "TEST", "same");
    final SecurityContext context = context(11L, 17L, 21L);

    @Test
    void realFixedBindingValidatesItsOriginalRequestDigestAndAcceptingActor() {
        Binding accepted = tx.execute(status -> service.bind(context, identity, Mode.FIXED,
                VersionReference.nativeVersion("v2"), "fingerprint-contract", "a".repeat(64)));
        assertThat(RouteRequestFingerprint.matchesFixedRequest(accepted, "a".repeat(64))).isTrue();
        assertThat(RouteRequestFingerprint.matchesFixedRequest(accepted, "b".repeat(64))).isFalse();
        Binding forgedActor = new Binding(accepted.id(), accepted.sourceAppId(), accepted.tenantId(),
                accepted.environmentCode(), accepted.idempotencyKey(), accepted.requestFingerprint(),
                accepted.requestedByType(), accepted.requestedBy() + 1, accepted.decision(), accepted.boundAt());
        assertThat(RouteRequestFingerprint.matchesFixedRequest(forgedActor, "a".repeat(64))).isFalse();
    }

    @Test
    void draftDoesNotChangeActiveAndPauseAndRollbackAppendRevisions() {
        var saved = service.save(context, identity, 0, policy("v2"), "initial");
        assertThat(saved.activeRevision()).isNull();
        assertThatThrownBy(() -> service.resolve(context, identity, Mode.FOLLOW, null)).hasMessageContaining("unavailable");
        var active = service.activate(context, identity, saved.versionNo(), "activate");
        assertThat(service.resolve(context, identity, Mode.FOLLOW, null).version().version()).isEqualTo("v2");
        var draft = service.save(context, identity, active.versionNo(), policy("v3"), "draft");
        assertThat(service.resolve(context, identity, Mode.FOLLOW, null).version().version()).isEqualTo("v2");
        var paused = service.pause(context, identity, draft.versionNo(), "pause");
        assertThat(service.resolve(context, identity, Mode.FOLLOW, null).version().version()).isEqualTo("v1");
        var rolled = service.rollback(context, identity, paused.versionNo(), active.currentRevision(), "rollback");
        assertThat(rolled.currentRevision()).isGreaterThan(paused.currentRevision());
        assertThat(service.resolve(context, identity, Mode.FOLLOW, null).version().version()).isEqualTo("v2");
        assertThatThrownBy(() -> service.pause(context, identity, draft.versionNo(), "stale")).hasMessageContaining("changed");
    }

    @Test
    void fixedRequiresIndependentAuthorizationAndEveryRetryRevalidatesRevocation() {
        resource.fixedAllowed = false;
        assertThatThrownBy(() -> service.resolve(context, identity, Mode.FIXED, VersionReference.nativeVersion("v2"))).hasMessageContaining("denied");
        resource.fixedAllowed = true;
        var first = tx.execute(status -> service.bind(context, identity, Mode.FIXED, VersionReference.nativeVersion("v2"), "request", "a".repeat(64)));
        resource.revoked = true;
        assertThatThrownBy(() -> tx.execute(status -> service.bind(context, identity, Mode.FIXED, VersionReference.nativeVersion("v2"), "request", "a".repeat(64)))).hasMessageContaining("revoked");
        assertThat(first.decision().version().version()).isEqualTo("v2");
    }

    @Test
    void followBindingSurvivesPolicyChangeButRejectsRequestActorAndContentMismatch() {
        var saved = service.save(context, identity, 0, policy("v2"), "initial");
        var active = service.activate(context, identity, saved.versionNo(), "activate");
        assertThatThrownBy(() -> service.bind(context, identity, Mode.FOLLOW, null, "request", "a".repeat(64))).hasMessageContaining("TRANSACTION");
        var first = tx.execute(status -> service.bind(context, identity, Mode.FOLLOW, null, "request", "a".repeat(64)));
        var updated = service.save(context, identity, active.versionNo(), policy("v3"), "draft");
        service.activate(context, identity, updated.versionNo(), "activate");
        assertThat(service.resolve(context, identity, Mode.FOLLOW, null).version().version()).isEqualTo("v3");
        Binding repeated = tx.execute(status -> service.bind(context, identity, Mode.FOLLOW, null, "request", "a".repeat(64)));
        assertThat(repeated).isEqualTo(first);
        assertThatThrownBy(() -> tx.execute(status -> service.bind(context, identity, Mode.FOLLOW, null, "request", "b".repeat(64)))).hasMessageContaining("changed");
        assertThatThrownBy(() -> tx.execute(status -> service.bind(context(11L, 17L, 22L), identity, Mode.FOLLOW, null, "request", "a".repeat(64)))).hasMessageContaining("changed");
        resource.contentRevision = "mutated";
        assertThatThrownBy(() -> tx.execute(status -> service.bind(context, identity, Mode.FOLLOW, null, "request", "a".repeat(64)))).hasMessageContaining("unavailable");
    }

    @Test
    void unknownResourceAndCrossAppAreDeniedAndPreviewDoesNotBind() {
        assertThatThrownBy(() -> service.get(context, new MetadataIdentity(MetadataScope.APP, 11L, "UNKNOWN", "same"))).hasMessageContaining("unavailable");
        assertThatThrownBy(() -> service.resolve(context, new MetadataIdentity(MetadataScope.APP, 12L, "TEST", "same"), Mode.FIXED, VersionReference.nativeVersion("v2"))).hasMessageContaining("denied");
        assertThat(service.resolve(context, identity, Mode.FIXED, VersionReference.nativeVersion("v2")).version().version()).isEqualTo("v2");
        assertThat(store.bindings).isEmpty();
        var other = context(12L, 18L, 21L);
        assertThat(service.resolve(other, new MetadataIdentity(MetadataScope.APP, 12L, "TEST", "same"), Mode.FIXED, VersionReference.nativeVersion("v3")).identity().appId()).isEqualTo(12L);
    }

    @Test
    void activationRechecksEligibilityAndRoutingSaltCannotDrift() {
        var saved = service.save(context, identity, 0, policy("v2"), "initial");
        resource.revoked = true;
        assertThatThrownBy(() -> service.activate(context, identity, saved.versionNo(), "activate")).hasMessageContaining("revoked");
        assertThat(service.get(context, identity).policy().activeRevision()).isNull();
        resource.revoked = false;
        var changedSalt = new Policy(VersionReference.nativeVersion("v1"), "tenant", "changed", null, List.of(), null);
        assertThatThrownBy(() -> service.save(context, identity, saved.versionNo(), changedSalt, "change")).hasMessageContaining("cannot change");
    }

    @Test
    void sameKeyIsIndependentAcrossTenantsAndReadOnlyTransactionCannotBind() {
        var one = tx.execute(status -> service.bind(context, identity, Mode.FIXED, VersionReference.nativeVersion("v2"), "key", "a".repeat(64)));
        var two = tx.execute(status -> service.bind(context(11L, 18L, 21L), identity, Mode.FIXED, VersionReference.nativeVersion("v3"), "key", "a".repeat(64)));
        assertThat(one.id()).isNotEqualTo(two.id());
        assertThat(two.decision().version().version()).isEqualTo("v3");
        var readOnly = new TransactionTemplate(new TestTransactions()); readOnly.setReadOnly(true);
        assertThatThrownBy(() -> readOnly.execute(status -> service.bind(context, identity, Mode.FIXED, VersionReference.nativeVersion("v2"), "key", "a".repeat(64)))).hasMessageContaining("TRANSACTION");
    }

    @Test void currentNativeIsExplicitAndMissingRootNativeTransitionUsesZeroCasWhileOldBindingRemainsPinned() {
        assertThat(service.resolve(context,identity,Mode.FOLLOW,null).version().version()).isEqualTo("v1");
        var accepted=tx.execute(status->service.bind(context,identity,Mode.FIXED,VersionReference.nativeVersion("v2"),"native-current","a".repeat(64)));
        tx.executeWithoutResult(status->service.nativeCurrent(context,identity,0,"metadata-application:101"));
        assertThat(service.managed(context,identity)).isFalse();
        assertThat(service.resolve(context,identity,Mode.FOLLOW,null).version().version()).isEqualTo("v1");
        assertThat(service.binding(context,accepted.id())).isEqualTo(accepted);
        assertThatThrownBy(()->tx.executeWithoutResult(status->service.nativeCurrent(context,identity,0,"metadata-application:102"))).hasMessageContaining("changed");
    }
    @Test void fullAudienceSnapshotsCurrentMembershipAndFirstPublicationDoesNotInventABaseline() {
        var saved=service.saveFullAudience(context,identity,0,null,VersionReference.nativeVersion("v2"),"tenant","salt",null,"full snapshot");
        service.activate(context,identity,saved.versionNo(),"activate");
        assertThat(service.resolve(context,identity,Mode.FOLLOW,null).version().version()).isEqualTo("v2");
        assertThatThrownBy(()->service.resolve(context(11,19,21),identity,Mode.FOLLOW,null)).hasMessageContaining("unavailable");
        var paused=service.pause(context,identity,2,"pause");assertThat(paused.paused()).isTrue();
        assertThatThrownBy(()->service.resolve(context,identity,Mode.FOLLOW,null)).hasMessageContaining("unavailable");
    }
    @Test void tenantOwnershipAndGlobalOwnerRemainIndependentOfRuntimeSourceAndTenant() {
        var tenantIdentity=new MetadataIdentity(MetadataScope.TENANT,11L,17L,"TEST","same");
        assertThatThrownBy(()->service.resolve(context(11,18,21),tenantIdentity,Mode.FIXED,VersionReference.nativeVersion("v2"))).hasMessageContaining("denied");
        var global=new MetadataIdentity(MetadataScope.GLOBAL,null,null,"TEST","same");
        var one=tx.execute(status->service.bind(context,global,Mode.FIXED,VersionReference.nativeVersion("v2"),"same","a".repeat(64)));
        var two=tx.execute(status->service.bind(context(12,17,21),global,Mode.FIXED,VersionReference.nativeVersion("v3"),"same","a".repeat(64)));
        assertThat(one.id()).isNotEqualTo(two.id());assertThat(one.decision().identity().appId()).isNull();assertThat(two.sourceAppId()).isEqualTo(12L);
        assertThatThrownBy(()->service.binding(context(12,17,21),one.id())).hasMessageContaining("unavailable");
    }
    @Test void healthFailureWithdrawsCandidatesButPreservesAcceptedBindingAndANewerDraft() {
        var health=new RouteModels.HealthPolicy(300,10,100,true);
        var strategy=policy("v2");strategy=new Policy(strategy.stableVersion(),strategy.bucketDimension(),strategy.salt(),strategy.excluded(),strategy.rules(),health);
        var draft=service.save(context,identity,0,strategy,"initial");var active=service.activate(context,identity,draft.versionNo(),"activate");
        var accepted=tx.execute(status->service.bind(context,identity,Mode.FOLLOW,null,"health","a".repeat(64)));
        var observations=new RouteObservationService(service,store,List.of(new RouteObservationService.ObservationPort(){
            public String resourceType(){return "TEST";}public RouteObservationService.Summary summarize(MetadataIdentity owner,long revision,List<String> candidates,Instant from,Instant to){return new RouteObservationService.Summary(100,20);}
        }),Clock.systemUTC(),"test");
        assertThat(observations.observe(context,identity,active.activeRevision(),"async-job:100").outcome()).isEqualTo(RouteObservationService.Outcome.ROLLED_BACK);
        assertThat(service.resolve(context,identity,Mode.FOLLOW,null).version().version()).isEqualTo("v1");assertThat(service.binding(context,accepted.id())).isEqualTo(accepted);
        assertThat(store.find(identity,"test").orElseThrow().current().changedBy()).isNull();
        assertThat(store.find(identity,"test").orElseThrow().current().executionReference()).isEqualTo("async-job:100");
        var next=service.save(context,identity,3,strategy,"next");var nextActive=service.activate(context,identity,next.versionNo(),"activate");
        var newer=service.save(context,identity,nextActive.versionNo(),policy("v3"),"newer draft");
        assertThat(observations.observe(context,identity,nextActive.activeRevision(),"async-job:101").outcome()).isEqualTo(RouteObservationService.Outcome.PAUSED);
        assertThat(store.find(identity,"test").orElseThrow().current().policy()).isEqualTo(newer.current().policy());
        assertThat(observations.observe(context,identity,active.activeRevision(),"async-job:102").outcome()).isEqualTo(RouteObservationService.Outcome.SUPERSEDED);
    }

    static Policy policy(String candidate) { return new Policy(VersionReference.nativeVersion("v1"), "tenant", "salt", null, List.of(new Rule("all", null, List.of(new Candidate(VersionReference.nativeVersion(candidate), 10000)))), null); }
    static SecurityContext context(long app, long tenant, long user) {
        return new SecurityContext(new TenantContext(tenant, "t" + tenant, "ORG", "Tenant", 0), new AppContext(app, "app" + app, "App", 0),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, user, "Tester", "INTERNAL"), Set.of(), Set.of(), List.of(), "test");
    }
    static final class Resource implements RouteResource {
        boolean fixedAllowed = true; boolean revoked; String contentRevision = "content-1";
        public Descriptor descriptor() { return new Descriptor("TEST", "Test", true, List.of(new Dimension("tenant", "Tenant", ValueType.STRING, List.of(Operator.EQ,Operator.IN))), List.of("tenant"), java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT, MetadataScope.GLOBAL)); }
        public void requireAccess(SecurityContext c, MetadataIdentity i, Action a) { }
        public void requireExecute(SecurityContext c, MetadataIdentity i) { }
        public void requireFixed(SecurityContext c, MetadataIdentity i) { if (!fixedAllowed) throw RouteChecks.forbidden("FIXED_DENIED"); }
        public ExactVersion exactVersion(SecurityContext c, MetadataIdentity i, VersionReference v, Purpose p) {
            if (revoked) throw new IllegalStateException("revoked");
            return new ExactVersion(v, contentRevision, "a".repeat(64), List.of(), Map.of(), Map.of());
        }
        public void validatePolicy(SecurityContext c,MetadataIdentity i,Policy p,Map<String,List<String>> snapshots) {requireAccess(c,i,Action.SAVE);}
        public Optional<VersionReference> currentVersion(SecurityContext c, MetadataIdentity i) { return Optional.of(VersionReference.nativeVersion("v1")); }
        public Optional<List<String>> trustedAudience(SecurityContext c,MetadataIdentity i,String d) {return Optional.of(List.of("17","18"));}
        public Map<String, Object> trustedDimensions(SecurityContext c, MetadataIdentity i) { return Map.of("tenant", c.tenantId().toString()); }
    }
    static final class MemoryStore implements RouteStore {
        final Map<String, State> states = new HashMap<>(); final Map<String, Revision> revisions = new HashMap<>(); final Map<String, Binding> bindings = new HashMap<>();
        private String key(MetadataIdentity i, String e) { return e + ":" + i; }
        public Optional<State> find(MetadataIdentity i, String e) { return Optional.ofNullable(states.get(key(i, e))); }
        public State lock(MetadataIdentity i, String e, Long actor, Instant now, boolean create) {
            if (create) states.putIfAbsent(key(i, e), new State(1L, i, e, 0, null, 0, false, null, null));
            return find(i, e).orElseThrow(() -> RouteChecks.unavailable("NOT_FOUND"));
        }
        public State append(MetadataIdentity i, String e, long expected, Revision revision, Long active, boolean paused, Long actor, Instant now) {
            State old = find(i, e).orElseThrow(); if (old.versionNo() != expected) throw RouteChecks.conflict();
            revisions.put(key(i, e) + revision.revision(), revision);
            State state = new State(old.id(), i, e, revision.revision(), active, expected + 1, paused, revision, active == null ? null : revisions.get(key(i, e) + active));
            states.put(key(i, e), state); return state;
        }
        public Optional<Revision> revision(MetadataIdentity i, String e, long r) { return Optional.ofNullable(revisions.get(key(i, e) + r)); }
        public List<Revision> revisions(MetadataIdentity i, String e, int offset, int limit) { return List.of(); }
        public long countRevisions(MetadataIdentity i, String e) { return 0; }
        public Optional<Binding> lockBinding(MetadataIdentity i, String e, Long a, Long t, String k) { return Optional.ofNullable(bindings.get(key(i, e) + a+":"+t + ":" + k)); }
        public void lockRoot(MetadataIdentity i, String e) { }
        public Optional<Binding> binding(Long a, Long t, Long id) { return bindings.values().stream().filter(b -> b.sourceAppId().equals(a) && b.tenantId().equals(t) && b.id().equals(id)).findFirst(); }
        public void insertBinding(MetadataIdentity i, Binding b) { bindings.put(key(i, b.environmentCode()) + b.sourceAppId()+":"+b.tenantId() + ":" + b.idempotencyKey(), b); }
    }
    static final class TestTransactions extends AbstractPlatformTransactionManager {
        protected Object doGetTransaction() { return new Object(); }
        protected void doBegin(Object transaction, TransactionDefinition definition) { }
        protected void doCommit(DefaultTransactionStatus status) { }
        protected void doRollback(DefaultTransactionStatus status) { }
    }
}
