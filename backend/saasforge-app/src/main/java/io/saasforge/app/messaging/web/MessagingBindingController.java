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
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.MessagingBindingRevision;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.app.messaging.web.MessagingRequests.BindingRequest;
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

@RestController
@RequestMapping("/api/v1/messaging/bindings")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class MessagingBindingController {
    private final MessagingBindingService service;
    private final MessagingConfigurationQueryService queries;
    public MessagingBindingController(MessagingBindingService service,MessagingConfigurationQueryService queries) {
        this.service=service;this.queries=queries;
    }
    @GetMapping
    @RequirePermission(permissionCode="messaging:binding:read",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<PageResult<MessagingBinding>> page(@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query,"keyword","status","pageNo","pageSize");
        return WebResponse.success(MessagingWebSupport.page(service.page(SecurityContextHolder.requireContext(),owner,MessagingWebSupport.query(query)),java.util.function.Function.identity()));
    }
    @GetMapping("/{id}")
    @RequirePermission(permissionCode="messaging:binding:read",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<MessagingBinding> get(@PathVariable String id,@RequestParam Map<String,String> query) {
        return WebResponse.success(service.get(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id)));
    }
    @GetMapping("/{id}/revisions")
    @RequirePermission(permissionCode="messaging:binding:read",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<PageResult<MessagingBindingRevision>> revisions(@PathVariable String id,@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query,"pageNo","pageSize");var page=MessagingWebSupport.pageRequest(query);
        return WebResponse.success(MessagingWebSupport.page(service.revisions(SecurityContextHolder.requireContext(),owner,MessagingWebSupport.id(id),page.pageNo(),page.pageSize()),java.util.function.Function.identity()));
    }
    @PostMapping
    @RequirePermission(permissionCode="messaging:binding:write",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<MessagingBinding> create(@RequestParam Map<String,String> query,@RequestBody BindingRequest request) {
        var owner=MessagingWebSupport.owner(query);
        return WebResponse.success(service.create(SecurityContextHolder.requireContext(),owner,request.code(),request.name(),request.channelCode(),request.reference(),request.target(),request.mode()));
    }
    @PutMapping("/{id}")
    @RequirePermission(permissionCode="messaging:binding:write",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<MessagingBinding> revise(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody BindingRequest request) {
        var owner=MessagingWebSupport.owner(query);
        if (request.code()!=null || request.channelCode()!=null) throw new IllegalArgumentException("MESSAGING_IMMUTABLE_FIELD");
        return WebResponse.success(service.revise(SecurityContextHolder.requireContext(),owner,MessagingWebSupport.id(id),request.version(),request.name(),request.reference(),request.target(),request.mode()));
    }
    @PostMapping("/{id}/activate")
    @RequirePermission(permissionCode="messaging:binding:activate",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<MessagingBinding> activate(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody ActivationRequest request) {
        return WebResponse.success(service.activate(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version(),request.revision()));
    }
    @PostMapping("/{id}/disable")
    @RequirePermission(permissionCode="messaging:binding:disable",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<MessagingBinding> disable(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody VersionRequest request) {
        return WebResponse.success(service.disable(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version()));
    }
    @PostMapping("/{id}/archive")
    @RequirePermission(permissionCode="messaging:binding:archive",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<MessagingBinding> archive(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody VersionRequest request) {
        return WebResponse.success(service.archive(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version()));
    }
    @PostMapping("/{id}/default")
    @RequirePermission(permissionCode="messaging:binding:default",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<MessagingBinding> setDefault(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody VersionRequest request) {
        return WebResponse.success(service.setDefault(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version()));
    }
    @PostMapping("/{id}/clear-default")
    @RequirePermission(permissionCode="messaging:binding:default",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<MessagingBinding> clearDefault(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody VersionRequest request) {
        return WebResponse.success(service.clearDefault(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version()));
    }
    @GetMapping("/{id}/actions")
    @RequirePermission(permissionCode="messaging:binding:read",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<PageResult<MessagingConfigurationAction>> actions(@PathVariable String id,@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query,"pageNo","pageSize");var page=MessagingWebSupport.pageRequest(query);
        return WebResponse.success(MessagingWebSupport.page(queries.actions(SecurityContextHolder.requireContext(),owner,MessagingResourceKind.BINDING,MessagingWebSupport.id(id),page.pageNo(),page.pageSize()),java.util.function.Function.identity()));
    }
    @GetMapping("/{id}/references")
    @RequirePermission(permissionCode="messaging:binding:read",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<MessagingReferenceSummary> references(@PathVariable String id,@RequestParam Map<String,String> query) {
        return WebResponse.success(queries.references(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingResourceKind.BINDING,MessagingWebSupport.id(id)));
    }
}
