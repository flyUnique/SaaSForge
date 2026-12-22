package io.saasforge.iam.adapter.persistence.mybatis.organization;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.iam.application.IamEmployeeOrganizationMembershipView;
import io.saasforge.iam.application.IamEmployeeOrganizationPage;
import io.saasforge.iam.application.IamEmployeeOrganizationQuery;
import io.saasforge.iam.application.IamEmployeeOrganizationView;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisPlusIamOrganizationRepositoryTest {

    @BeforeAll
    static void initializeMybatisPlusTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new Configuration(), "test");
        TableInfoHelper.initTableInfo(assistant, IamOrgMemberEntity.class);
    }

    @Test
    void groupsAllActiveMembershipsForEachScopedEmployee() {
        IamOrgUnitMapper orgUnitMapper = mock(IamOrgUnitMapper.class);
        IamPositionMapper positionMapper = mock(IamPositionMapper.class);
        IamOrgMemberMapper orgMemberMapper = mock(IamOrgMemberMapper.class);
        IamOrganizationQueryMapper queryMapper = mock(IamOrganizationQueryMapper.class);
        MybatisPlusIamOrganizationRepository repository = new MybatisPlusIamOrganizationRepository(
                orgUnitMapper,
                positionMapper,
                orgMemberMapper,
                queryMapper
        );
        when(queryMapper.selectEmployeeRows(1L, 2002L, null, 20, 0L)).thenReturn(List.of(
                row(1001L, "ops", "跨组织员工", "ACTIVE", 2002L, "运营部", 3001L, "运营专员", true),
                row(1001L, "ops", "跨组织员工", "ACTIVE", 2003L, "合规部", 3002L, "合规专员", false)
        ));
        when(queryMapper.countDistinctEmployees(1L, 2002L, null)).thenReturn(1L);

        IamEmployeeOrganizationPage page = repository.findEmployeeOrganizationPage(
                new IamEmployeeOrganizationQuery(1L, 2002L, null, 1, 20)
        );

        assertThat(page.total()).isEqualTo(1L);
        assertThat(page.items()).singleElement().satisfies(employee -> {
            assertThat(employee.userId()).isEqualTo(1001L);
            assertThat(employee.mobile()).isEqualTo("13900000000");
            assertThat(employee.email()).isEqualTo("ops@example.com");
            assertThat(employee.primaryOrganization().orgName()).isEqualTo("运营部");
            assertThat(employee.organizationMemberships())
                    .extracting(IamEmployeeOrganizationMembershipView::orgName)
                    .containsExactly("运营部", "合规部");
        });
        verify(queryMapper).selectEmployeeRows(1L, 2002L, null, 20, 0L);
        verify(queryMapper).countDistinctEmployees(1L, 2002L, null);
    }

    @Test
    void forwardsNullScopeForAllEmployees() {
        IamOrganizationQueryMapper queryMapper = mock(IamOrganizationQueryMapper.class);
        MybatisPlusIamOrganizationRepository repository = new MybatisPlusIamOrganizationRepository(
                mock(IamOrgUnitMapper.class),
                mock(IamPositionMapper.class),
                mock(IamOrgMemberMapper.class),
                queryMapper
        );
        when(queryMapper.selectEmployeeRows(1L, null, null, 20, 0L)).thenReturn(List.of());
        when(queryMapper.countDistinctEmployees(1L, null, null)).thenReturn(0L);

        IamEmployeeOrganizationPage page = repository.findEmployeeOrganizationPage(
                new IamEmployeeOrganizationQuery(1L, null, null, 1, 20)
        );

        assertThat(page.items()).isEmpty();
        assertThat(page.total()).isZero();
        verify(queryMapper).selectEmployeeRows(1L, null, null, 20, 0L);
        verify(queryMapper).countDistinctEmployees(1L, null, null);
    }

    @Test
    void deleteOrgMembersByUserIdDeletesTenantUserMemberships() {
        IamOrgMemberMapper orgMemberMapper = mock(IamOrgMemberMapper.class);
        MybatisPlusIamOrganizationRepository repository = new MybatisPlusIamOrganizationRepository(
                mock(IamOrgUnitMapper.class),
                mock(IamPositionMapper.class),
                orgMemberMapper,
                mock(IamOrganizationQueryMapper.class)
        );

        repository.deleteOrgMembersByUserId(1L, 2002L);

        @SuppressWarnings({"rawtypes", "unchecked"})
        ArgumentCaptor<Wrapper<IamOrgMemberEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(orgMemberMapper).delete(captor.capture());
        LambdaQueryWrapper<IamOrgMemberEntity> query = (LambdaQueryWrapper<IamOrgMemberEntity>) captor.getValue();
        assertThat(query.getSqlSegment()).isEqualTo(
                "(tenant_id = #{ew.paramNameValuePairs.MPGENVAL1} AND user_id = #{ew.paramNameValuePairs.MPGENVAL2})"
        );
        assertThat(query.getParamNameValuePairs()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "MPGENVAL1", 1L,
                "MPGENVAL2", 2002L
        ));
    }

    @Test
    void includesTenantUserWithoutOrganizationMembershipInAllEmployees() {
        IamOrganizationQueryMapper queryMapper = mock(IamOrganizationQueryMapper.class);
        MybatisPlusIamOrganizationRepository repository = new MybatisPlusIamOrganizationRepository(
                mock(IamOrgUnitMapper.class), mock(IamPositionMapper.class), mock(IamOrgMemberMapper.class), queryMapper
        );
        when(queryMapper.selectEmployeeRows(1L, null, null, 20, 0L)).thenReturn(List.of(
                row(1002L, "admin", "未分配组织用户", "ACTIVE", null, null, null, null, false)
        ));
        when(queryMapper.countDistinctEmployees(1L, null, null)).thenReturn(1L);

        IamEmployeeOrganizationPage page = repository.findEmployeeOrganizationPage(
                new IamEmployeeOrganizationQuery(1L, null, null, 1, 20)
        );

        assertThat(page.items()).singleElement().satisfies(employee -> {
            assertThat(employee.userId()).isEqualTo(1002L);
            assertThat(employee.organizationMemberships()).isEmpty();
            assertThat(employee.primaryOrganization()).isNull();
        });
    }

    @Test
    void forwardsRoleScopeForRoleEmployees() {
        IamOrganizationQueryMapper queryMapper = mock(IamOrganizationQueryMapper.class);
        MybatisPlusIamOrganizationRepository repository = new MybatisPlusIamOrganizationRepository(
                mock(IamOrgUnitMapper.class),
                mock(IamPositionMapper.class),
                mock(IamOrgMemberMapper.class),
                queryMapper
        );
        when(queryMapper.selectEmployeeRows(1L, null, 5001L, 20, 0L)).thenReturn(List.of());
        when(queryMapper.countDistinctEmployees(1L, null, 5001L)).thenReturn(0L);

        IamEmployeeOrganizationPage page = repository.findEmployeeOrganizationPage(
                new IamEmployeeOrganizationQuery(1L, null, 5001L, 1, 20)
        );

        assertThat(page.items()).isEmpty();
        assertThat(page.total()).isZero();
        verify(queryMapper).selectEmployeeRows(1L, null, 5001L, 20, 0L);
        verify(queryMapper).countDistinctEmployees(1L, null, 5001L);
    }

    @Test
    void findsOneEmployeeWithAllActiveOrganizationsAndPrimaryMembership() {
        IamOrganizationQueryMapper queryMapper = mock(IamOrganizationQueryMapper.class);
        MybatisPlusIamOrganizationRepository repository = new MybatisPlusIamOrganizationRepository(
                mock(IamOrgUnitMapper.class),
                mock(IamPositionMapper.class),
                mock(IamOrgMemberMapper.class),
                queryMapper
        );
        when(queryMapper.selectEmployeeRowsByUserId(1L, 1001L)).thenReturn(List.of(
                row(1001L, "ops", "跨组织员工", "ACTIVE", 2002L, "运营部", 3001L, "运营专员", true),
                row(1001L, "ops", "跨组织员工", "ACTIVE", 2003L, "合规部", 3002L, "合规专员", false)
        ));

        IamEmployeeOrganizationView employee = repository.findEmployeeOrganization(1L, 1001L).orElseThrow();

        assertThat(employee.primaryOrganization().orgName()).isEqualTo("运营部");
        assertThat(employee.organizationMemberships())
                .extracting(IamEmployeeOrganizationMembershipView::orgName)
                .containsExactly("运营部", "合规部");
        verify(queryMapper).selectEmployeeRowsByUserId(1L, 1001L);
    }

    @Test
    void returnsEmptyWhenNoActiveEmployeeMembershipExists() {
        IamOrganizationQueryMapper queryMapper = mock(IamOrganizationQueryMapper.class);
        MybatisPlusIamOrganizationRepository repository = new MybatisPlusIamOrganizationRepository(
                mock(IamOrgUnitMapper.class),
                mock(IamPositionMapper.class),
                mock(IamOrgMemberMapper.class),
                queryMapper
        );
        when(queryMapper.selectEmployeeRowsByUserId(1L, 1001L)).thenReturn(List.of());

        assertThat(repository.findEmployeeOrganization(1L, 1001L)).isEmpty();
        verify(queryMapper).selectEmployeeRowsByUserId(1L, 1001L);
    }

    private static IamEmployeeOrganizationRow row(
            Long userId,
            String username,
            String displayName,
            String userStatus,
            Long orgId,
            String orgName,
            Long positionId,
            String positionName,
            boolean primaryMember
    ) {
        IamEmployeeOrganizationRow row = new IamEmployeeOrganizationRow();
        row.setUserId(userId);
        row.setUsername(username);
        row.setDisplayName(displayName);
        row.setMobile("13900000000");
        row.setEmail("ops@example.com");
        row.setUserStatus(userStatus);
        row.setOrgId(orgId);
        row.setOrgName(orgName);
        row.setPositionId(positionId);
        row.setPositionName(positionName);
        row.setPrimaryMember(primaryMember);
        return row;
    }
}
