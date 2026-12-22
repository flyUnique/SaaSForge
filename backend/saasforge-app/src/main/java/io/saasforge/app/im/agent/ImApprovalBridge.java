package io.saasforge.app.im.agent;

import io.saasforge.agent.application.approval.AgentApprovalPreview;
import io.saasforge.agent.application.approval.AgentApprovalPreviewService;
import io.saasforge.agent.application.approval.AgentApprovalService;
import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImActionService;
import io.saasforge.im.core.ImAction;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImMessage;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.port.ImActionRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

/** IM membership/assignment gates precede the actual Agent governance services; claim and decision share their transaction. */
public final class ImApprovalBridge {
    public record Card(Long actionId, Long messageId, Long runId, Long approvalId, Instant expiresAt, boolean used) { }

    // Keep unbound actions visible to the mapper so an invalid binding cannot silently truncate a cursor page.
    private static final String SCOPED_CARDS = """
            select a.id, c.message_id, a.run_id, a.approval_id, a.expires_at, a.claimed_at is not null as used
            from im_action a
            left join im_action_card c on c.action_id = a.id
                and c.tenant_id = a.tenant_id and c.source_app_id = a.source_app_id
            where a.tenant_id = ? and a.source_app_id = ? and a.conversation_id = ? and a.subject_id = ?
            """;

    private final ImApplicationPolicy policy;
    private final ImIdentityPort identities;
    private final ImAccess access;
    private final ImActionService actions;
    private final ImActionRepository actionRows;
    private final AgentApprovalRepository approvals;
    private final AgentApprovalPreviewService previews;
    private final AgentApprovalService decisions;
    private final AgentRunRepository runs;
    private final ImConversationRepository conversations;
    private final ImMessageRepository messages;
    private final ImContentCodec payloads;
    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    public ImApprovalBridge(ImApplicationPolicy policy,ImIdentityPort identities,ImAccess access,ImActionService actions,
            ImActionRepository actionRows,AgentApprovalRepository approvals,AgentApprovalPreviewService previews,AgentApprovalService decisions,
            AgentRunRepository runs,ImConversationRepository conversations,ImMessageRepository messages,ImContentCodec payloads,
            JdbcTemplate jdbc,TransactionOperations imTransactions,TransactionOperations agentTransactions,Supplier<Long> ids,Clock clock) {
        ImRules.require(imTransactions instanceof TransactionTemplate && agentTransactions instanceof TransactionTemplate,"IM_APPROVAL_TRANSACTION_REQUIRED");
        var im=(TransactionTemplate)imTransactions; var agent=(TransactionTemplate)agentTransactions;
        ImRules.require(im.getTransactionManager()!=null && im.getTransactionManager()==agent.getTransactionManager()
                && im.getPropagationBehavior()==TransactionDefinition.PROPAGATION_REQUIRED && agent.getPropagationBehavior()==TransactionDefinition.PROPAGATION_REQUIRED
                && !im.isReadOnly() && !agent.isReadOnly(),"IM_APPROVAL_TRANSACTION_REQUIRED");
        this.policy=policy; this.identities=identities; this.access=access; this.actions=actions; this.actionRows=actionRows;
        this.approvals=approvals; this.previews=previews; this.decisions=decisions; this.runs=runs; this.conversations=conversations;
        this.messages=messages; this.payloads=payloads; this.jdbc=jdbc; this.transactions=agentTransactions; this.ids=ids; this.clock=clock;
    }
    public List<Card> discover(SecurityContext supplied,Long conversationId,int limit) {
        SecurityContext context=current(supplied,true); var actor=ImActor.from(context); ImRules.limit(limit);
        access.requireHandler(context,actor,conversationId);
        return transactions.execute(tx->{
            access.lock(actor.scope(),conversationId); access.requireHandler(context,actor,conversationId);
            var candidates=jdbc.query("""
                    select a.id,d.id from agent_approval a join im_dispatch d on d.tenant_id=a.tenant_id
                    and d.source_app_id=a.source_app_id and d.run_id=a.run_id
                    join agent_run r on r.id=a.run_id and r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id
                    where d.tenant_id=? and d.source_app_id=? and d.conversation_id=? and a.status='PENDING'
                    and r.status='WAITING_APPROVAL' and a.expires_at>? order by a.id limit ?
                    """,(r,n)->new Candidate(r.getLong(1),r.getLong(2)),actor.scope().tenantId(),actor.scope().sourceAppId(),conversationId,
                    java.sql.Timestamp.from(clock.instant()),limit);
            return candidates.stream().filter(candidate->previews.get(context,candidate.approvalId()).canDecide())
                    .map(candidate->publish(context,conversationId,candidate)).toList();
        });
    }
    private record Candidate(Long approvalId,Long dispatchId) { }
    private Card publish(SecurityContext context,Long conversationId,Candidate candidate) {
        var actor=ImActor.from(context); var approval=approvals.findById(runtime(actor.scope()),candidate.approvalId()).orElseThrow(()->new ImException("IM_APPROVAL_NOT_FOUND"));
        var existing = jdbc.query(SCOPED_CARDS + " and a.run_id = ? and a.approval_id = ?",
                ImApprovalBridge::readCard, actor.scope().tenantId(), actor.scope().sourceAppId(),
                conversationId, actor.principalId(), approval.runId(), approval.id());
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }
        var expires=approval.expiresAt().isBefore(clock.instant().plusSeconds(86400))?approval.expiresAt():clock.instant().plusSeconds(86400);
        ImAction action=actions.create(context,conversationId,candidate.dispatchId(),actor.principalId(),approval.id(),expires);
        ImConversation c=access.lock(actor.scope(),conversationId); Long messageId=ids.get();
        ImContent content=new ImContent(List.of(new ImContent.Part(ImMessageKind.ACTION,null,null,null,null,null,action.id(),null)));
        ImAccess.changed(messages.insertMessage(new ImMessage(messageId,c.tenantId(),c.sourceAppId(),c.id(),c.sequenceNo()+1,ImMessageRole.BOT,
                null,actor.principalId(),ImVisibility.RECIPIENT,false,null,approval.runId(),"im-action:"+action.id(),
                payloads.encode(content),clock.instant())));
        ImAccess.changed(conversations.updateConversation(new ImConversation(c.id(),c.tenantId(),c.sourceAppId(),c.channelId(),c.externalKey(),
                c.mode(),c.handlerId(),c.sequenceNo()+1,c.activeDispatchId(),c.createdBy(),"SYS_USER",actor.principalId(),c.createdAt(),clock.instant(),c.version()+1),c.version()));
        jdbc.update("insert into im_action_card(action_id,tenant_id,source_app_id,message_id,published_by,published_at) values (?,?,?,?,?,?)",
                action.id(),c.tenantId(),c.sourceAppId(),messageId,actor.principalId(),java.sql.Timestamp.from(clock.instant()));
        return new Card(action.id(), messageId, action.runId(), action.approvalId(), action.expiresAt(),
                action.claimedAt() != null);
    }

    public List<Card> list(SecurityContext supplied, Long conversationId, long after, int limit) {
        var actor = ImActor.from(current(supplied, false));
        access.member(actor, conversationId);
        ImRules.require(after >= 0, "IM_INVALID_CURSOR");
        return jdbc.query(SCOPED_CARDS + " and a.id > ? order by a.id limit ?", ImApprovalBridge::readCard,
                actor.scope().tenantId(), actor.scope().sourceAppId(), conversationId, actor.principalId(),
                after, ImRules.limit(limit));
    }

    private static Card readCard(ResultSet row, int index) throws SQLException {
        Long messageId = row.getObject("message_id", Long.class);
        ImRules.require(messageId != null, "IM_ACTION_REFERENCE_DENIED");
        return new Card(row.getLong("id"), messageId, row.getLong("run_id"), row.getLong("approval_id"),
                row.getTimestamp("expires_at").toInstant(), row.getBoolean("used"));
    }

    public AgentApprovalPreview preview(SecurityContext supplied,Long actionId) {
        var context=current(supplied,false); var actor=ImActor.from(context); var action=required(actor.scope(),actionId);
        authorizeReference(context,actor.scope(),action.conversationId(),actionId);
        return previews.get(context,action.approvalId());
    }
    public AgentGovernanceViews.ApprovalDecisionResult decide(SecurityContext supplied,Long actionId,AgentApprovalDecisionValue decision,String reason) {
        var context=current(supplied,true); var actor=ImActor.from(context); ImRules.text(reason,1000);
        return transactions.execute(tx->{
            var action=required(actor.scope(),actionId); access.lock(actor.scope(),action.conversationId());
            // Terminalization and approval/wakeup serialize on Run. Acquire Run then Approval
            // before validating and claiming the existing action.
            runs.findByIdForUpdate(runtime(actor.scope()),action.runId())
                    .orElseThrow(()->new ImException("IM_ACTION_REFERENCE_DENIED"));
            approvals.findByIdForUpdate(runtime(actor.scope()),action.approvalId())
                    .orElseThrow(()->new ImException("IM_ACTION_REFERENCE_DENIED"));
            var fresh=current(context,true);
            authorizeReference(fresh,actor.scope(),action.conversationId(),actionId);
            ImRules.require(previews.get(fresh,action.approvalId()).canDecide(),"IM_APPROVAL_DECISION_DENIED");
            actions.claim(fresh,actionId,action.runId(),action.approvalId());
            return decisions.decide(fresh,new AgentGovernanceQueries.DecideApproval(action.approvalId(),decision,"im-action:"+actionId,reason));
        });
    }
    public void authorizeReference(SecurityContext context,ImScope scope,Long conversationId,Long actionId) {
        requirePermissions(context,false); var actor=ImActor.from(context); ImRules.require(scope.equals(actor.scope()),"IM_ACTION_REFERENCE_DENIED");
        var action=required(scope,actionId); access.requireHandler(context,actor,conversationId);
        ImRules.require(action.conversationId().equals(conversationId) && action.subjectId().equals(actor.principalId())
                && action.claimedAt()==null && action.expiresAt().isAfter(clock.instant()),"IM_ACTION_REFERENCE_DENIED");
        AgentApproval approval=approvals.findById(runtime(scope),action.approvalId()).orElseThrow(()->new ImException("IM_ACTION_REFERENCE_DENIED"));
        var run=runs.findById(runtime(scope),action.runId()).orElseThrow(()->new ImException("IM_ACTION_REFERENCE_DENIED"));
        ImRules.require(approval.runId().equals(action.runId()) && approval.status()==AgentApprovalStatus.PENDING
                && approval.expiresAt().isAfter(clock.instant()) && !approval.storedFrozenArguments().isRedacted()
                && run.status()==AgentRunStatus.WAITING_APPROVAL,"IM_ACTION_REFERENCE_DENIED");
    }
    private SecurityContext current(SecurityContext context,boolean decide) {
        requirePermissions(context,decide);
        var identity=identities.capture(context); var current=identities.validate(identity); identity.matches(ImActor.from(current));
        requirePermissions(current,decide); return current;
    }
    private void requirePermissions(SecurityContext context,boolean decide) {
        policy.require(context,"im:action:read"); policy.require(context,"agent:approval:read");
        if(decide) { policy.require(context,"im:action:decide"); policy.require(context,"agent:approval:decide"); }
    }
    private ImAction required(ImScope scope,Long id) {
        var action=actionRows.findAction(scope,id); ImRules.require(action!=null,"IM_ACTION_NOT_FOUND"); return action;
    }
    private static AgentRuntimeScope runtime(ImScope scope) { return new AgentRuntimeScope(scope.tenantId(),scope.sourceAppId()); }
}
