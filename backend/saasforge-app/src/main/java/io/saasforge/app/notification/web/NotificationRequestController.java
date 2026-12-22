package io.saasforge.app.notification.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.notification.application.MessageRequestResult;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.SendManualNotificationCommand;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/notifications")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationRequestController {

    private static final String RESOURCE_CODE = "notification:message";
    private static final String READ_PERMISSION_CODE = "notification:message:read";
    private static final String MANAGE_PERMISSION_CODE = "notification:message:manage";

    private final NotificationApplicationService notificationApplicationService;

    public NotificationRequestController(NotificationApplicationService notificationApplicationService) {
        this.notificationApplicationService = notificationApplicationService;
    }

    @PostMapping("/requests/manual")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<MessageRequestResult> sendManual(@RequestBody SendManualRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.sendManual(new SendManualNotificationCommand(
                context,
                request.messageType(),
                request.bizType(),
                request.bizId(),
                request.variables(),
                request.templateBindings(),
                request.recipientStrategies(),
                request.idempotencyKey(),
                request.rateLimitSeconds(),
                request.mqBindingCode()
        )));
    }

    @GetMapping("/requests/{requestId}/deliveries")
    @RequirePermission(
            permissionCode = READ_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<MessageDelivery>> listDeliveries(@PathVariable Long requestId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.listDeliveries(context, requestId));
    }

    public record SendManualRequest(
            MessageType messageType,
            String bizType,
            String bizId,
            Map<String, String> variables,
            List<TemplateBinding> templateBindings,
            List<RecipientStrategyBinding> recipientStrategies,
            String idempotencyKey,
            int rateLimitSeconds,
            String mqBindingCode
    ) {
    }
}
