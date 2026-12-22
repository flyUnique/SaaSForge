package io.saasforge.iam.adapter.persistence.mybatis.organization;

import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgMemberStatus;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgType;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;

import java.util.Objects;

public class IamOrganizationEntityConverter {

    public IamOrgUnitEntity toEntity(IamOrgUnit orgUnit) {
        Objects.requireNonNull(orgUnit, "orgUnit must not be null");
        IamOrgUnitEntity entity = new IamOrgUnitEntity();
        entity.setId(orgUnit.orgId());
        entity.setTenantId(orgUnit.tenantId());
        entity.setParentId(orgUnit.parentId());
        entity.setOrgCode(orgUnit.orgCode());
        entity.setOrgName(orgUnit.orgName());
        entity.setOrgType(orgUnit.orgType().name());
        entity.setPath(orgUnit.path());
        entity.setLevel(orgUnit.level());
        entity.setSortNo(orgUnit.sortNo());
        entity.setLeaderUserId(orgUnit.leaderUserId());
        entity.setStatus(orgUnit.status().name());
        entity.setCreatedAt(orgUnit.createdAt());
        entity.setUpdatedAt(orgUnit.updatedAt());
        return entity;
    }

    public IamOrgUnit toDomain(IamOrgUnitEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamOrgUnit(
                entity.getTenantId(),
                entity.getId(),
                entity.getParentId(),
                entity.getOrgCode(),
                entity.getOrgName(),
                IamOrgType.valueOf(entity.getOrgType()),
                entity.getPath(),
                entity.getLevel(),
                entity.getSortNo(),
                entity.getLeaderUserId(),
                IamOrgStatus.valueOf(entity.getStatus()),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    public IamPositionEntity toEntity(IamPosition position) {
        Objects.requireNonNull(position, "position must not be null");
        IamPositionEntity entity = new IamPositionEntity();
        entity.setId(position.positionId());
        entity.setTenantId(position.tenantId());
        entity.setPositionCode(position.positionCode());
        entity.setPositionName(position.positionName());
        entity.setOrgId(position.orgId());
        entity.setStatus(position.status().name());
        entity.setDescription(position.description());
        entity.setCreatedAt(position.createdAt());
        entity.setUpdatedAt(position.updatedAt());
        return entity;
    }

    public IamPosition toDomain(IamPositionEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamPosition(
                entity.getTenantId(),
                entity.getId(),
                entity.getPositionCode(),
                entity.getPositionName(),
                entity.getOrgId(),
                IamOrgStatus.valueOf(entity.getStatus()),
                entity.getDescription(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    public IamOrgMemberEntity toEntity(IamOrgMember member) {
        Objects.requireNonNull(member, "member must not be null");
        IamOrgMemberEntity entity = new IamOrgMemberEntity();
        entity.setId(member.memberId());
        entity.setTenantId(member.tenantId());
        entity.setOrgId(member.orgId());
        entity.setUserId(member.userId());
        entity.setPositionId(member.positionId());
        entity.setPrimaryMember(member.primaryMember());
        entity.setLeader(member.leader());
        entity.setStatus(member.status().name());
        entity.setEffectiveFrom(member.effectiveFrom());
        entity.setEffectiveTo(member.effectiveTo());
        entity.setCreatedAt(member.createdAt());
        entity.setUpdatedAt(member.updatedAt());
        return entity;
    }

    public IamOrgMember toDomain(IamOrgMemberEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamOrgMember(
                entity.getTenantId(),
                entity.getId(),
                entity.getOrgId(),
                entity.getUserId(),
                entity.getPositionId(),
                entity.isPrimaryMember(),
                entity.isLeader(),
                IamOrgMemberStatus.valueOf(entity.getStatus()),
                entity.getEffectiveFrom(),
                entity.getEffectiveTo(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
