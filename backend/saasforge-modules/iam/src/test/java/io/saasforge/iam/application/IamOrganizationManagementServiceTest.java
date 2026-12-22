package io.saasforge.iam.application;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgMemberStatus;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgType;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.error.ApplicationException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IamOrganizationManagementServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-07T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void createsDepartmentWithParentPathAndAssignsEmployee() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        RecordingUserRepository userRepository = new RecordingUserRepository();
        IamOrgUnit root = new IamOrgUnit(
                1L,
                2001L,
                null,
                "root",
                "Root",
                IamOrgType.PLATFORM,
                "/2001",
                0,
                0,
                null,
                IamOrgStatus.ACTIVE,
                clock.instant(),
                clock.instant()
        );
        organizationRepository.saveOrgUnit(root);
        userRepository.insert(user(1001L));
        IamOrganizationManagementService service = new IamOrganizationManagementService(
                organizationRepository,
                userRepository,
                new SingleMembershipRepository(true),
                new SequentialIdSupplier(2002L, 3001L, 4001L),
                clock
        );

        IamOrgUnit department = service.createOrgUnit(new CreateOrgUnitCommand(
                1L,
                2001L,
                "Operations",
                IamOrgType.DEPARTMENT,
                null
        ));
        IamPosition position = service.createPosition(new CreatePositionCommand(
                1L,
                2002L,
                "ops-manager",
                "Operations Manager",
                "department manager"
        ));
        IamOrgMember member = service.assignOrgMember(new AssignOrgMemberCommand(
                1L,
                2002L,
                1001L,
                3001L,
                true,
                true
        ));

        assertThat(department.orgId()).isEqualTo(2002L);
        assertThat(department.path()).isEqualTo("/2001/2002");
        assertThat(department.level()).isEqualTo(1);
        assertThat(position.positionId()).isEqualTo(3001L);
        assertThat(member.memberId()).isEqualTo(4001L);
        assertThat(member.status()).isEqualTo(IamOrgMemberStatus.ACTIVE);
        assertThat(service.listOrgUnits(1L)).contains(root, department);
        assertThat(service.listOrgMembers(1L, 2002L)).containsExactly(member);
    }

    @Test
    void deniesAssignmentWhenUserHasNoActiveMembershipInTenant() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(new IamOrgUnit(
                1L, 2001L, null, "root", "Root", IamOrgType.PLATFORM, "/2001", 0, 0,
                null, IamOrgStatus.ACTIVE, clock.instant(), clock.instant()
        ));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L));
        IamOrganizationManagementService service = new IamOrganizationManagementService(
                organizationRepository,
                userRepository,
                new SingleMembershipRepository(false),
                new SequentialIdSupplier(4001L),
                clock
        );

        assertThatThrownBy(() -> service.assignOrgMember(new AssignOrgMemberCommand(
                1L, 2001L, 1001L, null, true, false
        )))
                .isInstanceOf(IamTenantAccessDeniedException.class);
        assertThat(organizationRepository.members).isEmpty();
    }

    @Test
    void deniesAssignmentWhenUserIsNotInternalEmployee() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(new IamOrgUnit(
                1L, 2001L, null, "root", "Root", IamOrgType.PLATFORM, "/2001", 0, 0,
                null, IamOrgStatus.ACTIVE, clock.instant(), clock.instant()
        ));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L, IamUserType.EXTERNAL));
        IamOrganizationManagementService service = new IamOrganizationManagementService(
                organizationRepository,
                userRepository,
                new SingleMembershipRepository(true),
                new SequentialIdSupplier(4001L),
                clock
        );

        assertThatThrownBy(() -> service.assignOrgMember(new AssignOrgMemberCommand(
                1L, 2001L, 1001L, null, true, false
        )))
                .isInstanceOf(IamOrganizationOperationException.class)
                .extracting(exception -> ((ApplicationException) exception).errorCode())
                .isEqualTo("IAM_ORG_MEMBER_USER_TYPE_UNSUPPORTED");
        assertThat(organizationRepository.members).isEmpty();
    }

    @Test
    void deniesSwitchingNonInternalUserIntoOrganization() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2001L, null, "Root", "/2001", 0, IamOrgStatus.ACTIVE));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L, IamUserType.EXTERNAL));
        IamOrganizationManagementService service = service(
                organizationRepository,
                userRepository,
                new SequentialIdSupplier(4001L)
        );

        assertThatThrownBy(() -> service.switchOrgMember(new SwitchOrgMemberCommand(
                1L, 1001L, null, 2001L, null
        )))
                .isInstanceOf(IamOrganizationOperationException.class)
                .extracting(exception -> ((ApplicationException) exception).errorCode())
                .isEqualTo("IAM_ORG_MEMBER_USER_TYPE_UNSUPPORTED");
        assertThat(organizationRepository.members).isEmpty();
    }

    @Test
    void validatesEmployeeOrganizationQueryAndSwitchCommand() {
        assertThatThrownBy(() -> new IamEmployeeOrganizationQuery(1L, null, null, 0, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IamEmployeeOrganizationQuery(1L, null, null, 1, 101))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SwitchOrgMemberCommand(1L, 1001L, 2001L, 2001L, null))
                .isInstanceOf(IllegalArgumentException.class);

        IamEmployeeOrganizationQuery query = new IamEmployeeOrganizationQuery(1L, 2001L, null, 2, 20);
        assertThat(query.offset()).isEqualTo(20L);
    }

    @Test
    void treatsRootOrganizationAsAllEmployeeScope() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(rootOrgUnit(2001L));
        IamOrganizationManagementService service = service(
                organizationRepository,
                new RecordingUserRepository(),
                new SequentialIdSupplier(5001L)
        );

        service.listEmployees(new IamEmployeeOrganizationQuery(1L, 2001L, 5001L, 1, 20));

        assertThat(organizationRepository.lastEmployeeQuery)
                .isEqualTo(new IamEmployeeOrganizationQuery(1L, null, 5001L, 1, 20));
    }

    @Test
    void keepsTopLevelNonRootOrganizationAsScopedEmployeeQuery() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2002L, null, "渠道主体", "/2002", 0, IamOrgStatus.ACTIVE));
        IamOrganizationManagementService service = service(
                organizationRepository,
                new RecordingUserRepository(),
                new SequentialIdSupplier(5001L)
        );

        service.listEmployees(new IamEmployeeOrganizationQuery(1L, 2002L, null, 1, 20));

        assertThat(organizationRepository.lastEmployeeQuery)
                .isEqualTo(new IamEmployeeOrganizationQuery(1L, 2002L, null, 1, 20));
    }

    @Test
    void movesOrganizationAndPositionValuesWithoutChangingIdentity() {
        IamOrgUnit source = new IamOrgUnit(
                1L, 2002L, 2001L, "ops", "Operations", IamOrgType.DEPARTMENT,
                "/2001/2002", 1, 10, null, IamOrgStatus.ACTIVE, clock.instant(), clock.instant()
        );
        IamPosition position = new IamPosition(
                1L, 3001L, "ops-manager", "Operations Manager", 2002L,
                IamOrgStatus.ACTIVE, null, clock.instant(), clock.instant()
        );

        IamOrgUnit movedOrgUnit = source.withParent(2003L, "/2001/2003/2002", 2, clock.instant());
        IamPosition movedPosition = position.withOrgId(2003L, clock.instant());

        assertThat(movedOrgUnit.orgId()).isEqualTo(2002L);
        assertThat(movedOrgUnit.parentId()).isEqualTo(2003L);
        assertThat(movedOrgUnit.path()).isEqualTo("/2001/2003/2002");
        assertThat(movedOrgUnit.level()).isEqualTo(2);
        assertThat(movedPosition.positionId()).isEqualTo(3001L);
        assertThat(movedPosition.orgId()).isEqualTo(2003L);
    }

    @Test
    void updatesOrganizationProfileWithoutChangingTreeIdentity() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2001L, null, "Root", "/2001", 0, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2002L, 2001L, "Operations", "/2001/2002", 1, IamOrgStatus.ACTIVE));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L));
        IamOrganizationManagementService service = service(
                organizationRepository,
                userRepository,
                new SequentialIdSupplier(5001L)
        );

        IamOrgUnit updatedOrgUnit = service.updateOrgUnit(new UpdateOrgUnitCommand(
                1L,
                2002L,
                "Client Success",
                IamOrgType.DEPARTMENT,
                1001L
        ));

        assertThat(updatedOrgUnit.orgId()).isEqualTo(2002L);
        assertThat(updatedOrgUnit.orgCode()).isEqualTo("org-2002");
        assertThat(updatedOrgUnit.parentId()).isEqualTo(2001L);
        assertThat(updatedOrgUnit.path()).isEqualTo("/2001/2002");
        assertThat(updatedOrgUnit.level()).isEqualTo(1);
        assertThat(updatedOrgUnit.orgName()).isEqualTo("Client Success");
        assertThat(updatedOrgUnit.leaderUserId()).isEqualTo(1001L);
        assertThat(organizationRepository.findOrgUnitById(1L, 2002L)).get().isEqualTo(updatedOrgUnit);
    }

    @Test
    void switchesEmployeeToTargetOrganizationAndPromotesPrimaryMembership() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2001L, null, "Root", "/2001", 0, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2002L, 2001L, "Operations", "/2001/2002", 1, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2003L, 2001L, "Compliance", "/2001/2003", 1, IamOrgStatus.ACTIVE));
        organizationRepository.savePosition(position(3002L, 2003L, "Compliance Officer", IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgMember(member(4001L, 2002L, 1001L, null, true));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L));
        IamOrganizationManagementService service = service(
                organizationRepository,
                userRepository,
                new SequentialIdSupplier(5001L)
        );

        service.switchOrgMember(new SwitchOrgMemberCommand(1L, 1001L, 2002L, 2003L, 3002L));

        assertThat(organizationRepository.findActiveMembersByUserId(1L, 1001L))
                .singleElement()
                .satisfies(activeMember -> {
                    assertThat(activeMember.orgId()).isEqualTo(2003L);
                    assertThat(activeMember.positionId()).isEqualTo(3002L);
                    assertThat(activeMember.primaryMember()).isTrue();
                });
        assertThat(organizationRepository.members)
                .filteredOn(value -> value.memberId().equals(4001L))
                .singleElement()
                .extracting(IamOrgMember::status)
                .isEqualTo(IamOrgMemberStatus.INACTIVE);
    }

    @Test
    void addsUserWithoutOrganizationToTargetOrganization() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2001L, null, "Root", "/2001", 0, IamOrgStatus.ACTIVE));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L));
        IamOrganizationManagementService service = service(organizationRepository, userRepository, new SequentialIdSupplier(4001L));

        service.switchOrgMember(new SwitchOrgMemberCommand(1L, 1001L, null, 2001L, null));

        assertThat(organizationRepository.findActiveMembersByUserId(1L, 1001L)).singleElement()
                .satisfies(member -> {
                    assertThat(member.orgId()).isEqualTo(2001L);
                    assertThat(member.primaryMember()).isTrue();
                });
    }

    @Test
    void reusesTargetMembershipWhenSwitchingEmployeeOrganization() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2001L, null, "Root", "/2001", 0, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2002L, 2001L, "Operations", "/2001/2002", 1, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2003L, 2001L, "Compliance", "/2001/2003", 1, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgMember(member(4001L, 2002L, 1001L, null, true));
        organizationRepository.saveOrgMember(member(4002L, 2003L, 1001L, null, false));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L));
        IamOrganizationManagementService service = service(
                organizationRepository,
                userRepository,
                new SequentialIdSupplier(5001L)
        );

        service.switchOrgMember(new SwitchOrgMemberCommand(1L, 1001L, 2002L, 2003L, null));

        assertThat(organizationRepository.findActiveMembersByUserId(1L, 1001L))
                .singleElement()
                .satisfies(activeMember -> {
                    assertThat(activeMember.memberId()).isEqualTo(4002L);
                    assertThat(activeMember.orgId()).isEqualTo(2003L);
                    assertThat(activeMember.primaryMember()).isTrue();
                });
    }

    @Test
    void assignsPrimaryOrganizationByDemotingExistingPrimaryMembership() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2001L, null, "Root", "/2001", 0, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2002L, 2001L, "Operations", "/2001/2002", 1, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2003L, 2001L, "Compliance", "/2001/2003", 1, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgMember(member(4001L, 2002L, 1001L, null, true));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L));
        IamOrganizationManagementService service = service(
                organizationRepository,
                userRepository,
                new SequentialIdSupplier(4002L)
        );

        service.assignOrgMember(new AssignOrgMemberCommand(1L, 2003L, 1001L, null, true, false));

        assertThat(organizationRepository.findActiveMembersByUserId(1L, 1001L))
                .hasSize(2)
                .anySatisfy(member -> {
                    assertThat(member.orgId()).isEqualTo(2002L);
                    assertThat(member.primaryMember()).isFalse();
                })
                .anySatisfy(member -> {
                    assertThat(member.orgId()).isEqualTo(2003L);
                    assertThat(member.primaryMember()).isTrue();
                });
    }

    @Test
    void setsPrimaryOrganizationAndRemovesNonLastOrganization() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2001L, null, "Root", "/2001", 0, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2002L, 2001L, "Operations", "/2001/2002", 1, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2003L, 2001L, "Compliance", "/2001/2003", 1, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgMember(member(4001L, 2002L, 1001L, null, true));
        organizationRepository.saveOrgMember(member(4002L, 2003L, 1001L, null, false));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L));
        IamOrganizationManagementService service = service(
                organizationRepository,
                userRepository,
                new SequentialIdSupplier(5001L)
        );

        service.setPrimaryOrgMember(new SetPrimaryOrgMemberCommand(1L, 1001L, 2003L));
        service.removeOrgMember(new RemoveOrgMemberCommand(1L, 1001L, 2002L));

        assertThat(organizationRepository.findActiveMembersByUserId(1L, 1001L))
                .singleElement()
                .satisfies(member -> {
                    assertThat(member.orgId()).isEqualTo(2003L);
                    assertThat(member.primaryMember()).isTrue();
                });
        assertThat(organizationRepository.members)
                .filteredOn(member -> member.memberId().equals(4001L))
                .singleElement()
                .extracting(IamOrgMember::status)
                .isEqualTo(IamOrgMemberStatus.INACTIVE);
    }

    @Test
    void rejectsRemovingOnlyActiveOrganizationMembership() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2001L, null, "Root", "/2001", 0, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgMember(member(4001L, 2001L, 1001L, null, true));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L));
        IamOrganizationManagementService service = service(
                organizationRepository,
                userRepository,
                new SequentialIdSupplier(5001L)
        );

        assertThatThrownBy(() -> service.removeOrgMember(new RemoveOrgMemberCommand(1L, 1001L, 2001L)))
                .isInstanceOf(IamOrganizationOperationException.class)
                .extracting(exception -> ((ApplicationException) exception).errorCode())
                .isEqualTo("IAM_ORG_MEMBER_LAST_REMOVAL_FORBIDDEN");
    }

    @Test
    void deletesDepartmentByMovingChildTreePositionsAndEmployeesToTarget() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2001L, null, "Root", "/2001", 0, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2002L, 2001L, "Operations", "/2001/2002", 1, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2003L, 2002L, "Delivery", "/2001/2002/2003", 2, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2004L, 2003L, "Archive", "/2001/2002/2003/2004", 3, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2005L, 2001L, "Compliance", "/2001/2005", 1, IamOrgStatus.ACTIVE));
        organizationRepository.savePosition(position(3001L, 2002L, "Operations Officer", IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgMember(member(4001L, 2002L, 1001L, 3001L, true));
        RecordingUserRepository userRepository = new RecordingUserRepository();
        userRepository.insert(user(1001L));
        IamOrganizationManagementService service = service(
                organizationRepository,
                userRepository,
                new SequentialIdSupplier(5001L)
        );

        service.deleteOrgUnit(new DeleteOrgUnitCommand(1L, 2002L, 2005L));

        assertThat(organizationRepository.findOrgUnitById(1L, 2002L)).isEmpty();
        assertThat(organizationRepository.findOrgUnitById(1L, 2003L)).get()
                .satisfies(child -> {
                    assertThat(child.parentId()).isEqualTo(2005L);
                    assertThat(child.path()).isEqualTo("/2001/2005/2003");
                    assertThat(child.level()).isEqualTo(2);
                });
        assertThat(organizationRepository.findOrgUnitById(1L, 2004L)).get()
                .satisfies(grandchild -> {
                    assertThat(grandchild.path()).isEqualTo("/2001/2005/2003/2004");
                    assertThat(grandchild.level()).isEqualTo(3);
                });
        assertThat(organizationRepository.positions).singleElement()
                .extracting(IamPosition::orgId)
                .isEqualTo(2005L);
        assertThat(organizationRepository.findActiveMembersByUserId(1L, 1001L))
                .singleElement()
                .satisfies(activeMember -> {
                    assertThat(activeMember.orgId()).isEqualTo(2005L);
                    assertThat(activeMember.primaryMember()).isTrue();
                });
    }

    @Test
    void rejectsRootAndSubtreeTargetsWhenDeletingDepartment() {
        RecordingOrganizationRepository organizationRepository = new RecordingOrganizationRepository();
        organizationRepository.saveOrgUnit(orgUnit(2001L, null, "Root", "/2001", 0, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2002L, 2001L, "Operations", "/2001/2002", 1, IamOrgStatus.ACTIVE));
        organizationRepository.saveOrgUnit(orgUnit(2003L, 2002L, "Delivery", "/2001/2002/2003", 2, IamOrgStatus.ACTIVE));
        IamOrganizationManagementService service = service(
                organizationRepository,
                new RecordingUserRepository(),
                new SequentialIdSupplier(5001L)
        );

        assertThatThrownBy(() -> service.deleteOrgUnit(new DeleteOrgUnitCommand(1L, 2001L, 2002L)))
                .isInstanceOf(IamOrganizationOperationException.class)
                .extracting(exception -> ((ApplicationException) exception).errorCode())
                .isEqualTo("IAM_ORG_ROOT_DELETE_FORBIDDEN");
        assertThatThrownBy(() -> service.deleteOrgUnit(new DeleteOrgUnitCommand(1L, 2002L, 2003L)))
                .isInstanceOf(IamOrganizationOperationException.class)
                .extracting(exception -> ((ApplicationException) exception).errorCode())
                .isEqualTo("IAM_ORG_TARGET_INVALID");
    }

    private IamOrganizationManagementService service(
            RecordingOrganizationRepository organizationRepository,
            RecordingUserRepository userRepository,
            SequentialIdSupplier idSupplier
    ) {
        return new IamOrganizationManagementService(
                organizationRepository,
                userRepository,
                new SingleMembershipRepository(true),
                idSupplier,
                clock
        );
    }

    private IamOrgUnit orgUnit(
            Long orgId,
            Long parentId,
            String orgName,
            String path,
            int level,
            IamOrgStatus status
    ) {
        return new IamOrgUnit(
                1L,
                orgId,
                parentId,
                "org-" + orgId,
                orgName,
                parentId == null ? IamOrgType.PLATFORM : IamOrgType.DEPARTMENT,
                path,
                level,
                0,
                null,
                status,
                clock.instant(),
                clock.instant()
        );
    }

    private IamOrgUnit rootOrgUnit(Long orgId) {
        return new IamOrgUnit(
                1L,
                orgId,
                null,
                "ROOT",
                "全公司",
                IamOrgType.PLATFORM,
                "/" + orgId,
                0,
                0,
                null,
                IamOrgStatus.ACTIVE,
                clock.instant(),
                clock.instant()
        );
    }

    private IamPosition position(Long positionId, Long orgId, String positionName, IamOrgStatus status) {
        return new IamPosition(
                1L,
                positionId,
                "position-" + positionId,
                positionName,
                orgId,
                status,
                null,
                clock.instant(),
                clock.instant()
        );
    }

    private IamOrgMember member(Long memberId, Long orgId, Long userId, Long positionId, boolean primaryMember) {
        return new IamOrgMember(
                1L,
                memberId,
                orgId,
                userId,
                positionId,
                primaryMember,
                false,
                IamOrgMemberStatus.ACTIVE,
                clock.instant(),
                null,
                clock.instant(),
                clock.instant()
        );
    }

    private static IamUser user(Long userId) {
        return user(userId, IamUserType.INTERNAL);
    }

    private static IamUser user(Long userId, IamUserType userType) {
        return new IamUser(
                userId,
                userType,
                "ops",
                null,
                null,
                "hashed",
                "Ops",
                IamUserStatus.ACTIVE,
                false,
                null,
                Instant.parse("2026-07-07T00:00:00Z"),
                Instant.parse("2026-07-07T00:00:00Z"),
                MetadataMaintenanceActor.system("test:IamOrganizationManagementServiceTest"),
                MetadataMaintenanceActor.system("test:IamOrganizationManagementServiceTest"),
                0L);
    }

    private static final class RecordingOrganizationRepository implements IamOrganizationRepository {

        private final List<IamOrgUnit> orgUnits = new ArrayList<>();
        private final List<IamPosition> positions = new ArrayList<>();
        private final List<IamOrgMember> members = new ArrayList<>();
        private IamEmployeeOrganizationQuery lastEmployeeQuery;

        @Override
        public void saveOrgUnit(IamOrgUnit orgUnit) {
            orgUnits.removeIf(value -> value.orgId().equals(orgUnit.orgId()));
            orgUnits.add(orgUnit);
        }

        @Override
        public void savePosition(IamPosition position) {
            positions.removeIf(value -> value.positionId().equals(position.positionId()));
            positions.add(position);
        }

        @Override
        public void saveOrgMember(IamOrgMember member) {
            members.removeIf(value -> value.memberId().equals(member.memberId()));
            members.add(member);
        }

        @Override
        public Optional<IamOrgUnit> findOrgUnitById(Long tenantId, Long orgId) {
            return orgUnits.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.orgId().equals(orgId))
                    .findFirst();
        }

        @Override
        public Optional<IamPosition> findPositionById(Long tenantId, Long positionId) {
            return positions.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.positionId().equals(positionId))
                    .findFirst();
        }

        @Override
        public List<IamOrgMember> findActiveMembersByUserId(Long tenantId, Long userId) {
            return members.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.userId().equals(userId))
                    .filter(value -> value.status() == IamOrgMemberStatus.ACTIVE)
                    .toList();
        }

        @Override
        public List<IamOrgUnit> findOrgUnits(Long tenantId) {
            return orgUnits.stream().filter(value -> value.tenantId().equals(tenantId)).toList();
        }

        @Override
        public List<IamOrgMember> findActiveMembersByOrgId(Long tenantId, Long orgId) {
            return members.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.orgId().equals(orgId))
                    .filter(value -> value.status() == IamOrgMemberStatus.ACTIVE)
                    .toList();
        }

        @Override
        public IamEmployeeOrganizationPage findEmployeeOrganizationPage(IamEmployeeOrganizationQuery query) {
            lastEmployeeQuery = query;
            return new IamEmployeeOrganizationPage(List.of(), 0L);
        }

        @Override
        public List<IamPosition> findPositionsByOrgId(Long tenantId, Long orgId) {
            return positions.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.orgId().equals(orgId))
                    .filter(value -> value.status() == IamOrgStatus.ACTIVE)
                    .toList();
        }

        @Override
        public List<IamPosition> findAllPositionsByOrgId(Long tenantId, Long orgId) {
            return positions.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.orgId().equals(orgId))
                    .toList();
        }

        @Override
        public void deleteOrgMembersByOrgId(Long tenantId, Long orgId) {
            members.removeIf(value -> value.tenantId().equals(tenantId) && value.orgId().equals(orgId));
        }

        @Override
        public void deleteOrgUnit(Long tenantId, Long orgId) {
            orgUnits.removeIf(value -> value.tenantId().equals(tenantId) && value.orgId().equals(orgId));
        }

        @Override
        public java.util.Optional<io.saasforge.iam.application.IamEmployeeOrganizationView> findEmployeeOrganization(Long tenantId, Long userId) {
                throw new UnsupportedOperationException("findEmployeeOrganization is not implemented");
            }

        @Override
        public void deleteOrgMembersByUserId(Long tenantId, Long userId) {
                throw new UnsupportedOperationException("deleteOrgMembersByUserId is not implemented");
            }
    }

    private static final class RecordingUserRepository implements IamUserRepository {

        private IamUser user;

        @Override
        public boolean update(IamUser user, long expectedVersion) {
            var previous = findById(user.userId());
            if (previous.isEmpty() || previous.get().versionNo() != expectedVersion) {
                return false;
            }
            if (user.versionNo() == expectedVersion) {
                return true;
            }
            insert(user);
            return true;
        }

        @Override
        public void insert(IamUser user) {
            this.user = user;
        }

        @Override
        public Optional<IamUser> findById(Long userId) {
            return Optional.ofNullable(user)
                    .filter(value -> value.userId().equals(userId));
        }

        @Override
        public Optional<IamUser> findByAccount(String account) {
            return Optional.ofNullable(user)
                    .filter(value -> Stream.of(value.username(), value.mobile(), value.email())
                            .anyMatch(identifier -> identifier != null && identifier.equals(account)));
        }

        @Override
        public io.saasforge.iam.port.IamUserSearchPage pageActive(String keyword, long offset, int limit) {
                throw new UnsupportedOperationException("pageActive is not implemented");
            }
    }

    private static final class SingleMembershipRepository implements IamUserTenantRepository {

        private final boolean active;

        private SingleMembershipRepository(boolean active) {
            this.active = active;
        }

        @Override
        public void save(IamUserTenant membership) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public List<IamUserTenant> findByUserId(Long userId) {
            return List.of();
        }

        @Override
        public List<IamUserTenant> findActiveByUserId(Long userId) {
            return findActive(userId, 1L).stream().toList();
        }

        @Override
        public Optional<IamUserTenant> findActive(Long userId, Long tenantId) {
            if (!active || !Long.valueOf(1001L).equals(userId) || !Long.valueOf(1L).equals(tenantId)) {
                return Optional.empty();
            }
            Instant now = Instant.parse("2026-07-07T00:00:00Z");
            return Optional.of(new IamUserTenant(
                    5001L, userId, tenantId, IamUserTenantStatus.ACTIVE, now, now
            ));
        }

        @Override
        public List<IamUserTenant> findByTenantId(Long tenantId) {
            return List.of();
        }

        @Override
        public void deleteByTenantId(Long tenantId) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public java.util.Optional<io.saasforge.iam.core.tenant.IamUserTenant> find(Long userId, Long tenantId) {
                throw new UnsupportedOperationException("find is not implemented");
            }
    }
}
