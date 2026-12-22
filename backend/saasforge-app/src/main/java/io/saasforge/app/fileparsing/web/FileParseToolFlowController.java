package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowQueryService;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.AuthorizedFlowBody;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowAttemptView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowDecisionView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowDependencyView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowItemView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeFilter;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowOwnerQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowSummary;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import static io.saasforge.app.fileparsing.web.FileParseToolFlowHttpSupport.id;
import static io.saasforge.app.fileparsing.web.FileParseToolFlowHttpSupport.optionalId;
import static io.saasforge.app.fileparsing.web.FileParseToolFlowHttpSupport.page;

@RestController
@RequestMapping("/api/v1/file-parsing/requests/{requestId}")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequirePermission(permissionCode = "file-parsing:request:read", resourceCode = "file-parsing:request", scope = DataScopeType.ALL)
public class FileParseToolFlowController {
    private final ObjectProvider<FileParseFlowQueryService> services;

    public FileParseToolFlowController(ObjectProvider<FileParseFlowQueryService> services) {
        this.services = Objects.requireNonNull(services);
    }

    @GetMapping("/stages/{receiptId}/flows")
    public WebResponse<PageResult<FlowSummary>> flows(@PathVariable String requestId, @PathVariable String receiptId,
            @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        return page(service().production(SecurityContextHolder.requireContext(), id(requestId), id(receiptId), FlowPageQuery.of(pageNo, pageSize)));
    }

    @GetMapping("/flows/{flowId}/nodes")
    public WebResponse<PageResult<FlowNodeView>> nodes(@PathVariable String requestId, @PathVariable String flowId,
            @RequestParam(required = false) String parentNodeId, @RequestParam(defaultValue = "false") boolean rootsOnly,
            @RequestParam(required = false) FileParseFlowNodeState state, @RequestParam(required = false) String nodePath,
            @RequestParam(required = false) Integer itemOrder,
            @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        var filter = new FlowNodeFilter(optionalId(parentNodeId), rootsOnly, state, nodePath, itemOrder);
        return page(service().pageNodes(SecurityContextHolder.requireContext(), FlowOwnerQuery.production(id(requestId), id(flowId)), filter, FlowPageQuery.of(pageNo, pageSize)));
    }

    @GetMapping("/flows/{flowId}/nodes/{nodeId}/attempts")
    public WebResponse<PageResult<FlowAttemptView>> attempts(@PathVariable String requestId, @PathVariable String flowId,
            @PathVariable String nodeId, @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        return page(service().pageAttempts(SecurityContextHolder.requireContext(), FlowOwnerQuery.production(id(requestId), id(flowId)), id(nodeId), FlowPageQuery.of(pageNo, pageSize)));
    }

    @GetMapping("/flows/{flowId}/decisions")
    public WebResponse<PageResult<FlowDecisionView>> decisions(@PathVariable String requestId, @PathVariable String flowId,
            @RequestParam(required = false) String nodeId, @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        return page(service().pageDecisions(SecurityContextHolder.requireContext(), FlowOwnerQuery.production(id(requestId), id(flowId)), optionalId(nodeId), FlowPageQuery.of(pageNo, pageSize)));
    }

    @GetMapping("/flows/{flowId}/nodes/{nodeId}/items")
    public WebResponse<PageResult<FlowItemView>> items(@PathVariable String requestId, @PathVariable String flowId,
            @PathVariable String nodeId, @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        return page(service().pageItems(SecurityContextHolder.requireContext(), FlowOwnerQuery.production(id(requestId), id(flowId)), id(nodeId), FlowPageQuery.of(pageNo, pageSize)));
    }

    @GetMapping("/flows/{flowId}/dependencies")
    public WebResponse<PageResult<FlowDependencyView>> dependencies(@PathVariable String requestId, @PathVariable String flowId,
            @RequestParam(required = false) String nodeId, @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        return page(service().pageDependencies(SecurityContextHolder.requireContext(), FlowOwnerQuery.production(id(requestId), id(flowId)), optionalId(nodeId), FlowPageQuery.of(pageNo, pageSize)));
    }

    @GetMapping("/flows/{flowId}/nodes/{nodeId}/output")
    public ResponseEntity<WebResponse<AuthorizedFlowBody>> output(@PathVariable String requestId, @PathVariable String flowId, @PathVariable String nodeId) {
        var body = service().readOutput(SecurityContextHolder.requireContext(), FlowOwnerQuery.production(id(requestId), id(flowId)), id(nodeId));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(body));
    }

    @GetMapping("/flows/{flowId}/structure")
    public WebResponse<io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowStructure> structure(@PathVariable String requestId, @PathVariable String flowId) {
        return WebResponse.success(service().structure(SecurityContextHolder.requireContext(), FlowOwnerQuery.production(id(requestId), id(flowId))));
    }

    @GetMapping("/flows/{flowId}/decisions/{decisionId}/evidence")
    public ResponseEntity<WebResponse<AuthorizedFlowBody>> decisionEvidence(@PathVariable String requestId, @PathVariable String flowId, @PathVariable String decisionId) {
        var body = service().readDecisionEvidence(SecurityContextHolder.requireContext(), FlowOwnerQuery.production(id(requestId), id(flowId)), id(decisionId));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(body));
    }

    private FileParseFlowQueryService service() {
        return services.getObject();
    }
}
