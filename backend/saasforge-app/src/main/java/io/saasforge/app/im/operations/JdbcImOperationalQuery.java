package io.saasforge.app.im.operations;

import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImOperationalQueryPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Cross-module SQL adapter; every association begins at an exact scoped IM row. */
public final class JdbcImOperationalQuery implements ImOperationalQueryPort {
    private final JdbcTemplate jdbc;
    public JdbcImOperationalQuery(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    @Override public MessageDiagnostics message(ImScope scope,Long messageId,Long conversationId,
            ImMessageRole role,Long messageRunId,long afterToolId,int limit) {
        Map<String,Object> dispatch=dispatch(scope,messageId,conversationId,messageRunId,role);
        Long runId=dispatch==null?messageRunId:number(dispatch,"run_id");
        DispatchTrace dispatchTrace=dispatch==null?null:new DispatchTrace(number(dispatch,"id"),
                string(dispatch,"state"),integer(dispatch,"attempts"),string(dispatch,"failure_code"),instant(dispatch,"created_at"));
        RunTrace run=run(scope,runId);
        DeliveryTrace delivery=delivery(scope,messageId);
        if(runId==null) {
            return new MessageDiagnostics(messageId,conversationId,role,
                    role==ImMessageRole.HUMAN || role==ImMessageRole.SYSTEM
                            ?ExecutionStatus.NOT_APPLICABLE:ExecutionStatus.DISPATCH_ONLY,dispatchTrace,null,delivery,
                    new ToolPage(List.of(),null),new InvocationSummary(0,0,0,0,0,0),List.of(),List.of(),
                    new EmbeddingSummary(EmbeddingAssociation.NOT_APPLICABLE,null,null,null,null,null),null,MonetaryCostStatus.NOT_RECORDED);
        }
        List<ToolTrace> fetched=jdbc.query("""
                select id,capability_code,capability_version,status,started_at,finished_at
                from agent_tool_call where tenant_id=? and source_app_id=? and run_id=? and id>?
                order by id limit ?
                """,(r,n)->new ToolTrace(r.getLong("id"),r.getString("capability_code"),
                r.getInt("capability_version"),r.getString("status"),nullable(r.getTimestamp("started_at")),
                nullable(r.getTimestamp("finished_at"))),scope.tenantId(),scope.sourceAppId(),runId,afterToolId,limit+1);
        Long next=fetched.size()>limit?fetched.get(limit-1).id():null;
        List<ToolTrace> tools=fetched.size()>limit?fetched.subList(0,limit):fetched;
        Map<String,Object> inv=jdbc.queryForMap("""
                select count(*) total,
                count(*) filter(where status in ('PENDING','RUNNING')) pending,
                count(*) filter(where status='FAILED') failed,
                count(*) filter(where status in ('SUCCEEDED','FAILED') and (
                  coalesce(jsonb_typeof(result_summary_payload->'promptTokens')='number' and jsonb_typeof(result_summary_payload->'completionTokens')='number',false)
                  or coalesce(jsonb_typeof(result_summary_payload#>'{streamAccounting,usage,promptTokens}')='number' and jsonb_typeof(result_summary_payload#>'{streamAccounting,usage,completionTokens}')='number',false))) measured,
                count(*) filter(where status in ('SUCCEEDED','FAILED') and not(
                  coalesce(jsonb_typeof(result_summary_payload->'promptTokens')='number' and jsonb_typeof(result_summary_payload->'completionTokens')='number',false)
                  or coalesce(jsonb_typeof(result_summary_payload#>'{streamAccounting,usage,promptTokens}')='number' and jsonb_typeof(result_summary_payload#>'{streamAccounting,usage,completionTokens}')='number',false))) unknown,
                count(*) filter(where status in ('SUCCEEDED','FAILED') and (
                  (coalesce(jsonb_typeof(result_summary_payload->'promptTokens')='number' and jsonb_typeof(result_summary_payload->'completionTokens')='number',false)
                    and (result_summary_payload->>'promptTokens')::bigint=0 and (result_summary_payload->>'completionTokens')::bigint=0)
                  or (coalesce(jsonb_typeof(result_summary_payload#>'{streamAccounting,usage,promptTokens}')='number' and jsonb_typeof(result_summary_payload#>'{streamAccounting,usage,completionTokens}')='number',false)
                    and (result_summary_payload#>>'{streamAccounting,usage,promptTokens}')::bigint=0 and (result_summary_payload#>>'{streamAccounting,usage,completionTokens}')::bigint=0))) known_zero
                from ai_invocation where tenant_id=? and source_app_id=? and invocation_type='AGENT_MODEL_TURN'
                and biz_type='AGENT_RUN' and biz_id=?
                """,scope.tenantId(),scope.sourceAppId(),runId.toString());
        var invocations=new InvocationSummary(integer(inv,"total"),integer(inv,"pending"),integer(inv,"failed"),
                integer(inv,"measured"),integer(inv,"unknown"),integer(inv,"known_zero"));
        List<UsageGroup> usage=jdbc.query("select budget_unit,sum(amount) amount,count(*) entries from agent_usage_ledger where tenant_id=? and source_app_id=? and run_id=? group by budget_unit order by budget_unit",
                (r,n)->new UsageGroup(r.getString("budget_unit"),r.getBigDecimal("amount"),r.getLong("entries")),scope.tenantId(),scope.sourceAppId(),runId);
        List<ReservationGroup> reservations=jdbc.query("select status,budget_unit,sum(reserved_amount) reserved,sum(consumed_amount) consumed,count(*) entries from agent_budget_reservation where tenant_id=? and source_app_id=? and run_id=? group by status,budget_unit order by status,budget_unit",
                (r,n)->new ReservationGroup(r.getString("status"),r.getString("budget_unit"),r.getBigDecimal("reserved"),r.getBigDecimal("consumed"),r.getLong("entries")),scope.tenantId(),scope.sourceAppId(),runId);
        Long ttft=jdbc.queryForObject("select min(extract(epoch from (first_text_at-started_at))*1000)::bigint from im_stream_attempt where tenant_id=? and source_app_id=? and run_id=? and first_text_at is not null",Long.class,scope.tenantId(),scope.sourceAppId(),runId);
        return new MessageDiagnostics(messageId,conversationId,role,run==null?ExecutionStatus.ASSOCIATION_UNAVAILABLE:ExecutionStatus.ASSOCIATED,
                dispatchTrace,run,delivery,new ToolPage(tools,next),invocations,usage,reservations,
                new EmbeddingSummary(EmbeddingAssociation.NO_EXACT_USAGE_ASSOCIATION,null,null,null,null,null),ttft,MonetaryCostStatus.NOT_RECORDED);
    }

    @Override public ConversationOverview conversation(ImScope scope,Long conversationId) {
        List<Count> dispatch=counts("im_dispatch",scope,conversationId);
        List<Count> delivery=counts("im_delivery",scope,conversationId);
        List<Count> feedback=jdbc.query("""
                select latest.rating,count(*) from (
                  select distinct on (submitted_by,message_id) submitted_by,message_id,rating
                  from im_feedback_revision where tenant_id=? and source_app_id=? and conversation_id=?
                  order by submitted_by,message_id,revision_no desc
                ) latest group by latest.rating order by latest.rating
                """,(r,n)->new Count(r.getString(1),r.getLong(2)),scope.tenantId(),scope.sourceAppId(),conversationId);
        long revisions=count("im_feedback_revision","true",scope,conversationId);
        long handoffs=count("im_history","action in ('MODE_WAIT_HUMAN','MODE_HUMAN','HUMAN_TRANSFERRED')",scope,conversationId);
        Map<String,Object> outcome=jdbc.queryForMap("""
                select count(*) total,
                  count(*) filter(where r.status='SUCCEEDED') succeeded,
                  count(*) filter(where r.status='FAILED') failed,
                  count(*) filter(where r.status='CANCELLED') cancelled,
                  count(*) filter(where r.status='EXPIRED') expired,
                  count(*) filter(where r.status in
                    ('QUEUED','RUNNING','WAITING_APPROVAL','CANCEL_REQUESTED')) unfinished
                from im_dispatch d join agent_run r
                  on r.tenant_id=d.tenant_id and r.source_app_id=d.source_app_id and r.id=d.run_id
                where d.tenant_id=? and d.source_app_id=? and d.conversation_id=?
                """,scope.tenantId(),scope.sourceAppId(),conversationId);
        var runs=new RunOutcomes(number(outcome,"total"),number(outcome,"succeeded"),
                number(outcome,"failed"),number(outcome,"cancelled"),number(outcome,"expired"),
                number(outcome,"unfinished"));
        long dispatchAdmissionFailures=count("im_dispatch","state='FAILED' and run_id is null",scope,conversationId);
        long deliveryRejections=count("im_delivery","state='REJECTED'",scope,conversationId);
        long deliveryUnknownAcceptances=count("im_delivery","state='UNKNOWN'",scope,conversationId);
        long failures=dispatchAdmissionFailures+runs.failed()+runs.expired()+deliveryRejections;
        return new ConversationOverview(conversationId,dispatch,delivery,runs,feedback,revisions,handoffs,
                dispatchAdmissionFailures,deliveryRejections,deliveryUnknownAcceptances,failures,
                latency("select extract(epoch from (r.started_at-d.created_at))*1000 value from im_dispatch d join agent_run r on r.tenant_id=d.tenant_id and r.source_app_id=d.source_app_id and r.id=d.run_id where d.tenant_id=? and d.source_app_id=? and d.conversation_id=? and r.started_at is not null",scope,conversationId),
                latency("select extract(epoch from (terminal_at-created_at))*1000 value from im_delivery where tenant_id=? and source_app_id=? and conversation_id=? and terminal_at is not null",scope,conversationId),
                latency("select extract(epoch from (first_text_at-started_at))*1000 value from im_stream_attempt where tenant_id=? and source_app_id=? and conversation_id=? and first_text_at is not null",scope,conversationId));
    }

    private Map<String,Object> dispatch(ImScope s,Long messageId,Long conversationId,Long runId,ImMessageRole role) {
        List<Map<String,Object>> rows=role==ImMessageRole.BOT&&runId!=null
                ?jdbc.queryForList("select id,state,attempts,failure_code,created_at,run_id from im_dispatch where tenant_id=? and source_app_id=? and conversation_id=? and run_id=?",s.tenantId(),s.sourceAppId(),conversationId,runId)
                :role==ImMessageRole.USER?jdbc.queryForList("select id,state,attempts,failure_code,created_at,run_id from im_dispatch where tenant_id=? and source_app_id=? and conversation_id=? and message_id=?",s.tenantId(),s.sourceAppId(),conversationId,messageId):List.of();
        ImRules.require(rows.size() <= 1, "IM_RUN_ASSOCIATION_INVALID");
        return rows.stream().findFirst().orElse(null);
    }
    private RunTrace run(ImScope s,Long id) {
        if(id==null)return null;
        return jdbc.query("select id,status,trace_id,queued_at,started_at,terminal_at from agent_run where tenant_id=? and source_app_id=? and id=?",
                (r,n)->new RunTrace(r.getLong("id"),r.getString("status"),r.getString("trace_id"),r.getTimestamp("queued_at").toInstant(),nullable(r.getTimestamp("started_at")),nullable(r.getTimestamp("terminal_at"))),s.tenantId(),s.sourceAppId(),id).stream().findFirst().orElse(null);
    }
    private DeliveryTrace delivery(ImScope s,Long messageId) {
        return jdbc.query("select id,state,attempts,unresolved_acceptance,failure_code,created_at,terminal_at from im_delivery where tenant_id=? and source_app_id=? and message_id=?",
                (r,n)->new DeliveryTrace(r.getLong("id"),r.getString("state"),r.getInt("attempts"),r.getBoolean("unresolved_acceptance"),r.getString("failure_code"),r.getTimestamp("created_at").toInstant(),nullable(r.getTimestamp("terminal_at"))),s.tenantId(),s.sourceAppId(),messageId).stream().findFirst().orElse(null);
    }
    private List<Count> counts(String table,ImScope s,Long conversationId) {
        return jdbc.query("select state,count(*) from "+table+" where tenant_id=? and source_app_id=? and conversation_id=? group by state order by state",
                (r,n)->new Count(r.getString(1),r.getLong(2)),s.tenantId(),s.sourceAppId(),conversationId);
    }
    private long count(String table,String predicate,ImScope s,Long conversationId) {
        return jdbc.queryForObject("select count(*) from "+table+" where tenant_id=? and source_app_id=? and conversation_id=? and "+predicate,Long.class,s.tenantId(),s.sourceAppId(),conversationId);
    }
    private Latency latency(String sql,ImScope s,Long conversationId) {
        // Preserve PostgreSQL JDBC getLong per-row truncation (and null -> 0), then the
        // old integer average truncation. numeric aggregation avoids a Java long sum overflow.
        return jdbc.queryForObject("select count(*) observed_count, trunc(avg(value)) average_ms, "
                        + "min(value) minimum_ms, max(value) maximum_ms from "
                        + "(select trunc(coalesce(value, 0)) value from (" + sql + ") samples) milliseconds",
                (r,n) -> r.getLong("observed_count") == 0 ? new Latency(0,null,null,null)
                        : new Latency(r.getLong("observed_count"),r.getLong("average_ms"),
                                r.getLong("minimum_ms"),r.getLong("maximum_ms")),
                s.tenantId(),s.sourceAppId(),conversationId);
    }
    private static Long number(Map<String,Object> row,String key){Object value=row.get(key);return value==null?null:((Number)value).longValue();}
    private static int integer(Map<String,Object> row,String key){return Math.toIntExact(((Number)row.get(key)).longValue());}
    private static String string(Map<String,Object> row,String key){Object value=row.get(key);return value==null?null:value.toString();}
    private static Instant instant(Map<String,Object> row,String key){return nullable((Timestamp)row.get(key));}
    private static Instant nullable(Timestamp value){return value==null?null:value.toInstant();}
}
