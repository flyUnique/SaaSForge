package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/** Shared real PostgreSQL fixture; contains no executable test methods. */
abstract class FileParseDebugStagingPostgresSupport extends FileParseDebugOutputPostgresSupport {
    final MutableClock clock=new MutableClock();

    io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper holdMapper;

    FileParseDebugStagingPostgresSupport() {
        stagingClock=clock;
        holds=(context,target,ids,now) -> new io.saasforge.retention.adapter.persistence.mybatis.MybatisPlusDataRetentionHoldRepository(holdMapper)
                .heldResourceIds(context,target,ids,now);
    }

    @org.junit.jupiter.api.BeforeEach void retention() {
        var config=new com.baomidou.mybatisplus.core.MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new org.apache.ibatis.mapping.Environment("staging-holds",new org.mybatis.spring.transaction.SpringManagedTransactionFactory(),jdbc.getDataSource()));
        config.addMapper(io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper.class);
        holdMapper=new org.mybatis.spring.SqlSessionTemplate(new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(config))
                .getMapper(io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper.class);
        jdbc.execute("truncate data_retention_hold");
    }

    static final class MutableClock extends java.time.Clock {
        volatile java.time.Instant now=NOW;
        public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
        public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
        public java.time.Instant instant() { return now; }
    }

    io.saasforge.retention.core.RetentionRunSummary sweep() {
        return sweepContributor(new io.saasforge.fileparsing.adapter.retention.FileParseDebugStagingRetentionContributor(stagingRepository,staging));
    }

    io.saasforge.retention.core.RetentionRunSummary sweepContributor(io.saasforge.retention.port.RetentionCleanupContributor contributor) {
        var properties=new io.saasforge.retention.application.DataRetentionProperties();
        var progress=new io.saasforge.retention.adapter.asynctask.AsyncJobRetentionScanProgressStore(jobs,new io.saasforge.asynctask.core.AsyncJobProgressService(jobs,clock),clock);
        long id=ids.incrementAndGet();
        var command=new io.saasforge.asynctask.core.SubmitAsyncJobCommand(1L,10L,"data_retention_cleanup","DATA_RETENTION","test",
                java.util.Map.of(),3,"staging-sweep-"+id,io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofMinutes(5));
        var job=io.saasforge.asynctask.core.AsyncJob.create(command,id,new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,9L),null,clock.instant());
        jobs.insert(job); assertThat(jobs.claimById(id,clock.instant())).isPresent();
        var coordinator=new io.saasforge.retention.application.RetentionCleanupCoordinator(
                new io.saasforge.retention.application.RetentionPolicyRegistry(List.of(contributor),properties),
                (after,limit) -> new io.saasforge.retention.core.RetentionTenantPage(List.of(7L,8L),8L,false),
                tenant -> List.of(10L,20L),holds,List.of(),properties,clock,tx.getTransactionManager(),
                io.saasforge.retention.adapter.metrics.DataRetentionMetrics.noop(),
                new io.saasforge.retention.adapter.persistence.mybatis.PostgresRetentionExecutionLock(holdMapper),progress);
        return coordinator.run(new io.saasforge.retention.core.RetentionRunRequest(false,java.util.Set.of(contributor.resourceTargetCode())),io.saasforge.security.ExecutionScope.APP,10L,id);
    }
}
