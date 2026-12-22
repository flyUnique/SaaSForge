package io.saasforge.app.notification.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.application.email.EmailChannelSettings;
import io.saasforge.notification.application.email.EmailChannelSettingsService;
import io.saasforge.notification.application.email.EmailDefaultSignature;
import io.saasforge.notification.application.email.UpdateEmailChannelSettingsCommand;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationEmailSettingsController {

    private static final String RESOURCE_CODE = "notification:message";
    private static final String READ_PERMISSION_CODE = "notification:message:read";
    private static final String MANAGE_PERMISSION_CODE = "notification:message:manage";

    private final EmailChannelSettingsService settingsService;
    private final EmailChannelProperties emailProperties;

    public NotificationEmailSettingsController(
            EmailChannelSettingsService settingsService,
            EmailChannelProperties emailProperties
    ) {
        this.settingsService = settingsService;
        this.emailProperties = emailProperties;
    }

    @GetMapping("/email-settings")
    @RequirePermission(
            permissionCode = READ_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<EmailChannelSettings> getSettings() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(settingsService.getOrCreate(
                context,
                emailProperties.getProviderCode(),
                emailProperties.getFromName(),
                emailProperties.getFromAddress()
        ));
    }

    @PutMapping("/email-settings")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<EmailChannelSettings> updateSettings(@RequestBody UpdateEmailSettingsRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        EmailDefaultSignature defaultSignature = request == null
                ? EmailDefaultSignature.empty()
                : request.defaultSignature();
        return WebResponse.success(settingsService.update(new UpdateEmailChannelSettingsCommand(
                context,
                emailProperties.getProviderCode(),
                emailProperties.getFromName(),
                emailProperties.getFromAddress(),
                defaultSignature
        )));
    }

    public record UpdateEmailSettingsRequest(
            EmailDefaultSignature defaultSignature
    ) {
    }
}
