package io.saasforge.app.notification.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.notification.application.http.NotificationHttpReconciliationService;
import io.saasforge.notification.application.http.ReconcileNotificationHttpCommand;
import io.saasforge.notification.domain.http.NotificationHttpReconciliation.Decision;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications/deliveries/{deliveryId}/http")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class NotificationHttpDeliveryController {
    private final NotificationHttpReconciliationService owner;
    public NotificationHttpDeliveryController(NotificationHttpReconciliationService owner) { this.owner=owner; }

    @GetMapping
    @RequirePermission(permissionCode="notification:message:read",resourceCode="notification:message",scope=DataScopeType.ALL)
    public WebResponse<NotificationHttpReconciliationService.Detail> detail(@PathVariable Long deliveryId) {
        return WebResponse.success(owner.detail(SecurityContextHolder.requireContext(),deliveryId));
    }
    @PostMapping("/reconcile")
    @RequirePermission(permissionCode="notification:message:reconcile",resourceCode="notification:message",scope=DataScopeType.ALL)
    public WebResponse<NotificationHttpReconciliationService.Detail> reconcile(@PathVariable Long deliveryId,@RequestBody ReconcileRequest request) {
        return WebResponse.success(owner.reconcile(new ReconcileNotificationHttpCommand(SecurityContextHolder.requireContext(),deliveryId,
                request.expectedVersion(),request.actionKey(),request.decision(),request.evidenceReference())));
    }
    public record ReconcileRequest(long expectedVersion,String actionKey,Decision decision,String evidenceReference) implements io.saasforge.app.web.support.StrictRequestBodyContract { }
}
