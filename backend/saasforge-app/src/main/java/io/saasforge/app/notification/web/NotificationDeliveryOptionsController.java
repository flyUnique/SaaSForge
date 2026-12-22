package io.saasforge.app.notification.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.notification.port.NotificationDeliveryTargetCatalog;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationDeliveryOptionsController {
    private final NotificationDeliveryTargetCatalog targets;
    public NotificationDeliveryOptionsController(NotificationDeliveryTargetCatalog targets) { this.targets = targets; }
    @GetMapping("/delivery-options")
    @RequirePermission(permissionCode="notification:message:manage",resourceCode="notification:message",scope=DataScopeType.ALL)
    public WebResponse<NotificationDeliveryTargetCatalog.Options> options(@RequestParam(required=false) String keyword,
            @RequestParam(required=false) String selectedCode, @RequestParam(defaultValue="1") int pageNo, @RequestParam(defaultValue="20") int pageSize) {
        return WebResponse.success(targets.options(SecurityContextHolder.requireContext(),keyword,pageNo,pageSize,selectedCode));
    }
}
