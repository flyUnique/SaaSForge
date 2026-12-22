package io.saasforge.metadatarelease.adapter.persistence.jdbc;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.json.NativeMetadataRevisionJsonModule;
import io.saasforge.metadatarelease.core.routing.RouteChecks;
import io.saasforge.metadatarelease.core.routing.RouteModels.Action;
import io.saasforge.metadatarelease.core.routing.RouteModels.Binding;
import io.saasforge.metadatarelease.core.routing.RouteModels.Decision;
import io.saasforge.metadatarelease.core.routing.RouteModels.ExactVersion;
import io.saasforge.metadatarelease.core.routing.RouteModels.Policy;
import io.saasforge.metadatarelease.core.routing.RouteModels.Revision;
import io.saasforge.metadatarelease.core.routing.RouteModels.State;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import org.springframework.jdbc.core.JdbcTemplate;
import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Scope is explicit on every query. Null owner App is GLOBAL, never a fallback. */
public final class JdbcRouteStore implements RouteStore {
    private static final String FILTER = " metadata_scope = ? and app_id is not distinct from ? and owner_tenant_id is not distinct from ? and environment_code = ? and resource_type = ? and resource_key = ? ";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public JdbcRouteStore(DataSource source, ObjectMapper mapper) {
        jdbc = new JdbcTemplate(Objects.requireNonNull(source));
        json = Objects.requireNonNull(mapper).rebuild().addModule(new NativeMetadataRevisionJsonModule()).build();
    }
    public Optional<State> find(MetadataIdentity identity, String environment) { return head(identity,environment,false).map(h -> state(identity,environment,h)); }
    public void lockRoot(MetadataIdentity identity, String environment) {
        RouteChecks.writableTransaction(); advisory("route-root:" + write(Arrays.asList(identity,environment)));
    }
    public State lock(MetadataIdentity identity, String environment, Long actor, Instant now, boolean create) {
        RouteChecks.writableTransaction(); RouteChecks.positive(actor,"actor"); lockRoot(identity,environment);
        if (create) jdbc.update("""
                insert into metadata_version_route_policy (id,metadata_scope,app_id,owner_tenant_id,environment_code,resource_type,resource_key,
                current_revision,active_revision,version_no,paused,created_by_type,created_by_id,updated_by_type,updated_by_id,created_at,updated_at)
                values (?,?,?,?,?,?,?,0,null,0,false,'SYS_USER',?,'SYS_USER',?,?,?) on conflict do nothing
                """, MybatisPlusIdGenerator.nextId(),identity.scope().name(),identity.appId(),identity.tenantId(),environment,identity.resourceType(),identity.resourceKey(),actor,actor,Timestamp.from(now),Timestamp.from(now));
        return state(identity,environment,head(identity,environment,true).orElseThrow(() -> RouteChecks.unavailable("POLICY_NOT_FOUND")));
    }
    public State append(MetadataIdentity identity,String environment,long expected,Revision revision,Long active,boolean paused,Long actor,Instant now) {
        RouteChecks.writableTransaction();
        if(actor==null && revision.executionReference()==null) throw RouteChecks.bad("System route action requires execution reference");
        Head head=head(identity,environment,true).orElseThrow(() -> RouteChecks.unavailable("POLICY_NOT_FOUND"));
        if (head.version()!=expected || revision.revision()!=head.current()+1) throw RouteChecks.conflict();
        jdbc.update("""
                insert into metadata_version_route_revision (id,policy_id,revision,action,policy_json,versions_json,changed_by_type,changed_by_id,changed_at,reason,execution_reference)
                values (?,?,?,?,cast(? as jsonb),cast(? as jsonb),?,?,?,?,?)
                """,MybatisPlusIdGenerator.nextId(),head.id(),revision.revision(),revision.action().name(),revision.policy()==null?null:write(revision.policy()),write(revision.versions()),revision.changedBy()==null?"SYSTEM":"SYS_USER",revision.changedBy(),Timestamp.from(revision.changedAt()),revision.reason(),revision.executionReference());
        if (jdbc.update("update metadata_version_route_policy set current_revision=?,active_revision=?,version_no=version_no+1,paused=?,updated_by_type=?,updated_by_id=?,updated_execution_reference=?,updated_at=? where id=? and version_no=?",
                revision.revision(),active,paused,actor==null?"SYSTEM":"SYS_USER",actor,actor==null?revision.executionReference():null,Timestamp.from(now),head.id(),expected)!=1) throw RouteChecks.conflict();
        return find(identity,environment).orElseThrow();
    }
    public Optional<Revision> revision(MetadataIdentity identity,String environment,long revision) {
        return jdbc.query("select r.* from metadata_version_route_revision r where r.policy_id in (select id from metadata_version_route_policy where "+FILTER+") and r.revision=?",(r,n)->revision(r),args(identity,environment,revision)).stream().findFirst();
    }
    public List<Revision> revisions(MetadataIdentity identity,String environment,int offset,int limit) {
        if(offset<0 || limit<1 || limit>100) throw RouteChecks.bad("Invalid revision page");
        return jdbc.query("select r.* from metadata_version_route_revision r where r.policy_id in (select id from metadata_version_route_policy where "+FILTER+") order by r.revision desc limit ? offset ?",(r,n)->revision(r),args(identity,environment,limit,offset));
    }
    public long countRevisions(MetadataIdentity identity,String environment) {
        return Objects.requireNonNull(jdbc.queryForObject("select count(*) from metadata_version_route_revision where policy_id in (select id from metadata_version_route_policy where "+FILTER+")",Long.class,args(identity,environment)));
    }
    public Optional<Binding> lockBinding(MetadataIdentity identity,String environment,Long sourceAppId,Long tenantId,String key) {
        RouteChecks.writableTransaction(); RouteChecks.positive(sourceAppId,"sourceAppId"); RouteChecks.positive(tenantId,"tenantId");
        advisory("route-binding:"+write(Arrays.asList(identity,environment,sourceAppId,tenantId,RouteChecks.text(key,200,"key"))));
        return jdbc.query("select * from metadata_version_route_binding where "+FILTER+" and source_app_id=? and tenant_id=? and idempotency_key=?",(r,n)->binding(r),args(identity,environment,sourceAppId,tenantId,key)).stream().findFirst();
    }
    public Optional<Binding> binding(Long sourceAppId,Long tenantId,Long id) {
        return jdbc.query("select * from metadata_version_route_binding where source_app_id=? and tenant_id=? and id=?",(r,n)->binding(r),sourceAppId,tenantId,id).stream().findFirst();
    }
    public void insertBinding(MetadataIdentity identity,Binding binding) {
        RouteChecks.writableTransaction(); if(!identity.equals(binding.decision().identity())) throw RouteChecks.forbidden("BINDING_IDENTITY_MISMATCH");
        jdbc.update("""
                insert into metadata_version_route_binding (id,metadata_scope,app_id,owner_tenant_id,source_app_id,tenant_id,environment_code,resource_type,resource_key,
                idempotency_key,request_fingerprint,requested_by_type,requested_by,decision_json,bound_at)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,cast(? as jsonb),?)
                """,binding.id(),identity.scope().name(),identity.appId(),identity.tenantId(),binding.sourceAppId(),binding.tenantId(),binding.environmentCode(),identity.resourceType(),identity.resourceKey(),binding.idempotencyKey(),binding.requestFingerprint(),binding.requestedByType(),binding.requestedBy(),write(binding.decision()),Timestamp.from(binding.boundAt()));
    }
    private Optional<Head> head(MetadataIdentity identity,String environment,boolean lock) {
        RouteChecks.text(environment,100,"environment");
        return jdbc.query("select * from metadata_version_route_policy where "+FILTER+(lock?" for update":""),(r,n)->new Head(r.getLong("id"),r.getLong("current_revision"),nullable(r,"active_revision"),r.getLong("version_no"),r.getBoolean("paused")),args(identity,environment)).stream().findFirst();
    }
    private State state(MetadataIdentity identity,String environment,Head h) {
        return new State(h.id(),identity,environment,h.current(),h.active(),h.version(),h.paused(),h.current()==0?null:revision(identity,environment,h.current()).orElseThrow(),h.active()==null?null:revision(identity,environment,h.active()).orElseThrow());
    }
    private Revision revision(ResultSet r) throws SQLException {
        return new Revision(r.getLong("revision"),Action.valueOf(r.getString("action")),r.getString("policy_json")==null?null:read(r.getString("policy_json"),new TypeReference<Policy>(){}),nullable(r,"changed_by_id"),r.getTimestamp("changed_at").toInstant(),r.getString("reason"),read(r.getString("versions_json"),new TypeReference<List<ExactVersion>>(){}),r.getString("execution_reference"));
    }
    private Binding binding(ResultSet r) throws SQLException {
        return new Binding(r.getLong("id"),r.getLong("source_app_id"),r.getLong("tenant_id"),r.getString("environment_code"),r.getString("idempotency_key"),r.getString("request_fingerprint"),r.getString("requested_by_type"),r.getLong("requested_by"),read(r.getString("decision_json"),new TypeReference<Decision>(){}),r.getTimestamp("bound_at").toInstant());
    }
    private Object[] args(MetadataIdentity identity,String environment,Object... tail) {
        var result=new ArrayList<Object>(Arrays.asList(identity.scope().name(),identity.appId(),identity.tenantId(),environment,identity.resourceType(),identity.resourceKey())); result.addAll(Arrays.asList(tail)); return result.toArray();
    }
    private void advisory(String key) { jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))",r->{},key); }
    private static Long nullable(ResultSet r,String name) throws SQLException { long v=r.getLong(name);return r.wasNull()?null:v; }
    private String write(Object v) { try{return json.writeValueAsString(v);}catch(JacksonException e){throw new IllegalStateException("Cannot serialize route",e);} }
    private <T>T read(String v,TypeReference<T> type) {try{return json.readValue(v,type);}catch(JacksonException e){throw new IllegalStateException("Cannot read route",e);} }
    private record Head(Long id,long current,Long active,long version,boolean paused){}
}
