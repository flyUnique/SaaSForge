package io.saasforge.iam.port;

import io.saasforge.iam.application.IamEmployeeOrganizationPage;
import io.saasforge.iam.application.IamEmployeeOrganizationQuery;
import io.saasforge.iam.application.IamEmployeeOrganizationView;
import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;

import java.util.List;
import java.util.Optional;

public interface IamOrganizationRepository {

    void saveOrgUnit(IamOrgUnit orgUnit);

    void savePosition(IamPosition position);

    void saveOrgMember(IamOrgMember member);

    Optional<IamOrgUnit> findOrgUnitById(Long tenantId, Long orgId);

    Optional<IamPosition> findPositionById(Long tenantId, Long positionId);

    List<IamOrgMember> findActiveMembersByUserId(Long tenantId, Long userId);

    List<IamOrgUnit> findOrgUnits(Long tenantId);

    List<IamOrgMember> findActiveMembersByOrgId(Long tenantId, Long orgId);

    IamEmployeeOrganizationPage findEmployeeOrganizationPage(IamEmployeeOrganizationQuery query);

    Optional<IamEmployeeOrganizationView> findEmployeeOrganization(Long tenantId, Long userId);

    List<IamPosition> findPositionsByOrgId(Long tenantId, Long orgId);

    List<IamPosition> findAllPositionsByOrgId(Long tenantId, Long orgId);

    void deleteOrgMembersByOrgId(Long tenantId, Long orgId);

    void deleteOrgMembersByUserId(Long tenantId, Long userId);

    void deleteOrgUnit(Long tenantId, Long orgId);
}
