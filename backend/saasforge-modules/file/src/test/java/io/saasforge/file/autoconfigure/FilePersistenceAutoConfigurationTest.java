package io.saasforge.file.autoconfigure;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.file.adapter.persistence.mybatis.FileAssetEntity;
import io.saasforge.file.adapter.persistence.mybatis.FileAssetMapper;
import io.saasforge.file.adapter.persistence.mybatis.FileBindingEntity;
import io.saasforge.file.adapter.persistence.mybatis.FileBindingMapper;
import io.saasforge.file.adapter.persistence.mybatis.MybatisInternalFileUploadCleanupRepository;
import io.saasforge.file.adapter.persistence.mybatis.MybatisPlusFileRepository;
import io.saasforge.file.application.TemporaryFileBindingCandidate;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.InternalFileUploadCleanupRepository;
import io.saasforge.retention.port.RetentionReferenceGuard;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FilePersistenceAutoConfigurationTest {

    @BeforeAll
    static void initializeTableMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(
                new Configuration(),
                "file-repository-test"
        );
        TableInfoHelper.initTableInfo(assistant, FileAssetEntity.class);
        TableInfoHelper.initTableInfo(assistant, FileBindingEntity.class);
    }

    @Test
    void registersRepositoryAndAsyncJobRetentionGuard() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FilePersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean(FileAssetMapper.class, () -> mock(FileAssetMapper.class))
                .withBean(FileBindingMapper.class, () -> mock(FileBindingMapper.class))
                .withBean(io.saasforge.file.adapter.persistence.mybatis.FileObjectDeletionMapper.class, () -> mock(io.saasforge.file.adapter.persistence.mybatis.FileObjectDeletionMapper.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(FileRepository.class);
                    assertThat(context).hasSingleBean(io.saasforge.file.port.FileObjectDeletionRepository.class);
                    assertThat(context.getBean(FileRepository.class)).isInstanceOf(MybatisPlusFileRepository.class);
                    assertThat(context).hasSingleBean(RetentionReferenceGuard.class);
                    assertThat(context).hasSingleBean(InternalFileUploadCleanupRepository.class);
                    assertThat(context.getBean(InternalFileUploadCleanupRepository.class))
                            .isInstanceOf(MybatisInternalFileUploadCleanupRepository.class);
                });
    }

    @Test
    void repositoryDelegatesExactCandidateScopeAndPreservesStableMapperOrder() {
        FileAssetMapper assetMapper = mock(FileAssetMapper.class);
        FileBindingMapper bindingMapper = mock(FileBindingMapper.class);
        MybatisPlusFileRepository repository = new MybatisPlusFileRepository(assetMapper, bindingMapper);
        Instant cutoff = Instant.parse("2026-08-10T08:00:00Z");
        Instant cursorBoundAt = cutoff.minusSeconds(1);
        List<TemporaryFileBindingCandidate> expected = List.of(
                new TemporaryFileBindingCandidate(201L, cursorBoundAt),
                new TemporaryFileBindingCandidate(202L, cursorBoundAt),
                new TemporaryFileBindingCandidate(203L, cutoff)
        );
        when(bindingMapper.findExpiredActiveBindings(101L, 1L, "CONTRACT_TEMPLATE_PREVIEW", "CONTRACT_TEMPLATE_PREVIEW", cutoff, cursorBoundAt, 200L, 3)).thenReturn(expected);

        List<TemporaryFileBindingCandidate> actual = repository.findExpiredActiveBindings(101L, 1L, "CONTRACT_TEMPLATE_PREVIEW", "CONTRACT_TEMPLATE_PREVIEW", cutoff, cursorBoundAt, 200L, 3);

        assertThat(actual).containsExactlyElementsOf(expected);
        verify(bindingMapper).findExpiredActiveBindings(101L, 1L, "CONTRACT_TEMPLATE_PREVIEW", "CONTRACT_TEMPLATE_PREVIEW", cutoff, cursorBoundAt, 200L, 3);
    }

    @Test
    void repositoryRejectsHalfOfTheStableCursorPair() {
        MybatisPlusFileRepository repository = new MybatisPlusFileRepository(
                mock(FileAssetMapper.class),
                mock(FileBindingMapper.class)
        );
        Instant cutoff = Instant.parse("2026-08-10T08:00:00Z");

        assertThatThrownBy(() -> repository.findExpiredActiveBindings(101L, 1L, "PREVIEW", "PREVIEW", cutoff, cutoff.minusSeconds(1), null, 10)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cursor");
        assertThatThrownBy(() -> repository.findExpiredActiveBindings(101L, 1L, "PREVIEW", "PREVIEW", cutoff, null, 200L, 10)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cursor");
    }

    @Test
    void candidateSqlUsesExactActiveScopeCutoffStableCursorAndLimitWithoutCte() {
        BoundSql boundSql = candidateBoundSql(Map.of(
                "tenantId", 101L,
                "bizType", "CONTRACT_TEMPLATE_PREVIEW",
                "bizRole", "CONTRACT_TEMPLATE_PREVIEW",
                "cutoff", Instant.parse("2026-08-10T08:00:00Z"),
                "cursorBoundAt", Instant.parse("2026-08-09T08:00:00Z"),
                "cursorBindingId", 200L,
                "limit", 25
        ));
        String sql = normalize(boundSql.getSql());

        assertThat(sql)
                .startsWith("select id as binding_id, bound_at from file_binding")
                .contains("tenant_id = ?")
                .contains("biz_type = ?")
                .contains("biz_role = ?")
                .contains("unbound_at is null")
                .contains("bound_at <= ?")
                .contains("(bound_at, id) > (?, ?)")
                .contains("order by bound_at asc, id asc")
                .endsWith("limit ?")
                .doesNotContain("with ")
                .doesNotContain("select *");
        assertThat(boundSql.getParameterMappings())
                .extracting(mapping -> mapping.getProperty())
                .containsExactly(
                        "tenantId",
                        "sourceAppId",
                        "bizType",
                        "bizRole",
                        "cutoff",
                        "cursorBoundAt",
                        "cursorBindingId",
                        "limit"
                );
    }

    @Test
    void firstCandidatePageOmitsOnlyTheCursorPredicate() {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", 101L);
        parameters.put("sourceAppId", 1L);
        parameters.put("bizType", "CONTRACT_TEMPLATE_PREVIEW");
        parameters.put("bizRole", "CONTRACT_TEMPLATE_PREVIEW");
        parameters.put("cutoff", Instant.parse("2026-08-10T08:00:00Z"));
        parameters.put("cursorBoundAt", null);
        parameters.put("cursorBindingId", null);
        parameters.put("limit", 25);

        BoundSql boundSql = candidateBoundSql(parameters);

        assertThat(normalize(boundSql.getSql()))
                .contains("bound_at <= ?")
                .contains("order by bound_at asc, id asc")
                .doesNotContain("(bound_at, id) >");
        assertThat(boundSql.getParameterMappings())
                .extracting(mapping -> mapping.getProperty())
                .containsExactly("tenantId", "sourceAppId", "bizType", "bizRole", "cutoff", "limit");
    }

    @Test
    void activeBindingReloadForAFileDoesNotNarrowBusinessTypeOrRole() {
        FileBindingMapper bindingMapper = mock(FileBindingMapper.class);
        when(bindingMapper.selectList(any())).thenReturn(List.of());
        MybatisPlusFileRepository repository = new MybatisPlusFileRepository(
                mock(FileAssetMapper.class),
                bindingMapper
        );

        assertThat(repository.findActiveBindingsByFileId(101L, 1L, 301L)).isEmpty();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<FileBindingEntity>> query = ArgumentCaptor.forClass(Wrapper.class);
        verify(bindingMapper).selectList(query.capture());
        assertThat(normalize(query.getValue().getSqlSegment()))
                .contains("tenant_id")
                .contains("file_id")
                .contains("unbound_at is null")
                .doesNotContain("biz_type")
                .doesNotContain("biz_role");
    }

    @Test
    void lockedReloadsScopeByTenantAndIdWithoutFilteringStaleState() {
        FileAssetMapper assetMapper = mock(FileAssetMapper.class);
        FileBindingMapper bindingMapper = mock(FileBindingMapper.class);
        when(bindingMapper.selectList(any())).thenReturn(List.of());
        when(assetMapper.selectList(any())).thenReturn(List.of());
        MybatisPlusFileRepository repository = new MybatisPlusFileRepository(assetMapper, bindingMapper);

        assertThat(repository.findBindingByIdForUpdate(101L, 1L, 201L)).isEmpty();
        assertThat(repository.findAssetByIdForUpdate(101L, 301L)).isEmpty();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<FileBindingEntity>> bindingQuery = ArgumentCaptor.forClass(Wrapper.class);
        verify(bindingMapper).selectList(bindingQuery.capture());
        assertThat(normalize(bindingQuery.getValue().getSqlSegment()))
                .contains("tenant_id")
                .contains("id")
                .contains("for update")
                .doesNotContain("unbound_at");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<FileAssetEntity>> assetQuery = ArgumentCaptor.forClass(Wrapper.class);
        verify(assetMapper).selectList(assetQuery.capture());
        assertThat(normalize(assetQuery.getValue().getSqlSegment()))
                .contains("tenant_id")
                .contains("id")
                .contains("for update")
                .doesNotContain("deleted_at")
                .doesNotContain("status");
    }

    private static BoundSql candidateBoundSql(Map<String, Object> parameters) {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(FileBindingMapper.class);
        return configuration.getMappedStatement(
                        FileBindingMapper.class.getName() + ".findExpiredActiveBindings"
                )
                .getBoundSql(parameters);
    }

    private static String normalize(String sql) {
        return sql.replaceAll("\\s+", " ").trim().toLowerCase(java.util.Locale.ROOT);
    }
}
