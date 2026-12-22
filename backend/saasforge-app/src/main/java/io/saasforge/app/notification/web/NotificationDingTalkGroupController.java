package io.saasforge.app.notification.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.notification.application.DingTalkGroupOption;
import io.saasforge.notification.application.DingTalkGroupQueryService;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/notifications/dingtalk/groups")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationDingTalkGroupController {

    private static final String RESOURCE_CODE = "notification:message";
    private static final String READ_PERMISSION_CODE = "notification:message:read";

    private final DingTalkGroupQueryService groupQueryService;

    public NotificationDingTalkGroupController(DingTalkGroupQueryService groupQueryService) {
        this.groupQueryService = groupQueryService;
    }

    @GetMapping
    @RequirePermission(
            permissionCode = READ_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<DingTalkGroupOption>> listGroups(@RequestParam(required = false) String keyword) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(groupQueryService.listEnabled(context, keyword));
    }
}
