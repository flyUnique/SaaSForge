package io.saasforge.iam.adapter.persistence.mybatis.organization;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.iam.application.IamEmployeeOrganizationMembershipView;
import io.saasforge.iam.application.IamEmployeeOrganizationPage;
import io.saasforge.iam.application.IamEmployeeOrganizationQuery;
import io.saasforge.iam.application.IamEmployeeOrganizationView;
import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.port.IamOrganizationRepository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class MybatisPlusIamOrganizationRepository implements IamOrganizationRepository {

    private final IamOrgUnitMapper orgUnitMapper;
    private final IamPositionMapper positionMapper;
    private final IamOrgMemberMapper orgMemberMapper;
    private final IamOrganizationQueryMapper queryMapper;
    private final IamOrganizationEntityConverter converter;

    public MybatisPlusIamOrganizationRepository(
            IamOrgUnitMapper orgUnitMapper,
            IamPositionMapper positionMapper,
            IamOrgMemberMapper orgMemberMapper,
            IamOrganizationQueryMapper queryMapper
    ) {
        this.orgUnitMapper = Objects.requireNonNull(orgUnitMapper, "orgUnitMapper must not be null");
        this.positionMapper = Objects.requireNonNull(positionMapper, "positionMapper must not be null");
        this.orgMemberMapper = Objects.requireNonNull(orgMemberMapper, "orgMemberMapper must not be null");
        this.queryMapper = Objects.requireNonNull(queryMapper, "queryMapper must not be null");
        this.converter = new IamOrganizationEntityConverter();
    }

    @Override
    public void saveOrgUnit(IamOrgUnit orgUnit) {
        MybatisPlusRepositorySupport.upsertById(orgUnitMapper, converter.toEntity(orgUnit));
    }

    @Override
    public void savePosition(IamPosition position) {
        MybatisPlusRepositorySupport.upsertById(positionMapper, converter.toEntity(position));
    }

    @Override
    public void saveOrgMember(IamOrgMember member) {
        MybatisPlusRepositorySupport.upsertById(orgMemberMapper, converter.toEntity(member));
    }

    @Override
    public Optional<IamOrgUnit> findOrgUnitById(Long tenantId, Long orgId) {
        if (tenantId == null || orgId == null) {
            return Optional.empty();
        }
        return orgUnitMapper.selectList(Wrappers.lambdaQuery(IamOrgUnitEntity.class)
                        .eq(IamOrgUnitEntity::getTenantId, tenantId)
                        .eq(IamOrgUnitEntity::getId, orgId))
                .stream()
                .findFirst()
                .map(converter::toDomain);
    }

    @Override
    public Optional<IamPosition> findPositionById(Long tenantId, Long positionId) {
        if (tenantId == null || positionId == null) {
            return Optional.empty();
        }
        return positionMapper.selectList(Wrappers.lambdaQuery(IamPositionEntity.class)
                        .eq(IamPositionEntity::getTenantId, tenantId)
                        .eq(IamPositionEntity::getId, positionId))
                .stream()
                .findFirst()
                .map(converter::toDomain);
    }

    @Override
    public List<IamOrgMember> findActiveMembersByUserId(Long tenantId, Long userId) {
        if (tenantId == null || userId == null) {
            return List.of();
        }
        return orgMemberMapper.selectList(Wrappers.lambdaQuery(IamOrgMemberEntity.class)
                        .eq(IamOrgMemberEntity::getTenantId, tenantId)
                        .eq(IamOrgMemberEntity::getUserId, userId)
                        .eq(IamOrgMemberEntity::getStatus, "ACTIVE"))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public List<IamOrgUnit> findOrgUnits(Long tenantId) {
        if (tenantId == null) {
            return List.of();
        }
        return orgUnitMapper.selectList(Wrappers.lambdaQuery(IamOrgUnitEntity.class)
                        .eq(IamOrgUnitEntity::getTenantId, tenantId)
                        .orderByAsc(IamOrgUnitEntity::getLevel)
                        .orderByAsc(IamOrgUnitEntity::getParentId)
                        .orderByAsc(IamOrgUnitEntity::getCreatedAt)
                        .orderByAsc(IamOrgUnitEntity::getId))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public List<IamOrgMember> findActiveMembersByOrgId(Long tenantId, Long orgId) {
        if (tenantId == null || orgId == null) {
            return List.of();
        }
        return orgMemberMapper.selectList(Wrappers.lambdaQuery(IamOrgMemberEntity.class)
                        .eq(IamOrgMemberEntity::getTenantId, tenantId)
                        .eq(IamOrgMemberEntity::getOrgId, orgId)
                        .eq(IamOrgMemberEntity::getStatus, "ACTIVE")
                        .orderByDesc(IamOrgMemberEntity::isPrimaryMember)
                        .orderByDesc(IamOrgMemberEntity::isLeader)
                        .orderByAsc(IamOrgMemberEntity::getCreatedAt))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public IamEmployeeOrganizationPage findEmployeeOrganizationPage(IamEmployeeOrganizationQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        List<IamEmployeeOrganizationRow> rows = queryMapper.selectEmployeeRows(
                query.tenantId(),
                query.orgId(),
                query.roleId(),
                query.pageSize(),
                query.offset()
        );
        long total = queryMapper.countDistinctEmployees(query.tenantId(), query.orgId(), query.roleId());
        Map<Long, EmployeeOrganizationBuilder> builders = new LinkedHashMap<>();
        for (IamEmployeeOrganizationRow row : rows) {
            builders.computeIfAbsent(row.getUserId(), ignored -> new EmployeeOrganizationBuilder(row)).addMembership(row);
        }
        return new IamEmployeeOrganizationPage(
                builders.values().stream().map(EmployeeOrganizationBuilder::build).toList(),
                total
        );
    }

    @Override
    public Optional<IamEmployeeOrganizationView> findEmployeeOrganization(Long tenantId, Long userId) {
        if (tenantId == null || userId == null) {
            return Optional.empty();
        }
        List<IamEmployeeOrganizationRow> rows = queryMapper.selectEmployeeRowsByUserId(tenantId, userId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        EmployeeOrganizationBuilder builder = new EmployeeOrganizationBuilder(rows.getFirst());
        rows.forEach(builder::addMembership);
        return Optional.of(builder.build());
    }

    @Override
    public List<IamPosition> findPositionsByOrgId(Long tenantId, Long orgId) {
        if (tenantId == null || orgId == null) {
            return List.of();
        }
        return positionMapper.selectList(Wrappers.lambdaQuery(IamPositionEntity.class)
                        .eq(IamPositionEntity::getTenantId, tenantId)
                        .eq(IamPositionEntity::getOrgId, orgId)
                        .eq(IamPositionEntity::getStatus, "ACTIVE")
                        .orderByAsc(IamPositionEntity::getPositionCode))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public List<IamPosition> findAllPositionsByOrgId(Long tenantId, Long orgId) {
        if (tenantId == null || orgId == null) {
            return List.of();
        }
        return positionMapper.selectList(Wrappers.lambdaQuery(IamPositionEntity.class)
                        .eq(IamPositionEntity::getTenantId, tenantId)
                        .eq(IamPositionEntity::getOrgId, orgId)
                        .orderByAsc(IamPositionEntity::getPositionCode))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public void deleteOrgMembersByOrgId(Long tenantId, Long orgId) {
        if (tenantId == null || orgId == null) {
            return;
        }
        orgMemberMapper.delete(Wrappers.lambdaQuery(IamOrgMemberEntity.class)
                .eq(IamOrgMemberEntity::getTenantId, tenantId)
                .eq(IamOrgMemberEntity::getOrgId, orgId));
    }

    @Override
    public void deleteOrgMembersByUserId(Long tenantId, Long userId) {
        if (tenantId == null || userId == null) {
            return;
        }
        orgMemberMapper.delete(Wrappers.lambdaQuery(IamOrgMemberEntity.class)
                .eq(IamOrgMemberEntity::getTenantId, tenantId)
                .eq(IamOrgMemberEntity::getUserId, userId));
    }

    @Override
    public void deleteOrgUnit(Long tenantId, Long orgId) {
        if (tenantId == null || orgId == null) {
            return;
        }
        orgUnitMapper.delete(Wrappers.lambdaQuery(IamOrgUnitEntity.class)
                .eq(IamOrgUnitEntity::getTenantId, tenantId)
                .eq(IamOrgUnitEntity::getId, orgId));
    }

    private static final class EmployeeOrganizationBuilder {

        private final Long userId;
        private final String username;
        private final String mobile;
        private final String email;
        private final String displayName;
        private final IamUserStatus status;
        private final List<IamEmployeeOrganizationMembershipView> memberships = new ArrayList<>();
        private IamEmployeeOrganizationMembershipView primaryOrganization;

        private EmployeeOrganizationBuilder(IamEmployeeOrganizationRow row) {
            this.userId = Objects.requireNonNull(row.getUserId(), "row userId must not be null");
            this.username = row.getUsername();
            this.mobile = row.getMobile();
            this.email = row.getEmail();
            this.displayName = row.getDisplayName();
            this.status = IamUserStatus.valueOf(row.getUserStatus());
        }

        private void addMembership(IamEmployeeOrganizationRow row) {
            if (row.getOrgId() == null) {
                return;
            }
            IamEmployeeOrganizationMembershipView membership = new IamEmployeeOrganizationMembershipView(
                    row.getOrgId(),
                    row.getOrgName(),
                    row.getPositionId(),
                    row.getPositionName(),
                    row.isPrimaryMember(),
                    row.isLeader()
            );
            memberships.add(membership);
            if (membership.primaryMember()) {
                primaryOrganization = membership;
            }
        }

        private IamEmployeeOrganizationView build() {
            return new IamEmployeeOrganizationView(
                    userId,
                    username,
                    mobile,
                    email,
                    displayName,
                    status,
                    memberships,
                    primaryOrganization
            );
        }
    }
}
