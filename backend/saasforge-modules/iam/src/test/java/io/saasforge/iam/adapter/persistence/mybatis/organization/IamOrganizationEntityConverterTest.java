package io.saasforge.iam.adapter.persistence.mybatis.organization;

import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgMemberStatus;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgType;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class IamOrganizationEntityConverterTest {

    private final IamOrganizationEntityConverter converter = new IamOrganizationEntityConverter();

    @Test
    void convertsOrgUnitPositionAndMember() {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        IamOrgUnit orgUnit = new IamOrgUnit(
                1L,
                2002L,
                2001L,
                "FINANCE",
                "Finance",
                IamOrgType.DEPARTMENT,
                "/2001/2002/",
                2,
                10,
                1002L,
                IamOrgStatus.ACTIVE,
                now,
                now
        );
        IamPosition position = new IamPosition(
                1L,
                3001L,
                "FINANCE_MANAGER",
                "Finance Manager",
                2002L,
                IamOrgStatus.ACTIVE,
                "finance leader",
                now,
                now
        );
        IamOrgMember member = new IamOrgMember(
                1L,
                4001L,
                2002L,
                1001L,
                3001L,
                true,
                true,
                IamOrgMemberStatus.ACTIVE,
                now,
                null,
                now,
                now
        );

        assertThat(converter.toEntity(orgUnit).getTenantId()).isEqualTo(1L);
        assertThat(converter.toEntity(position).getTenantId()).isEqualTo(1L);
        assertThat(converter.toEntity(member).getTenantId()).isEqualTo(1L);
        assertThat(converter.toDomain(converter.toEntity(orgUnit))).isEqualTo(orgUnit);
        assertThat(converter.toDomain(converter.toEntity(position))).isEqualTo(position);
        assertThat(converter.toDomain(converter.toEntity(member))).isEqualTo(member);
    }
}
