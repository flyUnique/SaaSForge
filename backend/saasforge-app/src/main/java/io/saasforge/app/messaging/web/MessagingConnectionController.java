package io.saasforge.app.messaging.web;

import io.saasforge.app.web.page.PageResult;
import io.saasforge.messaging.core.config.MessagingConfigurationAction;
import io.saasforge.messaging.core.config.MessagingResourceKind;
import io.saasforge.messaging.core.config.MessagingReferenceSummary;
import io.saasforge.messaging.core.config.service.MessagingConfigurationQueryService;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.app.messaging.web.MessagingRequests.ConnectionRequest;
import io.saasforge.app.messaging.web.MessagingRequests.VersionRequest;
import io.saasforge.app.messaging.web.MessagingRequests.ActivationRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.metadata.MetadataOwner;
import java.time.Instant;

@RestController
@RequestMapping("/api/v1/messaging/connections")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class MessagingConnectionController {
    private final MessagingConnectionService service;
    private final MessagingConfigurationQueryService queries;
    public MessagingConnectionController(MessagingConnectionService service,MessagingConfigurationQueryService queries,io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService inspection) {
        this.service=service;this.queries=queries;this.inspection=inspection;
    }
    @GetMapping
    @RequirePermission(permissionCode="messaging:connection:read",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<PageResult<MessagingConnection>> page(@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query,"keyword","status","pageNo","pageSize");
        return WebResponse.success(MessagingWebSupport.page(service.page(SecurityContextHolder.requireContext(),owner,MessagingWebSupport.query(query)),java.util.function.Function.identity()));
    }
    @GetMapping("/{id}")
    @RequirePermission(permissionCode="messaging:connection:read",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<MessagingConnection> get(@PathVariable String id,@RequestParam Map<String,String> query) {
        return WebResponse.success(service.get(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id)));
    }
    @GetMapping("/{id}/revisions")
    @RequirePermission(permissionCode="messaging:connection:read",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<PageResult<ConnectionRevisionView>> revisions(@PathVariable String id,@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query,"pageNo","pageSize");var page=MessagingWebSupport.pageRequest(query);
        return WebResponse.success(MessagingWebSupport.page(service.revisions(SecurityContextHolder.requireContext(),owner,MessagingWebSupport.id(id),page.pageNo(),page.pageSize()),value -> ConnectionRevisionView.from(value,service.credentialConfigured(value))));
    }
    @PostMapping
    @RequirePermission(permissionCode="messaging:connection:write",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<MessagingConnection> create(@RequestParam Map<String,String> query,@RequestBody ConnectionRequest request) {
        var owner=MessagingWebSupport.owner(query);
        return WebResponse.success(service.create(SecurityContextHolder.requireContext(),owner,request.code(),request.name(),request.connectionSettings(),request.credentialUpdate()));
    }
    @PutMapping("/{id}")
    @RequirePermission(permissionCode="messaging:connection:write",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<MessagingConnection> revise(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody ConnectionRequest request) {
        var owner=MessagingWebSupport.owner(query);
        if (request.code()!=null) throw new IllegalArgumentException("MESSAGING_IMMUTABLE_FIELD");
        return WebResponse.success(service.revise(SecurityContextHolder.requireContext(),owner,MessagingWebSupport.id(id),request.version(),request.name(),request.connectionSettings(),request.credentialUpdate()));
    }
    @PostMapping("/{id}/activate")
    @RequirePermission(permissionCode="messaging:connection:activate",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<MessagingConnection> activate(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody ActivationRequest request) {
        return WebResponse.success(service.activate(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version(),request.revision()));
    }
    @PostMapping("/{id}/disable")
    @RequirePermission(permissionCode="messaging:connection:disable",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<MessagingConnection> disable(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody VersionRequest request) {
        return WebResponse.success(service.disable(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version()));
    }
    @PostMapping("/{id}/archive")
    @RequirePermission(permissionCode="messaging:connection:archive",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<MessagingConnection> archive(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody VersionRequest request) {
        return WebResponse.success(service.archive(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version()));
    }
    public record ConnectionRevisionView(Long id,MetadataOwner owner,Long connectionId,long revisionNo,
            BrokerConnectionSettings settings,boolean credentialConfigured,Long changedBy,Instant createdAt) {
        static ConnectionRevisionView from(MessagingConnectionRevision value,boolean configured) {
            return new ConnectionRevisionView(value.id(),value.owner(),value.connectionId(),value.revisionNo(),value.settings(),configured,value.changedBy(),value.createdAt());
        }
    }
    @GetMapping("/{id}/actions")
    @RequirePermission(permissionCode="messaging:connection:read",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<PageResult<MessagingConfigurationAction>> actions(@PathVariable String id,@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query,"pageNo","pageSize");var page=MessagingWebSupport.pageRequest(query);
        return WebResponse.success(MessagingWebSupport.page(queries.actions(SecurityContextHolder.requireContext(),owner,MessagingResourceKind.CONNECTION,MessagingWebSupport.id(id),page.pageNo(),page.pageSize()),java.util.function.Function.identity()));
    }
    @GetMapping("/{id}/references")
    @RequirePermission(permissionCode="messaging:connection:read",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<MessagingReferenceSummary> references(@PathVariable String id,@RequestParam Map<String,String> query) {
        return WebResponse.success(queries.references(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingResourceKind.CONNECTION,MessagingWebSupport.id(id)));
    }
    private final io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService inspection;
    @PostMapping("/{id}/test")
    @RequirePermission(permissionCode="messaging:connection:test",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService.ProbeResult> probe(
            @PathVariable String id,@RequestParam Map<String,String> query,@RequestBody MessagingRequests.ProbeRequest request) {
        return WebResponse.success(inspection.probe(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.revision()));
    }
}
