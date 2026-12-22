package io.saasforge.app.agent.web;

import io.saasforge.agent.application.thread.AgentConversationQueryService;
import io.saasforge.app.agent.stream.AgentConversationStreamService;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/v1/agent-threads/{threadId}/conversation")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentConversationController {

    private static final Pattern CURSOR = Pattern.compile("[0-9a-f]{64}");

    private final ObjectProvider<AgentConversationQueryService> queryServiceProvider;
    private final ObjectProvider<AgentConversationStreamService> streamServiceProvider;
    private final AgentRuntimeWebMapper mapper = new AgentRuntimeWebMapper();

    public AgentConversationController(
            ObjectProvider<AgentConversationQueryService> queryServiceProvider,
            ObjectProvider<AgentConversationStreamService> streamServiceProvider) {
        this.queryServiceProvider = queryServiceProvider;
        this.streamServiceProvider = streamServiceProvider;
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = "agent:run", scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentRuntimeResponses.ConversationSnapshotResponse>> snapshot(
            @PathVariable Long threadId,
            @RequestParam(defaultValue = "0") long beforeSequence,
            @RequestParam(defaultValue = "20") int limit) {
        var query = FeatureAvailability.require(queryServiceProvider, "AGENT_CONVERSATION_QUERY_UNAVAILABLE",
                "agent conversation query is not configured");
        var snapshot = query.snapshot(SecurityContextHolder.requireContext(), threadId, beforeSequence, limit);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(WebResponse.success(mapper.conversationSnapshot(snapshot)));
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = "agent:run", scope = DataScopeType.ALL)
    public ResponseEntity<SseEmitter> stream(
            @PathVariable Long threadId,
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
        String cursor = conversationCursor(lastEventId);
        var stream = FeatureAvailability.require(streamServiceProvider, "AGENT_CONVERSATION_STREAM_UNAVAILABLE",
                "agent conversation stream is not configured");
        var emitter = stream.open(SecurityContextHolder.requireContext(), threadId, cursor);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    private static String conversationCursor(String lastEventId) {
        if (lastEventId == null || lastEventId.isEmpty()) {
            return null;
        }
        if (!CURSOR.matcher(lastEventId).matches()) {
            throw new IllegalArgumentException("Last-Event-ID must be a 64-character lowercase hexadecimal cursor");
        }
        return lastEventId;
    }
}
