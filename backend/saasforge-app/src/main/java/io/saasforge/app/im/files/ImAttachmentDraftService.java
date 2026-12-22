package io.saasforge.app.im.files;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Clock;
import java.time.Instant;
import java.util.function.Supplier;

/** Native upload drafts serialize attachment publication and discarding. */
public final class ImAttachmentDraftService {
    public static final String BIZ_TYPE="IM_ATTACHMENT_DRAFT";
    public static final String BIZ_ROLE="IM_ATTACHMENT";
    public record Draft(Long id,Long conversationId,String bizType,String bizId,String bizRole,String visibility,
                        String sensitivityLevel,Instant expiresAt) { }
    private record Row(Long id,Long conversationId,Long owner,Instant expiresAt) { }
    private final JdbcTemplate jdbc;
    private final ImApplicationPolicy policy;
    private final ImAccess access;
    private final ImConfigurationRepository configurations;
    private final ImConversationRepository conversations;
    private final ImMessageRepository messages;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final Supplier<io.saasforge.file.application.FileApplicationService> files;
    private final java.util.Set<String> allowedTypes;
    public ImAttachmentDraftService(JdbcTemplate jdbc,ImApplicationPolicy policy,ImConfigurationRepository configurations,
            ImConversationRepository conversations,ImMessageRepository messages,TransactionOperations transactions,Supplier<Long> ids,Clock clock,
            Supplier<io.saasforge.file.application.FileApplicationService> files,java.util.Set<String> allowedTypes) {
        this.allowedTypes=java.util.Set.copyOf(allowedTypes); this.files=files; this.jdbc=jdbc; this.policy=policy; this.configurations=configurations; this.conversations=conversations;
        this.messages=messages; this.transactions=transactions; this.ids=ids; this.clock=clock; this.access=new ImAccess(conversations,policy);
    }
    public Draft create(SecurityContext context,Long conversationId) {
        return create(context, conversationId, false);
    }
    public Draft createForReply(SecurityContext context, Long conversationId) {
        return create(context, conversationId, true);
    }
    private Draft create(SecurityContext context, Long conversationId, boolean handler) {
        if (!handler) { policy.requireSend(context); }
        var actor=ImActor.from(context);
        return transactions.execute(tx->{
            var conversation=access.lock(actor.scope(),conversationId);
            if (handler) {
                access.requireHandler(context, actor, conversationId);
            } else {
                access.member(actor, conversationId);
                var channel=configurations.findChannel(actor.scope(),conversation.channelId());
                ImRules.require(channel!=null && channel.type()==ImChannelType.NATIVE,"IM_NATIVE_ORIGIN_REQUIRED");
            }
            Long id=ids.get(); var expires=clock.instant().plusSeconds(86400);
            jdbc.update("insert into im_attachment_draft(id,tenant_id,source_app_id,conversation_id,requested_by,requested_at,expires_at) values (?,?,?,?,?,?,?)",
                    id,actor.scope().tenantId(),actor.scope().sourceAppId(),conversationId,actor.principalId(),
                    java.sql.Timestamp.from(clock.instant()),java.sql.Timestamp.from(expires));
            return new Draft(id,conversationId,BIZ_TYPE,id.toString(),BIZ_ROLE,"INTERNAL","INTERNAL",expires);
        });
    }
    public record Discard(Long draftId,String fileCode,String state,boolean cleanupComplete) { }
    public Discard discard(SecurityContext context,Long draftId,String fileCode) {
        return discard(context, draftId, fileCode, false);
    }
    public Discard discardForReply(SecurityContext context, Long draftId, String fileCode) {
        return discard(context, draftId, fileCode, true);
    }
    private Discard discard(SecurityContext context, Long draftId, String fileCode, boolean handler) {
        if (!handler) { policy.requireSend(context); }
        var actor=ImActor.from(context);
        ImRules.require(!TransactionSynchronizationManager.isActualTransactionActive(),"IM_DISCARD_TRANSACTION_REQUIRED");
        var command=new io.saasforge.file.application.DiscardFileUploadCommand(context,fileCode,BIZ_TYPE,draftId.toString());
        transactions.executeWithoutResult(tx->{
            Row before=row(actor.scope(),draftId,false);
            access.lock(actor.scope(),before.conversationId());
            if (handler) { access.requireHandler(context, actor, before.conversationId()); }
            else { access.member(actor,before.conversationId()); }
            Row draft=row(actor.scope(),draftId,true);
            ImRules.require(draft.owner().equals(actor.principalId()),"IM_ATTACHMENT_DELETE_DENIED");
            ImRules.require(jdbc.queryForObject("select count(*) from im_attachment_message where tenant_id=? and source_app_id=? and draft_id=?",
                    Integer.class,actor.scope().tenantId(),actor.scope().sourceAppId(),draftId)==0,"IM_ATTACHMENT_DELETE_DENIED");
            files.get().discardOwnUpload(command);
        });
        return new Discard(draftId,fileCode,"DELETED",files.get().cleanupDiscardedUpload(command));
    }
    /** Called after message insertion inside its transaction. It records the exact attached file reference. */
    public void record(SecurityContext context,ImScope scope,Long conversationId,Long messageId,ImContent content) {
        ImRules.require(TransactionSynchronizationManager.isActualTransactionActive(),"IM_ATTACHMENT_TRANSACTION_REQUIRED");
        var actor=ImActor.from(context); ImRules.require(scope.equals(actor.scope()),"IM_REFERENCE_SCOPE_DENIED");
        for(var part:content.parts()) {
            if(part.kind()!=ImMessageKind.ATTACHMENT || !BIZ_TYPE.equals(part.bizType())) { continue; }
            Row draft=row(scope,draftId(part.bizId()),true);
            ImRules.require(draft.owner().equals(actor.principalId()) && draft.conversationId().equals(conversationId)
                    && draft.expiresAt().isAfter(clock.instant()),"IM_ATTACHMENT_DRAFT_DENIED");
            // A preflight preview can race a committed discard. Recheck while holding the same draft lock used by deletion.
            try {
                ImRules.require(!allowedTypes.isEmpty(),"IM_FILE_ACCESS_DENIED");
                files.get().describeContentAccess(new io.saasforge.file.application.ReadFileContentForAccessCommand(context,part.fileCode(),
                        FileAccessAction.PREVIEW,part.bizType(),part.bizId(),allowedTypes));
            } catch (FileAccessDeniedException | io.saasforge.file.application.FileNotFoundException
                    | io.saasforge.file.application.FileValidationException denied) {
                throw new ImException("IM_FILE_ACCESS_DENIED");
            }
            jdbc.update("insert into im_attachment_message(id,tenant_id,source_app_id,draft_id,message_id,file_code,linked_by,linked_at) values (?,?,?,?,?,?,?,?)",
                    ids.get(),scope.tenantId(),scope.sourceAppId(),draft.id(),messageId,part.fileCode(),actor.principalId(),java.sql.Timestamp.from(clock.instant()));
        }
    }
    private Row row(ImScope scope,Long id,boolean lock) {
        var rows=jdbc.query("select id,conversation_id,requested_by,expires_at from im_attachment_draft where tenant_id=? and source_app_id=? and id=?"+(lock?" for update":""),
                (r,n)->new Row(r.getLong(1),r.getLong(2),r.getLong(3),r.getTimestamp(4).toInstant()),scope.tenantId(),scope.sourceAppId(),id);
        ImRules.require(!rows.isEmpty(),"IM_ATTACHMENT_DRAFT_DENIED"); return rows.getFirst();
    }
    private static Long draftId(String value) {
        ImRules.require(value!=null && value.matches("[1-9][0-9]{0,18}"),"IM_ATTACHMENT_DRAFT_DENIED");
        try { return Long.valueOf(value); } catch(NumberFormatException invalid) { throw new ImException("IM_ATTACHMENT_DRAFT_DENIED"); }
    }
}
