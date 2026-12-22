package io.saasforge.asynctask.adapter.persistence.mybatis.job;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncJobTriggerReferencePostgresTest {
    @Test void everyRealClaimAndReloadPreservesTheImmutableLogicalReference() throws Exception {
        try (var database=new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();var source=new DriverManagerDataSource(database.getJdbcUrl(),database.getUsername(),database.getPassword());
            PlatformSchemaFixture.initialize(source);PlatformSchemaFixture.seedScope(source,11L,1L);
            var configuration=new MybatisConfiguration();configuration.addMapper(AsyncJobMapper.class);
            var factory=new MybatisSqlSessionFactoryBean();factory.setDataSource(source);factory.setConfiguration(configuration);
            var mapper=new SqlSessionTemplate(factory.getObject()).getMapper(AsyncJobMapper.class);
            var repository=new MybatisPlusAsyncJobRepository(mapper,JsonMapper.builder().build(),new MybatisAsyncJobDeletion(mapper,new DataSourceTransactionManager(source),List.of()));
            var now=Instant.parse("2026-11-06T00:00:00Z");var jdbc=new JdbcTemplate(source);
            repository.insert(job(101L,now,Duration.ofSeconds(1)));
            assertThat(repository.findById(101L).orElseThrow().triggerReference()).isEqualTo("cluster-a");
            assertThat(repository.claimById(101L,now).orElseThrow().triggerReference()).isEqualTo("cluster-a");
            assertThat(repository.claimRunningTimedOut(now.plusSeconds(2),10)).singleElement().satisfies(job -> assertThat(job.triggerReference()).isEqualTo("cluster-a"));
            repository.insert(job(102L,now.minusSeconds(10),Duration.ofSeconds(1)));
            assertThat(repository.claimQueuedTimedOut(now,10)).singleElement().satisfies(job -> assertThat(job.triggerReference()).isEqualTo("cluster-a"));
            repository.insert(job(103L,now,null));
            assertThat(repository.claimRunnable(now,10)).singleElement().satisfies(job -> assertThat(job.triggerReference()).isEqualTo("cluster-a"));
            repository.insert(job(104L,now.minusSeconds(10),Duration.ofSeconds(1)));
            jdbc.update("update async_job set status='WAITING_CALLBACK' where job_id=104");
            assertThat(repository.claimWaitingTimedOut(AsyncJobStatus.WAITING_CALLBACK,"CALLBACK_TIMEOUT",now,10)).singleElement()
                    .satisfies(job -> assertThat(job.triggerReference()).isEqualTo("cluster-a"));
            assertThatThrownBy(() -> jdbc.update("update async_job set trigger_reference='cluster-b' where job_id=101"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
    }
    private AsyncJob job(Long id,Instant createdAt,Duration timeout) {
        return AsyncJob.create(new SubmitAsyncJobCommand(1L,11L,"fixture-job","fixture","object",Map.of(),3,"key-"+id,AsyncJobTriggerMode.MQ,0,timeout)
                .withTriggerReference("cluster-a"),id,AsyncJobRequester.system(),"trace-"+id,createdAt);
    }
}
