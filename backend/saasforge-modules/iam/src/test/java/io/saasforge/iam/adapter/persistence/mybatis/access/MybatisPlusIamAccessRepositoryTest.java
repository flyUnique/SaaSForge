package io.saasforge.iam.adapter.persistence.mybatis.access;

import io.saasforge.iam.core.access.IamScopeChangeSource;
import io.saasforge.security.PrincipalType;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgMemberEntity;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgMemberMapper;
import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionEntity;
import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleEntity;
import io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleMapper;
import io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleMapper.AccessFact;
import io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleMapper.AccessKind;
import io.saasforge.iam.adapter.persistence.mybatis.scope.IamDataScopeEntity;
import io.saasforge.iam.adapter.persistence.mybatis.scope.IamDataScopeMapper;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserEntity;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper;
import io.saasforge.iam.application.IamRoleUserPage;
import io.saasforge.iam.application.IamRoleUserQuery;
import io.saasforge.iam.application.IamRoleUserView;
import io.saasforge.iam.core.access.IamAccessProfile;
import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamRoleDataScopeGrant;
import io.saasforge.iam.core.access.IamUserRoleGrant;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.security.DataScopeType;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MybatisPlusIamAccessRepositoryTest {

    @BeforeAll
    static void initializeMybatisPlusTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new Configuration(), "test");
        TableInfoHelper.initTableInfo(assistant, IamUserRoleEntity.class);
        TableInfoHelper.initTableInfo(assistant, IamRoleDataScopeEntity.class);
        TableInfoHelper.initTableInfo(assistant, IamRolePermissionEntity.class);
        TableInfoHelper.initTableInfo(assistant, IamRoleEntity.class);
        TableInfoHelper.initTableInfo(assistant, IamPermissionEntity.class);
    }

    @Test
    void loadsOrganizationContextFromActiveOrgMembers() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamPermissionMapper permissionMapper = mock(IamPermissionMapper.class);
        IamRolePermissionMapper rolePermissionMapper = mock(IamRolePermissionMapper.class);
        IamDataScopeMapper dataScopeMapper = mock(IamDataScopeMapper.class);
        IamRoleDataScopeMapper roleDataScopeMapper = mock(IamRoleDataScopeMapper.class);
        IamRoleUserQueryMapper roleUserQueryMapper = mock(IamRoleUserQueryMapper.class);
        IamOrgMemberMapper orgMemberMapper = mock(IamOrgMemberMapper.class);
        MybatisPlusIamAccessRepository repository = new MybatisPlusIamAccessRepository(
                userMapper,
                userRoleMapper,
                roleMapper,
                permissionMapper,
                rolePermissionMapper,
                dataScopeMapper,
                roleDataScopeMapper,
                roleUserQueryMapper,
                orgMemberMapper
        );

        when(userMapper.selectById(1001L)).thenReturn(userEntity());
        when(userRoleMapper.selectList(any())).thenReturn(List.of());
        when(orgMemberMapper.selectList(any())).thenReturn(List.of(
                orgMember(4001L, 2001L, 3001L, true, "ACTIVE"),
                orgMember(4002L, 2002L, 3002L, false, "ACTIVE"),
                orgMember(4003L, 2003L, 3003L, false, "INACTIVE")
        ));

        IamAccessProfile profile = repository.findAccessProfile(1L, 1001L, 1L);

        assertThat(profile.user().userId()).isEqualTo(1001L);
        assertThat(profile.primaryOrgId()).isEqualTo(2001L);
        assertThat(profile.orgIds()).containsExactly(2001L, 2002L);
        assertThat(profile.positionIds()).containsExactly(3001L, 3002L);
    }

    @Test
    void accessProfileLoadsDataScopesFromActiveRoles() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamPermissionMapper permissionMapper = mock(IamPermissionMapper.class);
        IamRolePermissionMapper rolePermissionMapper = mock(IamRolePermissionMapper.class);
        IamDataScopeMapper dataScopeMapper = mock(IamDataScopeMapper.class);
        IamRoleDataScopeMapper roleDataScopeMapper = mock(IamRoleDataScopeMapper.class);
        IamRoleUserQueryMapper roleUserQueryMapper = mock(IamRoleUserQueryMapper.class);
        IamOrgMemberMapper orgMemberMapper = mock(IamOrgMemberMapper.class);
        MybatisPlusIamAccessRepository repository = new MybatisPlusIamAccessRepository(
                userMapper,
                userRoleMapper,
                roleMapper,
                permissionMapper,
                rolePermissionMapper,
                dataScopeMapper,
                roleDataScopeMapper,
                roleUserQueryMapper,
                orgMemberMapper
        );

        when(userMapper.selectById(1001L)).thenReturn(userEntity());
        when(roleMapper.selectAccessFacts(1L, 1001L, 1L)).thenReturn(List.of(
                new AccessFact(AccessKind.ROLE, "EXTERNAL", null, null),
                new AccessFact(AccessKind.SCOPE, "order:order", "ALL", null)));
        when(orgMemberMapper.selectList(any())).thenReturn(List.of());

        IamAccessProfile profile = repository.findAccessProfile(1L, 1001L, 1L);

        assertThat(profile.roleCodes()).containsExactly("EXTERNAL");
        assertThat(profile.dataScopes())
                .extracting("resourceCode", "scopeType", "bindingId")
                .containsExactly(org.assertj.core.groups.Tuple.tuple("order:order", DataScopeType.ALL, null));
    }

    @Test
    void accessProfileLoadsPermissionsOnlyFromRequestedApp() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamPermissionMapper permissionMapper = mock(IamPermissionMapper.class);
        IamRolePermissionMapper rolePermissionMapper = mock(IamRolePermissionMapper.class);
        IamDataScopeMapper dataScopeMapper = mock(IamDataScopeMapper.class);
        IamRoleDataScopeMapper roleDataScopeMapper = mock(IamRoleDataScopeMapper.class);
        IamRoleUserQueryMapper roleUserQueryMapper = mock(IamRoleUserQueryMapper.class);
        IamOrgMemberMapper orgMemberMapper = mock(IamOrgMemberMapper.class);
        MybatisPlusIamAccessRepository repository = new MybatisPlusIamAccessRepository(
                userMapper, userRoleMapper, roleMapper, permissionMapper, rolePermissionMapper, dataScopeMapper,
                roleDataScopeMapper, roleUserQueryMapper, orgMemberMapper
        );
        when(userMapper.selectById(1001L)).thenReturn(userEntity());
        when(roleMapper.selectAccessFacts(1L, 1001L, 1L)).thenReturn(List.of(
                new AccessFact(AccessKind.ROLE, "EXTERNAL", null, null),
                new AccessFact(AccessKind.PERMISSION, "platform:read", null, null)));
        when(roleMapper.selectAccessFacts(1L, 1001L, 2L)).thenReturn(List.of(
                new AccessFact(AccessKind.ROLE, "EXTERNAL", null, null),
                new AccessFact(AccessKind.PERMISSION, "app-b:read", null, null)));
        when(orgMemberMapper.selectList(any())).thenReturn(List.of());

        assertThat(repository.findAccessProfile(1L, 1001L, 2L).permissionCodes())
                .containsExactly("app-b:read");
        assertThat(repository.findAccessProfile(1L, 1001L, 1L).permissionCodes())
                .containsExactly("platform:read");
        verify(roleMapper).selectAccessFacts(1L, 1001L, 1L);
        verify(roleMapper).selectAccessFacts(1L, 1001L, 2L);
        verifyNoInteractions(permissionMapper, rolePermissionMapper, dataScopeMapper, roleDataScopeMapper);
    }

    @Test
    void listsRoleUsersWithNormalizedKeywordAndTenantScopedQueryParameters() {
        TestFixture fixture = fixture();
        IamRoleUserView user = new IamRoleUserView(
                1001L,
                "alice",
                "Alice",
                IamUserType.EXTERNAL,
                IamUserStatus.ACTIVE,
                null
        );
        when(fixture.roleUserQueryMapper.selectRoleUsers(1L, 5001L, "EXTERNAL", true, "Alice", 20, 20L))
                .thenReturn(List.of(user));
        when(fixture.roleUserQueryMapper.countRoleUsers(1L, 5001L, "EXTERNAL", true, "Alice"))
                .thenReturn(1L);

        IamRoleUserPage page = fixture.repository.findRoleUsers(new IamRoleUserQuery(
                1L,
                5001L,
                IamUserType.EXTERNAL,
                true,
                "  Alice  ",
                2,
                20
        ));

        assertThat(page.items()).containsExactly(user);
        assertThat(page.total()).isEqualTo(1L);
        verify(fixture.roleUserQueryMapper).selectRoleUsers(1L, 5001L, "EXTERNAL", true, "Alice", 20, 20L);
        verify(fixture.roleUserQueryMapper).countRoleUsers(1L, 5001L, "EXTERNAL", true, "Alice");
    }

    private static IamScopeChangeSource scopeSource() {
        return new IamScopeChangeSource(1L, 10L, IamScopeChangeSource.Origin.ROLE_MAINTENANCE,
                PrincipalType.SYS_USER, 73L, null, "trace-1", Instant.parse("2026-07-15T00:00:00Z"));
    }

    @Test
    void listsAndReplacesRoleDataScopesInsideTheTenant() {
        TestFixture fixture = fixture();
        when(fixture.dataScopeMapper.selectList(any())).thenReturn(List.of(
                dataScopeEntity(8001L, 1L, "order:order", "DEPARTMENT")
        ));
        when(fixture.roleDataScopeMapper.selectList(any())).thenReturn(List.of(
                roleDataScopeEntity(9001L, 1L, 5001L, 8001L)
        ));

        assertThat(fixture.repository.findDataScopes(1L))
                .extracting(IamDataScope::dataScopeId)
                .containsExactly(8001L);
        assertThat(fixture.repository.findRoleDataScopeIds(1L, 5001L)).containsExactly(8001L);

        when(fixture.roleDataScopeMapper.delete(any(Wrapper.class))).thenReturn(1);
        when(fixture.roleDataScopeMapper.insert(any(IamRoleDataScopeEntity.class))).thenReturn(1);
        when(fixture.roleDataScopeMapper.appendAction(any(), any(), any(), any())).thenReturn(1);
        fixture.repository.changeRoleDataScopes(1L, 5001L, List.of(8001L), List.of(
                new IamRoleDataScopeGrant(1L, 9002L, 5001L, 8002L, Instant.parse("2026-07-15T00:00:00Z"))
        ), scopeSource());
        var actionRow = ArgumentCaptor.forClass(IamRoleDataScopeEntity.class);
        var action = ArgumentCaptor.forClass(IamScopeChangeSource.Action.class);
        verify(fixture.roleDataScopeMapper, org.mockito.Mockito.times(2))
                .appendAction(any(), actionRow.capture(), action.capture(), org.mockito.ArgumentMatchers.eq(scopeSource()));
        assertThat(actionRow.getAllValues()).extracting(IamRoleDataScopeEntity::getId).containsExactly(9001L, 9002L);
        assertThat(action.getAllValues()).containsExactly(IamScopeChangeSource.Action.REVOKED, IamScopeChangeSource.Action.GRANTED);
        ArgumentCaptor<Wrapper<IamRoleDataScopeEntity>> deleteCaptor = wrapperCaptor();
        verify(fixture.roleDataScopeMapper).delete(deleteCaptor.capture());
        assertTenantPredicates(deleteCaptor.getValue(), "tenant_id", "role_id");
        ArgumentCaptor<IamRoleDataScopeEntity> insertCaptor = ArgumentCaptor.forClass(IamRoleDataScopeEntity.class);
        verify(fixture.roleDataScopeMapper).insert(insertCaptor.capture());
        assertThat(insertCaptor.getValue()).satisfies(entity -> {
            assertThat(entity.getTenantId()).isEqualTo(1L);
            assertThat(entity.getRoleId()).isEqualTo(5001L);
            assertThat(entity.getDataScopeId()).isEqualTo(8002L);
        });
    }

    @Test
    void addsRoleGrantsConflictSafelyAndReturnsOnlyInsertedRows() {
        TestFixture fixture = fixture();
        when(fixture.userRoleMapper.insertIgnoringConflict(any(), any(), any(), any(), any()))
                .thenReturn(0, 1);
        IamUserRoleGrant existing = new IamUserRoleGrant(
                1L, 7001L, 1001L, 5001L, Instant.parse("2026-07-15T00:00:00Z")
        );
        IamUserRoleGrant insertedGrant = new IamUserRoleGrant(
                1L, 7002L, 1002L, 5001L, Instant.parse("2026-07-15T00:00:00Z")
        );

        List<IamUserRoleGrant> inserted = fixture.repository.addUserRoles(List.of(existing, insertedGrant));

        assertThat(inserted).containsExactly(insertedGrant);
        verify(fixture.userRoleMapper, times(2)).insertIgnoringConflict(any(), any(), any(), any(), any());
        verify(fixture.userRoleMapper, never()).insert(any(IamUserRoleEntity.class));
        verify(fixture.userRoleMapper, never()).selectCount(any());
    }

    @Test
    void removesRoleGrantByTenantUserAndRole() {
        TestFixture fixture = fixture();

        fixture.repository.removeUserRole(1L, 1002L, 5001L);

        ArgumentCaptor<Wrapper<IamUserRoleEntity>> deleteCaptor = wrapperCaptor();
        verify(fixture.userRoleMapper).delete(deleteCaptor.capture());
        assertTenantPredicates(deleteCaptor.getValue(), "tenant_id", "user_id", "role_id");
    }

    @Test
    void countsOnlyActiveSuperAdminsThroughTenantScopedQuery() {
        TestFixture fixture = fixture();
        when(fixture.roleUserQueryMapper.countActiveUsersByRoleCode(1L, "SUPER_ADMIN")).thenReturn(2L);

        assertThat(fixture.repository.countActiveUsersByRoleCode(1L, "SUPER_ADMIN")).isEqualTo(2L);

        verify(fixture.roleUserQueryMapper).countActiveUsersByRoleCode(1L, "SUPER_ADMIN");
    }

    @Test
    void countsAssignedUsersByTenantAndRole() {
        TestFixture fixture = fixture();
        when(fixture.userRoleMapper.selectCount(any())).thenReturn(3L);

        assertThat(fixture.repository.countUserRoles(1L, 5001L)).isEqualTo(3L);

        ArgumentCaptor<Wrapper<IamUserRoleEntity>> countCaptor = wrapperCaptor();
        verify(fixture.userRoleMapper).selectCount(countCaptor.capture());
        assertTenantPredicates(countCaptor.getValue(), "tenant_id", "role_id");
    }

    @Test
    void deletesRoleGrantsAndRoleRowInsideTheTenant() {
        TestFixture fixture = fixture();

        when(fixture.roleDataScopeMapper.selectList(any())).thenReturn(List.of(
                roleDataScopeEntity(9001L, 1L, 5001L, 8001L)));
        when(fixture.roleDataScopeMapper.delete(any(Wrapper.class))).thenReturn(1);
        when(fixture.roleDataScopeMapper.appendAction(any(), any(), any(), any())).thenReturn(1);
        fixture.repository.deleteRole(1L, 5001L, new IamScopeChangeSource(1L, 10L,
                IamScopeChangeSource.Origin.ROLE_DELETION, PrincipalType.SYS_USER, 73L,
                null, "trace-1", Instant.parse("2026-07-15T00:00:00Z")));

        ArgumentCaptor<Wrapper<IamRolePermissionEntity>> permissionCaptor = wrapperCaptor();
        ArgumentCaptor<Wrapper<IamRoleDataScopeEntity>> dataScopeCaptor = wrapperCaptor();
        ArgumentCaptor<Wrapper<IamRoleEntity>> roleCaptor = wrapperCaptor();
        verify(fixture.rolePermissionMapper).delete(permissionCaptor.capture());
        verify(fixture.roleDataScopeMapper).delete(dataScopeCaptor.capture());
        verify(fixture.roleMapper).delete(roleCaptor.capture());
        assertTenantPredicates(permissionCaptor.getValue(), "tenant_id", "role_id");
        assertTenantPredicates(dataScopeCaptor.getValue(), "tenant_id", "role_id");
        assertTenantPredicates(roleCaptor.getValue(), "tenant_id", "id");
    }

    @Test
    void deletesUserRolesByTenantId() {
        TestFixture fixture = fixture();

        fixture.repository.deleteUserRolesByTenantId(10L);

        ArgumentCaptor<Wrapper<IamUserRoleEntity>> captor = wrapperCaptor();
        verify(fixture.userRoleMapper).delete(captor.capture());
        assertTenantPredicates(captor.getValue(), "tenant_id");
    }

    @Test
    void locksTenantRoleRowForConcurrentSuperAdminMutation() throws NoSuchMethodException {
        Select select = IamRoleMapper.class
                .getMethod("selectByTenantAndIdForUpdate", Long.class, Long.class)
                .getAnnotation(Select.class);

        assertThat(String.join("\n", select.value()))
                .contains("tenant_id = #{tenantId}")
                .contains("id = #{roleId}")
                .contains("FOR UPDATE");
    }

    @Test
    void insertsRoleGrantWithConflictSafeIdempotency() throws NoSuchMethodException {
        Insert insert = IamUserRoleMapper.class
                .getMethod(
                        "insertIgnoringConflict",
                        Long.class,
                        Long.class,
                        Long.class,
                        Long.class,
                        Instant.class
                )
                .getAnnotation(Insert.class);

        assertThat(String.join("\n", insert.value()))
                .contains("INSERT INTO sys_user_role")
                .contains("ON CONFLICT (tenant_id, user_id, role_id) DO NOTHING");
    }

    @Test
    void assignableRoleUserQueriesExcludeUsersWhoAlreadyHoldTheRole() throws NoSuchMethodException {
        Select selectItems = IamRoleUserQueryMapper.class
                .getMethod(
                        "selectRoleUsers",
                        Long.class,
                        Long.class,
                        String.class,
                        boolean.class,
                        String.class,
                        int.class,
                        long.class
                )
                .getAnnotation(Select.class);
        Select countItems = IamRoleUserQueryMapper.class
                .getMethod(
                        "countRoleUsers",
                        Long.class,
                        Long.class,
                        String.class,
                        boolean.class,
                        String.class
                )
                .getAnnotation(Select.class);

        assertAssignableExcludesExistingGrant(String.join("\n", selectItems.value()));
        assertAssignableExcludesExistingGrant(String.join("\n", countItems.value()));
    }

    @Test
    void roleUserQueriesOmitKeywordPredicateWhenKeywordIsAbsent() throws NoSuchMethodException {
        Select selectItems = IamRoleUserQueryMapper.class
                .getMethod(
                        "selectRoleUsers",
                        Long.class,
                        Long.class,
                        String.class,
                        boolean.class,
                        String.class,
                        int.class,
                        long.class
                )
                .getAnnotation(Select.class);
        Select countItems = IamRoleUserQueryMapper.class
                .getMethod(
                        "countRoleUsers",
                        Long.class,
                        Long.class,
                        String.class,
                        boolean.class,
                        String.class
                )
                .getAnnotation(Select.class);

        assertKeywordPredicateIsOptional(String.join("\n", selectItems.value()));
        assertKeywordPredicateIsOptional(String.join("\n", countItems.value()));
    }

    @Test
    void findsTenantMemberAndRolesThroughTenantScopedQueries() {
        TestFixture fixture = fixture();
        when(fixture.roleUserQueryMapper.selectUserById(1L, 1001L)).thenReturn(userEntity());
        when(fixture.roleUserQueryMapper.selectRolesByUserId(1L, 1001L)).thenReturn(List.of(roleEntity()));

        assertThat(fixture.repository.findUserById(1L, 1001L)).hasValueSatisfying(user ->
                assertThat(user.userId()).isEqualTo(1001L));
        assertThat(fixture.repository.findRolesByUserId(1L, 1001L))
                .extracting(role -> role.roleId())
                .containsExactly(5001L);

        verify(fixture.roleUserQueryMapper).selectUserById(1L, 1001L);
        verify(fixture.roleUserQueryMapper).selectRolesByUserId(1L, 1001L);
    }

    @Test
    void doesNotReturnDisabledTenantMemberForRoleAssignment() throws NoSuchMethodException {
        TestFixture fixture = fixture();
        when(fixture.roleUserQueryMapper.selectUserById(1L, 1001L)).thenReturn(null);
        Select select = IamRoleUserQueryMapper.class
                .getMethod("selectUserById", Long.class, Long.class)
                .getAnnotation(Select.class);

        assertThat(String.join("\n", select.value())).contains("AND user_account.status = 'ACTIVE'");
        assertThat(fixture.repository.findUserById(1L, 1001L)).isEmpty();
        verify(fixture.roleUserQueryMapper).selectUserById(1L, 1001L);
    }

    @Test
    void rejectsRoleDataScopeGrantFromDifferentTenantBeforeMutation() {
        TestFixture fixture = fixture();
        IamRoleDataScopeGrant inconsistentGrant = new IamRoleDataScopeGrant(
                2L,
                9002L,
                5001L,
                8001L,
                Instant.parse("2026-07-15T00:00:00Z")
        );

        assertThatThrownBy(() -> fixture.repository.changeRoleDataScopes(
                1L,
                5001L, List.of(),
                List.of(
                        new IamRoleDataScopeGrant(
                                1L,
                                9001L,
                                5001L,
                                8001L,
                                Instant.parse("2026-07-15T00:00:00Z")
                        ),
                        inconsistentGrant
                ), scopeSource()
        )).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(fixture.roleDataScopeMapper);
    }

    @Test
    void rejectsRoleDataScopeGrantFromDifferentRoleBeforeMutation() {
        TestFixture fixture = fixture();
        IamRoleDataScopeGrant inconsistentGrant = new IamRoleDataScopeGrant(
                1L,
                9002L,
                5002L,
                8001L,
                Instant.parse("2026-07-15T00:00:00Z")
        );

        assertThatThrownBy(() -> fixture.repository.changeRoleDataScopes(
                1L,
                5001L, List.of(),
                List.of(inconsistentGrant), scopeSource()
        )).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(fixture.roleDataScopeMapper);
    }

    @Test
    void checksRoleMembershipInsideTheTenant() {
        TestFixture fixture = fixture();
        when(fixture.userRoleMapper.selectCount(any())).thenReturn(1L);

        assertThat(fixture.repository.userHasRole(1L, 1001L, 5001L)).isTrue();

        verify(fixture.userRoleMapper).selectCount(any());
    }

    @Test
    void apiKeyCatalogUsesTheCurrentTenantAndAppWithoutFallback() {
        TestFixture fixture = fixture();
        when(fixture.permissionMapper.selectApiKeyEnabledCodes(1L, 2L)).thenReturn(List.of("order:order:read"));

        assertThat(fixture.repository.findApiKeyEnabledPermissionCodes(null, 2L)).isEmpty();
        assertThat(fixture.repository.findApiKeyEnabledPermissionCodes(1L, null)).isEmpty();
        verifyNoInteractions(fixture.permissionMapper);
        assertThat(fixture.repository.findApiKeyEnabledPermissionCodes(1L, 2L)).containsExactly("order:order:read");
        verify(fixture.permissionMapper).selectApiKeyEnabledCodes(1L, 2L);
    }

    private static TestFixture fixture() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamPermissionMapper permissionMapper = mock(IamPermissionMapper.class);
        IamRolePermissionMapper rolePermissionMapper = mock(IamRolePermissionMapper.class);
        IamDataScopeMapper dataScopeMapper = mock(IamDataScopeMapper.class);
        IamRoleDataScopeMapper roleDataScopeMapper = mock(IamRoleDataScopeMapper.class);
        IamRoleUserQueryMapper roleUserQueryMapper = mock(IamRoleUserQueryMapper.class);
        IamOrgMemberMapper orgMemberMapper = mock(IamOrgMemberMapper.class);
        MybatisPlusIamAccessRepository repository = new MybatisPlusIamAccessRepository(
                userMapper,
                userRoleMapper,
                roleMapper,
                permissionMapper,
                rolePermissionMapper,
                dataScopeMapper,
                roleDataScopeMapper,
                roleUserQueryMapper,
                orgMemberMapper
        );
        return new TestFixture(
                repository,
                permissionMapper,
                userRoleMapper,
                roleMapper,
                rolePermissionMapper,
                dataScopeMapper,
                roleDataScopeMapper,
                roleUserQueryMapper
        );
    }

    private static IamDataScopeEntity dataScopeEntity(
            Long id,
            Long tenantId,
            String resourceCode,
            String scopeType
    ) {
        IamDataScopeEntity entity = new IamDataScopeEntity();
        entity.setId(id);
        entity.setTenantId(tenantId);
        entity.setResourceCode(resourceCode);
        entity.setScopeType(scopeType);
        return entity;
    }

    private static IamRoleDataScopeEntity roleDataScopeEntity(
            Long id,
            Long tenantId,
            Long roleId,
            Long dataScopeId
    ) {
        IamRoleDataScopeEntity entity = new IamRoleDataScopeEntity();
        entity.setId(id);
        entity.setTenantId(tenantId);
        entity.setRoleId(roleId);
        entity.setDataScopeId(dataScopeId);
        return entity;
    }

    private static IamRoleEntity roleEntity() {
        IamRoleEntity entity = new IamRoleEntity();
        entity.setId(5001L);
        entity.setTenantId(1L);
        entity.setRoleCode("EXTERNAL");
        entity.setRoleName("Channel");
        entity.setUserType("EXTERNAL");
        entity.setStatus("ACTIVE");
        entity.setCreatedAt(Instant.parse("2026-07-15T00:00:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-07-15T00:00:00Z"));
        return entity;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static <T> ArgumentCaptor<Wrapper<T>> wrapperCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(Wrapper.class);
    }

    private static void assertTenantPredicates(Wrapper<?> wrapper, String... expectedColumns) {
        for (String expectedColumn : expectedColumns) {
            assertThat(wrapper.getSqlSegment()).contains(expectedColumn);
        }
    }

    private static void assertAssignableExcludesExistingGrant(String sql) {
        assertThat(sql)
                .contains("<if test=\"!assignedOnly\">")
                .contains("NOT EXISTS")
                .contains("existing_grant.role_id = #{roleId}");
    }

    private static void assertKeywordPredicateIsOptional(String sql) {
        assertThat(sql)
                .contains("<if test=\"keyword != null\">")
                .doesNotContain("#{keyword} IS NULL");
    }

    private record TestFixture(
            MybatisPlusIamAccessRepository repository,
            IamPermissionMapper permissionMapper,
            IamUserRoleMapper userRoleMapper,
            IamRoleMapper roleMapper,
            IamRolePermissionMapper rolePermissionMapper,
            IamDataScopeMapper dataScopeMapper,
            IamRoleDataScopeMapper roleDataScopeMapper,
            IamRoleUserQueryMapper roleUserQueryMapper
    ) {
    }

    private static IamUserEntity userEntity() {
        IamUserEntity entity = new IamUserEntity();
        entity.setId(1001L);
        entity.setUserType("INTERNAL");
        entity.setUsername("finance");
        entity.setPasswordHash("hash");
        entity.setStatus("ACTIVE");
        entity.setMfaEnabled(false);
        entity.setCreatedAt(Instant.parse("2026-07-07T00:00:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-07-07T00:00:00Z"));
        entity.setCreatedByType("SYSTEM");
        entity.setCreatedExecutionReference("test:MybatisPlusIamAccessRepositoryTest");
        entity.setUpdatedByType("SYSTEM");
        entity.setUpdatedExecutionReference("test:MybatisPlusIamAccessRepositoryTest");
        entity.setVersionNo(0L);
        return entity;
    }

    private static IamOrgMemberEntity orgMember(
            Long id,
            Long orgId,
            Long positionId,
            boolean primaryMember,
            String status
    ) {
        IamOrgMemberEntity entity = new IamOrgMemberEntity();
        entity.setId(id);
        entity.setTenantId(1L);
        entity.setOrgId(orgId);
        entity.setUserId(1001L);
        entity.setPositionId(positionId);
        entity.setPrimaryMember(primaryMember);
        entity.setStatus(status);
        return entity;
    }
}
