package io.saasforge.app.iam.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.iam.application.CreateIamUserCommand;
import io.saasforge.iam.application.IamUserManagementService;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/iam/users")
@RequirePrincipal(PrincipalType.SYS_USER)
public class IamUserController {

    private final IamUserManagementService userManagementService;

    public IamUserController(IamUserManagementService userManagementService) {
        this.userManagementService = userManagementService;
    }

    @PostMapping
    @RequirePermission(
            permissionCode = "iam:user:create",
            resourceCode = "iam",
            scope = DataScopeType.ALL
    )
    public WebResponse<IamUserResponse> createUser(@RequestBody CreateIamUserRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        IamUser user = userManagementService.createUser(new CreateIamUserCommand(
                context,
                request.userType(),
                request.username(),
                request.mobile(),
                request.email(),
                request.password(),
                request.displayName()
        ));
        return WebResponse.success(IamUserResponse.from(user, context.tenantId()));
    }

    public record CreateIamUserRequest(
            IamUserType userType,
            String username,
            String mobile,
            String email,
            String password,
            String displayName
    ) {
    }

    public record IamUserResponse(
            Long tenantId,
            Long userId,
            IamUserType userType,
            String username,
            String mobile,
            String email,
            String displayName,
            IamUserStatus status,
            boolean mfaEnabled,
            Instant lastLoginAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        private static IamUserResponse from(IamUser user, Long tenantId) {
            return new IamUserResponse(
                    tenantId,
                    user.userId(),
                    user.userType(),
                    user.username(),
                    user.mobile(),
                    user.email(),
                    user.displayName(),
                    user.status(),
                    user.mfaEnabled(),
                    user.lastLoginAt(),
                    user.createdAt(),
                    user.updatedAt()
            );
        }
    }
}
