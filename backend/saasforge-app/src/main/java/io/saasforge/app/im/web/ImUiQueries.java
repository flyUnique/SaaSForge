package io.saasforge.app.im.web;


import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Instant;
import java.util.List;

/** Minimal current-scope UI projections. Every query is bounded and has explicit App and tenant predicates. */
public final class ImUiQueries {
    public record BindingChannel(Long id,String name) { }
    public record NativeChannel(Long id,String name,Long definitionId,String alias) { }
    public record Route(Long aliasId,Long definitionId,String definitionName,String alias,Long releaseId,int releaseNo) { }
    public record UserChoice(Long id,String displayName) { }
    public record Binding(Long id,Long channelId,String externalSubject,Long principalId,String status,
                          Instant boundAt,Instant activatedAt,Instant revokedAt) { }
    public record Dispatch(Long id,Long messageId,Long requestedBy,String state,Long threadId,Long runId,
                           boolean cancelRequested,String failureCode,Instant createdAt,String agentState) { }
    public record Delivery(Long id,Long messageId,Long dispatchId,String state,int attempts,boolean unresolvedAcceptance,
                           String failureCode,Instant nextAttemptAt,String receipt) { }
    private final JdbcTemplate jdbc;
    private final ImApplicationPolicy policy;
    private final ImAccess access;
    private final AgentDefinitionRepository definitions;
    private final AgentAliasRepository aliases;
    private final AgentReleaseRepository releases;
    private final IamAuthenticationService iam;
    private final ImDispatchRepository dispatches;
    private final ImConversationRepository conversations;
    public ImUiQueries(JdbcTemplate jdbc,ImApplicationPolicy policy,ImAccess access,AgentDefinitionRepository definitions,
            AgentAliasRepository aliases,AgentReleaseRepository releases,IamAuthenticationService iam,
            ImDispatchRepository dispatches,ImConversationRepository conversations) {
        this.jdbc=jdbc; this.policy=policy; this.access=access; this.definitions=definitions; this.aliases=aliases;
        this.releases=releases; this.iam=iam; this.dispatches=dispatches; this.conversations=conversations;
    }
    public List<NativeChannel> nativeChannels(SecurityContext context,long after,int limit) {
        policy.requireSend(context);
        return activeChannels(context, after, limit, ImChannelType.NATIVE);
    }
    public List<BindingChannel> bindingChannels(SecurityContext context,long after,int limit) {
        policy.require(context,"im:binding:manage");
        var rows=activeChannels(context,after,limit,ImChannelType.SIGNED_HTTP).stream()
                .map(channel -> new BindingChannel(channel.id(),channel.name())).toList();
        policy.require(context,"im:binding:manage");
        return rows;
    }
    private List<NativeChannel> activeChannels(SecurityContext context,long after,int limit,ImChannelType type) {
        cursor(after);
        return jdbc.query("""
                select c.id,d.agent_name,c.definition_id,c.alias from im_channel c join agent_definition d
                on d.id=c.definition_id and d.app_id=c.source_app_id and (d.tenant_id=c.tenant_id or d.tenant_id is null)
                join agent_alias a on a.id=(
                    select selected.id from agent_alias selected
                    where selected.app_id=c.source_app_id and selected.definition_id=c.definition_id
                    and selected.alias_code=c.alias and (selected.tenant_id=c.tenant_id or selected.tenant_id is null)
                    order by case when selected.tenant_id=c.tenant_id then 0 else 1 end, selected.id limit 1)
                join agent_release r on r.id=a.release_id and r.app_id=c.source_app_id and r.definition_id=d.id
                    and (r.tenant_id=c.tenant_id or r.tenant_id is null)
                where c.tenant_id=? and c.source_app_id=? and c.id>? and c.type=? and c.status='ACTIVE'
                and d.status='ACTIVE' and a.status='ACTIVE' and r.status='ACTIVE' order by c.id limit ?
                """,(r,n)->new NativeChannel(r.getLong(1),r.getString(2),r.getLong(3),r.getString(4)),
                context.tenantId(),context.appId(),after,type.name(),ImRules.limit(limit));
    }
    public List<Route> routes(SecurityContext context,long after,int limit) {
        policy.requireConfigurationManager(context); cursor(after);
        return jdbc.query("""
                select a.id,d.id,d.agent_name,a.alias_code,r.id,r.release_no from agent_alias a
                join agent_definition d on d.id=a.definition_id and d.app_id=a.app_id
                join agent_release r on r.id=a.release_id and r.app_id=a.app_id and r.definition_id=d.id
                where a.app_id=? and (a.tenant_id=? or a.tenant_id is null)
                and (d.tenant_id=? or d.tenant_id is null) and (r.tenant_id=? or r.tenant_id is null)
                and a.status='ACTIVE' and d.status='ACTIVE' and r.status='ACTIVE' and a.id>?
                and (a.tenant_id is not null or not exists(select 1 from agent_alias t where t.app_id=a.app_id
                    and t.tenant_id=? and t.definition_id=a.definition_id and t.alias_code=a.alias_code))
                order by a.id limit ?
                """,(r,n)->new Route(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getLong(5),r.getInt(6)),
                context.appId(),context.tenantId(),context.tenantId(),context.tenantId(),after,context.tenantId(),ImRules.limit(limit));
    }
    public void requireRoute(SecurityContext context,Long definitionId,String aliasCode) {
        var scope=MetadataOwner.tenant(context.appId(),context.tenantId());
        var definition=definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope),definitionId).orElseThrow(()->new ImException("IM_ROUTE_UNAVAILABLE"));
        var alias=aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope),definitionId,aliasCode).orElseThrow(()->new ImException("IM_ROUTE_UNAVAILABLE"));
        var release=releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope),alias.releaseId()).orElseThrow(()->new ImException("IM_ROUTE_UNAVAILABLE"));
        ImRules.require(definition.status()==AgentDefinitionStatus.ACTIVE && alias.status()==AgentAliasStatus.ACTIVE
                && release.status()==AgentReleaseStatus.ACTIVE && release.definitionId().equals(definitionId),"IM_ROUTE_UNAVAILABLE");
    }
    public List<UserChoice> users(SecurityContext context,long after,int limit) {
        ImRules.require(context.hasPermission("im:channel:manage") || context.hasPermission("im:member:manage"),"IM_PERMISSION_DENIED");
        ImRules.require(policy.available(context),"IM_TENANT_NOT_ENABLED"); cursor(after);
        return jdbc.query("""
                select u.id,u.display_name from sys_user u join sys_user_tenant m on m.user_id=u.id
                join sys_tenant t on t.id=m.tenant_id join sys_tenant_app a on a.tenant_id=t.id
                join sys_app app on app.id=a.app_id
                where m.tenant_id=? and a.app_id=? and u.status='ACTIVE' and m.status='ACTIVE'
                and t.status='ACTIVE' and a.status='ACTIVE' and app.status='ACTIVE' and u.id>? order by u.id limit ?
                """,(r,n)->new UserChoice(r.getLong(1),r.getString(2)),context.tenantId(),context.appId(),after,ImRules.limit(limit));
    }
    public List<ImMemberView> memberViews(SecurityContext context, List<io.saasforge.im.core.ImParticipant> members) {
        if (members.isEmpty()) { return List.of(); }
        var ids=members.stream().filter(io.saasforge.im.core.ImParticipant::active)
                .map(io.saasforge.im.core.ImParticipant::principalId).distinct().toList();
        if (ids.isEmpty()) { return members.stream().map(member -> ImMemberView.of(member,null)).toList(); }
        var arguments=new java.util.ArrayList<Object>();
        arguments.add(context.tenantId()); arguments.add(context.appId()); arguments.addAll(ids);
        var names=jdbc.query("""
                select u.id,u.display_name from sys_user u join sys_user_tenant m on m.user_id=u.id
                join sys_tenant t on t.id=m.tenant_id join sys_tenant_app a on a.tenant_id=t.id
                join sys_app app on app.id=a.app_id
                where m.tenant_id=? and a.app_id=? and u.status='ACTIVE' and m.status='ACTIVE'
                and t.status='ACTIVE' and a.status='ACTIVE' and app.status='ACTIVE' and u.id in (
                """+String.join(",",java.util.Collections.nCopies(ids.size(),"?"))+")",
                (r,n)->new UserChoice(r.getLong(1),r.getString(2)),arguments.toArray());
        var byId=new java.util.HashMap<Long,String>();
        names.forEach(name -> byId.put(name.id(),name.displayName()));
        return members.stream().map(member -> ImMemberView.of(member,byId.get(member.principalId()))).toList();
    }
    public void requireTarget(SecurityContext context,Long target) {
        ImRules.id(target);
        try { iam.createSecurityContext(target,context.tenantId(),context.appContext()); }
        catch(io.saasforge.iam.application.IamAuthenticationException | io.saasforge.iam.application.IamTenantAccessDeniedException denied) {
            throw new ImException("IM_TARGET_NOT_ELIGIBLE");
        }
    }
    public List<Binding> bindings(SecurityContext context,Long channelId,boolean own,long after,int limit) {
        policy.require(context,"im:binding:manage"); if(!own) { policy.requireConfigurationManager(context); } cursor(after);
        return jdbc.query("select id,channel_id,external_subject,principal_id,status,bound_at,activated_at,revoked_at from im_external_binding "
                +"where tenant_id=? and source_app_id=? and channel_id=coalesce(cast(? as bigint),channel_id) and id>? "+(own?"and principal_id=? ":"")+"order by id limit ?",
                (r,n)->new Binding(r.getLong(1),r.getLong(2),r.getString(3),r.getLong(4),r.getString(5),instant(r.getTimestamp(6)),instant(r.getTimestamp(7)),instant(r.getTimestamp(8))),
                own?new Object[]{context.tenantId(),context.appId(),channelId,after,context.actor().actorId(),ImRules.limit(limit)}
                        :new Object[]{context.tenantId(),context.appId(),channelId,after,ImRules.limit(limit)});
    }
    public static Binding binding(ImExternalBinding b) {
        return new Binding(b.id(),b.channelId(),b.externalSubject(),b.principalId(),b.status().name(),b.boundAt(),b.activatedAt(),b.revokedAt());
    }
    public List<Dispatch> dispatches(SecurityContext context,Long conversationId,long after,int limit) {
        policy.require(context,"im:conversation:read"); var actor=ImActor.from(context); var member=access.member(actor,conversationId);
        boolean handler=access.handler(context,member); cursor(after);
        return jdbc.query("select id from im_dispatch where tenant_id=? and source_app_id=? and conversation_id=? and id>? "
                +(handler?"":"and requested_by=? ")+"order by id limit ?",(r,n)->dispatches.findDispatch(actor.scope(),r.getLong(1)),
                handler?new Object[]{context.tenantId(),context.appId(),conversationId,after,ImRules.limit(limit)}
                        :new Object[]{context.tenantId(),context.appId(),conversationId,after,actor.principalId(),ImRules.limit(limit)})
                .stream().map(this::dispatch).toList();
    }
    Long botReplyId(ImScope scope, Long conversation, Dispatch dispatch) {
        var rows = jdbc.query("""
                select id from im_message where tenant_id=? and source_app_id=? and conversation_id=?
                    and run_id=? and role='BOT' and reply_to_id=?
                """, (row, index) -> row.getLong(1), scope.tenantId(), scope.sourceAppId(), conversation,
                dispatch.runId(), dispatch.messageId());
        ImRules.require(rows.size() <= 1, "IM_RUN_ASSOCIATION_INVALID");
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public ImDispatch dispatchByRun(ImScope scope,Long runId) {
        var rows=jdbc.query("select id from im_dispatch where tenant_id=? and source_app_id=? and run_id=?",(r,n)->r.getLong(1),scope.tenantId(),scope.sourceAppId(),runId);
        ImRules.require(rows.size()<=1,"IM_RUN_ASSOCIATION_INVALID"); return rows.isEmpty()?null:dispatches.findDispatch(scope,rows.getFirst());
    }
    public Long externalConversation(ImScope scope,Long channelId,String key) {
        var rows=jdbc.query("select id from im_conversation where tenant_id=? and source_app_id=? and channel_id=? and external_key=?",
                (r,n)->r.getLong(1),scope.tenantId(),scope.sourceAppId(),channelId,key); return rows.isEmpty()?null:rows.getFirst();
    }
    public List<Delivery> deliveries(SecurityContext context,Long conversationId,long after,int limit) {
        policy.require(context,"im:conversation:read"); var actor=ImActor.from(context); var member=access.member(actor,conversationId);
        boolean handler=access.handler(context,member); cursor(after);
        return jdbc.query("select v.id,v.message_id,v.dispatch_id,v.state,v.attempts,v.unresolved_acceptance,v.failure_code,v.next_attempt_at,v.receipt from im_delivery v join im_dispatch d on d.tenant_id=v.tenant_id and d.source_app_id=v.source_app_id and d.id=v.dispatch_id where v.tenant_id=? and v.source_app_id=? and v.conversation_id=? and v.id>? "+(handler?"":"and d.requested_by=? ")+"order by v.id limit ?",
                (r,n)->new Delivery(r.getLong(1),r.getLong(2),r.getLong(3),r.getString(4),r.getInt(5),r.getBoolean(6),r.getString(7),instant(r.getTimestamp(8)),r.getString(9)),
                handler?new Object[]{context.tenantId(),context.appId(),conversationId,after,ImRules.limit(limit)}
                        :new Object[]{context.tenantId(),context.appId(),conversationId,after,actor.principalId(),ImRules.limit(limit)});
    }
    public static Delivery delivery(io.saasforge.im.core.ImDelivery d) {
        return new Delivery(d.id(),d.messageId(),d.dispatchId(),d.state().name(),d.attempts(),d.unresolvedAcceptance(),d.failureCode(),d.nextAttemptAt(),d.receipt());
    }
    private Dispatch dispatch(ImDispatch d) {
        var states=d.runId()==null?List.<String>of():jdbc.query("select status from agent_run where tenant_id=? and source_app_id=? and id=?",
                (r,n)->r.getString(1),d.tenantId(),d.sourceAppId(),d.runId());
        return new Dispatch(d.id(),d.messageId(),d.requestedBy(),d.state().name(),d.threadId(),d.runId(),d.cancelRequested(),d.failureCode(),d.createdAt(),states.isEmpty()?null:states.getFirst());
    }
    private static Instant instant(java.sql.Timestamp value) { return value==null?null:value.toInstant(); }
    private static void cursor(long after) { ImRules.require(after>=0,"IM_INVALID_CURSOR"); }
}
