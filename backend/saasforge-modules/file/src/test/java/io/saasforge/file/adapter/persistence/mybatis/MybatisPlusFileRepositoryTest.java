package io.saasforge.file.adapter.persistence.mybatis;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import org.apache.ibatis.mapping.BoundSql;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MybatisPlusFileRepositoryTest {

    private static final Long TENANT_ID = 9L;
    private static final Instant NOW = Instant.parse("2026-08-13T10:20:00Z");

    @Test void exactRoleLockRequiresTheCallingWriteTransaction() {
        var assets = mock(FileAssetMapper.class); var bindings = mock(FileBindingMapper.class);
        var repository = new MybatisPlusFileRepository(assets, bindings);
        assertThatThrownBy(() -> repository.lockActiveRole(9L, 1L, "A:B", "C", "CONTENT"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("write transaction");
        verifyNoInteractions(assets, bindings);
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            repository.lockActiveRole(9L, 1L, "A:B", "C", "CONTENT");
            verify(bindings).lockActiveRole(9L, 1L, "A:B", "C", "CONTENT");
            org.springframework.transaction.support.TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
            assertThatThrownBy(() -> repository.lockActiveRole(9L, 2L, "A", "B:C", "SIGNED"))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("write transaction");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verifyNoInteractions(assets);
    }

    @Test
    void retentionQueryIsTenantBizTypeCutoffAndIdBounded() {
        FileAssetMapper assetMapper = mock(FileAssetMapper.class);
        FileBindingMapper bindingMapper = mock(FileBindingMapper.class);
        FileRepository repository = new MybatisPlusFileRepository(assetMapper, bindingMapper);
        FileBindingEntity selected = bindingEntity(
                12L, TENANT_ID, "BI_DASHBOARD_EXPORT", "ref-old",
                NOW.minusSeconds(3700), null);
        when(bindingMapper.findActiveByBizTypeBefore(TENANT_ID, 1L, "BI_DASHBOARD_EXPORT", NOW.minusSeconds(3600), 10L, 20))
                .thenReturn(List.of(selected));

        List<FileBinding> bindings = repository.findActiveBindingsByBizTypeBefore(TENANT_ID, 1L, "BI_DASHBOARD_EXPORT", NOW.minusSeconds(3600), 10L, 20);

        assertThat(bindings).singleElement().satisfies(binding -> {
            assertThat(binding.bindingId()).isEqualTo(12L);
            assertThat(binding.bizType()).isEqualTo("BI_DASHBOARD_EXPORT");
            assertThat(binding.bizId()).isEqualTo("ref-old");
        });
    }

    @Test
    void findBindingsByIdsRechecksTenantAndExactIds() {
        FileAssetMapper assetMapper = mock(FileAssetMapper.class);
        FileBindingMapper bindingMapper = mock(FileBindingMapper.class);
        FileRepository repository = new MybatisPlusFileRepository(assetMapper, bindingMapper);
        when(bindingMapper.selectList(any())).thenReturn(List.of(
                bindingEntity(12L, TENANT_ID, "BI_DASHBOARD_EXPORT", "ref-old", NOW, null)));

        List<FileBinding> bindings = repository.findBindingsByIds(TENANT_ID, 1L, Set.of(12L));

        assertThat(bindings).extracting(FileBinding::bindingId).containsExactly(12L);
    }

    @Test
    void findActiveBindingUsesTenantFileAndFullBusinessRole() {
        FileAssetMapper assetMapper = mock(FileAssetMapper.class);
        FileBindingMapper bindingMapper = mock(FileBindingMapper.class);
        FileRepository repository = new MybatisPlusFileRepository(assetMapper, bindingMapper);
        when(bindingMapper.findActiveBinding(TENANT_ID, 1L, 112L, "CUSTOMER_DOCUMENT", "301", "csv"))
                .thenReturn(bindingEntity(12L, TENANT_ID, "CUSTOMER_DOCUMENT", "301", NOW, null));

        Optional<FileBinding> binding = repository.findActiveBinding(TENANT_ID, 1L, 112L, "CUSTOMER_DOCUMENT", "301", "csv");

        assertThat(binding).isPresent();
        assertThat(repository.hasActiveBinding(TENANT_ID, 1L, 112L, "CUSTOMER_DOCUMENT", "301", "csv")).isTrue();
    }

    @Test
    void activeBindingMappedSqlUsesExactTenantFileBusinessRoleAndActivePredicates() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.addMapper(FileBindingMapper.class);
        BoundSql boundSql = configuration.getMappedStatement(
                        FileBindingMapper.class.getName() + ".findActiveBinding"
                )
                .getBoundSql(Map.of(
                        "tenantId", TENANT_ID,
                        "sourceAppId", 2L,
                        "fileId", 112L,
                        "bizType", "CUSTOMER_DOCUMENT",
                        "bizId", "301",
                        "bizRole", "csv"
                ));

        assertThat(normalize(boundSql.getSql()))
                .startsWith("select * from file_binding")
                .contains("tenant_id = ?")
                .contains("source_app_id = ?")
                .contains("file_id = ?")
                .contains("biz_type = ?")
                .contains("biz_id = ?")
                .contains("biz_role = ?")
                .contains("unbound_at is null")
                .endsWith("limit 1");
        assertThat(boundSql.getParameterMappings())
                .extracting(mapping -> mapping.getProperty())
                .containsExactly("tenantId", "sourceAppId", "fileId", "bizType", "bizId", "bizRole");
    }

    @Test
    void activeByBizTypeBeforeMappedSqlOmitsUntypedNullCursorOnFirstPage() {
        BoundSql boundSql = activeByBizTypeBeforeSql(null);

        assertThat(normalize(boundSql.getSql()))
                .startsWith("select * from file_binding")
                .contains("tenant_id = ?")
                .contains("source_app_id = ?")
                .contains("biz_type = ?")
                .contains("unbound_at is null")
                .contains("bound_at <= ?")
                .doesNotContain("is null or")
                .doesNotContain("id >")
                .endsWith("limit ?");
        assertThat(boundSql.getParameterMappings())
                .extracting(mapping -> mapping.getProperty())
                .containsExactly("tenantId", "sourceAppId", "bizType", "cutoff", "limit");
    }

    @Test
    void activeByBizTypeBeforeMappedSqlUsesIdCursorOnLaterPages() {
        BoundSql boundSql = activeByBizTypeBeforeSql(10L);

        assertThat(normalize(boundSql.getSql()))
                .contains("bound_at <= ?")
                .contains("id > ?")
                .doesNotContain("is null or")
                .endsWith("limit ?");
        assertThat(boundSql.getParameterMappings())
                .extracting(mapping -> mapping.getProperty())
                .containsExactly("tenantId", "sourceAppId", "bizType", "cutoff", "afterBindingId", "limit");
    }

    private static BoundSql activeByBizTypeBeforeSql(Long afterBindingId) {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.addMapper(FileBindingMapper.class);
        HashMap<String, Object> params = new HashMap<>();
        params.put("tenantId", TENANT_ID);
        params.put("sourceAppId", 1L);
        params.put("bizType", "BI_DASHBOARD_EXPORT");
        params.put("cutoff", NOW.minusSeconds(3600));
        params.put("afterBindingId", afterBindingId);
        params.put("limit", 20);
        return configuration.getMappedStatement(
                        FileBindingMapper.class.getName() + ".findActiveByBizTypeBefore"
                )
                .getBoundSql(params);
    }

    private static String normalize(String sql) {
        return sql.replaceAll("\\s+", " ").trim().toLowerCase(java.util.Locale.ROOT);
    }

    @SuppressWarnings("unused")
    private static FileAsset asset(Long fileId) {
        return FileAsset.availableDirect(
                fileId,
                TENANT_ID,
                "FILE-" + fileId,
                "export.csv",
                "text/csv",
                "csv",
                10L,
                "a".repeat(64),
                "local",
                "bucket",
                "tenant/FILE-" + fileId + ".csv",
                "idem-" + fileId,
                FileSensitivityLevel.INTERNAL,
                FileActorType.SYS_USER,
                17L,
                NOW);
    }

    private static FileBindingEntity bindingEntity(
            Long id,
            Long tenantId,
            String bizType,
            String bizId,
            Instant boundAt,
            Instant unboundAt
    ) {
        FileBindingEntity entity = new FileBindingEntity();
        entity.setSourceAppId(1L);
        entity.setId(id);
        entity.setTenantId(tenantId);
        entity.setFileId(100L + id);
        entity.setBizType(bizType);
        entity.setBizId(bizId);
        entity.setBizRole("csv");
        entity.setVisibility(FileVisibility.INTERNAL.name());
        entity.setSortOrder(0);
        entity.setBoundByType(FileActorType.SYS_USER.name());
        entity.setBoundById(17L);
        entity.setBoundAt(boundAt);
        entity.setUnboundAt(unboundAt);
        return entity;
    }
}
