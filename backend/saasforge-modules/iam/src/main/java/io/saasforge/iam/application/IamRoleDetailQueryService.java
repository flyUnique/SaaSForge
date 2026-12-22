package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;

public class IamRoleDetailQueryService {

    private static final Logger log = LoggerFactory.getLogger(IamRoleDetailQueryService.class);

    private final IamAccessRepository accessRepository;
    private final IamOrganizationRepository organizationRepository;

    public IamRoleDetailQueryService(
            IamAccessRepository accessRepository,
            IamOrganizationRepository organizationRepository
    ) {
        this.accessRepository = Objects.requireNonNull(accessRepository, "accessRepository must not be null");
        this.organizationRepository = Objects.requireNonNull(
                organizationRepository,
                "organizationRepository must not be null"
        );
    }

    public IamEmployeeOrganizationPage listEmployees(IamRoleEmployeeQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        requireRole(query.tenantId(), query.roleId());
        IamEmployeeOrganizationPage page = organizationRepository.findEmployeeOrganizationPage(new IamEmployeeOrganizationQuery(
                query.tenantId(),
                null,
                query.roleId(),
                query.pageNo(),
                query.pageSize()
        ));
        log.info("iamRoleEmployeesListed tenantId={} roleId={} pageNo={} pageSize={} returnedCount={} total={}",
                query.tenantId(), query.roleId(), query.pageNo(), query.pageSize(), page.items().size(), page.total());
        return page;
    }

    public List<Long> listPermissionIds(Long tenantId, Long roleId) {
        requireRole(tenantId, roleId);
        List<Long> permissionIds = accessRepository.findRolePermissionIds(tenantId, roleId);
        log.info("iamRolePermissionIdsListed tenantId={} roleId={} count={}", tenantId, roleId, permissionIds.size());
        return permissionIds;
    }

    public List<IamDataScope> listDataScopes(Long tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        List<IamDataScope> scopes = accessRepository.findDataScopes(tenantId);
        log.info("iamDataScopesListed tenantId={} count={}", tenantId, scopes.size());
        return scopes;
    }

    public List<Long> listRoleDataScopeIds(Long tenantId, Long roleId) {
        requireRole(tenantId, roleId);
        List<Long> scopeIds = accessRepository.findRoleDataScopeIds(tenantId, roleId);
        log.info("iamRoleDataScopeIdsListed tenantId={} roleId={} count={}", tenantId, roleId, scopeIds.size());
        return scopeIds;
    }

    public IamRoleUserPage listRoleUsers(
            Long tenantId,
            Long roleId,
            String keyword,
            int pageNo,
            int pageSize
    ) {
        IamRole role = requireRole(tenantId, roleId);
        IamRoleUserPage page = accessRepository.findRoleUsers(
                new IamRoleUserQuery(tenantId, roleId, role.userType(), true, keyword, pageNo, pageSize)
        );
        log.info("iamRoleUsersListed tenantId={} roleId={} userType={} assigned=true keywordPresent={} pageNo={} pageSize={} returnedCount={} total={}",
                tenantId, roleId, role.userType(), keyword != null && !keyword.isBlank(), pageNo, pageSize,
                page.items().size(), page.total());
        return page;
    }

    public IamRoleUserPage listAssignableRoleUsers(
            Long tenantId,
            Long roleId,
            String keyword,
            int pageNo,
            int pageSize
    ) {
        IamRole role = requireRole(tenantId, roleId);
        IamRoleUserPage page = accessRepository.findRoleUsers(
                new IamRoleUserQuery(tenantId, roleId, role.userType(), false, keyword, pageNo, pageSize)
        );
        log.info("iamRoleUsersListed tenantId={} roleId={} userType={} assigned=false keywordPresent={} pageNo={} pageSize={} returnedCount={} total={}",
                tenantId, roleId, role.userType(), keyword != null && !keyword.isBlank(), pageNo, pageSize,
                page.items().size(), page.total());
        return page;
    }

    public IamEmployeeDetailView getEmployeeDetail(Long tenantId, Long userId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        IamEmployeeOrganizationView employee = organizationRepository.findEmployeeOrganization(tenantId, userId)
                .orElseThrow(() -> IamAccessOperationException.employeeNotFound(userId));
        List<IamRole> roles = accessRepository.findRolesByUserId(tenantId, userId);
        log.info("iamEmployeeDetailViewed tenantId={} userId={} roleCount={}", tenantId, userId, roles.size());
        return new IamEmployeeDetailView(employee, roles);
    }

    private IamRole requireRole(Long tenantId, Long roleId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        return accessRepository.findRoleById(tenantId, roleId)
                .orElseThrow(() -> IamAccessOperationException.roleNotFound(roleId));
    }
}
