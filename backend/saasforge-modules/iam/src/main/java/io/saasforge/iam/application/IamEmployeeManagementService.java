package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgMemberStatus;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public class IamEmployeeManagementService {

    private static final Logger log = LoggerFactory.getLogger(IamEmployeeManagementService.class);

    private final IamUserManagementService userManagementService;
    private final IamOrganizationManagementService organizationManagementService;
    private final IamAccessRepository accessRepository;
    private final IamOrganizationRepository organizationRepository;
    private final IamUserRepository userRepository;
    private final IamUserTenantRepository membershipRepository;
    private final Clock clock;

    public IamEmployeeManagementService(
            IamUserManagementService userManagementService,
            IamOrganizationManagementService organizationManagementService,
            IamAccessRepository accessRepository,
            IamOrganizationRepository organizationRepository,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository
    ) {
        this(
                userManagementService,
                organizationManagementService,
                accessRepository,
                organizationRepository,
                userRepository,
                membershipRepository,
                Clock.systemUTC()
        );
    }

    public IamEmployeeManagementService(
            IamUserManagementService userManagementService,
            IamOrganizationManagementService organizationManagementService,
            IamAccessRepository accessRepository,
            IamOrganizationRepository organizationRepository,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            Clock clock
    ) {
        this.userManagementService = Objects.requireNonNull(userManagementService, "userManagementService must not be null");
        this.organizationManagementService = Objects.requireNonNull(
                organizationManagementService,
                "organizationManagementService must not be null"
        );
        this.accessRepository = Objects.requireNonNull(accessRepository, "accessRepository must not be null");
        this.organizationRepository = Objects.requireNonNull(
                organizationRepository,
                "organizationRepository must not be null"
        );
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.membershipRepository = Objects.requireNonNull(membershipRepository, "membershipRepository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public IamUser createEmployee(CreateIamEmployeeCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        validateCreateEmployeeTarget(command);
        IamUser user = userManagementService.createUser(command.toCreateUserCommand());
        organizationManagementService.assignOrgMember(new AssignOrgMemberCommand(
                command.context().tenantId(),
                command.orgId(),
                user.userId(),
                command.positionId(),
                true,
                false
        ));
        log.info(
                "iamEmployeeCreated tenantId={} userId={} orgId={} positionId={} traceId={}",
                command.context().tenantId(),
                user.userId(),
                command.orgId(),
                command.positionId(),
                command.context().traceId()
        );
        return user;
    }

    @Transactional
    public IamUser updateEmployee(UpdateIamEmployeeCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireActiveEmployee(command.context(), command.userId());
        IamUser updated = userManagementService.updateUserProfile(
                command.context(),
                command.userId(),
                command.mobile(),
                command.email(),
                command.displayName()
        );
        log.info(
                "iamEmployeeUpdated tenantId={} userId={} operatorId={} status={} traceId={}",
                command.context().tenantId(),
                updated.userId(),
                command.context().actor().actorId(),
                updated.status(),
                command.context().traceId()
        );
        return updated;
    }

    @Transactional
    public void deactivateEmployee(SecurityContext context, Long userId) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        rejectSuperAdminDeletion(context.tenantId(), userId);
        List<IamOrgMember> members = requireActiveEmployee(context, userId);
        IamUserTenant membership = membershipRepository.findActive(userId, context.tenantId())
                .orElseThrow(IamTenantAccessDeniedException::new);
        IamUser user = userRepository.findById(userId)
                .orElseThrow(() -> IamOrganizationOperationException.orgMemberNotFound(userId, null));
        Instant now = clock.instant();
        members.forEach(member -> organizationRepository.saveOrgMember(member.withStatus(IamOrgMemberStatus.INACTIVE, now)));
        membershipRepository.save(membership.withStatus(IamUserTenantStatus.DISABLED, now));
        if (membershipRepository.findActiveByUserId(userId).isEmpty()) {
            IamUserMaintenanceSupport.update(userRepository, user,
                    user.withStatus(IamUserStatus.DISABLED, IamUserMaintenanceSupport.actor(context), now));
        }
        log.info(
                "iamEmployeeDeactivated tenantId={} userId={} orgMemberCount={} operatorId={} traceId={}",
                context.tenantId(),
                userId,
                members.size(),
                context.actor().actorId(),
                context.traceId()
        );
    }

    private void rejectSuperAdminDeletion(Long tenantId, Long userId) {
        boolean superAdmin = accessRepository.findRolesByUserId(tenantId, userId)
                .stream()
                .map(IamRole::roleCode)
                .anyMatch("SUPER_ADMIN"::equals);
        if (superAdmin) {
            throw IamAccessOperationException.superAdminDeletionForbidden(userId);
        }
    }

    private List<IamOrgMember> requireActiveEmployee(SecurityContext context, Long userId) {
        membershipRepository.findActive(userId, context.tenantId())
                .orElseThrow(IamTenantAccessDeniedException::new);
        userRepository.findById(userId)
                .filter(user -> user.userType() == IamUserType.INTERNAL && user.status() == IamUserStatus.ACTIVE)
                .orElseThrow(() -> IamOrganizationOperationException.orgMemberNotFound(userId, null));
        List<IamOrgMember> members = organizationRepository.findActiveMembersByUserId(context.tenantId(), userId);
        if (members.isEmpty()) {
            throw IamOrganizationOperationException.orgMemberNotFound(userId, null);
        }
        return members;
    }

    private void validateCreateEmployeeTarget(CreateIamEmployeeCommand command) {
        IamOrgUnit orgUnit = organizationRepository.findOrgUnitById(command.context().tenantId(), command.orgId())
                .orElseThrow(() -> IamOrganizationOperationException.orgNotFound(command.orgId()));
        if (orgUnit.status() != IamOrgStatus.ACTIVE) {
            throw IamOrganizationOperationException.invalidTarget(command.orgId());
        }
        if (command.positionId() == null) {
            return;
        }
        IamPosition position = organizationRepository.findPositionById(command.context().tenantId(), command.positionId())
                .orElseThrow(() -> IamOrganizationOperationException.invalidPosition(command.positionId()));
        if (position.status() != IamOrgStatus.ACTIVE || !position.orgId().equals(command.orgId())) {
            throw IamOrganizationOperationException.invalidPosition(command.positionId());
        }
    }
}
