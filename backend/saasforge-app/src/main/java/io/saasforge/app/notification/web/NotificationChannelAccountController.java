package io.saasforge.app.notification.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.notification.application.ChangeMessageChannelAccountStatusCommand;
import io.saasforge.notification.application.CreateMessageChannelAccountCommand;
import io.saasforge.notification.application.ListMessageChannelAccountsQuery;
import io.saasforge.notification.application.MessageChannelAccountManagementService;
import io.saasforge.notification.application.MessageChannelAccountPage;
import io.saasforge.notification.application.MessageChannelAccountView;
import io.saasforge.notification.application.UpdateMessageChannelAccountCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
@RequirePrincipal(PrincipalType.SYS_USER)
@io.saasforge.app.web.security.AllowAuthenticationMethods(io.saasforge.security.AuthenticationMethod.BEARER)
public class NotificationChannelAccountController {

    private static final String RESOURCE_CODE = "notification:message";
    private static final String READ_PERMISSION_CODE = "notification:message:read";
    private static final String MANAGE_PERMISSION_CODE = "notification:message:manage";

    private final MessageChannelAccountManagementService accountManagementService;

    public NotificationChannelAccountController(MessageChannelAccountManagementService accountManagementService) {
        this.accountManagementService = accountManagementService;
    }

    @GetMapping("/channel-accounts")
    @RequirePermission(
            permissionCode = READ_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<MessageChannelAccountView>> listChannelAccounts(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) MessageChannel channel,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) MessageChannelAccountStatus status
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        MessageChannelAccountPage page = accountManagementService.list(new ListMessageChannelAccountsQuery(
                context,
                channel,
                keyword,
                status,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    @PostMapping("/channel-accounts")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<MessageChannelAccountView> createChannelAccount(
            @RequestBody SaveChannelAccountRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(accountManagementService.create(new CreateMessageChannelAccountCommand(
                context,
                request.channel(),
                request.providerCode(),
                request.accountName(),
                request.senderName(),
                request.senderAddress(),
                request.priority(),
                request.configPayload(),
                request.robotName(),
                request.atAll(),
                null, null, request.httpEndpointProfileId(), request.callbackPath(), request.dingTalkSelection()
        )));
    }

    @PutMapping("/channel-accounts/{accountId}")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<MessageChannelAccountView> updateChannelAccount(
            @PathVariable Long accountId,
            @RequestBody SaveChannelAccountRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(accountManagementService.update(new UpdateMessageChannelAccountCommand(
                context,
                accountId,
                request.channel(),
                request.providerCode(),
                request.accountName(),
                request.senderName(),
                request.senderAddress(),
                request.priority(),
                request.configPayload(),
                request.robotName(),
                request.atAll(),
                null, null, request.httpEndpointProfileId(), request.callbackPath(), request.dingTalkSelection(), request.expectedVersion()
        )));
    }

    @PostMapping("/channel-accounts/{accountId}/enable")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<MessageChannelAccountView> enableChannelAccount(@PathVariable Long accountId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(accountManagementService.enable(new ChangeMessageChannelAccountStatusCommand(
                context,
                accountId
        )));
    }

    @PostMapping("/channel-accounts/{accountId}/disable")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<MessageChannelAccountView> disableChannelAccount(@PathVariable Long accountId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(accountManagementService.disable(new ChangeMessageChannelAccountStatusCommand(
                context,
                accountId
        )));
    }

    public record SaveChannelAccountRequest(
            MessageChannel channel,
            String providerCode,
            String accountName,
            String senderName,
            String senderAddress,
            Integer priority,
            String configPayload,
            String robotName,
            Boolean atAll,
            Long httpEndpointProfileId,
            String callbackPath,
            io.saasforge.notification.port.DingTalkRobotCredentialPort.Selection dingTalkSelection,
            Long expectedVersion
    ) implements io.saasforge.app.web.support.StrictRequestBodyContract {
    }
}
