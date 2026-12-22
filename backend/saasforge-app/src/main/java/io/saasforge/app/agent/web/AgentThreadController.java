package io.saasforge.app.agent.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.thread.AgentThreadCommands;
import io.saasforge.agent.application.thread.AgentThreadService;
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

import java.time.Clock;

@RestController
@RequestMapping("/api/v1/agent-threads")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentThreadController {

    private static final String THREAD_RESOURCE_CODE = "agent:thread";
    private static final String RUN_RESOURCE_CODE = "agent:run";

    private final ObjectProvider<AgentThreadService> threadServiceProvider;
    private final ObjectProvider<AgentRunSubmissionService> submissionServiceProvider;
    private final AgentRuntimeWebMapper mapper;
    private final Clock clock;

    public AgentThreadController(
            ObjectProvider<AgentThreadService> threadServiceProvider,
            ObjectProvider<AgentRunSubmissionService> submissionServiceProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        this.threadServiceProvider = threadServiceProvider;
        this.submissionServiceProvider = submissionServiceProvider;
        this.mapper = new AgentRuntimeWebMapper();
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    @PostMapping
    @RequirePermission(permissionCode = "agent:thread:run", resourceCode = THREAD_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentRuntimeResponses.ThreadResponse> create(@RequestBody JsonNode body) {
        return WebResponse.success(mapper.thread(threadService().create(
                SecurityContextHolder.requireContext(),
                mapper.toCreateThread(body)
        )));
    }

    @GetMapping("/receipt")
    @RequirePermission(permissionCode = "agent:thread:run", resourceCode = THREAD_RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentRuntimeResponses.ThreadCreationReceiptResponse>> creationReceipt(
            @RequestParam Long definitionId,
            @RequestParam String aliasCode,
            @RequestParam String idempotencyKey
    ) {
        var receipt = threadService().findCreationReceipt(
                SecurityContextHolder.requireContext(),
                new AgentThreadCommands.CreateThread(definitionId, aliasCode, idempotencyKey));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(WebResponse.success(receipt.map(thread -> new AgentRuntimeResponses.ThreadCreationReceiptResponse(
                        thread.threadId(), thread.agentDefinitionId())).orElse(null)));
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentRuntimeResponses.ThreadPageResponse> list(
            @RequestParam(defaultValue = "0") long beforeThreadId,
            @RequestParam(defaultValue = "20") int limit
    ) {
        AgentRuntimeViews.ThreadPage page = threadService().list(
                SecurityContextHolder.requireContext(), beforeThreadId, limit);
        return WebResponse.success(new AgentRuntimeResponses.ThreadPageResponse(
                page.items().stream().map(mapper::thread).toList(), page.nextBeforeThreadId()));
    }

    @GetMapping("/{threadId}")
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentRuntimeResponses.ThreadResponse> get(@PathVariable Long threadId) {
        return WebResponse.success(mapper.thread(threadService().get(
                SecurityContextHolder.requireContext(),
                threadId
        )));
    }

    @GetMapping("/{threadId}/messages")
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentRuntimeResponses.MessagePageResponse> listMessages(
            @PathVariable Long threadId,
            @RequestParam(defaultValue = "0") long beforeSequence,
            @RequestParam(defaultValue = "20") int limit
    ) {
        return WebResponse.success(mapper.messagePage(threadService().listMessages(
                SecurityContextHolder.requireContext(),
                threadId,
                beforeSequence,
                limit
        )));
    }

    @GetMapping("/{threadId}/messages/{messageId}")
    @RequirePermission(permissionCode = "agent:run:read", resourceCode = RUN_RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentRuntimeResponses.MessageDetailResponse>> getMessage(
            @PathVariable Long threadId,
            @PathVariable Long messageId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(WebResponse.success(mapper.messageDetail(threadService().getMessage(
                        SecurityContextHolder.requireContext(),
                        threadId,
                        messageId
                ))));
    }

    @GetMapping("/{threadId}/runs/receipt")
    @RequirePermission(permissionCode = "agent:thread:run", resourceCode = THREAD_RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentRuntimeResponses.RunSubmissionResponse>> receipt(
            @PathVariable Long threadId, @RequestParam String idempotencyKey) {
        var accepted = submissionService().findThreadReceipt(
                SecurityContextHolder.requireContext(), threadId, idempotencyKey);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(WebResponse.success(accepted.map(mapper::submission).orElse(null)));
    }

    @PostMapping("/{threadId}/runs")
    @RequirePermission(permissionCode = "agent:thread:run", resourceCode = THREAD_RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentRuntimeResponses.RunSubmissionResponse> appendRun(
            @PathVariable Long threadId,
            @RequestBody JsonNode body
    ) {
        AgentRuntimeRequests.AppendRun request = mapper.toAppendRun(body);
        SecurityContext context = SecurityContextHolder.requireContext();
        AgentRuntimeViews.ThreadView thread = threadService().get(context, threadId);
        return WebResponse.success(mapper.submission(submissionService().submitInteractive(mapper.toSubmitRun(
                context,
                thread,
                threadId,
                request,
                clock.instant()
        ))));
    }

    private AgentThreadService threadService() {
        return FeatureAvailability.require(
                threadServiceProvider,
                "AGENT_RUNTIME_QUERY_UNAVAILABLE",
                "agent runtime query feature is not configured"
        );
    }

    private AgentRunSubmissionService submissionService() {
        return FeatureAvailability.require(
                submissionServiceProvider,
                "AGENT_RUNTIME_SUBMISSION_UNAVAILABLE",
                "agent runtime submission feature is not configured"
        );
    }
}
