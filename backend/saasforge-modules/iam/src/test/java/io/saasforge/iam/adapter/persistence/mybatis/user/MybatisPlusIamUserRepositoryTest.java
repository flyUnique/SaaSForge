package io.saasforge.iam.adapter.persistence.mybatis.user;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamUserAccountConflictException;
import io.saasforge.iam.port.IamUserSearchPage;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisPlusIamUserRepositoryTest {

    @BeforeAll
    static void initializeMybatisPlusTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new Configuration(), "test");
        TableInfoHelper.initTableInfo(assistant, IamUserEntity.class);
    }

    @Test
    void findsGlobalUserByIdWithoutTenantPredicate() {
        IamUserMapper mapper = mock(IamUserMapper.class);
        when(mapper.selectById(1003L)).thenReturn(userEntity());
        MybatisPlusIamUserRepository repository = new MybatisPlusIamUserRepository(mapper);

        assertThat(repository.findById(1003L)).contains(user());
    }

    @Test
    void findsOneGlobalUserByUsernameMobileOrEmail() {
        IamUserMapper mapper = mock(IamUserMapper.class);
        when(mapper.selectOne(any())).thenReturn(userEntity());
        MybatisPlusIamUserRepository repository = new MybatisPlusIamUserRepository(mapper);

        assertThat(repository.findByAccount("ops")).contains(user());
        assertThat(repository.findByAccount("13900000000")).contains(user());
        assertThat(repository.findByAccount("ops@example.com")).contains(user());
        assertThat(repository.findByAccount(" ")).isEmpty();
    }

    @Test
    void pageActiveFiltersKeywordAndAppliesLimitOffset() {
        IamUserMapper mapper = mock(IamUserMapper.class);
        when(mapper.selectCount(any())).thenReturn(41L);
        when(mapper.selectList(any())).thenReturn(List.of(userEntity()));
        MybatisPlusIamUserRepository repository = new MybatisPlusIamUserRepository(mapper);

        IamUserSearchPage page = repository.pageActive("ops", 20, 20);

        LambdaQueryWrapper<IamUserEntity> countQuery = capturedCountQuery(mapper);
        assertThat(countQuery.getSqlSegment()).isEqualTo(
                "(status = #{ew.paramNameValuePairs.MPGENVAL1} "
                        + "AND (username ilike #{ew.paramNameValuePairs.MPGENVAL2} escape #{ew.paramNameValuePairs.MPGENVAL3} "
                        + "OR display_name ilike #{ew.paramNameValuePairs.MPGENVAL4} escape #{ew.paramNameValuePairs.MPGENVAL5}))"
        );
        assertThat(countQuery.getSqlSegment()).doesNotContain("limit");
        LambdaQueryWrapper<IamUserEntity> listQuery = capturedListQuery(mapper);
        assertThat(listQuery.getSqlSegment()).isEqualTo(
                "(status = #{ew.paramNameValuePairs.MPGENVAL1} "
                        + "AND (username ilike #{ew.paramNameValuePairs.MPGENVAL2} escape #{ew.paramNameValuePairs.MPGENVAL3} "
                        + "OR display_name ilike #{ew.paramNameValuePairs.MPGENVAL4} escape #{ew.paramNameValuePairs.MPGENVAL5})) "
                        + "ORDER BY username ASC limit 20 offset 20"
        );
        assertThat(listQuery.getParamNameValuePairs()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "MPGENVAL1", "ACTIVE",
                "MPGENVAL2", "%ops%",
                "MPGENVAL3", "\\",
                "MPGENVAL4", "%ops%",
                "MPGENVAL5", "\\"
        ));
        assertThat(page.items()).containsExactly(user());
        assertThat(page.total()).isEqualTo(41L);
    }

    @Test
    void pageActiveWithoutKeywordCountsActiveUsers() {
        IamUserMapper mapper = mock(IamUserMapper.class);
        when(mapper.selectCount(any())).thenReturn(3L);
        when(mapper.selectList(any())).thenReturn(List.of(userEntity()));
        MybatisPlusIamUserRepository repository = new MybatisPlusIamUserRepository(mapper);

        IamUserSearchPage page = repository.pageActive("  ", 0, 20);

        LambdaQueryWrapper<IamUserEntity> countQuery = capturedCountQuery(mapper);
        assertThat(countQuery.getSqlSegment()).isEqualTo(
                "(status = #{ew.paramNameValuePairs.MPGENVAL1})"
        );
        LambdaQueryWrapper<IamUserEntity> listQuery = capturedListQuery(mapper);
        assertThat(listQuery.getSqlSegment()).isEqualTo(
                "(status = #{ew.paramNameValuePairs.MPGENVAL1}) ORDER BY username ASC limit 20 offset 0"
        );
        assertThat(listQuery.getParamNameValuePairs()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "MPGENVAL1", "ACTIVE"
        ));
        assertThat(page.items()).containsExactly(user());
        assertThat(page.total()).isEqualTo(3L);
    }

    @Test
    void pageActiveSkipsListWhenCountIsZero() {
        IamUserMapper mapper = mock(IamUserMapper.class);
        when(mapper.selectCount(any())).thenReturn(0L);
        MybatisPlusIamUserRepository repository = new MybatisPlusIamUserRepository(mapper);

        IamUserSearchPage page = repository.pageActive(null, 0, 20);

        verify(mapper, never()).selectList(any());
        assertThat(page.items()).isEmpty();
        assertThat(page.total()).isZero();
    }

    @Test
    void pageActiveEscapesLikeWildcards() {
        IamUserMapper mapper = mock(IamUserMapper.class);
        when(mapper.selectCount(any())).thenReturn(1L);
        when(mapper.selectList(any())).thenReturn(List.of());
        MybatisPlusIamUserRepository repository = new MybatisPlusIamUserRepository(mapper);

        repository.pageActive("a%b_c\\d", 0, 5);

        LambdaQueryWrapper<IamUserEntity> listQuery = capturedListQuery(mapper);
        assertThat(listQuery.getSqlSegment()).contains("limit 5 offset 0");
        assertThat(listQuery.getParamNameValuePairs()).containsEntry("MPGENVAL2", "%a\\%b\\_c\\\\d%");
        assertThat(listQuery.getParamNameValuePairs()).containsEntry("MPGENVAL4", "%a\\%b\\_c\\\\d%");
    }

    @Test
    void translatesDuplicateAccountConstraintIntoPortConflict() {
        IamUserMapper mapper = mock(IamUserMapper.class);
        when(mapper.updateById(any(IamUserEntity.class))).thenReturn(0);
        when(mapper.insert(any(IamUserEntity.class)))
                .thenThrow(new DuplicateKeyException("duplicate login identifier"));
        MybatisPlusIamUserRepository repository = new MybatisPlusIamUserRepository(mapper);

        assertThatThrownBy(() -> repository.insert(user()))
                .isInstanceOf(IamUserAccountConflictException.class)
                .hasCauseInstanceOf(DuplicateKeyException.class);
    }

    private static IamUser user() {
        Instant now = Instant.parse("2026-07-10T00:00:00Z");
        return new IamUser(
                1003L,
                IamUserType.INTERNAL,
                "ops",
                "13900000000",
                "ops@example.com",
                "hashed-secret",
                "Ops User",
                IamUserStatus.ACTIVE,
                false,
                null,
                now,
                now,
                MetadataMaintenanceActor.system("test:MybatisPlusIamUserRepositoryTest"),
                MetadataMaintenanceActor.system("test:MybatisPlusIamUserRepositoryTest"),
                0L);
    }

    private static IamUserEntity userEntity() {
        return new IamUserEntityConverter().toEntity(user());
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static LambdaQueryWrapper<IamUserEntity> capturedCountQuery(IamUserMapper mapper) {
        ArgumentCaptor<Wrapper<IamUserEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectCount(captor.capture());
        return (LambdaQueryWrapper<IamUserEntity>) captor.getValue();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static LambdaQueryWrapper<IamUserEntity> capturedListQuery(IamUserMapper mapper) {
        ArgumentCaptor<Wrapper<IamUserEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        return (LambdaQueryWrapper<IamUserEntity>) captor.getValue();
    }
}
