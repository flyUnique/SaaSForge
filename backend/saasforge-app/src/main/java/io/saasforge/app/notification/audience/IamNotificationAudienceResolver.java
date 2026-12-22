package io.saasforge.app.notification.audience;

import io.saasforge.iam.application.IamEmployeeOrganizationPage;
import io.saasforge.iam.application.IamEmployeeOrganizationQuery;
import io.saasforge.iam.application.IamEmployeeOrganizationView;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.notification.application.recipient.iam.IamAudienceMode;
import io.saasforge.notification.port.NotificationAudienceResolveCommand;
import io.saasforge.notification.port.NotificationAudienceResolvedUser;
import io.saasforge.notification.port.NotificationAudienceResolverPort;
import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

public final class IamNotificationAudienceResolver implements NotificationAudienceResolverPort {

    private static final int PAGE_SIZE = IamEmployeeOrganizationQuery.MAX_PAGE_SIZE;

    private final IamAccessRepository accessRepository;
    private final IamOrganizationRepository organizationRepository;

    public IamNotificationAudienceResolver(
            IamAccessRepository accessRepository,
            IamOrganizationRepository organizationRepository
    ) {
        this.accessRepository = Objects.requireNonNull(accessRepository, "accessRepository must not be null");
        this.organizationRepository = Objects.requireNonNull(
                organizationRepository, "organizationRepository must not be null");
    }

    @Override
    public List<NotificationAudienceResolvedUser> resolve(NotificationAudienceResolveCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Long tenantId = tenantId(command.context());
        LinkedHashMap<Long, NotificationAudienceResolvedUser> users = new LinkedHashMap<>();
        IamAudienceMode mode = audienceMode(command.audienceMode());

        if (mode == IamAudienceMode.ALL_ACTIVE_USERS) {
            appendPage(tenantId, null, null, command.onlyActiveUsers(), users);
        } else {
            appendSelectedAudience(tenantId, command, users);
        }

        return List.copyOf(users.values());
    }

    private void appendSelectedAudience(
            Long tenantId,
            NotificationAudienceResolveCommand command,
            LinkedHashMap<Long, NotificationAudienceResolvedUser> users
    ) {
        for (Long userId : command.userIds()) {
            appendUser(tenantId, requiredId(userId, "userId"), command.onlyActiveUsers(), users);
        }
        for (Long roleId : command.roleIds()) {
            requireActiveRole(tenantId, requiredId(roleId, "roleId"));
            appendPage(tenantId, null, roleId, command.onlyActiveUsers(), users);
        }
        for (Long orgId : command.orgIds()) {
            requireActiveOrg(tenantId, requiredId(orgId, "orgId"));
            if (command.includeChildOrgs()) {
                appendPage(tenantId, orgId, null, command.onlyActiveUsers(), users);
            } else {
                appendDirectOrgMembers(tenantId, orgId, command.onlyActiveUsers(), users);
            }
        }
    }

    private void appendDirectOrgMembers(
            Long tenantId,
            Long orgId,
            boolean onlyActiveUsers,
            LinkedHashMap<Long, NotificationAudienceResolvedUser> users
    ) {
        for (IamOrgMember member : organizationRepository.findActiveMembersByOrgId(tenantId, orgId)) {
            appendUser(tenantId, member.userId(), onlyActiveUsers, users);
        }
    }

    private void appendUser(
            Long tenantId,
            Long userId,
            boolean onlyActiveUsers,
            LinkedHashMap<Long, NotificationAudienceResolvedUser> users
    ) {
        IamUser user = accessRepository.findUserById(tenantId, userId)
                .orElseThrow(() -> new IllegalArgumentException("notification audience user " + userId
                        + " does not exist in tenant " + tenantId));
        if (onlyActiveUsers && user.status() != IamUserStatus.ACTIVE) {
            return;
        }
        organizationRepository.findEmployeeOrganization(tenantId, userId)
                .ifPresentOrElse(
                        view -> appendEmployee(view, onlyActiveUsers, users),
                        () -> appendUserProfile(user, users)
                );
    }

    private void appendPage(
            Long tenantId,
            Long orgId,
            Long roleId,
            boolean onlyActiveUsers,
            LinkedHashMap<Long, NotificationAudienceResolvedUser> users
    ) {
        int pageNo = 1;
        long scanned = 0;
        while (true) {
            IamEmployeeOrganizationPage page = Objects.requireNonNull(
                    organizationRepository.findEmployeeOrganizationPage(new IamEmployeeOrganizationQuery(
                            tenantId,
                            orgId,
                            roleId,
                            pageNo,
                            PAGE_SIZE
                    )),
                    "employee organization page must not be null"
            );
            if (page.items().isEmpty()) {
                return;
            }
            page.items().forEach(view -> appendEmployee(view, onlyActiveUsers, users));
            scanned += page.items().size();
            if (scanned >= page.total()) {
                return;
            }
            pageNo++;
        }
    }

    private void appendEmployee(
            IamEmployeeOrganizationView view,
            boolean onlyActiveUsers,
            LinkedHashMap<Long, NotificationAudienceResolvedUser> users
    ) {
        if (onlyActiveUsers && view.status() != IamUserStatus.ACTIVE) {
            return;
        }
        String primaryOrgName = view.primaryOrganization() == null ? null : view.primaryOrganization().orgName();
        users.putIfAbsent(view.userId(), new NotificationAudienceResolvedUser(
                view.userId(),
                view.displayName(),
                view.username(),
                primaryOrgName,
                view.status().name()
        ));
    }

    private static void appendUserProfile(
            IamUser user,
            LinkedHashMap<Long, NotificationAudienceResolvedUser> users
    ) {
        users.putIfAbsent(user.userId(), new NotificationAudienceResolvedUser(
                user.userId(),
                user.displayName(),
                user.username(),
                null,
                user.status().name()
        ));
    }

    private IamRole requireActiveRole(Long tenantId, Long roleId) {
        IamRole role = accessRepository.findRoleById(tenantId, roleId)
                .orElseThrow(() -> new IllegalArgumentException("notification audience role " + roleId
                        + " does not exist in tenant " + tenantId));
        if (role.status() != IamRoleStatus.ACTIVE) {
            throw new IllegalArgumentException("notification audience role " + roleId + " is not active");
        }
        return role;
    }

    private IamOrgUnit requireActiveOrg(Long tenantId, Long orgId) {
        IamOrgUnit orgUnit = organizationRepository.findOrgUnitById(tenantId, orgId)
                .orElseThrow(() -> new IllegalArgumentException("notification audience org " + orgId
                        + " does not exist in tenant " + tenantId));
        if (orgUnit.status() != IamOrgStatus.ACTIVE) {
            throw new IllegalArgumentException("notification audience org " + orgId + " is not active");
        }
        return orgUnit;
    }

    private static Long tenantId(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(context.tenantContext(), "tenantContext must not be null");
        return Objects.requireNonNull(context.tenantContext().tenantId(), "tenantId must not be null");
    }

    private static IamAudienceMode audienceMode(String audienceMode) {
        if (audienceMode == null || audienceMode.isBlank()) {
            throw new IllegalArgumentException("audienceMode must not be blank");
        }
        try {
            return IamAudienceMode.valueOf(audienceMode);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("unsupported audienceMode: " + audienceMode, exception);
        }
    }

    private static Long requiredId(Long id, String fieldName) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return id;
    }
}
