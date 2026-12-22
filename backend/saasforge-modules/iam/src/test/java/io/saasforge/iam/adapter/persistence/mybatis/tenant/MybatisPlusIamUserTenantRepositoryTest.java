package io.saasforge.iam.adapter.persistence.mybatis.tenant;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MybatisPlusIamUserTenantRepositoryTest {

    private static final Long USER_ID = 1002L;

    @BeforeAll
    static void initializeMybatisPlusTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new Configuration(), "test");
        TableInfoHelper.initTableInfo(assistant, IamUserTenantEntity.class);
    }

    @Test
    void findByUserIdQueriesGloballyAndOrdersByTenantId() {
        IamUserTenantMapper mapper = mock(IamUserTenantMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(
                entity(2001L, 1L, "ACTIVE"),
                entity(2002L, 2L, "DISABLED")
        ));
        MybatisPlusIamUserTenantRepository repository = new MybatisPlusIamUserTenantRepository(mapper);

        List<IamUserTenant> memberships = repository.findByUserId(USER_ID);

        LambdaQueryWrapper<IamUserTenantEntity> query = capturedQuery(mapper);
        assertThat(query.getSqlSegment()).isEqualTo(
                "(user_id = #{ew.paramNameValuePairs.MPGENVAL1}) ORDER BY tenant_id ASC"
        );
        assertThat(query.getParamNameValuePairs()).containsExactlyInAnyOrderEntriesOf(
                Map.of("MPGENVAL1", USER_ID)
        );
        assertThat(memberships)
                .extracting(IamUserTenant::tenantId, IamUserTenant::status)
                .containsExactly(
                        tuple(1L, IamUserTenantStatus.ACTIVE),
                        tuple(2L, IamUserTenantStatus.DISABLED)
                );
    }

    @Test
    void findActiveByUserIdFiltersActiveMembershipsAndOrdersByTenantId() {
        IamUserTenantMapper mapper = mock(IamUserTenantMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(
                entity(2001L, 1L, "ACTIVE"),
                entity(2003L, 3L, "ACTIVE")
        ));
        MybatisPlusIamUserTenantRepository repository = new MybatisPlusIamUserTenantRepository(mapper);

        List<IamUserTenant> memberships = repository.findActiveByUserId(USER_ID);

        LambdaQueryWrapper<IamUserTenantEntity> query = capturedQuery(mapper);
        assertThat(query.getSqlSegment()).isEqualTo(
                "(user_id = #{ew.paramNameValuePairs.MPGENVAL1} "
                        + "AND status = #{ew.paramNameValuePairs.MPGENVAL2}) ORDER BY tenant_id ASC"
        );
        assertThat(query.getParamNameValuePairs()).containsExactlyInAnyOrderEntriesOf(
                Map.of(
                        "MPGENVAL1", USER_ID,
                        "MPGENVAL2", "ACTIVE"
                )
        );
        assertThat(memberships)
                .extracting(IamUserTenant::tenantId, IamUserTenant::status)
                .containsExactly(
                        tuple(1L, IamUserTenantStatus.ACTIVE),
                        tuple(3L, IamUserTenantStatus.ACTIVE)
                );
    }

    @Test
    void findByTenantIdQueriesMembershipsAndOrdersByUserId() {
        IamUserTenantMapper mapper = mock(IamUserTenantMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(
                entity(2001L, 1L, "ACTIVE"),
                membershipEntity(2004L, 1004L, 1L, "DISABLED")
        ));
        MybatisPlusIamUserTenantRepository repository = new MybatisPlusIamUserTenantRepository(mapper);

        List<IamUserTenant> memberships = repository.findByTenantId(1L);

        LambdaQueryWrapper<IamUserTenantEntity> query = capturedQuery(mapper);
        assertThat(query.getSqlSegment()).isEqualTo(
                "(tenant_id = #{ew.paramNameValuePairs.MPGENVAL1}) ORDER BY user_id ASC"
        );
        assertThat(query.getParamNameValuePairs()).containsExactlyInAnyOrderEntriesOf(
                Map.of("MPGENVAL1", 1L)
        );
        assertThat(memberships)
                .extracting(IamUserTenant::membershipId, IamUserTenant::userId, IamUserTenant::tenantId)
                .containsExactly(
                        tuple(2001L, USER_ID, 1L),
                        tuple(2004L, 1004L, 1L)
                );
    }

    @Test
    void deleteByTenantIdDeletesMembershipsForTenant() {
        IamUserTenantMapper mapper = mock(IamUserTenantMapper.class);
        MybatisPlusIamUserTenantRepository repository = new MybatisPlusIamUserTenantRepository(mapper);

        repository.deleteByTenantId(1L);

        @SuppressWarnings({"rawtypes", "unchecked"})
        ArgumentCaptor<Wrapper<IamUserTenantEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).delete(captor.capture());
        LambdaQueryWrapper<IamUserTenantEntity> query = (LambdaQueryWrapper<IamUserTenantEntity>) captor.getValue();
        assertThat(query.getSqlSegment()).isEqualTo("(tenant_id = #{ew.paramNameValuePairs.MPGENVAL1})");
        assertThat(query.getParamNameValuePairs()).containsExactlyInAnyOrderEntriesOf(Map.of("MPGENVAL1", 1L));
    }

    @Test
    void findLooksUpMembershipInAnyStatus() {
        IamUserTenantMapper mapper = mock(IamUserTenantMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(entity(2002L, 2L, "DISABLED")));
        MybatisPlusIamUserTenantRepository repository = new MybatisPlusIamUserTenantRepository(mapper);

        Optional<IamUserTenant> membership = repository.find(USER_ID, 2L);

        LambdaQueryWrapper<IamUserTenantEntity> query = capturedQuery(mapper);
        assertThat(query.getSqlSegment()).isEqualTo(
                "(user_id = #{ew.paramNameValuePairs.MPGENVAL1} "
                        + "AND tenant_id = #{ew.paramNameValuePairs.MPGENVAL2})"
        );
        assertThat(query.getParamNameValuePairs()).containsExactlyInAnyOrderEntriesOf(
                Map.of(
                        "MPGENVAL1", USER_ID,
                        "MPGENVAL2", 2L
                )
        );
        assertThat(membership).contains(new IamUserTenant(
                2002L,
                USER_ID,
                2L,
                IamUserTenantStatus.DISABLED,
                Instant.parse("2026-07-10T00:00:00Z"),
                Instant.parse("2026-07-10T01:00:00Z")
        ));
    }

    @Test
    void findActiveFiltersByUserTenantAndActiveStatus() {
        IamUserTenantMapper mapper = mock(IamUserTenantMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(entity(2002L, 2L, "ACTIVE")));
        MybatisPlusIamUserTenantRepository repository = new MybatisPlusIamUserTenantRepository(mapper);

        Optional<IamUserTenant> membership = repository.findActive(USER_ID, 2L);

        LambdaQueryWrapper<IamUserTenantEntity> query = capturedQuery(mapper);
        assertThat(query.getSqlSegment()).isEqualTo(
                "(user_id = #{ew.paramNameValuePairs.MPGENVAL1} "
                        + "AND tenant_id = #{ew.paramNameValuePairs.MPGENVAL2} "
                        + "AND status = #{ew.paramNameValuePairs.MPGENVAL3})"
        );
        assertThat(query.getParamNameValuePairs()).containsExactlyInAnyOrderEntriesOf(
                Map.of(
                        "MPGENVAL1", USER_ID,
                        "MPGENVAL2", 2L,
                        "MPGENVAL3", "ACTIVE"
                )
        );
        assertThat(membership).contains(new IamUserTenant(
                2002L,
                USER_ID,
                2L,
                IamUserTenantStatus.ACTIVE,
                Instant.parse("2026-07-10T00:00:00Z"),
                Instant.parse("2026-07-10T01:00:00Z")
        ));
    }

    @Test
    void nullQueriesReturnEmptyWithoutAccessingMapper() {
        IamUserTenantMapper mapper = mock(IamUserTenantMapper.class);
        MybatisPlusIamUserTenantRepository repository = new MybatisPlusIamUserTenantRepository(mapper);

        assertThat(repository.findByUserId(null)).isEmpty();
        assertThat(repository.findActiveByUserId(null)).isEmpty();
        assertThat(repository.find(null, 1L)).isEmpty();
        assertThat(repository.find(USER_ID, null)).isEmpty();
        assertThat(repository.findActive(null, 1L)).isEmpty();
        assertThat(repository.findActive(USER_ID, null)).isEmpty();
        assertThat(repository.findByTenantId(null)).isEmpty();
        repository.deleteByTenantId(null);
        verifyNoInteractions(mapper);
    }

    private static IamUserTenantEntity membershipEntity(Long membershipId, Long userId, Long tenantId, String status) {
        IamUserTenantEntity entity = new IamUserTenantEntity();
        entity.setId(membershipId);
        entity.setUserId(userId);
        entity.setTenantId(tenantId);
        entity.setStatus(status);
        entity.setCreatedAt(Instant.parse("2026-07-10T00:00:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-07-10T01:00:00Z"));
        return entity;
    }

    private static IamUserTenantEntity entity(Long membershipId, Long tenantId, String status) {
        IamUserTenantEntity entity = new IamUserTenantEntity();
        entity.setId(membershipId);
        entity.setUserId(USER_ID);
        entity.setTenantId(tenantId);
        entity.setStatus(status);
        entity.setCreatedAt(Instant.parse("2026-07-10T00:00:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-07-10T01:00:00Z"));
        return entity;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static LambdaQueryWrapper<IamUserTenantEntity> capturedQuery(IamUserTenantMapper mapper) {
        ArgumentCaptor<Wrapper<IamUserTenantEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        return (LambdaQueryWrapper<IamUserTenantEntity>) captor.getValue();
    }
}
