package io.saasforge.app.metadatarelease.web;

import io.saasforge.app.metadatarelease.query.InstalledResourceQueryService;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/installed-resources")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class InstalledResourceController {
    private final ObjectProvider<InstalledResourceQueryService> queries;

    public InstalledResourceController(ObjectProvider<InstalledResourceQueryService> queries) {
        this.queries = queries;
    }

    @GetMapping
    public WebResponse<List<InstalledResourceQueryService.Status>> find(
            @RequestParam String resourceType, @RequestParam List<Long> resourceIds) {
        InstalledResourceQueryService service = queries.getIfAvailable();
        if (service == null) {
            throw new ApplicationException(ErrorType.CONFLICT, "INSTALLED_RESOURCE_UNAVAILABLE", "安装资源状态查询未启用");
        }
        return WebResponse.success(service.find(SecurityContextHolder.requireContext(), resourceType, resourceIds));
    }
}
