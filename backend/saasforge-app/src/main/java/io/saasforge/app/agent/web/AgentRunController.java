package io.saasforge.app.agent.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.runtime.AgentRunCancellationService;
import io.saasforge.agent.application.AgentRunReplayService;
import io.saasforge.agent.core.run.AgentRunStatus;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/agent-runs")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentRunController {

    private static final String RUN_RESOURCE_CODE = "agent:run";

    private final ObjectProvider<AgentRuntimeQueryService> queryServiceProvider;
    private final ObjectProvider<AgentRunCancellationService> cancellationServiceProvider;
    private final ObjectProvider<AgentRunReplayService> replayServiceProvider;
    private final AgentRuntimeWebMapper mapper;

    public AgentRunController(
            ObjectProvider<AgentRuntimeQueryService> queryServiceProvider,
            ObjectProvider<AgentRunCancellationService> cancellationServiceProvider,
            ObjectProvider<AgentRunReplayService> replayServiceProvider
    ) {
        this.queryServiceProvider = queryServiceProvider;
        this.cancellationServiceProvider = cancellationServiceProvider;
        this.replayServiceProvider = replayServiceProvider;
        this.mapper = new AgentRuntimeWebMapper();
    }

    @PostMapping("/{runId}/replays")
    @RequirePermission(permissionCode = "agent:run:replay", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentRuntimeResponses.RunReplayResponse> replay(
            @PathVariable Long runId,
            @RequestBody JsonNode body
    ) {
        return WebResponse.success(mapper.replay(replayService().replay(
                SecurityContextHolder.requireContext(), runId, mapper.toReplayRun(body)
        )));
    }

    @GetMapping("/{runId}/replays/receipt")
    @RequirePermission(permissionCode = "agent:run:replay", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentRuntimeResponses.RunReplayResponse>> replayReceipt(
            @PathVariable Long runId, @RequestParam String idempotencyKey) {
        var receipt = replayService().findReceipt(SecurityContextHolder.requireContext(), runId, idempotencyKey);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(WebResponse.success(receipt.map(mapper::replay).orElse(null)));
    }

    @GetMapping("/{runId}/replays")
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<AgentRuntimeResponses.RunReplayResponse>> replays(@PathVariable Long runId) {
        return WebResponse.success(replayService().list(SecurityContextHolder.requireContext(), runId)
                .stream().map(mapper::replay).toList());
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentRuntimeResponses.RunPageResponse> list(
            @RequestParam(required = false) Set<AgentRunStatus> status,
            @RequestParam(required = false) String createdFrom,
            @RequestParam(required = false) String createdTo,
            @RequestParam(required = false) String beforeRunId,
            @RequestParam(defaultValue = "20") int limit
    ) {
        return WebResponse.success(mapper.runPage(queryService().listRuns(
                SecurityContextHolder.requireContext(),
                mapper.toRunsQuery(status, createdFrom, createdTo, beforeRunId, limit)
        )));
    }

    @GetMapping("/{runId}")
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentRuntimeResponses.RunDetailResponse> get(@PathVariable Long runId) {
        return WebResponse.success(mapper.runDetail(queryService().getRun(
                SecurityContextHolder.requireContext(),
                runId
        )));
    }

    @PostMapping("/{runId}/cancel")
    @RequirePermission(permissionCode = "agent:run:cancel", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentRuntimeResponses.RunCancellationResponse> cancel(
            @PathVariable Long runId,
            @RequestBody JsonNode body
    ) {
        String idempotencyKey = mapper.toCancelIdempotencyKey(body);
        SecurityContext context = SecurityContextHolder.requireContext();
        queryService().getRun(context, runId);
        return WebResponse.success(mapper.cancellation(cancellationService().request(context, runId, idempotencyKey)));
    }

    private AgentRuntimeQueryService queryService() {
        return FeatureAvailability.require(
                queryServiceProvider,
                "AGENT_RUNTIME_QUERY_UNAVAILABLE",
                "agent runtime query feature is not configured"
        );
    }

    private AgentRunCancellationService cancellationService() {
        return FeatureAvailability.require(
                cancellationServiceProvider,
                "AGENT_RUN_CANCELLATION_UNAVAILABLE",
                "agent run cancellation feature is not configured"
        );
    }

    private AgentRunReplayService replayService() {
        return FeatureAvailability.require(
                replayServiceProvider,
                "AGENT_RUN_REPLAY_UNAVAILABLE",
                "agent run replay feature is not configured"
        );
    }
}
