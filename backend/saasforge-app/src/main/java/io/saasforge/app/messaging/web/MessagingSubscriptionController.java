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
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.app.messaging.web.MessagingRequests.SubscriptionRequest;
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
@RequestMapping("/api/v1/messaging/subscriptions")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class MessagingSubscriptionController {
    private final MessagingSubscriptionService service;
    private final MessagingConfigurationQueryService queries;
    public MessagingSubscriptionController(MessagingSubscriptionService service,MessagingConfigurationQueryService queries) {
        this.service=service;this.queries=queries;
    }
    @GetMapping
    @RequirePermission(permissionCode="messaging:subscription:read",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<PageResult<MessagingSubscription>> page(@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query,"keyword","status","pageNo","pageSize");
        return WebResponse.success(MessagingWebSupport.page(service.page(SecurityContextHolder.requireContext(),owner,MessagingWebSupport.query(query)),java.util.function.Function.identity()));
    }
    @GetMapping("/{id}")
    @RequirePermission(permissionCode="messaging:subscription:read",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<MessagingSubscription> get(@PathVariable String id,@RequestParam Map<String,String> query) {
        return WebResponse.success(service.get(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id)));
    }
    @GetMapping("/{id}/revisions")
    @RequirePermission(permissionCode="messaging:subscription:read",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<PageResult<MessagingSubscriptionRevision>> revisions(@PathVariable String id,@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query,"pageNo","pageSize");var page=MessagingWebSupport.pageRequest(query);
        return WebResponse.success(MessagingWebSupport.page(service.revisions(SecurityContextHolder.requireContext(),owner,MessagingWebSupport.id(id),page.pageNo(),page.pageSize()),java.util.function.Function.identity()));
    }
    @PostMapping
    @RequirePermission(permissionCode="messaging:subscription:write",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<MessagingSubscription> create(@RequestParam Map<String,String> query,@RequestBody SubscriptionRequest request) {
        var owner=MessagingWebSupport.owner(query);
        return WebResponse.success(service.create(SecurityContextHolder.requireContext(),owner,request.code(),request.name(),request.workerGroup(),request.reference(),request.consumerSettings()));
    }
    @PutMapping("/{id}")
    @RequirePermission(permissionCode="messaging:subscription:write",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<MessagingSubscription> revise(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody SubscriptionRequest request) {
        var owner=MessagingWebSupport.owner(query);
        if (request.code()!=null) throw new IllegalArgumentException("MESSAGING_IMMUTABLE_FIELD");
        return WebResponse.success(service.revise(SecurityContextHolder.requireContext(),owner,MessagingWebSupport.id(id),request.version(),request.name(),request.workerGroup(),request.reference(),request.consumerSettings()));
    }
    @PostMapping("/{id}/activate")
    @RequirePermission(permissionCode="messaging:subscription:activate",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<MessagingSubscription> activate(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody ActivationRequest request) {
        return WebResponse.success(service.activate(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version(),request.revision()));
    }
    @PostMapping("/{id}/disable")
    @RequirePermission(permissionCode="messaging:subscription:disable",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<MessagingSubscription> disable(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody VersionRequest request) {
        return WebResponse.success(service.disable(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version()));
    }
    @PostMapping("/{id}/archive")
    @RequirePermission(permissionCode="messaging:subscription:archive",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<MessagingSubscription> archive(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody VersionRequest request) {
        return WebResponse.success(service.archive(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version()));
    }
    @GetMapping("/{id}/actions")
    @RequirePermission(permissionCode="messaging:subscription:read",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<PageResult<MessagingConfigurationAction>> actions(@PathVariable String id,@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query,"pageNo","pageSize");var page=MessagingWebSupport.pageRequest(query);
        return WebResponse.success(MessagingWebSupport.page(queries.actions(SecurityContextHolder.requireContext(),owner,MessagingResourceKind.SUBSCRIPTION,MessagingWebSupport.id(id),page.pageNo(),page.pageSize()),java.util.function.Function.identity()));
    }
    @GetMapping("/{id}/observations")
    @RequirePermission(permissionCode="messaging:subscription:read",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<PageResult<MessagingConfigurationQueryService.NodeObservation>> observations(@PathVariable String id,@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query,"pageNo","pageSize");var page=MessagingWebSupport.pageRequest(query);
        return WebResponse.success(MessagingWebSupport.page(queries.observations(SecurityContextHolder.requireContext(),owner,MessagingWebSupport.id(id),page.pageNo(),page.pageSize()),java.util.function.Function.identity()));
    }
    @PostMapping("/{id}/drain")
    @RequirePermission(permissionCode="messaging:subscription:drain",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<MessagingSubscription> drain(@PathVariable String id,@RequestParam Map<String,String> query,@RequestBody VersionRequest request) {
        return WebResponse.success(service.drain(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id),request.version()));
    }
    @GetMapping("/{id}/draining")
    @RequirePermission(permissionCode="messaging:subscription:read",resourceCode="messaging:subscription",scope=DataScopeType.ALL)
    public WebResponse<Boolean> draining(@PathVariable String id,@RequestParam Map<String,String> query) {
        return WebResponse.success(queries.draining(SecurityContextHolder.requireContext(),MessagingWebSupport.owner(query),MessagingWebSupport.id(id)));
    }
}
