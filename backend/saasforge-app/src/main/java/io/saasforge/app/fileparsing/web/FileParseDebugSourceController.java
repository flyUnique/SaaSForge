package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceSelectionQuery;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceSelectionViews;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/file-parsing/debug/sources")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequirePermission(permissionCode="file-parsing:debug-result:read",resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
public class FileParseDebugSourceController {
    private final ObjectProvider<FileParseDebugSourceSelectionQuery> queries;
    public FileParseDebugSourceController(ObjectProvider<FileParseDebugSourceSelectionQuery> queries) { this.queries=queries; }
    @ModelAttribute
    public void noCache(jakarta.servlet.http.HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); }
    @GetMapping("/{requestId}/roots")
    public WebResponse<FileParseDebugSourceSelectionViews.Roots> roots(@PathVariable Long requestId,
            @RequestParam Mode mode,@RequestParam(defaultValue="0") long afterId,@RequestParam(defaultValue="20") int limit) {
        FileParseDebugSourceSelectionViews.page(afterId,limit);
        return WebResponse.success(queries.getObject().roots(SecurityContextHolder.requireContext(),requestId,mode,afterId,limit));
    }
    @GetMapping("/{requestId}/roots/{rootCode}/items")
    public WebResponse<FileParseDebugSourceSelectionViews.Items> items(@PathVariable Long requestId,@PathVariable String rootCode,
            @RequestParam Mode mode,@RequestParam(defaultValue="0") int pageOffset,@RequestParam(defaultValue="0") long replayAfterId,
            @RequestParam(defaultValue="100") int limit) {
        FileParseDebugSourceSelectionViews.page(replayAfterId,limit);
        if (pageOffset<0 || pageOffset>20_000 || !rootCode.matches("[A-Za-z0-9_.:-]{1,160}")) throw new IllegalArgumentException("FILE_PARSE_DEBUG_CATALOG_SELECTOR");
        return WebResponse.success(queries.getObject().items(SecurityContextHolder.requireContext(),requestId,rootCode,mode,pageOffset,replayAfterId,limit));
    }
}
