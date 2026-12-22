package io.saasforge.app.agent.web;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.event.AgentRunEventQueryService;
import io.saasforge.app.agent.stream.AgentRunEventStreamService;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.SecurityContext;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/v1/agent-runs")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentRunEventStreamController {

    private static final String RUN_RESOURCE_CODE = "agent:run";

    private final ObjectProvider<AgentRunEventQueryService> queryServiceProvider;
    private final ObjectProvider<AgentRunEventStreamService> streamServiceProvider;
    private final AgentRuntimeWebMapper mapper;
    private final ObjectMapper objectMapper;

    public AgentRunEventStreamController(
            ObjectProvider<AgentRunEventQueryService> queryServiceProvider,
            ObjectProvider<AgentRunEventStreamService> streamServiceProvider,
            ObjectMapper objectMapper
    ) {
        this.queryServiceProvider = queryServiceProvider;
        this.streamServiceProvider = streamServiceProvider;
        this.mapper = new AgentRuntimeWebMapper();
        this.objectMapper = objectMapper;
    }

    @GetMapping("/{runId}/events")
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentRuntimeResponses.EventPageResponse> events(
            @PathVariable Long runId,
            @RequestParam(required = false) String afterSequence,
            @RequestParam(defaultValue = "100") int limit
    ) {
        return WebResponse.success(mapper.eventPage(queryService().findAfter(
                SecurityContextHolder.requireContext(),
                runId,
                mapper.toEventCursor(afterSequence, null),
                mapper.toEventLimit(limit)
        )));
    }

    @GetMapping(value = "/{runId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public SseEmitter stream(
            @PathVariable Long runId,
            @RequestParam(required = false) String afterSequence,
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId,
            HttpServletResponse response
    ) throws IOException {
        long cursor;
        try {
            cursor = mapper.toEventCursor(afterSequence, lastEventId);
        } catch (IllegalArgumentException exception) {
            writeBadRequest(response, exception);
            return null;
        }
        SecurityContext context = SecurityContextHolder.requireContext();
        return streamService().open(context, runId, cursor);
    }

    private AgentRunEventQueryService queryService() {
        return FeatureAvailability.require(
                queryServiceProvider,
                "AGENT_RUN_EVENT_QUERY_UNAVAILABLE",
                "agent run event query feature is not configured"
        );
    }

    private AgentRunEventStreamService streamService() {
        return FeatureAvailability.require(
                streamServiceProvider,
                "AGENT_RUN_EVENT_STREAM_UNAVAILABLE",
                "agent run event stream feature is not configured"
        );
    }

    private void writeBadRequest(HttpServletResponse response, IllegalArgumentException exception) throws IOException {
        response.setStatus(HttpStatus.BAD_REQUEST.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), WebResponse.failure("BAD_REQUEST", exception.getMessage()));
    }
}
