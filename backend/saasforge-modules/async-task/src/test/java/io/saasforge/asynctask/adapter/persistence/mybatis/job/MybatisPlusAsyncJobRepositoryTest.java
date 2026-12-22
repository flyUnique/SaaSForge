package io.saasforge.asynctask.adapter.persistence.mybatis.job;

import com.baomidou.mybatisplus.core.conditions.SharedString;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobRunnableCursor;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.security.PrincipalType;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisPlusAsyncJobRepositoryTest {

    @BeforeAll
    static void initializeTableMetadata() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new Configuration(), "async-job-repository-test"),
                AsyncJobEntity.class
        );
    }

    @Test
    void insertsConvertedJobThroughMapper() {
        AsyncJobMapper mapper = mock(AsyncJobMapper.class);
        MybatisPlusAsyncJobRepository repository = new MybatisPlusAsyncJobRepository(
                mapper,
                new tools.jackson.databind.json.JsonMapper()
        , mock(MybatisAsyncJobDeletion.class));

        repository.insert(waitingInputJob());

        ArgumentCaptor<AsyncJobEntity> entityCaptor = ArgumentCaptor.forClass(AsyncJobEntity.class);
        verify(mapper).insert(entityCaptor.capture());
        AsyncJobEntity inserted = entityCaptor.getValue();
        assertThat(inserted.getJobId()).isEqualTo(9001L);
        assertThat(inserted.getTenantId()).isEqualTo(2L);
        assertThat(inserted.getRequestedByType()).isEqualTo("SYS_USER");
        assertThat(inserted.getRequestedById()).isEqualTo(7001L);
        assertThat(inserted.getStatus()).isEqualTo(AsyncJobStatus.WAITING_INPUT.name());
        assertThat(inserted.getProgressDescription()).isEqualTo("waiting for import source");
        assertThat(inserted.getPayload()).contains("\"templateVersionId\":\"3001\"");
    }

    @Test
    void propagatesDuplicateKeyPersistenceConflictFromMapperInsert() {
        AsyncJobMapper mapper = mock(AsyncJobMapper.class);
        DuplicateKeyException conflict = new DuplicateKeyException("duplicate async job");
        when(mapper.insert(any(AsyncJobEntity.class))).thenThrow(conflict);
        MybatisPlusAsyncJobRepository repository = new MybatisPlusAsyncJobRepository(
                mapper,
                new tools.jackson.databind.json.JsonMapper()
        , mock(MybatisAsyncJobDeletion.class));

        Throwable thrown = catchThrowable(() -> repository.insert(waitingInputJob()));

        assertThat(thrown).isSameAs(conflict);
        verify(mapper).insert(any(AsyncJobEntity.class));
    }

    @Test
    void rejectsCancellationRequestUpdateWhenVersionDoesNotMatch() {
        AsyncJobMapper mapper = mock(AsyncJobMapper.class);
        when(mapper.update(any(AsyncJobEntity.class), any(LambdaQueryWrapper.class))).thenReturn(0);
        MybatisPlusAsyncJobRepository repository = new MybatisPlusAsyncJobRepository(mapper, new tools.jackson.databind.json.JsonMapper(), mock(MybatisAsyncJobDeletion.class));
        Instant cancellationRequestedAt = Instant.parse("2026-08-23T15:05:00Z");
        AsyncJob job = runningJob(cancellationRequestedAt);

        boolean updated = repository.updateIfVersionMatches(job, 3);

        ArgumentCaptor<AsyncJobEntity> entityCaptor = ArgumentCaptor.forClass(AsyncJobEntity.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<AsyncJobEntity>> queryCaptor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(mapper).update(entityCaptor.capture(), queryCaptor.capture());
        assertThat(updated).isFalse();
        assertThat(entityCaptor.getValue().getCancellationRequestedAt()).isEqualTo(cancellationRequestedAt);
        LambdaUpdateWrapper<AsyncJobEntity> wrapper = queryCaptor.getValue();
        assertThat(wrapper.getSqlSegment()).contains("tenant_id", "job_id", "version_no");
        assertThat(wrapper.getParamNameValuePairs()).containsValues(2L, 9001L, 3L);
    }

    @Test
    void findByIdForUpdateAddsDatabaseRowLockClause() {
        AsyncJobMapper mapper = mock(AsyncJobMapper.class);
        AsyncJobEntityConverter converter = mock(AsyncJobEntityConverter.class);
        MybatisPlusAsyncJobRepository repository = new MybatisPlusAsyncJobRepository(mapper, converter, mock(MybatisAsyncJobDeletion.class));
        when(mapper.selectOne(any())).thenReturn(null);

        repository.findByIdForUpdate(7L, 9001L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<AsyncJobEntity>> queryCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectOne(queryCaptor.capture());
        SharedString lastSql = (SharedString) ReflectionTestUtils.getField(queryCaptor.getValue(), "lastSql");
        assertThat(lastSql).isNotNull();
        assertThat(lastSql.getStringValue()).isEqualTo(" FOR UPDATE");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void runnableKeysetPageUsesTheCompleteStablePriorityCursor() {
        AsyncJobMapper mapper = mock(AsyncJobMapper.class);
        Page<AsyncJobEntity> selected = new Page<>(1, 64);
        selected.setRecords(List.of());
        when(mapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(selected);
        MybatisPlusAsyncJobRepository repository = new MybatisPlusAsyncJobRepository(mapper, new tools.jackson.databind.json.JsonMapper(), mock(MybatisAsyncJobDeletion.class));
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        Instant nextRunAt = now.minusSeconds(2);
        Instant createdAt = now.minusSeconds(10);

        repository.findRunnableAfter(
                now,
                new AsyncJobRunnableCursor(7, nextRunAt, createdAt, 9001L),
                64
        );

        ArgumentCaptor<LambdaQueryWrapper<AsyncJobEntity>> queryCaptor =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectPage(any(Page.class), queryCaptor.capture());
        LambdaQueryWrapper<AsyncJobEntity> wrapper = queryCaptor.getValue();
        String sqlSegment = wrapper.getSqlSegment().replace(" ", "");
        assertThat(wrapper.getParamNameValuePairs()).containsValues(
                AsyncJobStatus.PENDING.name(),
                AsyncJobStatus.WAITING_RETRY.name(),
                now,
                7,
                nextRunAt,
                createdAt,
                9001L
        );
        assertThat(sqlSegment)
                .contains("priority")
                .contains("next_run_at")
                .contains("created_at")
                .contains("job_id")
                .doesNotContain("WITH")
                .endsWith("ORDERBYpriorityDESC,next_run_atASC,created_atASC,job_idASC");
    }

    @Test
    void latestBusinessAttemptUsesEveryTrustedReferenceAndStableNewestFirstOrder() {
        AsyncJobMapper mapper = mock(AsyncJobMapper.class);
        when(mapper.selectOne(any())).thenReturn(null);
        MybatisPlusAsyncJobRepository repository = new MybatisPlusAsyncJobRepository(
                mapper,
                new tools.jackson.databind.json.JsonMapper()
        , mock(MybatisAsyncJobDeletion.class));

        repository.findLatestByBusinessReference(
                2L,
                21L,
                "contract_template_preview",
                "CONTRACT_TEMPLATE_PREVIEW",
                "ctpr-input-hash"
        );

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<AsyncJobEntity>> queryCaptor =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectOne(queryCaptor.capture());
        LambdaQueryWrapper<AsyncJobEntity> wrapper = queryCaptor.getValue();
        String sqlSegment = wrapper.getSqlSegment().replace(" ", "");
        assertThat(wrapper.getParamNameValuePairs()).containsValues(
                2L,
                21L,
                "contract_template_preview",
                "CONTRACT_TEMPLATE_PREVIEW",
                "ctpr-input-hash"
        );
        assertThat(sqlSegment)
                .contains("tenant_id")
                .contains("source_app_id")
                .contains("job_type")
                .contains("biz_type")
                .contains("biz_id")
                .doesNotContain("payload")
                .doesNotContain("WITH")
                .endsWith("ORDERBYcreated_atDESC,job_idDESCLIMIT1");
        SharedString lastSql = (SharedString) ReflectionTestUtils.getField(wrapper, "lastSql");
        assertThat(lastSql).isNotNull();
        assertThat(lastSql.getStringValue()).isEqualTo(" LIMIT 1");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void pageAlwaysPredicatesTenantAppliesFiltersAndUsesStableNewestFirstOrder() {
        AsyncJobMapper mapper = mock(AsyncJobMapper.class);
        Page<AsyncJobEntity> selected = new Page<>(2, 25);
        selected.setRecords(List.of());
        selected.setTotal(51);
        when(mapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(selected);
        MybatisPlusAsyncJobRepository repository = new MybatisPlusAsyncJobRepository(mapper, new tools.jackson.databind.json.JsonMapper(), mock(MybatisAsyncJobDeletion.class));
        Instant createdFrom = Instant.parse("2026-07-01T00:00:00Z");
        Instant createdTo = Instant.parse("2026-07-15T00:00:00Z");
        AsyncJobPageQuery query = new AsyncJobPageQuery(
                2L,
                21L,
                Set.of("contract_template_preview", "contract_generate"),
                "data_exchange_import",
                "data_exchange_template_version",
                "3001",
                AsyncJobStatus.FAILED,
                PrincipalType.SYS_USER,
                7001L,
                createdFrom,
                createdTo,
                2,
                25
        );

        AsyncJobPage result = repository.page(query);

        ArgumentCaptor<Page<AsyncJobEntity>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        ArgumentCaptor<LambdaQueryWrapper<AsyncJobEntity>> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectPage(pageCaptor.capture(), queryCaptor.capture());
        assertThat(pageCaptor.getValue().getCurrent()).isEqualTo(2);
        assertThat(pageCaptor.getValue().getSize()).isEqualTo(25);
        assertThat(result.total()).isEqualTo(51);
        assertThat(result.pageNo()).isEqualTo(2);
        assertThat(result.pageSize()).isEqualTo(25);
        LambdaQueryWrapper<AsyncJobEntity> wrapper = queryCaptor.getValue();
        String sqlSegment = wrapper.getSqlSegment().replace(" ", "");
        assertThat(wrapper.getParamNameValuePairs()).containsValues(
                2L,
                21L,
                "contract_template_preview",
                "contract_generate",
                "data_exchange_import",
                "data_exchange_template_version",
                "3001",
                AsyncJobStatus.FAILED.name(),
                PrincipalType.SYS_USER.name(),
                7001L,
                createdFrom,
                createdTo
        );
        assertThat(sqlSegment)
                .contains("tenant_id")
                .contains("source_app_id")
                .contains("job_typeNOTIN")
                .contains("job_type")
                .contains("biz_type")
                .contains("biz_id")
                .contains("status")
                .contains("requested_by_type")
                .contains("requested_by_id")
                .contains("created_at")
                .doesNotContain("WITH")
                .endsWith("ORDERBYcreated_atDESC,job_idDESC");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void pageByJobTypesAppliesTenantTypeSetFiltersAndStableNewestFirstOrder() {
        AsyncJobMapper mapper = mock(AsyncJobMapper.class);
        Page<AsyncJobEntity> selected = new Page<>(1, 10);
        selected.setRecords(List.of());
        selected.setTotal(2);
        when(mapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(selected);
        MybatisPlusAsyncJobRepository repository = new MybatisPlusAsyncJobRepository(mapper, new tools.jackson.databind.json.JsonMapper(), mock(MybatisAsyncJobDeletion.class));
        AsyncJobPageQuery query = new AsyncJobPageQuery(
                2L,
                null,
                null,
                null,
                AsyncJobStatus.SUCCEEDED,
                null,
                null,
                null,
                null,
                1,
                10
        );

        AsyncJobPage result = repository.pageByJobTypes(
                query,
                Set.of("data_exchange_import", "data_exchange_export")
        );

        ArgumentCaptor<Page<AsyncJobEntity>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        ArgumentCaptor<LambdaQueryWrapper<AsyncJobEntity>> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectPage(pageCaptor.capture(), queryCaptor.capture());
        assertThat(pageCaptor.getValue().getCurrent()).isEqualTo(1);
        assertThat(pageCaptor.getValue().getSize()).isEqualTo(10);
        assertThat(result.total()).isEqualTo(2);
        LambdaQueryWrapper<AsyncJobEntity> wrapper = queryCaptor.getValue();
        String sqlSegment = wrapper.getSqlSegment().replace(" ", "");
        assertThat(wrapper.getParamNameValuePairs()).containsValues(
                2L,
                "data_exchange_import",
                "data_exchange_export",
                AsyncJobStatus.SUCCEEDED.name()
        );
        assertThat(sqlSegment)
                .contains("tenant_id")
                .contains("job_type")
                .contains("status")
                .endsWith("ORDERBYcreated_atDESC,job_idDESC");
    }

    private static AsyncJob waitingInputJob() {
        return AsyncJob.createWaitingInput(
                new SubmitAsyncJobCommand(2L, 1L, "data_exchange_import", "data_exchange_template_version", "3001", Map.of("templateVersionId", "3001"), 3),
                9001L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                "waiting for import source",
                "trace-1",
                Instant.parse("2026-07-15T00:00:00Z")
        );
    }

    private static AsyncJob runningJob(Instant cancellationRequestedAt) {
        Instant createdAt = Instant.parse("2026-08-23T15:00:00Z");
        return AsyncJob.rehydrate(
                2L,
                1L,
                9001L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                "company_register_submit",
                "workflow_instance",
                "workflow-1",
                Map.of(),
                3,
                "idem-1",
                null,
                0,
                null,
                null,
                createdAt,
                List.of(),
                AsyncJobStatus.RUNNING,
                1,
                0,
                "",
                Map.of(),
                null,
                createdAt,
                createdAt,
                null,
                cancellationRequestedAt,
                4,
                cancellationRequestedAt
        );
    }
}
