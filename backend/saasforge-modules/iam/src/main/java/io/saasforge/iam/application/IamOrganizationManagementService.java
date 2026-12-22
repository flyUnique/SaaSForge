package io.saasforge.iam.application;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgMemberStatus;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public class IamOrganizationManagementService {

    private static final String ROOT_ORG_CODE = "ROOT";
    private static final Logger log = LoggerFactory.getLogger(IamOrganizationManagementService.class);

    private final IamOrganizationRepository organizationRepository;
    private final IamUserRepository userRepository;
    private final IamUserTenantRepository membershipRepository;
    private final OrganizationCodeGenerator organizationCodeGenerator;
    private final Supplier<Long> idSupplier;
    private final Clock clock;

    public IamOrganizationManagementService(
            IamOrganizationRepository organizationRepository,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository
    ) {
        this(
                organizationRepository,
                userRepository,
                membershipRepository,
                new PinyinOrganizationCodeGenerator(),
                MybatisPlusIdGenerator::nextId,
                Clock.systemUTC()
        );
    }

    public IamOrganizationManagementService(
            IamOrganizationRepository organizationRepository,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this(organizationRepository, userRepository, membershipRepository, new PinyinOrganizationCodeGenerator(), idSupplier, clock);
    }

    public IamOrganizationManagementService(
            IamOrganizationRepository organizationRepository,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            OrganizationCodeGenerator organizationCodeGenerator,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this.organizationRepository = Objects.requireNonNull(organizationRepository, "organizationRepository must not be null");
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.membershipRepository = Objects.requireNonNull(
                membershipRepository,
                "membershipRepository must not be null"
        );
        this.organizationCodeGenerator = Objects.requireNonNull(
                organizationCodeGenerator,
                "organizationCodeGenerator must not be null"
        );
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public IamOrgUnit createOrgUnit(CreateOrgUnitCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Instant now = clock.instant();
        validateLeader(command.tenantId(), command.leaderUserId());
        Long orgId = nextId();
        ParentPath parentPath = parentPath(command.tenantId(), command.parentId(), orgId);
        Set<String> existingCodes = new HashSet<>();
        organizationRepository.findOrgUnits(command.tenantId())
                .forEach(orgUnit -> existingCodes.add(orgUnit.orgCode()));
        IamOrgUnit orgUnit = new IamOrgUnit(
                command.tenantId(),
                orgId,
                command.parentId(),
                organizationCodeGenerator.generate(command.orgName(), existingCodes),
                command.orgName(),
                command.orgType(),
                parentPath.path(),
                parentPath.level(),
                0,
                command.leaderUserId(),
                IamOrgStatus.ACTIVE,
                now,
                now
        );
        organizationRepository.saveOrgUnit(orgUnit);
        log.info(
                "iamOrgUnitCreated tenantId={} orgId={} parentId={} orgType={} leaderUserId={} status={} traceId={}",
                orgUnit.tenantId(),
                orgUnit.orgId(),
                orgUnit.parentId(),
                orgUnit.orgType(),
                orgUnit.leaderUserId(),
                orgUnit.status(),
                TraceContext.currentTraceId()
        );
        return orgUnit;
    }

    private void validateLeader(Long tenantId, Long leaderUserId) {
        if (leaderUserId == null) {
            return;
        }
        if (userRepository.findById(leaderUserId)
                .filter(user -> user.status() == IamUserStatus.ACTIVE)
                .isEmpty()) {
            throw new IamTenantAccessDeniedException();
        }
        membershipRepository.findActive(leaderUserId, tenantId).orElseThrow(IamTenantAccessDeniedException::new);
    }

    public IamPosition createPosition(CreatePositionCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        organizationRepository.findOrgUnitById(command.tenantId(), command.orgId())
                .orElseThrow(() -> new IllegalArgumentException("org unit not found: " + command.orgId()));
        Instant now = clock.instant();
        IamPosition position = new IamPosition(
                command.tenantId(),
                nextId(),
                command.positionCode(),
                command.positionName(),
                command.orgId(),
                IamOrgStatus.ACTIVE,
                command.description(),
                now,
                now
        );
        organizationRepository.savePosition(position);
        log.info(
                "iamPositionCreated tenantId={} positionId={} orgId={} status={} traceId={}",
                position.tenantId(),
                position.positionId(),
                position.orgId(),
                position.status(),
                TraceContext.currentTraceId()
        );
        return position;
    }

    @Transactional
    public IamOrgMember assignOrgMember(AssignOrgMemberCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        organizationRepository.findOrgUnitById(command.tenantId(), command.orgId())
                .orElseThrow(() -> new IllegalArgumentException("org unit not found: " + command.orgId()));
        if (command.positionId() != null) {
            organizationRepository.findPositionById(command.tenantId(), command.positionId())
                    .orElseThrow(() -> new IllegalArgumentException("position not found: " + command.positionId()));
        }
        requireActiveInternalUser(command.tenantId(), command.userId());

        Instant now = clock.instant();
        if (command.primaryMember()) {
            organizationRepository.findActiveMembersByUserId(command.tenantId(), command.userId()).stream()
                    .filter(IamOrgMember::primaryMember)
                    .forEach(member -> organizationRepository.saveOrgMember(member.withPrimaryMember(false, now)));
        }
        IamOrgMember member = new IamOrgMember(
                command.tenantId(),
                nextId(),
                command.orgId(),
                command.userId(),
                command.positionId(),
                command.primaryMember(),
                command.leader(),
                IamOrgMemberStatus.ACTIVE,
                now,
                null,
                now,
                now
        );
        organizationRepository.saveOrgMember(member);
        log.info(
                "iamOrgMemberAssigned tenantId={} memberId={} orgId={} userId={} positionId={} primaryMember={} leader={} traceId={}",
                member.tenantId(),
                member.memberId(),
                member.orgId(),
                member.userId(),
                member.positionId(),
                member.primaryMember(),
                member.leader(),
                TraceContext.currentTraceId()
        );
        return member;
    }

    @Transactional
    public void setPrimaryOrgMember(SetPrimaryOrgMemberCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireActiveOrgUnit(command.tenantId(), command.orgId());
        requireActiveInternalUser(command.tenantId(), command.userId());
        List<IamOrgMember> activeMembers = organizationRepository.findActiveMembersByUserId(
                command.tenantId(),
                command.userId()
        );
        if (activeMembers.stream().noneMatch(member -> member.orgId().equals(command.orgId()))) {
            throw IamOrganizationOperationException.orgMemberNotFound(command.userId(), command.orgId());
        }

        Instant now = clock.instant();
        activeMembers.forEach(member -> {
            boolean shouldBePrimary = member.orgId().equals(command.orgId());
            if (member.primaryMember() != shouldBePrimary) {
                organizationRepository.saveOrgMember(member.withPrimaryMember(shouldBePrimary, now));
            }
        });
        log.info(
                "iamPrimaryOrgMemberSet tenantId={} orgId={} userId={} activeMemberCount={} traceId={}",
                command.tenantId(),
                command.orgId(),
                command.userId(),
                activeMembers.size(),
                TraceContext.currentTraceId()
        );
    }

    @Transactional
    public void removeOrgMember(RemoveOrgMemberCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireActiveOrgUnit(command.tenantId(), command.orgId());
        requireActiveInternalUser(command.tenantId(), command.userId());
        List<IamOrgMember> activeMembers = organizationRepository.findActiveMembersByUserId(
                command.tenantId(),
                command.userId()
        );
        IamOrgMember targetMember = activeMembers.stream()
                .filter(member -> member.orgId().equals(command.orgId()))
                .findFirst()
                .orElseThrow(() -> IamOrganizationOperationException.orgMemberNotFound(command.userId(), command.orgId()));
        if (activeMembers.size() <= 1) {
            throw IamOrganizationOperationException.lastOrgMemberRemovalForbidden(command.userId());
        }

        Instant now = clock.instant();
        organizationRepository.saveOrgMember(targetMember.withStatus(IamOrgMemberStatus.INACTIVE, now));
        List<IamOrgMember> remainingMembers = activeMembers.stream()
                .filter(member -> !member.memberId().equals(targetMember.memberId()))
                .toList();
        boolean hasRemainingPrimary = remainingMembers.stream().anyMatch(IamOrgMember::primaryMember);
        if (targetMember.primaryMember() && !hasRemainingPrimary) {
            organizationRepository.saveOrgMember(remainingMembers.getFirst().withPrimaryMember(true, now));
        }
        log.info(
                "iamOrgMemberRemoved tenantId={} orgId={} userId={} memberId={} remainingMemberCount={} traceId={}",
                command.tenantId(),
                command.orgId(),
                command.userId(),
                targetMember.memberId(),
                remainingMembers.size(),
                TraceContext.currentTraceId()
        );
    }

    public List<IamOrgUnit> listOrgUnits(Long tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        return organizationRepository.findOrgUnits(tenantId);
    }

    public List<IamOrgMember> listOrgMembers(Long tenantId, Long orgId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
        return organizationRepository.findActiveMembersByOrgId(tenantId, orgId);
    }

    public List<IamOrganizationUnitView> listOrgUnitViews(Long tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        return organizationRepository.findOrgUnits(tenantId).stream()
                .map(this::toOrganizationUnitView)
                .toList();
    }

    public IamEmployeeOrganizationPage listEmployees(IamEmployeeOrganizationQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        IamEmployeeOrganizationQuery scopedQuery = query;
        if (query.orgId() != null) {
            IamOrgUnit orgUnit = requireOrgUnit(query.tenantId(), query.orgId());
            if (ROOT_ORG_CODE.equals(orgUnit.orgCode())) {
                scopedQuery = new IamEmployeeOrganizationQuery(
                        query.tenantId(),
                        null,
                        query.roleId(),
                        query.pageNo(),
                        query.pageSize()
                );
            }
        }
        return organizationRepository.findEmployeeOrganizationPage(scopedQuery);
    }

    public List<IamPosition> listPositions(Long tenantId, Long orgId) {
        requireOrgUnit(tenantId, orgId);
        return organizationRepository.findPositionsByOrgId(tenantId, orgId);
    }

    @Transactional
    public IamOrgUnit updateOrgUnit(UpdateOrgUnitCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        IamOrgUnit orgUnit = requireOrgUnit(command.tenantId(), command.orgId());
        validateLeader(command.tenantId(), command.leaderUserId());
        IamOrgUnit updatedOrgUnit = orgUnit.withProfile(
                command.orgName(),
                command.orgType(),
                command.leaderUserId(),
                clock.instant()
        );
        organizationRepository.saveOrgUnit(updatedOrgUnit);
        log.info(
                "iamOrgUnitUpdated tenantId={} orgId={} orgType={} leaderUserId={} status={} traceId={}",
                updatedOrgUnit.tenantId(),
                updatedOrgUnit.orgId(),
                updatedOrgUnit.orgType(),
                updatedOrgUnit.leaderUserId(),
                updatedOrgUnit.status(),
                TraceContext.currentTraceId()
        );
        return updatedOrgUnit;
    }

    @Transactional
    public void switchOrgMember(SwitchOrgMemberCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.sourceOrgId() != null) {
            requireActiveOrgUnit(command.tenantId(), command.sourceOrgId());
        }
        requireActiveOrgUnit(command.tenantId(), command.targetOrgId());
        requireActiveInternalUser(command.tenantId(), command.userId());
        validateTargetPosition(command.tenantId(), command.targetOrgId(), command.targetPositionId());

        List<IamOrgMember> activeMembers = organizationRepository.findActiveMembersByUserId(
                command.tenantId(),
                command.userId()
        );
        if (command.sourceOrgId() == null) {
            if (!activeMembers.isEmpty()) {
                throw IamOrganizationOperationException.orgMemberNotFound(command.userId(), null);
            }
            Instant now = clock.instant();
            organizationRepository.saveOrgMember(new IamOrgMember(command.tenantId(), nextId(), command.targetOrgId(),
                    command.userId(), command.targetPositionId(), true, false, IamOrgMemberStatus.ACTIVE,
                    now, null, now, now));
            log.info(
                    "iamOrgMemberSwitched tenantId={} userId={} sourceOrgId={} targetOrgId={} targetPositionId={} mode={} traceId={}",
                    command.tenantId(),
                    command.userId(),
                    command.sourceOrgId(),
                    command.targetOrgId(),
                    command.targetPositionId(),
                    "INITIAL_ASSIGN",
                    TraceContext.currentTraceId()
            );
            return;
        }
        List<IamOrgMember> sourceMembers = activeMembers.stream()
                .filter(member -> member.orgId().equals(command.sourceOrgId()))
                .toList();
        if (sourceMembers.isEmpty()) {
            throw IamOrganizationOperationException.orgMemberNotFound(command.userId(), command.sourceOrgId());
        }
        List<IamOrgMember> targetMembers = activeMembers.stream()
                .filter(member -> member.orgId().equals(command.targetOrgId()))
                .toList();
        boolean sourceWasPrimary = sourceMembers.stream().anyMatch(IamOrgMember::primaryMember);
        Instant now = clock.instant();
        sourceMembers.forEach(member -> organizationRepository.saveOrgMember(member.withStatus(IamOrgMemberStatus.INACTIVE, now)));

        if (!targetMembers.isEmpty()) {
            IamOrgMember targetMember = targetMembers.stream()
                    .filter(IamOrgMember::primaryMember)
                    .findFirst()
                    .orElse(targetMembers.getFirst());
            if (sourceWasPrimary && !targetMember.primaryMember()) {
                organizationRepository.saveOrgMember(targetMember.withPrimaryMember(true, now));
            }
            log.info(
                    "iamOrgMemberSwitched tenantId={} userId={} sourceOrgId={} targetOrgId={} targetPositionId={} mode={} traceId={}",
                    command.tenantId(),
                    command.userId(),
                    command.sourceOrgId(),
                    command.targetOrgId(),
                    command.targetPositionId(),
                    "EXISTING_TARGET",
                    TraceContext.currentTraceId()
            );
            return;
        }

        organizationRepository.saveOrgMember(new IamOrgMember(
                command.tenantId(),
                nextId(),
                command.targetOrgId(),
                command.userId(),
                command.targetPositionId(),
                sourceWasPrimary,
                false,
                IamOrgMemberStatus.ACTIVE,
                now,
                null,
                now,
                now
        ));
        log.info(
                "iamOrgMemberSwitched tenantId={} userId={} sourceOrgId={} targetOrgId={} targetPositionId={} mode={} traceId={}",
                command.tenantId(),
                command.userId(),
                command.sourceOrgId(),
                command.targetOrgId(),
                command.targetPositionId(),
                "NEW_TARGET",
                TraceContext.currentTraceId()
        );
    }

    @Transactional
    public void deleteOrgUnit(DeleteOrgUnitCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        IamOrgUnit source = requireOrgUnit(command.tenantId(), command.orgId());
        if (source.parentId() == null) {
            throw IamOrganizationOperationException.rootDeletionForbidden(command.orgId());
        }
        IamOrgUnit target = requireActiveOrgUnit(command.tenantId(), command.targetOrgId());
        if (isSelfOrDescendant(source, target)) {
            throw IamOrganizationOperationException.invalidTarget(command.targetOrgId());
        }

        Instant now = clock.instant();
        List<IamOrgUnit> descendants = organizationRepository.findOrgUnits(command.tenantId()).stream()
                .filter(orgUnit -> isDescendant(source, orgUnit))
                .sorted(Comparator.comparingInt(IamOrgUnit::level))
                .toList();
        for (IamOrgUnit descendant : descendants) {
            Long parentId = descendant.parentId().equals(source.orgId()) ? target.orgId() : descendant.parentId();
            String pathSuffix = descendant.path().substring(source.path().length());
            int levelOffset = descendant.level() - source.level();
            organizationRepository.saveOrgUnit(descendant.withParent(
                    parentId,
                    target.path() + pathSuffix,
                    target.level() + levelOffset,
                    now
            ));
        }
        organizationRepository.findAllPositionsByOrgId(command.tenantId(), source.orgId())
                .forEach(position -> organizationRepository.savePosition(position.withOrgId(target.orgId(), now)));

        List<IamOrgMember> sourceMembers = organizationRepository.findActiveMembersByOrgId(
                command.tenantId(),
                source.orgId()
        );
        organizationRepository.deleteOrgMembersByOrgId(command.tenantId(), source.orgId());
        sourceMembers.stream()
                .collect(java.util.stream.Collectors.groupingBy(IamOrgMember::userId))
                .forEach((userId, members) -> moveDeletedOrgMember(command.tenantId(), target.orgId(), userId, members, now));
        organizationRepository.deleteOrgUnit(command.tenantId(), source.orgId());
        log.info(
                "iamOrgUnitDeleted tenantId={} orgId={} targetOrgId={} descendantCount={} movedMemberCount={} traceId={}",
                command.tenantId(),
                source.orgId(),
                target.orgId(),
                descendants.size(),
                sourceMembers.size(),
                TraceContext.currentTraceId()
        );
    }

    private IamOrganizationUnitView toOrganizationUnitView(IamOrgUnit orgUnit) {
        IamOrganizationLeaderView leader = null;
        if (orgUnit.leaderUserId() != null) {
            leader = userRepository.findById(orgUnit.leaderUserId())
                    .map(user -> new IamOrganizationLeaderView(
                            user.userId(),
                            user.displayName(),
                            user.username()
                    ))
                    .orElse(null);
        }
        return new IamOrganizationUnitView(
                orgUnit.tenantId(),
                orgUnit.orgId(),
                orgUnit.parentId(),
                orgUnit.orgCode(),
                orgUnit.orgName(),
                orgUnit.orgType(),
                orgUnit.path(),
                orgUnit.level(),
                orgUnit.sortNo(),
                leader,
                orgUnit.status(),
                orgUnit.createdAt(),
                orgUnit.updatedAt()
        );
    }

    private void moveDeletedOrgMember(
            Long tenantId,
            Long targetOrgId,
            Long userId,
            List<IamOrgMember> sourceMembers,
            Instant now
    ) {
        List<IamOrgMember> targetMembers = organizationRepository.findActiveMembersByUserId(tenantId, userId).stream()
                .filter(member -> member.orgId().equals(targetOrgId))
                .toList();
        boolean sourceWasPrimary = sourceMembers.stream().anyMatch(IamOrgMember::primaryMember);
        if (!targetMembers.isEmpty()) {
            IamOrgMember targetMember = targetMembers.stream()
                    .filter(IamOrgMember::primaryMember)
                    .findFirst()
                    .orElse(targetMembers.getFirst());
            if (sourceWasPrimary && !targetMember.primaryMember()) {
                organizationRepository.saveOrgMember(targetMember.withPrimaryMember(true, now));
            }
            return;
        }
        IamOrgMember sourceMember = sourceMembers.stream()
                .filter(IamOrgMember::primaryMember)
                .findFirst()
                .orElse(sourceMembers.getFirst());
        organizationRepository.saveOrgMember(new IamOrgMember(
                tenantId,
                nextId(),
                targetOrgId,
                userId,
                sourceMember.positionId(),
                sourceWasPrimary,
                false,
                IamOrgMemberStatus.ACTIVE,
                now,
                null,
                now,
                now
        ));
    }

    private IamOrgUnit requireOrgUnit(Long tenantId, Long orgId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
        return organizationRepository.findOrgUnitById(tenantId, orgId)
                .orElseThrow(() -> IamOrganizationOperationException.orgNotFound(orgId));
    }

    private IamOrgUnit requireActiveOrgUnit(Long tenantId, Long orgId) {
        IamOrgUnit orgUnit = requireOrgUnit(tenantId, orgId);
        if (orgUnit.status() != IamOrgStatus.ACTIVE) {
            throw IamOrganizationOperationException.invalidTarget(orgId);
        }
        return orgUnit;
    }

    private IamUser requireActiveInternalUser(Long tenantId, Long userId) {
        membershipRepository.findActive(userId, tenantId).orElseThrow(IamTenantAccessDeniedException::new);
        IamUser user = userRepository.findById(userId)
                .filter(candidate -> candidate.status() == IamUserStatus.ACTIVE)
                .orElseThrow(() -> IamOrganizationOperationException.orgMemberNotFound(userId, null));
        if (user.userType() != IamUserType.INTERNAL) {
            throw IamOrganizationOperationException.unsupportedUserType(userId);
        }
        return user;
    }

    private void validateTargetPosition(Long tenantId, Long targetOrgId, Long positionId) {
        if (positionId == null) {
            return;
        }
        IamPosition position = organizationRepository.findPositionById(tenantId, positionId)
                .orElseThrow(() -> IamOrganizationOperationException.invalidPosition(positionId));
        if (position.status() != IamOrgStatus.ACTIVE || !position.orgId().equals(targetOrgId)) {
            throw IamOrganizationOperationException.invalidPosition(positionId);
        }
    }

    private static boolean isDescendant(IamOrgUnit source, IamOrgUnit candidate) {
        return candidate.path().startsWith(source.path() + "/");
    }

    private static boolean isSelfOrDescendant(IamOrgUnit source, IamOrgUnit candidate) {
        return candidate.path().equals(source.path()) || isDescendant(source, candidate);
    }

    private ParentPath parentPath(Long tenantId, Long parentId, Long orgId) {
        if (parentId == null) {
            return new ParentPath("/" + orgId, 0);
        }
        IamOrgUnit parent = organizationRepository.findOrgUnitById(tenantId, parentId)
                .orElseThrow(() -> new IllegalArgumentException("parent org unit not found: " + parentId));
        return new ParentPath(parent.path() + "/" + orgId, parent.level() + 1);
    }

    private Long nextId() {
        Long id = idSupplier.get();
        return Objects.requireNonNull(id, "generated id must not be null");
    }

    private record ParentPath(String path, int level) {
    }
}
