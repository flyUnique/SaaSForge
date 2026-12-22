package io.saasforge.app.im.agent;

import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.port.context.AgentOutputReferencePort;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.core.run.AgentRunResult;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.security.SecurityContext;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;

/** IM visibility and Agent source authorization remain independent of any external provider. */
public final class ImAgentSourceAccess {
    private final AgentRunRepository runs;
    private final AgentRunResultRepository results;
    private final AgentCurrentSecurityContextResolver identities;
    private final ImApplicationPolicy identityPolicy;
    private final ImAccess access;
    private final ImUiQueries queries;
    private final Supplier<AgentSessionSourcePolicy> sources;
    private final Supplier<AgentOutputReferencePort> references;
    private final Supplier<ImMessageService> messages;
    private final JdbcTemplate jdbc;

    public ImAgentSourceAccess(AgentRunRepository runs, AgentRunResultRepository results,
            AgentCurrentSecurityContextResolver identities, ImApplicationPolicy identityPolicy,
            ImAccess access, ImUiQueries queries, Supplier<AgentSessionSourcePolicy> sources,
            Supplier<AgentOutputReferencePort> references, Supplier<ImMessageService> messages,
            JdbcTemplate jdbc) {
        this.runs = runs;
        this.results = results;
        this.identities = identities;
        this.identityPolicy = identityPolicy;
        this.access = access;
        this.queries = queries;
        this.sources = sources;
        this.references = references;
        this.messages = messages;
        this.jdbc = jdbc;
    }

    public ImContent project(AgentRun run, Long step, Long message, String digest, ImContent text) {
        var provider = references.get();
        if (provider == null) return text;
        var accepted = acceptedResult(run.scope(), run.id());
        ImRules.require(accepted.finalMessageId().equals(message)
                        && accepted.modelObservationId().equals(step)
                        && accepted.finalDigest().equals(digest), "IM_AGENT_RESULT_UNAVAILABLE");
        var ids = provider.acceptedReferences(run, step, message, digest);
        ImRules.require(ids != null && ids.size() + text.parts().size() <= 32, "IM_AGENT_RESULT_UNAVAILABLE");
        var unique = new HashSet<Long>();
        var parts = new ArrayList<>(text.parts());
        for (Long id : ids) {
            ImRules.require(id != null && id > 0 && unique.add(id), "IM_AGENT_RESULT_UNAVAILABLE");
            parts.add(new ImContent.Part(ImMessageKind.CITATION, null, null, null, null, null, id, null));
        }
        return new ImContent(parts);
    }

    public void authorizeResult(SecurityContext context, AgentRun run, Long step) {
        try {
            validateStream(context, new ImScope(run.scope().tenantId(), run.scope().sourceAppId()), run.id(), step);
        } catch (AgentRuntimePolicyException denied) {
            throw new ImException("IM_AGENT_RESULT_ACCESS_DENIED");
        }
    }

    public void validateStream(SecurityContext context, ImScope scope, Long runId, Long step) {
        if (!scope.equals(ImActor.from(context).scope())) throw unavailable();
        try {
            // Revalidate the reader's actual session, including a legitimate new session for
            // the same principal; the old Run snapshot cannot replace current read authority.
            context = identityPolicy.current(context);
        } catch (ImException denied) {
            throw unavailable();
        }
        var runtime = new AgentRuntimeScope(scope.tenantId(), scope.sourceAppId());
        var run = runs.findById(runtime, runId).orElseThrow(ImAgentSourceAccess::unavailable);
        if (!run.identitySnapshot().principalId().equals(context.actor().actorId())
                || run.identitySnapshot().principalType() != context.actor().actorType()) {
            var dispatch = queries.dispatchByRun(scope, runId);
            if (dispatch == null) throw unavailable();
            access.requireHandler(context, ImActor.from(context), dispatch.conversationId());
            // Handler assignment never delegates private external sources. Only native message
            // and published metadata sources may use the requester's revalidated identity.
            boolean external = Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from agent_scope_source_dependency d join agent_scope_session s
                    on s.id=d.session_id and s.tenant_id=d.tenant_id and s.source_app_id=d.source_app_id
                    where s.tenant_id=? and s.source_app_id=? and s.thread_id=? and s.agent_release_id=?
                    and d.target_kind='SESSION'
                    and d.source_kind not in ('AGENT_MESSAGE','AGENT_RELEASE','CAPABILITY','SKILL'))
                    """, Boolean.class, scope.tenantId(), scope.sourceAppId(), run.threadId(), run.agentReleaseId()));
            if (external) throw unavailable();
            context = identities.resolve(run.identitySnapshot());
        }
        var policy = sources.get();
        if (policy == null) throw unavailable();
        try {
            policy.requireReadable(context, new AgentSessionKey(runtime, run.identitySnapshot().principalType(),
                    run.identitySnapshot().principalId(), run.threadId(), run.agentReleaseId()));
        } catch (SecurityException denied) {
            throw unavailable();
        }
    }

    public AgentOutputReferencePort.AgentOutputReference read(SecurityContext context, Long conversation, Long reference) {
        var value = resolve(context, conversation, reference);
        var ids = jdbc.queryForList("""
                select id from im_message where tenant_id=? and source_app_id=? and conversation_id=?
                and run_id=? and role='BOT' order by id limit 2
                """, Long.class, context.tenantId(), context.appId(), conversation, value.runId());
        ImRules.require(ids.size() == 1, "IM_CITATION_NOT_FOUND");
        try {
            var message = messages.get().get(context, ids.getFirst());
            ImRules.require(message.content() != null && message.content().parts().stream()
                    .anyMatch(p -> p.kind() == ImMessageKind.CITATION && reference.equals(p.referenceId())),
                    "IM_CITATION_NOT_FOUND");
            return value;
        } catch (ImException denied) {
            if (Set.of("IM_CITATION_UNAVAILABLE", "IM_MESSAGE_NOT_FOUND", "IM_MESSAGE_NOT_VISIBLE",
                    "IM_MESSAGE_EXPIRED", "IM_MESSAGE_REDACTED").contains(denied.code())) {
                throw new ImException("IM_CITATION_NOT_FOUND");
            }
            throw denied;
        }
    }

    public AgentOutputReferencePort.AgentOutputReference resolve(SecurityContext context, Long conversation, Long reference) {
        var provider = references.get();
        ImRules.require(provider != null, "IM_CITATION_UNAVAILABLE");
        final AgentOutputReferencePort.AgentOutputReference value;
        try {
            value = provider.read(context, reference);
        } catch (AgentRuntimePolicyException | SecurityException denied) {
            throw new ImException("IM_CITATION_UNAVAILABLE");
        }
        ImRules.require(value != null && reference.equals(value.id()), "IM_CITATION_UNAVAILABLE");
        boolean associated = Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from im_dispatch where tenant_id=? and source_app_id=?
                and conversation_id=? and run_id=?)
                """, Boolean.class, context.tenantId(), context.appId(), conversation, value.runId()));
        ImRules.require(associated, "IM_CITATION_UNAVAILABLE");
        var scope = new AgentRuntimeScope(context.tenantId(), context.appId());
        var result = acceptedResult(scope, value.runId());
        ImRules.require(result.finalMessageId().equals(value.messageId()), "IM_CITATION_UNAVAILABLE");
        var run = runs.findById(scope, value.runId()).orElseThrow(ImAgentSourceAccess::unavailable);
        var accepted = provider.acceptedReferences(run, result.modelObservationId(),
                result.finalMessageId(), result.finalDigest());
        ImRules.require(accepted != null && accepted.size() < 32 && accepted.contains(reference),
                "IM_CITATION_UNAVAILABLE");
        try {
            validateStream(context, new ImScope(scope.tenantId(), scope.sourceAppId()),
                    value.runId(), result.modelObservationId());
        } catch (AgentRuntimePolicyException | SecurityException denied) {
            throw new ImException("IM_CITATION_UNAVAILABLE");
        }
        return value;
    }

    private AgentRunResult acceptedResult(AgentRuntimeScope scope, Long runId) {
        return results.findByRunId(scope, runId)
                .filter(result -> scope.equals(result.scope()) && runId.equals(result.runId()))
                .orElseThrow(() -> new ImException("IM_AGENT_RESULT_UNAVAILABLE"));
    }

    private static AgentRuntimePolicyException unavailable() {
        return new AgentRuntimePolicyException("AGENT_SESSION_SOURCE_UNAVAILABLE");
    }
}
