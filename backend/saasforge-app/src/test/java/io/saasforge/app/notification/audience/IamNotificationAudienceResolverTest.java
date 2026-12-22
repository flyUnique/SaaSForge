package io.saasforge.app.notification.audience;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import io.saasforge.iam.application.IamEmployeeOrganizationMembershipView;
import io.saasforge.iam.application.IamEmployeeOrganizationPage;
import io.saasforge.iam.application.IamEmployeeOrganizationQuery;
import io.saasforge.iam.application.IamEmployeeOrganizationView;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgType;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.notification.port.NotificationAudienceResolveCommand;
import io.saasforge.notification.port.NotificationAudienceResolvedUser;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IamNotificationAudienceResolverTest {

    private static final Long TENANT_ID = 1L;

    private final IamAccessRepository accessRepository = mock(IamAccessRepository.class);
    private final IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
    private final IamNotificationAudienceResolver resolver = new IamNotificationAudienceResolver(
            accessRepository,
            organizationRepository
    );

    @Test
    void resolvesSelectedUsersRolesAndOrganizationsWithStableDeduplication() {
        when(accessRepository.findUserById(TENANT_ID, 1001L))
                .thenReturn(Optional.of(user(1001L, "alice", "Alice", IamUserStatus.ACTIVE)));
        when(organizationRepository.findEmployeeOrganization(TENANT_ID, 1001L))
                .thenReturn(Optional.of(employee(1001L, "alice", "Alice", "运营部")));
        when(accessRepository.findRoleById(TENANT_ID, 2001L)).thenReturn(Optional.of(role(2001L, "ops")));
        when(organizationRepository.findOrgUnitById(TENANT_ID, 3001L)).thenReturn(Optional.of(org(3001L, "运营中心")));
        when(organizationRepository.findEmployeeOrganizationPage(any(IamEmployeeOrganizationQuery.class)))
                .thenAnswer(invocation -> {
                    IamEmployeeOrganizationQuery query = invocation.getArgument(0);
                    if (Long.valueOf(2001L).equals(query.roleId())) {
                        return page(List.of(
                                employee(1002L, "bob", "Bob", "运营部"),
                                employee(1001L, "alice", "Alice", "运营部")
                        ));
                    }
                    if (Long.valueOf(3001L).equals(query.orgId())) {
                        return page(List.of(
                                employee(1003L, "cindy", "Cindy", "交付部"),
                                employee(1002L, "bob", "Bob", "运营部")
                        ));
                    }
                    return page(List.of());
                });

        List<NotificationAudienceResolvedUser> users = resolver.resolve(new NotificationAudienceResolveCommand(
                context(),
                "SELECTED",
                List.of(1001L),
                List.of(2001L),
                List.of(3001L),
                true,
                true
        ));

        assertThat(users)
                .extracting(NotificationAudienceResolvedUser::userId)
                .containsExactly(1001L, 1002L, 1003L);
        assertThat(users.getFirst().displayName()).isEqualTo("Alice");
        assertThat(users.getFirst().primaryOrgName()).isEqualTo("运营部");
        verify(organizationRepository).findEmployeeOrganizationPage(argThat(query ->
                Long.valueOf(2001L).equals(query.roleId())
                        && query.orgId() == null
                        && query.pageNo() == 1
                        && query.pageSize() == IamEmployeeOrganizationQuery.MAX_PAGE_SIZE
        ));
        verify(organizationRepository).findEmployeeOrganizationPage(argThat(query ->
                Long.valueOf(3001L).equals(query.orgId())
                        && query.roleId() == null
                        && query.pageNo() == 1
                        && query.pageSize() == IamEmployeeOrganizationQuery.MAX_PAGE_SIZE
        ));
    }

    @Test
    void pagesAllActiveUsersFromIamDirectory() {
        when(organizationRepository.findEmployeeOrganizationPage(any(IamEmployeeOrganizationQuery.class)))
                .thenAnswer(invocation -> {
                    IamEmployeeOrganizationQuery query = invocation.getArgument(0);
                    if (query.pageNo() == 1 && query.orgId() == null && query.roleId() == null) {
                        return new IamEmployeeOrganizationPage(employees(2000L, 100), 101);
                    }
                    if (query.pageNo() == 2 && query.orgId() == null && query.roleId() == null) {
                        return new IamEmployeeOrganizationPage(employees(2100L, 1), 101);
                    }
                    return page(List.of());
                });

        List<NotificationAudienceResolvedUser> users = resolver.resolve(new NotificationAudienceResolveCommand(
                context(),
                "ALL_ACTIVE_USERS",
                List.of(),
                List.of(),
                List.of(),
                false,
                true
        ));

        assertThat(users).hasSize(101);
        assertThat(users.getFirst().userId()).isEqualTo(2000L);
        assertThat(users.getLast().userId()).isEqualTo(2100L);
        verify(organizationRepository).findEmployeeOrganizationPage(argThat(query ->
                query.pageNo() == 1 && query.pageSize() == IamEmployeeOrganizationQuery.MAX_PAGE_SIZE
        ));
        verify(organizationRepository).findEmployeeOrganizationPage(argThat(query ->
                query.pageNo() == 2 && query.pageSize() == IamEmployeeOrganizationQuery.MAX_PAGE_SIZE
        ));
    }

    @Test
    void rejectsSelectedAudienceWhenUserDoesNotExistInTenant() {
        when(accessRepository.findUserById(TENANT_ID, 404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolve(new NotificationAudienceResolveCommand(
                context(),
                "SELECTED",
                List.of(404L),
                List.of(),
                List.of(),
                false,
                true
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("user 404");
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-test"
        );
    }

    private static IamUser user(Long userId, String username, String displayName, IamUserStatus status) {
        Instant now = Instant.parse("2026-07-31T00:00:00Z");
        return new IamUser(
                userId,
                IamUserType.INTERNAL,
                username,
                null,
                username + "@example.test",
                "hash",
                displayName,
                status,
                false,
                null,
                now,
                now,
                MetadataMaintenanceActor.system("test:IamNotificationAudienceResolverTest"),
                MetadataMaintenanceActor.system("test:IamNotificationAudienceResolverTest"),
                0L);
    }

    private static IamRole role(Long roleId, String roleCode) {
        Instant now = Instant.parse("2026-07-31T00:00:00Z");
        return new IamRole(
                TENANT_ID,
                roleId,
                roleCode,
                roleCode,
                IamUserType.INTERNAL,
                IamRoleStatus.ACTIVE,
                null,
                now,
                now
        );
    }

    private static IamOrgUnit org(Long orgId, String orgName) {
        Instant now = Instant.parse("2026-07-31T00:00:00Z");
        return new IamOrgUnit(
                TENANT_ID,
                orgId,
                null,
                "ORG-" + orgId,
                orgName,
                IamOrgType.DEPARTMENT,
                "/" + orgId,
                1,
                0,
                null,
                IamOrgStatus.ACTIVE,
                now,
                now
        );
    }

    private static IamEmployeeOrganizationPage page(List<IamEmployeeOrganizationView> items) {
        return new IamEmployeeOrganizationPage(items, items.size());
    }

    private static List<IamEmployeeOrganizationView> employees(Long firstUserId, int count) {
        return IntStream.range(0, count)
                .mapToObj(index -> employee(
                        firstUserId + index,
                        "user" + (firstUserId + index),
                        "User " + (firstUserId + index),
                        "默认组织"
                ))
                .toList();
    }

    private static IamEmployeeOrganizationView employee(Long userId, String username, String displayName, String orgName) {
        IamEmployeeOrganizationMembershipView primaryOrganization = new IamEmployeeOrganizationMembershipView(
                3001L,
                orgName,
                null,
                null,
                true,
                false
        );
        return new IamEmployeeOrganizationView(
                userId,
                username,
                null,
                username + "@example.test",
                displayName,
                IamUserStatus.ACTIVE,
                List.of(primaryOrganization),
                primaryOrganization
        );
    }
}
