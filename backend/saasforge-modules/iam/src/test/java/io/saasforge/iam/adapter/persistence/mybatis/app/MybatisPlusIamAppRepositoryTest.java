package io.saasforge.iam.adapter.persistence.mybatis.app;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.core.app.IamTenantAppGrant;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MybatisPlusIamAppRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-08-21T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @BeforeAll
    static void initializeMybatisPlusTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new Configuration(), "test");
        TableInfoHelper.initTableInfo(assistant, IamAppEntity.class);
        TableInfoHelper.initTableInfo(assistant, IamTenantAppEntity.class);
    }

    @Test
    void findActiveAppsFiltersActiveStatusAndOrdersByAppCode() {
        IamAppMapper appMapper = mock(IamAppMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        when(appMapper.selectList(any())).thenReturn(List.of(
                appEntity(1L, "app-b", "Secondary App", "ACTIVE"),
                appEntity(2L, "platform", "Platform Console", "ACTIVE")
        ));
        MybatisPlusIamAppRepository repository = repository(appMapper, tenantAppMapper);

        List<IamApp> apps = repository.findActiveApps();

        LambdaQueryWrapper<IamAppEntity> query = capturedAppQuery(appMapper);
        assertThat(query.getSqlSegment()).isEqualTo(
                "(status = #{ew.paramNameValuePairs.MPGENVAL1}) ORDER BY app_code ASC"
        );
        assertThat(query.getParamNameValuePairs()).containsExactlyInAnyOrderEntriesOf(
                Map.of("MPGENVAL1", "ACTIVE")
        );
        assertThat(apps)
                .extracting(IamApp::appId, IamApp::appCode, IamApp::appName, IamApp::status)
                .containsExactly(
                        tuple(1L, "app-b", "Secondary App", "ACTIVE"),
                        tuple(2L, "platform", "Platform Console", "ACTIVE")
                );
        verifyNoInteractions(tenantAppMapper);
    }

    @Test
    void findByIdsQueriesAppIdList() {
        IamAppMapper appMapper = mock(IamAppMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        when(appMapper.selectList(any())).thenReturn(List.of(
                appEntity(1L, "platform", "Platform Console", "ACTIVE"),
                appEntity(2L, "app-b", "Secondary App", "DISABLED")
        ));
        MybatisPlusIamAppRepository repository = repository(appMapper, tenantAppMapper);

        List<IamApp> apps = repository.findByIds(List.of(1L, 2L));

        LambdaQueryWrapper<IamAppEntity> query = capturedAppQuery(appMapper);
        assertThat(query.getSqlSegment()).contains("id");
        assertThat(query.getParamNameValuePairs().values()).containsExactlyInAnyOrder(1L, 2L);
        assertThat(apps)
                .extracting(IamApp::appId, IamApp::status)
                .containsExactly(
                        tuple(1L, "ACTIVE"),
                        tuple(2L, "DISABLED")
                );
    }

    @Test
    void findByIdsWithEmptyOrNullCollectionDoesNotAccessMapper() {
        IamAppMapper appMapper = mock(IamAppMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        MybatisPlusIamAppRepository repository = repository(appMapper, tenantAppMapper);

        assertThat(repository.findByIds(null)).isEmpty();
        assertThat(repository.findByIds(List.of())).isEmpty();
        verifyNoInteractions(appMapper, tenantAppMapper);
    }

    @Test
    void findGrantsByTenantIdQueriesTenantId() {
        IamAppMapper appMapper = mock(IamAppMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        when(tenantAppMapper.selectList(any())).thenReturn(List.of(
                tenantAppEntity(501L, 10L, 1L, "ACTIVE", NOW.minusSeconds(60), null, 0L)
        ));
        MybatisPlusIamAppRepository repository = repository(appMapper, tenantAppMapper);

        List<IamTenantAppGrant> grants = repository.findGrantsByTenantId(10L);

        LambdaQueryWrapper<IamTenantAppEntity> query = capturedTenantAppQuery(tenantAppMapper);
        assertThat(query.getSqlSegment()).contains("tenant_id");
        assertThat(query.getParamNameValuePairs().values()).containsExactly(10L);
        assertThat(grants).containsExactly(new IamTenantAppGrant(
                501L,
                10L,
                1L,
                "ACTIVE",
                NOW.minusSeconds(60),
                null,
                Instant.parse("2026-08-01T00:00:00Z"),
                Instant.parse("2026-08-01T00:00:00Z"),
                0L
        ));
        verifyNoInteractions(appMapper);
    }

    @Test
    void replaceGrantsInsertsMissingActiveRowsAndDisablesRemovedAppsWithoutDeleting() {
        IamAppMapper appMapper = mock(IamAppMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        IamTenantAppEntity existingSaaSForge = tenantAppEntity(
                501L, 10L, 1L, "DISABLED", Instant.parse("2026-08-01T00:00:00Z"), NOW.minusSeconds(120), 3L
        );
        existingSaaSForge.setConfigPayload("{\"kept\":true}");
        IamTenantAppEntity existingSecondApp = tenantAppEntity(
                502L, 10L, 2L, "ACTIVE", Instant.parse("2026-08-02T00:00:00Z"), null, 1L
        );
        when(tenantAppMapper.selectList(any())).thenReturn(List.of(existingSaaSForge, existingSecondApp));
        MybatisPlusIamAppRepository repository = repository(appMapper, tenantAppMapper);

        repository.replaceGrants(10L, List.of(
                new IamTenantAppGrant(601L, 10L, 1L, "ACTIVE", NOW, null, NOW, NOW, 0L),
                new IamTenantAppGrant(602L, 10L, 3L, "ACTIVE", NOW, null, NOW, NOW, 0L)
        ));

        LambdaQueryWrapper<IamTenantAppEntity> query = capturedTenantAppQuery(tenantAppMapper);
        assertThat(query.getSqlSegment()).contains("tenant_id");
        assertThat(query.getParamNameValuePairs().values()).containsExactly(10L);

        ArgumentCaptor<IamTenantAppEntity> insertCaptor = ArgumentCaptor.forClass(IamTenantAppEntity.class);
        verify(tenantAppMapper).insert(insertCaptor.capture());
        IamTenantAppEntity inserted = insertCaptor.getValue();
        assertThat(inserted.getId()).isEqualTo(602L);
        assertThat(inserted.getTenantId()).isEqualTo(10L);
        assertThat(inserted.getAppId()).isEqualTo(3L);
        assertThat(inserted.getStatus()).isEqualTo("ACTIVE");
        assertThat(inserted.getConfigPayload()).isEqualTo("{}");
        assertThat(inserted.getEnabledAt()).isEqualTo(NOW);
        assertThat(inserted.getDisabledAt()).isNull();
        assertThat(inserted.getCreatedAt()).isEqualTo(NOW);
        assertThat(inserted.getUpdatedAt()).isEqualTo(NOW);
        assertThat(inserted.getVersionNo()).isEqualTo(0L);

        ArgumentCaptor<IamTenantAppEntity> updateCaptor = ArgumentCaptor.forClass(IamTenantAppEntity.class);
        verify(tenantAppMapper, org.mockito.Mockito.times(2)).updateById(updateCaptor.capture());
        assertThat(updateCaptor.getAllValues())
                .extracting(IamTenantAppEntity::getId, IamTenantAppEntity::getAppId, IamTenantAppEntity::getStatus)
                .containsExactlyInAnyOrder(
                        tuple(501L, 1L, "ACTIVE"),
                        tuple(502L, 2L, "DISABLED")
                );
        IamTenantAppEntity reactivated = updateCaptor.getAllValues().stream()
                .filter(entity -> entity.getAppId().equals(1L))
                .findFirst()
                .orElseThrow();
        assertThat(reactivated.getDisabledAt()).isNull();
        assertThat(reactivated.getEnabledAt()).isEqualTo(NOW);
        assertThat(reactivated.getUpdatedAt()).isEqualTo(NOW);
        assertThat(reactivated.getConfigPayload()).isEqualTo("{\"kept\":true}");
        assertThat(reactivated.getVersionNo()).isEqualTo(3L);

        IamTenantAppEntity disabled = updateCaptor.getAllValues().stream()
                .filter(entity -> entity.getAppId().equals(2L))
                .findFirst()
                .orElseThrow();
        assertThat(disabled.getDisabledAt()).isEqualTo(NOW);
        assertThat(disabled.getUpdatedAt()).isEqualTo(NOW);

        verify(tenantAppMapper, never()).delete(any());
        verify(tenantAppMapper, never()).deleteById(org.mockito.ArgumentMatchers.<Long>any());
        verifyNoInteractions(appMapper);
    }

    @Test
    void disabledAtIsAlwaysIncludedInUpdates() throws NoSuchFieldException {
        Field field = IamTenantAppEntity.class.getDeclaredField("disabledAt");
        TableField tableField = field.getAnnotation(TableField.class);

        assertThat(tableField).isNotNull();
        assertThat(tableField.updateStrategy()).isEqualTo(FieldStrategy.ALWAYS);

        TableInfo tableInfo = TableInfoHelper.getTableInfo(IamTenantAppEntity.class);
        TableFieldInfo fieldInfo = tableInfo.getFieldList().stream()
                .filter(info -> "disabled_at".equals(info.getColumn()))
                .findFirst()
                .orElseThrow();
        assertThat(fieldInfo.getUpdateStrategy()).isEqualTo(FieldStrategy.ALWAYS);
    }

    @Test
    void deleteGrantsByTenantIdPhysicallyDeletesTenantAppRows() {
        IamAppMapper appMapper = mock(IamAppMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        MybatisPlusIamAppRepository repository = repository(appMapper, tenantAppMapper);

        repository.deleteGrantsByTenantId(10L);

        @SuppressWarnings({"rawtypes", "unchecked"})
        ArgumentCaptor<Wrapper<IamTenantAppEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(tenantAppMapper).delete(captor.capture());
        LambdaQueryWrapper<IamTenantAppEntity> query = (LambdaQueryWrapper<IamTenantAppEntity>) captor.getValue();
        assertThat(query.getSqlSegment()).contains("tenant_id");
        assertThat(query.getParamNameValuePairs().values()).containsExactly(10L);
        verifyNoInteractions(appMapper);
    }

    @Test
    void nullTenantQueriesDoNotAccessMappers() {
        IamAppMapper appMapper = mock(IamAppMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        MybatisPlusIamAppRepository repository = repository(appMapper, tenantAppMapper);

        assertThat(repository.findGrantsByTenantId(null)).isEmpty();
        repository.replaceGrants(null, List.of());
        repository.deleteGrantsByTenantId(null);
        verifyNoInteractions(appMapper, tenantAppMapper);
    }

    private static MybatisPlusIamAppRepository repository(
            IamAppMapper appMapper,
            IamTenantAppMapper tenantAppMapper
    ) {
        return new MybatisPlusIamAppRepository(appMapper, tenantAppMapper, CLOCK);
    }

    private static IamAppEntity appEntity(Long appId, String appCode, String appName, String status) {
        IamAppEntity entity = new IamAppEntity();
        entity.setId(appId);
        entity.setAppCode(appCode);
        entity.setAppName(appName);
        entity.setStatus(status);
        return entity;
    }

    private static IamTenantAppEntity tenantAppEntity(
            Long grantId,
            Long tenantId,
            Long appId,
            String status,
            Instant enabledAt,
            Instant disabledAt,
            Long versionNo
    ) {
        IamTenantAppEntity entity = new IamTenantAppEntity();
        entity.setId(grantId);
        entity.setTenantId(tenantId);
        entity.setAppId(appId);
        entity.setStatus(status);
        entity.setConfigPayload("{}");
        entity.setEnabledAt(enabledAt);
        entity.setDisabledAt(disabledAt);
        entity.setCreatedAt(Instant.parse("2026-08-01T00:00:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-08-01T00:00:00Z"));
        entity.setVersionNo(versionNo);
        return entity;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static LambdaQueryWrapper<IamAppEntity> capturedAppQuery(IamAppMapper mapper) {
        ArgumentCaptor<Wrapper<IamAppEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        return (LambdaQueryWrapper<IamAppEntity>) captor.getValue();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static LambdaQueryWrapper<IamTenantAppEntity> capturedTenantAppQuery(IamTenantAppMapper mapper) {
        ArgumentCaptor<Wrapper<IamTenantAppEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        return (LambdaQueryWrapper<IamTenantAppEntity>) captor.getValue();
    }
}
