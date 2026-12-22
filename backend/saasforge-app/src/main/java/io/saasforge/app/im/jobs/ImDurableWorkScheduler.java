package io.saasforge.app.im.jobs;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.im.core.ImDeliveryState;
import io.saasforge.im.core.ImDispatchState;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImWorkSchedulingPort;
import io.saasforge.security.PrincipalType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

public final class ImDurableWorkScheduler implements ImWorkSchedulingPort, AsyncJobReconciliationContributor {
    public enum Kind { DISPATCH, DELIVERY }
    public record Work(ImScope scope, Kind kind, Long id, Long conversationId, Long requester, Instant nextAt, boolean finished) { }
    private record Association(Long id, Long jobId, long generation, Long requester) { }
    private final JdbcTemplate jdbc;
    private final AsyncJobService jobs;
    private final AsyncJobRepository jobRows;
    private final ImConversationRepository conversations;
    private final ImDispatchRepository dispatches;
    private final ImDeliveryRepository deliveries;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    public ImDurableWorkScheduler(JdbcTemplate jdbc, AsyncJobService jobs, AsyncJobRepository jobRows,
            ImConversationRepository conversations, ImDispatchRepository dispatches, ImDeliveryRepository deliveries,
            TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.jdbc=jdbc; this.jobs=jobs; this.jobRows=jobRows; this.conversations=conversations;
        this.dispatches=dispatches; this.deliveries=deliveries; this.transactions=transactions; this.ids=ids; this.clock=clock;
    }
    @Override public void dispatch(ImScope scope, Long id) { ensure(scope,Kind.DISPATCH,id); }
    @Override public void delivery(ImScope scope, Long id) { ensure(scope,Kind.DELIVERY,id); }
    public static String jobType(Kind kind) { return "IM_"+kind.name(); }
    private static String key(ImScope scope, Kind kind, Long id, long generation) {
        return "im-work:"+scope.sourceAppId()+":"+kind+":"+id+":"+generation;
    }
    private void ensure(ImScope scope, Kind kind, Long id) {
        transactions.executeWithoutResult(tx -> {
            Work before=read(scope,kind,id);
            conversations.lock(scope,before.conversationId());
            Work work=read(scope,kind,id); if(work.finished()) { return; }
            Association association=association(scope,kind,id);
            if(association != null) {
                var existing=jobRows.findById(scope.tenantId(),scope.sourceAppId(),association.jobId());
                if(existing.isPresent() && !terminal(existing.get().status())) {
                    validateReference(existing.get(),work,association); return;
                }
            }
            long generation=association==null ? 1 : association.generation()+1;
            var job=jobs.submitOrGet(new SubmitAsyncJobCommand(scope.tenantId(),scope.sourceAppId(),jobType(kind),"IM_WORK",id.toString(),
                    Map.of("kind",kind.name(),"workId",id.toString(),"generation",Long.toString(generation)),5,key(scope,kind,id,generation),
                    AsyncJobTriggerMode.SCHEDULED,0,Duration.ofDays(1),work.nextAt()),new AsyncJobRequester(PrincipalType.SYS_USER,work.requester()));
            if(association==null) {
                jdbc.update("insert into im_work_job(id,tenant_id,source_app_id,work_kind,work_id,current_job_id,generation,requested_by,registered_at) values (?,?,?,?,?,?,?,?,?)",
                        ids.get(),scope.tenantId(),scope.sourceAppId(),kind.name(),id,job.jobId(),generation,work.requester(),java.sql.Timestamp.from(clock.instant()));
            } else {
                jdbc.update("update im_work_job set current_job_id=?,generation=?,registered_at=? where tenant_id=? and source_app_id=? and id=?",
                        job.jobId(),generation,java.sql.Timestamp.from(clock.instant()),scope.tenantId(),scope.sourceAppId(),association.id());
            }
        });
    }
    public Work validate(AsyncJob job, Kind kind) {
        ImScope scope=new ImScope(job.tenantId(),job.sourceAppId());
        Long id;
        try { id=Long.valueOf(job.bizId()); } catch(RuntimeException invalid) { throw new io.saasforge.im.core.ImException("IM_JOB_REFERENCE_DENIED"); }
        Work work=read(scope,kind,id); Association association=association(scope,kind,id);
        ImRules.require(association!=null,"IM_JOB_REFERENCE_DENIED"); validateReference(job,work,association);
        var current=jobRows.findById(scope.tenantId(),scope.sourceAppId(),job.jobId()).orElse(null);
        ImRules.require(current!=null && current.status()==AsyncJobStatus.RUNNING && current.versionNo()==job.versionNo(),"IM_JOB_EXECUTION_STALE");
        return work;
    }
    private void validateReference(AsyncJob job, Work work, Association association) {
        ImRules.require(job.jobId().equals(association.jobId()) && job.tenantId().equals(work.scope().tenantId())
                && job.sourceAppId().equals(work.scope().sourceAppId()) && job.jobType().equals(jobType(work.kind()))
                && job.bizType().equals("IM_WORK") && job.bizId().equals(work.id().toString())
                && job.idempotencyKey().equals(key(work.scope(),work.kind(),work.id(),association.generation()))
                && job.payload().equals(Map.of("kind",work.kind().name(),"workId",work.id().toString(),"generation",Long.toString(association.generation())))
                && job.requestedBy().actorType()==PrincipalType.SYS_USER && job.requestedBy().actorId().equals(work.requester())
                && association.requester().equals(work.requester()),"IM_JOB_REFERENCE_DENIED");
    }
    private Association association(ImScope scope,Kind kind,Long id) {
        var rows=jdbc.query("select id,current_job_id,generation,requested_by from im_work_job where tenant_id=? and source_app_id=? and work_kind=? and work_id=?",
                (r,n)->new Association(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4)),scope.tenantId(),scope.sourceAppId(),kind.name(),id);
        return rows.isEmpty()?null:rows.getFirst();
    }
    public Work read(ImScope scope,Kind kind,Long id) {
        if(kind==Kind.DISPATCH) {
            var d=dispatches.findDispatch(scope,id); ImRules.require(d!=null,"IM_JOB_WORK_NOT_FOUND");
            var c=conversations.findConversation(scope,d.conversationId()); ImRules.require(c!=null,"IM_JOB_WORK_NOT_FOUND");
            boolean finished=Set.of(ImDispatchState.COMPLETE,ImDispatchState.CANCELLED,ImDispatchState.FAILED).contains(d.state())
                    || d.state()==ImDispatchState.QUEUED && c.mode()!=ImMode.BOT;
            return new Work(scope,kind,id,c.id(),d.requestedBy(),d.nextAttemptAt(),finished);
        }
        var d=deliveries.findDelivery(scope,id); ImRules.require(d!=null,"IM_JOB_WORK_NOT_FOUND");
        var input=dispatches.findDispatch(scope,d.dispatchId()); ImRules.require(input!=null,"IM_JOB_WORK_NOT_FOUND");
        return new Work(scope,kind,id,d.conversationId(),input.requestedBy(),d.nextAttemptAt(),
                !Set.of(ImDeliveryState.PENDING,ImDeliveryState.CLAIMED,ImDeliveryState.RETRYABLE).contains(d.state()));
    }
    private static boolean terminal(AsyncJobStatus state) {
        return Set.of(AsyncJobStatus.SUCCEEDED,AsyncJobStatus.FAILED,AsyncJobStatus.CANCELLED,AsyncJobStatus.TIMEOUT).contains(state);
    }
    @Override public void reconcile(int limit) {
        if(limit<=0) { return; }
        // Each lane has a separate bounded budget. Existing live jobs are excluded so they cannot starve recovery.
        for(Kind kind:Kind.values()) {
            String eligible=kind==Kind.DISPATCH ? """
                    ((w.state in ('CLAIMED','ACTIVE') and c.active_dispatch_id=w.id)
                    or (w.state='QUEUED' and c.mode='BOT' and c.active_dispatch_id is null and w.id=
                    (select q.id from im_dispatch q join im_message m on m.tenant_id=q.tenant_id and m.source_app_id=q.source_app_id and m.id=q.message_id
                    where q.tenant_id=w.tenant_id and q.source_app_id=w.source_app_id and q.conversation_id=w.conversation_id and q.state='QUEUED' order by m.sequence_no limit 1)))
                    """ : "w.state in ('PENDING','CLAIMED','RETRYABLE')";
            String table=kind==Kind.DISPATCH?"im_dispatch":"im_delivery";
            List<Work> candidates=jdbc.query("select w.tenant_id,w.source_app_id,w.id from "+table+" w join im_conversation c on c.tenant_id=w.tenant_id and c.source_app_id=w.source_app_id and c.id=w.conversation_id "
                    +"where w.next_attempt_at<=? and (w.claim_until is null or w.claim_until<=?) and "+eligible
                    +" and not exists(select 1 from im_work_job a join async_job j on j.job_id=a.current_job_id and j.tenant_id=a.tenant_id and j.source_app_id=a.source_app_id where a.tenant_id=w.tenant_id and a.source_app_id=w.source_app_id and a.work_kind=? and a.work_id=w.id and j.status in ('PENDING','RUNNING','WAITING_RETRY','WAITING_INPUT','WAITING_CALLBACK')) order by w.next_attempt_at,w.id limit ?",
                    (r,n)->new Work(new ImScope(r.getLong(1),r.getLong(2)),kind,r.getLong(3),null,null,null,false),
                    java.sql.Timestamp.from(clock.instant()),java.sql.Timestamp.from(clock.instant()),kind.name(),Math.min(limit,100));
            for(var work:candidates) { ensure(work.scope(),kind,work.id()); }
        }
    }
}
