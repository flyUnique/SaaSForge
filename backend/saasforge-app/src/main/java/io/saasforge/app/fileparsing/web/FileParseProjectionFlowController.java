package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews;
import io.saasforge.fileparsing.application.toolflow.query.FileParseProjectionFlowQueryService;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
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
import static io.saasforge.app.fileparsing.web.FileParseToolFlowHttpSupport.page;

/** Quality projections belong to actual receipts; these routes do not address fictitious Flow/node attempts. */
@RestController
@RequestMapping("/api/v1/file-parsing/requests/{requestId}/stages/{receiptId}/projections")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequirePermission(permissionCode="file-parsing:request:read",resourceCode="file-parsing:request",scope=DataScopeType.ALL)
public class FileParseProjectionFlowController {
    private final ObjectProvider<FileParseProjectionFlowQueryService> services;
    public FileParseProjectionFlowController(ObjectProvider<FileParseProjectionFlowQueryService> services) {this.services=Objects.requireNonNull(services);}
    @GetMapping
    public WebResponse<PageResult<FileParseProjectionFlowQueryService.Summary>> projections(@PathVariable String requestId,@PathVariable String receiptId,
            @RequestParam(required=false) Integer pageNo,@RequestParam(required=false) Integer pageSize) {
        return page(services.getObject().production(SecurityContextHolder.requireContext(),id(requestId),id(receiptId),FileParseFlowViews.FlowPageQuery.of(pageNo,pageSize)));
    }
    @GetMapping("/{groupId}/{stage}/structure")
    public WebResponse<FileParseFlowViews.FlowStructure> structure(@PathVariable String requestId,@PathVariable String receiptId,
            @PathVariable String groupId,@PathVariable FileParseStageCode stage) {
        return WebResponse.success(services.getObject().structure(SecurityContextHolder.requireContext(),owner(requestId,receiptId,groupId,stage)));
    }
    @GetMapping("/{groupId}/{stage}/output")
    public ResponseEntity<WebResponse<FileParseFlowViews.AuthorizedFlowBody>> output(@PathVariable String requestId,@PathVariable String receiptId,
            @PathVariable String groupId,@PathVariable FileParseStageCode stage) {
        var body=services.getObject().readOutput(SecurityContextHolder.requireContext(),owner(requestId,receiptId,groupId,stage));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(body));
    }
    @GetMapping("/{groupId}/{stage}/evidence/{kind}")
    public WebResponse<PageResult<FileParseProjectionFlowQueryService.Evidence>> evidence(@PathVariable String requestId,@PathVariable String receiptId,
            @PathVariable String groupId,@PathVariable FileParseStageCode stage,@PathVariable FileParseProjectionFlowQueryService.EvidenceKind kind,
            @RequestParam(required=false) Integer pageNo,@RequestParam(required=false) Integer pageSize) {
        return page(services.getObject().evidence(SecurityContextHolder.requireContext(),owner(requestId,receiptId,groupId,stage),kind,FileParseFlowViews.FlowPageQuery.of(pageNo,pageSize)));
    }
    @GetMapping("/{groupId}/{stage}/evidence/{kind}/{index}/body")
    public ResponseEntity<WebResponse<FileParseFlowViews.AuthorizedFlowBody>> evidenceBody(@PathVariable String requestId,@PathVariable String receiptId,
            @PathVariable String groupId,@PathVariable FileParseStageCode stage,@PathVariable FileParseProjectionFlowQueryService.EvidenceKind kind,@PathVariable String index) {
        if(!index.matches("0|[1-9][0-9]{0,4}"))throw new IllegalArgumentException("canonical evidence ordinal required");
        var body=services.getObject().readEvidence(SecurityContextHolder.requireContext(),owner(requestId,receiptId,groupId,stage),kind,Integer.parseInt(index));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(body));
    }
    private static FileParseProjectionFlowQueryService.Owner owner(String requestId,String receiptId,String groupId,FileParseStageCode stage) {
        return new FileParseProjectionFlowQueryService.Owner(id(requestId),id(receiptId),id(groupId),stage);
    }
}
