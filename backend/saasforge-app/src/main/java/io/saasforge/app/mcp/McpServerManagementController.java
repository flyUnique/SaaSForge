package io.saasforge.app.mcp;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.StrictRequestBodyContract;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/mcp-servers")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class McpServerManagementController {
    private final McpServerManagement management;

    McpServerManagementController(McpServerManagement management) {
        this.management = management;
    }

    @GetMapping("/tools")
    @RequirePermission(permissionCode = McpServerManagement.READ, resourceCode = McpServerManagement.RESOURCE_CODE,
            scope = DataScopeType.ALL)
    public WebResponse<List<McpToolRegistry.CatalogEntry>> tools() {
        return WebResponse.success(management.tools());
    }

    @GetMapping
    @RequirePermission(permissionCode = McpServerManagement.READ, resourceCode = McpServerManagement.RESOURCE_CODE,
            scope = DataScopeType.ALL)
    public WebResponse<PageResult<ServerResponse>> list(@RequestParam(required = false) String toolName,
            @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        var page = PageRequest.of(pageNo, pageSize);
        var result = management.list(SecurityContextHolder.requireContext(), toolName, page);
        return WebResponse.success(PageResult.of(result.items().stream().map(ServerResponse::from).toList(),
                result.total(), page));
    }

    @PostMapping
    @RequirePermission(permissionCode = McpServerManagement.MANAGE, resourceCode = McpServerManagement.RESOURCE_CODE,
            scope = DataScopeType.ALL)
    public WebResponse<ServerResponse> create(@RequestBody CreateServerRequest request) {
        return WebResponse.success(ServerResponse.from(management.create(SecurityContextHolder.requireContext(), request.code(),
                new McpServerDefinition.Settings(request.name(), request.description(), request.enabled(), request.toolNames()))));
    }

    @PutMapping("/{id}")
    @RequirePermission(permissionCode = McpServerManagement.MANAGE, resourceCode = McpServerManagement.RESOURCE_CODE,
            scope = DataScopeType.ALL)
    public WebResponse<ServerResponse> update(@PathVariable String id, @RequestBody UpdateServerRequest request) {
        return WebResponse.success(ServerResponse.from(management.update(SecurityContextHolder.requireContext(),
                LongValueContract.positiveString(id, "id"),
                LongValueContract.nonNegativeString(request.version(), "version"),
                new McpServerDefinition.Settings(request.name(), request.description(), request.enabled(),
                        request.toolNames()))));
    }

    @DeleteMapping("/{id}")
    @RequirePermission(permissionCode = McpServerManagement.MANAGE, resourceCode = McpServerManagement.RESOURCE_CODE,
            scope = DataScopeType.ALL)
    public WebResponse<Void> delete(@PathVariable String id, @RequestParam String version) {
        management.delete(SecurityContextHolder.requireContext(), LongValueContract.positiveString(id, "id"),
                LongValueContract.nonNegativeString(version, "version"));
        return WebResponse.success(null);
    }

    public record CreateServerRequest(String code, String name, String description, Boolean enabled, List<String> toolNames)
            implements StrictRequestBodyContract { }

    public record UpdateServerRequest(@Schema(type = "string") Object version, String name, String description,
                                      Boolean enabled, List<String> toolNames) implements StrictRequestBodyContract { }

    public record ServerResponse(@Schema(type = "string") Long id, String code, String name, String description,
                                 boolean enabled, List<String> toolNames,
                                 String endpointPath, @Schema(type = "string") long version, Instant updatedAt) {
        static ServerResponse from(McpServerDefinition server) {
            var settings = server.settings();
            return new ServerResponse(server.id(), server.code(), settings.name(), settings.description(), settings.enabled(),
                    settings.toolNames(), McpServerDefinition.ENDPOINT_PATH + "/" + server.code(), server.version(),
                    server.updatedAt());
        }
    }
}
