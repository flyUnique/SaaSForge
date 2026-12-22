package io.saasforge.app.agent.studio;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.studio.AgentDraftService;
import io.saasforge.agent.application.studio.AgentDraftMaterializationService;
import io.saasforge.agent.application.studio.AgentStudioPublishService;
import io.saasforge.agent.application.studio.AgentStudioVersionQueryService;
import io.saasforge.agent.application.studio.AgentStudioShellService;
import io.saasforge.agent.application.studio.AgentStudioRollbackService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.port.metadata.AgentStudioResourceValidationPort;
import io.saasforge.app.agent.web.AgentAdminTenantOnly;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.agent.schedule.AgentScheduleService;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

@RestController
@RequestMapping("/api/v1/agent-definitions/{definitionId}/studio")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentStudioController {

    private static final String RESOURCE_CODE = "agent:definition";

    private final ObjectProvider<AgentDraftService> serviceProvider;
    private final ObjectProvider<AgentStudioShellService> shellProvider;
    private final ObjectProvider<AgentStudioResourceValidationPort> resourceProvider;
    private final ObjectProvider<AgentDraftMaterializationService> materializationProvider;
    private final ObjectProvider<AgentStudioPublishService> publishProvider;
    private final ObjectProvider<AgentStudioVersionQueryService> versionProvider;
    private final ObjectProvider<AgentStudioRollbackService> rollbackProvider;
    private final ObjectProvider<AgentPreviewService> previewProvider;
    private final ObjectProvider<AgentScheduleService> scheduleProvider;
    private final ObjectProvider<AgentPromptOptimizationService> optimizationProvider;
    private final ObjectProvider<AgentStudioResourceCatalogService> catalogProvider;
    private final AgentStudioWebMapper mapper = new AgentStudioWebMapper();

    public AgentStudioController(
            ObjectProvider<AgentDraftService> serviceProvider,
            ObjectProvider<AgentStudioShellService> shellProvider,
            ObjectProvider<AgentStudioResourceValidationPort> resourceProvider,
            ObjectProvider<AgentDraftMaterializationService> materializationProvider,
            ObjectProvider<AgentStudioPublishService> publishProvider,
            ObjectProvider<AgentStudioVersionQueryService> versionProvider,
            ObjectProvider<AgentStudioRollbackService> rollbackProvider,
            ObjectProvider<AgentPreviewService> previewProvider,
            ObjectProvider<AgentScheduleService> scheduleProvider,
            ObjectProvider<AgentPromptOptimizationService> optimizationProvider,
            ObjectProvider<AgentStudioResourceCatalogService> catalogProvider
    ) {
        this.serviceProvider = serviceProvider;
        this.shellProvider = shellProvider;
        this.resourceProvider = resourceProvider;
        this.materializationProvider = materializationProvider;
        this.publishProvider = publishProvider;
        this.versionProvider = versionProvider;
        this.rollbackProvider = rollbackProvider;
        this.previewProvider = previewProvider;
        this.scheduleProvider = scheduleProvider;
        this.optimizationProvider = optimizationProvider;
        this.catalogProvider = catalogProvider;
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:definition:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.StudioShellResponse>> shell(
            @PathVariable Long definitionId
    ) {
        AgentStudioShellService.Shell shell = shellService().get(context(), definitionId);
        return noStore(WebResponse.success(new AgentStudioResponses.StudioShellResponse(
                true,
                previewProvider.getIfAvailable() != null,
                mapper.definitionSummary(shell.definition()),
                shell.draft(),
                shell.published(),
                shell.permissions()
        )));
    }

    @GetMapping("/draft")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.DraftResponse>> draft(@PathVariable Long definitionId) {
        return noStore(WebResponse.success(mapper.draft(service().get(context(), definitionId))));
    }

    @PutMapping("/draft")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.DraftResponse>> save(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        SecurityContext context = context();
        return noStore(WebResponse.success(mapper.draft(service().save(
                context,
                definitionId,
                mapper.toSaveDraft(context, definitionId, body, resources())
        ))));
    }

    @PostMapping("/draft/reset")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.DraftResponse>> reset(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        return noStore(WebResponse.success(mapper.draft(service().reset(
                context(), definitionId, mapper.toResetDraft(body)
        ))));
    }

    @PostMapping("/draft/validate")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.ValidationResponse>> validate(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        SecurityContext context = context();
        return noStore(WebResponse.success(mapper.validation(service().validate(
                context,
                definitionId,
                mapper.toValidateDraft(body)
        ))));
    }

    @PostMapping("/draft/materialize")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.MaterializedReleaseResponse>> materialize(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        return noStore(WebResponse.success(mapper.materialized(materialization().materialize(
                context(), definitionId, mapper.toExpectedDraftVersion(body)
        ))));
    }

    @PostMapping("/draft/publish")
    @RequirePermission(permissionCode = "agent:definition:publish", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.PublishResponse>> publish(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        return noStore(WebResponse.success(mapper.published(publisher().publish(
                context(), definitionId, mapper.toPublishDraft(body)
        ))));
    }

    @GetMapping("/versions")
    @RequirePermission(permissionCode = "agent:definition:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.VersionHistoryResponse>> versions(
            @PathVariable Long definitionId
    ) {
        return noStore(WebResponse.success(mapper.versions(versions().history(context(), definitionId))));
    }

    @GetMapping("/resources")
    @RequirePermission(permissionCode = "agent:definition:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.ResourcesResponse>> resources(
            @PathVariable Long definitionId,
            @RequestParam(required = false) Long afterCapabilityVersionId,
            @RequestParam(required = false) Long afterSkillDefinitionId,
            @RequestParam(required = false) String skillKeyword,
            @RequestParam(required = false) List<Long> skillReleaseIds
    ) {
        AgentStudioResourceCatalogService catalog = FeatureAvailability.require(
                catalogProvider, "AGENT_STUDIO_UNAVAILABLE", "Agent Studio resources are not configured"
        );
        return noStore(WebResponse.success(mapper.resources(catalog.list(context(), definitionId,
                new AgentStudioResourceCatalogService.Query(afterCapabilityVersionId, afterSkillDefinitionId,
                        skillKeyword, skillReleaseIds)))));
    }

    @PostMapping("/versions/rollback")
    @RequirePermission(permissionCode = "agent:definition:publish", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentDefinitionViews.AliasView>> rollback(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        return noStore(WebResponse.success(rollbackService().rollback(
                context(), definitionId, mapper.toRollbackAlias(body)
        )));
    }

    @PostMapping("/draft/preview-runs")
    @RequirePermission(permissionCode = "agent:definition:preview", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.PreviewRunResponse>> preview(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        AgentStudioRequests.PreviewRun request = mapper.toPreviewRun(body);
        return noStore(WebResponse.success(mapper.preview(previewer().preview(
                context(),
                definitionId,
                mapper.expectedDraftVersion(request),
                mapper.optionalPositiveLong(request.threadId(), "threadId"),
                request.idempotencyKey(),
                request.content()
        ))));
    }

    @GetMapping("/draft/preview-runs/receipt")
    @RequirePermission(permissionCode = "agent:definition:preview", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.PreviewRunResponse>> previewReceipt(
            @PathVariable Long definitionId, @RequestParam String idempotencyKey,
            @RequestParam(required = false) Long threadId) {
        var accepted = previewer().findReceipt(context(), definitionId, threadId, idempotencyKey);
        return noStore(WebResponse.success(accepted.map(mapper::preview).orElse(null)));
    }

    @GetMapping("/schedules")
    @RequirePermission(permissionCode = "agent:definition:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<AgentStudioResponses.ScheduleResponse>> schedules(@PathVariable Long definitionId) {
        return WebResponse.success(scheduler().list(context(), definitionId).stream().map(mapper::schedule).toList());
    }

    @PostMapping("/schedules")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.ScheduleResponse>> createSchedule(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        return noStore(WebResponse.success(mapper.schedule(
                scheduler().create(context(), mapper.toCreateSchedule(definitionId, body))
        )));
    }

    @PostMapping("/schedules/{bindingId}/enable")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentStudioResponses.ScheduleResponse> enableSchedule(
            @PathVariable Long definitionId,
            @PathVariable Long bindingId
    ) {
        return WebResponse.success(mapper.schedule(scheduler().setEnabled(context(), definitionId, bindingId, true)));
    }

    @PostMapping("/schedules/{bindingId}/disable")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentStudioResponses.ScheduleResponse> disableSchedule(
            @PathVariable Long definitionId,
            @PathVariable Long bindingId
    ) {
        return WebResponse.success(mapper.schedule(scheduler().setEnabled(context(), definitionId, bindingId, false)));
    }

    @PostMapping("/draft/prompt-optimizations")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentStudioResponses.PromptOptimizationResponse>> optimizePrompt(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        AgentStudioRequests.PromptOptimization request = mapper.toPromptOptimization(body);
        return noStore(WebResponse.success(mapper.promptOptimization(optimizer().optimize(
                context(), definitionId, request.instruction(), request.goal(), request.idempotencyKey()
        ))));
    }

    private AgentDraftService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "AGENT_STUDIO_UNAVAILABLE",
                "Agent Studio is not configured"
        );
    }

    private AgentStudioShellService shellService() {
        return FeatureAvailability.require(
                shellProvider,
                "AGENT_STUDIO_UNAVAILABLE",
                "Agent Studio is not configured"
        );
    }

    private AgentStudioResourceValidationPort resources() {
        return resourceProvider.getIfAvailable(AgentStudioResourceValidationPort::unavailable);
    }

    private AgentDraftMaterializationService materialization() {
        return FeatureAvailability.require(
                materializationProvider, "AGENT_STUDIO_UNAVAILABLE", "Agent Studio publishing is not configured"
        );
    }

    private AgentStudioPublishService publisher() {
        return FeatureAvailability.require(
                publishProvider, "AGENT_STUDIO_UNAVAILABLE", "Agent Studio publishing is not configured"
        );
    }

    private AgentStudioVersionQueryService versions() {
        return FeatureAvailability.require(
                versionProvider, "AGENT_STUDIO_UNAVAILABLE", "Agent Studio version history is not configured"
        );
    }

    private AgentStudioRollbackService rollbackService() {
        return FeatureAvailability.require(
                rollbackProvider, "AGENT_STUDIO_UNAVAILABLE", "Agent Studio rollback is not configured"
        );
    }

    private AgentPreviewService previewer() {
        return FeatureAvailability.require(
                previewProvider, "AGENT_STUDIO_PREVIEW_UNAVAILABLE", "Agent Studio preview is not configured"
        );
    }

    private AgentScheduleService scheduler() {
        return FeatureAvailability.require(
                scheduleProvider, "AGENT_SCHEDULE_UNAVAILABLE", "Agent schedule integration is not configured"
        );
    }

    private AgentPromptOptimizationService optimizer() {
        return FeatureAvailability.require(
                optimizationProvider, "AGENT_PROMPT_OPTIMIZER_UNAVAILABLE", "Prompt optimizer is not configured"
        );
    }

    private static SecurityContext context() {
        return SecurityContextHolder.requireContext();
    }

    private static <T> ResponseEntity<WebResponse<T>> noStore(WebResponse<T> body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
