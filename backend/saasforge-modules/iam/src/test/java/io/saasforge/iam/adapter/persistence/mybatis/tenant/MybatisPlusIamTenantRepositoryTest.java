package io.saasforge.iam.adapter.persistence.mybatis.tenant;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MybatisPlusIamTenantRepositoryTest {

    @BeforeAll
    static void initializeMybatisPlusTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new Configuration(), "test");
        TableInfoHelper.initTableInfo(assistant, IamTenantEntity.class);
    }

    @Test
    void findAllOrdersByTenantCode() {
        IamTenantMapper mapper = mock(IamTenantMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(
                tenantEntity(2L, "acme", "Acme", "PLATFORM"),
                tenantEntity(1L, "admin", "内置租户", "ADMIN")
        ));
        MybatisPlusIamTenantRepository repository = new MybatisPlusIamTenantRepository(mapper);

        List<IamTenant> tenants = repository.findAll();

        LambdaQueryWrapper<IamTenantEntity> query = capturedSelectList(mapper);
        assertThat(query.getSqlSegment()).contains("ORDER BY tenant_code ASC");
        assertThat(tenants)
                .extracting(IamTenant::tenantId, IamTenant::tenantCode, IamTenant::tenantType)
                .containsExactly(
                        tuple(2L, "acme", IamTenantType.PLATFORM),
                        tuple(1L, "admin", IamTenantType.ADMIN)
                );
    }

    @Test
    void deleteRemovesTenantById() {
        IamTenantMapper mapper = mock(IamTenantMapper.class);
        MybatisPlusIamTenantRepository repository = new MybatisPlusIamTenantRepository(mapper);

        repository.delete(9001L);

        verify(mapper).deleteById(9001L);
    }

    @Test
    void deleteWithNullTenantIdDoesNotAccessMapper() {
        IamTenantMapper mapper = mock(IamTenantMapper.class);
        MybatisPlusIamTenantRepository repository = new MybatisPlusIamTenantRepository(mapper);

        repository.delete(null);

        verifyNoInteractions(mapper);
    }

    private static IamTenantEntity tenantEntity(Long tenantId, String tenantCode, String tenantName, String tenantType) {
        IamTenantEntity entity = new IamTenantEntity();
        entity.setId(tenantId);
        entity.setTenantCode(tenantCode);
        entity.setTenantName(tenantName);
        entity.setTenantType(tenantType);
        entity.setStatus(IamTenantStatus.ACTIVE.name());
        entity.setIsolationMode(IamTenantIsolationMode.SHARED_SCHEMA.name());
        entity.setCreatedAt(Instant.parse("2026-07-07T00:00:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-07-07T00:00:00Z"));
        return entity;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static LambdaQueryWrapper<IamTenantEntity> capturedSelectList(IamTenantMapper mapper) {
        ArgumentCaptor<Wrapper<IamTenantEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        return (LambdaQueryWrapper<IamTenantEntity>) captor.getValue();
    }
}
