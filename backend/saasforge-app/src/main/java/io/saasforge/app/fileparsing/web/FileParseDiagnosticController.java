package io.saasforge.app.fileparsing.web;

import io.saasforge.fileparsing.application.query.FileParseDiagnosticQueryService;
import io.saasforge.fileparsing.application.query.FileParseDiagnosticViews;
import io.saasforge.fileparsing.core.layout.LayoutDiagnostics;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.response.WebResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/file-parsing")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class FileParseDiagnosticController {
    private final ObjectProvider<FileParseDiagnosticQueryService> queries;
    public FileParseDiagnosticController(ObjectProvider<FileParseDiagnosticQueryService> queries) { this.queries=queries; }
    @org.springframework.web.bind.annotation.ModelAttribute
    public void noCache(jakarta.servlet.http.HttpServletResponse response) { response.setHeader("Cache-Control", "no-store"); }
    @GetMapping("/requests/{requestId}/failed-diagnostics")
    @RequirePermission(permissionCode="file-parsing:request:read-sensitive",resourceCode="file-parsing:request",scope=DataScopeType.ALL)
    public WebResponse<FileParseDiagnosticViews.FailureHistory> failureHistory(@PathVariable Long requestId,@RequestParam String rootCode,
            @RequestParam(defaultValue="0") long afterId,@RequestParam(defaultValue="100") int limit) {
        return WebResponse.success(queries.getObject().failureHistory(SecurityContextHolder.requireContext(),requestId,rootCode,afterId,limit));
    }
    @GetMapping("/requests/{requestId}/diagnostics/{evidenceArtifactId}")
    @RequirePermission(permissionCode="file-parsing:request:read-sensitive",resourceCode="file-parsing:request",scope=DataScopeType.ALL)
    public WebResponse<FileParseDiagnosticViews.Page> production(@PathVariable Long requestId,@PathVariable Long evidenceArtifactId,
            @RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="100") int limit,
            @RequestParam(required=false) String rulePath,@RequestParam(required=false) String pageId,@RequestParam(required=false) LayoutDiagnostics.Layer layer,
            @RequestParam(required=false) String ruleDigest,@RequestParam(required=false) Long originalArtifactId,@RequestParam(required=false) Integer originalPageIndex,
            @RequestParam(required=false) String rootCode,@RequestParam(required=false) String location) {
        return WebResponse.success(queries.getObject().production(SecurityContextHolder.requireContext(),requestId,evidenceArtifactId,
                new FileParseDiagnosticViews.Filter(offset,limit,rulePath,pageId,layer,ruleDigest,originalArtifactId,originalPageIndex,rootCode,location)));
    }
    @GetMapping("/requests/{requestId}/timeline")
    @RequirePermission(permissionCode="file-parsing:request:read-sensitive",resourceCode="file-parsing:request",scope=DataScopeType.ALL)
    public WebResponse<FileParseDiagnosticViews.TimelinePage> productionTimeline(@PathVariable Long requestId,@RequestParam(required=false) String rootCode,
            @RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="100") int limit) {
        FileParseDiagnosticViews.requireTimelinePage(offset,limit);
        return WebResponse.success(FileParseDiagnosticViews.timelinePage(queries.getObject().productionTimeline(SecurityContextHolder.requireContext(),requestId,rootCode),offset,limit));
    }
    @GetMapping("/debug/runs/{runId}/cases/{runCaseId}/diagnostics")
    @RequirePermission(permissionCode="file-parsing:debug-result:read",resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<FileParseDiagnosticViews.Page> debug(@PathVariable Long runId,@PathVariable Long runCaseId,
            @RequestParam(defaultValue="CANDIDATE") String side,@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="100") int limit,
            @RequestParam(required=false) String rulePath,@RequestParam(required=false) String pageId,@RequestParam(required=false) LayoutDiagnostics.Layer layer,
            @RequestParam(required=false) String ruleDigest,@RequestParam(required=false) Long originalArtifactId,@RequestParam(required=false) Integer originalPageIndex,
            @RequestParam(required=false) String rootCode,@RequestParam(required=false) String location) {
        return WebResponse.success(queries.getObject().debug(SecurityContextHolder.requireContext(),runId,runCaseId,side,
                new FileParseDiagnosticViews.Filter(offset,limit,rulePath,pageId,layer,ruleDigest,originalArtifactId,originalPageIndex,rootCode,location)));
    }
    @GetMapping("/debug/runs/{runId}/cases/{runCaseId}/sources/{artifactId}/content")
    @RequirePermission(permissionCode="file-parsing:debug-result:read",resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public org.springframework.http.ResponseEntity<byte[]> source(@PathVariable Long runId,@PathVariable Long runCaseId,@PathVariable Long artifactId) {
        return body(queries.getObject().debugSource(SecurityContextHolder.requireContext(),runId,runCaseId,artifactId));
    }
    @GetMapping("/debug/runs/{runId}/cases/{runCaseId}/technical-files/{fileId}/content")
    @RequirePermission(permissionCode="file-parsing:debug-result:read",resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public org.springframework.http.ResponseEntity<byte[]> technical(@PathVariable Long runId,@PathVariable Long runCaseId,@PathVariable Long fileId) {
        return body(queries.getObject().debugTechnical(SecurityContextHolder.requireContext(),runId,runCaseId,fileId));
    }
    private static org.springframework.http.ResponseEntity<byte[]> body(FileParseDiagnosticViews.Body body) {
        return org.springframework.http.ResponseEntity.ok().header("Cache-Control","no-store").header("X-Content-Type-Options","nosniff")
                .contentType(org.springframework.http.MediaType.parseMediaType(body.contentType())).body(body.bytes());
    }
    @GetMapping("/debug/runs/{runId}/cases/{runCaseId}/timeline")
    @RequirePermission(permissionCode="file-parsing:debug-result:read",resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<FileParseDiagnosticViews.TimelinePage> debugTimeline(@PathVariable Long runId,@PathVariable Long runCaseId,
            @RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="100") int limit) {
        FileParseDiagnosticViews.requireTimelinePage(offset,limit);
        return WebResponse.success(FileParseDiagnosticViews.timelinePage(queries.getObject().debugTimeline(SecurityContextHolder.requireContext(),runId,runCaseId),offset,limit));
    }
}
