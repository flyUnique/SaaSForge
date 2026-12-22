package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.file.adapter.persistence.mybatis.FileAssetMapper;
import io.saasforge.file.adapter.persistence.mybatis.FileBindingMapper;
import io.saasforge.file.adapter.persistence.mybatis.MybatisPlusFileRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter;
import io.saasforge.fileparsing.adapter.file.FileParseDebugFileMutationGuard;
import io.saasforge.fileparsing.adapter.file.FileParseDebugSourceContentAdapter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRepository;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeEach;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Shared real PostgreSQL fixture; contains no executable test methods. */
abstract class FileParseDebugCaseLifecyclePostgresSupport extends FileParseDebugSourcePostgresSupport {
    final Map<String, byte[]> objects = new ConcurrentHashMap<>();

    final AtomicLong ids = new AtomicLong(10000);

    PostgresFileParseDebugRepository debug;

    MybatisPlusFileRepository fileRepository;

    FileApplicationService nativeFiles;

    ObjectStoragePort storage;

    FileParseStageReceiptMapper receiptMapper;

    FileParseDebugFileAdapter debugFiles;

    io.saasforge.fileparsing.application.debug.FileParseDebugStagingService staging;

    io.saasforge.fileparsing.port.FileParseDebugStagingRepository stagingRepository;

    io.saasforge.retention.port.RetentionHoldLookup holds=(context,target,ids,now) -> java.util.Set.of();

    Clock stagingClock=Clock.fixed(NOW,ZoneOffset.UTC);

    FileParseDebugCaseService cases;

    FileParseDebugSourceService caseSource;

    io.saasforge.asynctask.port.AsyncJobRepository jobs;

    @BeforeEach void lifecycle() {
        jdbc.execute("truncate file_parse_debug_ocr_call,file_parse_debug_technical_file,file_parse_debug_staging,async_job,file_parse_debug_case_action,file_parse_debug_source_pin,file_parse_debug_run_source,file_parse_debug_run_case,file_parse_debug_run,file_parse_debug_case_revision,file_parse_debug_case,file_binding,file_asset");
        debug = new PostgresFileParseDebugRepository(jdbc,tx,JSON);
        var config = new MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("case-files",new SpringManagedTransactionFactory(),jdbc.getDataSource()));
        config.addMapper(FileParseStageReceiptMapper.class); config.addMapper(FileAssetMapper.class); config.addMapper(FileBindingMapper.class); config.addMapper(io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var jobMapper=session.getMapper(io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper.class);
        jobs=new io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisPlusAsyncJobRepository(jobMapper,JSON,
                new io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion(jobMapper,tx.getTransactionManager(),List.of()));
        fileRepository = new MybatisPlusFileRepository(session.getMapper(FileAssetMapper.class),session.getMapper(FileBindingMapper.class));
        receiptMapper=session.getMapper(FileParseStageReceiptMapper.class);
        storage = mock(ObjectStoragePort.class);
        doAnswer(c -> { var r = (io.saasforge.file.port.PutObjectRequest)c.getArgument(0);
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            objects.put(r.objectKey(),r.inputStream().readAllBytes()); return null; }).when(storage).putObject(any());
        when(storage.openObjectBounded(any(),org.mockito.ArgumentMatchers.anyInt())).thenAnswer(c -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            byte[] b = objects.get(c.getArgument(0));
            if (b == null) throw new IllegalStateException("object absent");
            return new java.io.ByteArrayInputStream(b);
        });
        when(storage.getObject(any())).thenAnswer(c -> { byte[] b=objects.get(c.getArgument(0));
            return new io.saasforge.file.port.GetObjectResponse(c.getArgument(0),files.containsKey(c.getArgument(0)) ? files.get(c.getArgument(0)).contentType() : "application/json",(long)b.length,io.saasforge.common.crypto.Sha256Digests.bytes(b),b); });
        doAnswer(c -> { objects.remove(c.getArgument(0)); return null; }).when(storage).deleteObject(any());
        stagingRepository=new io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugStagingRepository(jdbc);
        nativeFiles = new FileApplicationService(fileRepository,storage,ids::incrementAndGet,() -> "debug-"+ids.incrementAndGet(),
                Clock.fixed(NOW,ZoneOffset.UTC),new FileProperties(),List.of(new FileParseDebugFileMutationGuard(debug),new io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard(stagingRepository,holds,stagingClock)));
        for (var a : List.of(image,raw)) {
            byte[] bytes=files.get(a.fileCode()).bytes();
            var asset=FileAsset.availableDirect(ids.incrementAndGet(),7L,a.fileCode(),a.fileCode()+".json",a.contentType(),"json",
                    a.sizeBytes(),a.checksumSha256(),"test","test",a.fileCode(),"source-"+a.fileCode(),FileSensitivityLevel.NORMAL,FileActorType.SYS_USER,8L,NOW);
            fileRepository.saveAsset(asset); objects.put(a.fileCode(),bytes);
            fileRepository.saveBinding(new FileBinding(ids.incrementAndGet(),7L,10L,asset.fileId(),"FILE_PARSE_REQUEST","100",a.artifactRole().name(),
                    FileVisibility.INTERNAL,0,FileActorType.SYS_USER,8L,NOW,null,null,null,null,null));
        }
        var apps = (io.saasforge.security.AppContextResolver)(id -> context(id,7).appContext());
        var auth = new FileParseDebugAuthorization((scope,requester) -> context(scope.sourceAppId(),scope.tenantId()),requests,
                () -> new FileParseBusinessHandlerRegistry(List.of(handler,otherHandler)),() -> targets);
        caseSource = new FileParseDebugSourceService(requests,inputs,artifacts,groups,relations,receipts,units,preprocess,
                new FileParseDebugSourceContentAdapter(nativeFiles,apps),
                new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugSourceEvidenceAdapter(aiInvocations,new io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec(JSON)),
                targets,auth,new FileParseExpectedChildPlanner(null,null,null,null,JSON));
        stagingRepository=new io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugStagingRepository(jdbc);
        staging=new io.saasforge.fileparsing.application.debug.FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,stagingClock,jobs);
        debugFiles = new FileParseDebugFileAdapter(nativeFiles,tx,stagingClock,staging);
        cases = new FileParseDebugCaseService(debug,caseSource,debugFiles,new FileParseGoldenComparator(),tx,JSON,Clock.fixed(NOW,ZoneOffset.UTC),ids::incrementAndGet);
    }

    io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor cleaner() {
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("file-object-cleanup", new SpringManagedTransactionFactory(), jdbc.getDataSource()));
        config.addMapper(io.saasforge.file.adapter.persistence.mybatis.FileObjectDeletionMapper.class);
        config.addMapper(io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var holdMapper = session.getMapper(io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper.class);
        return new io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor(
                new io.saasforge.file.adapter.persistence.mybatis.MybatisFileObjectDeletionRepository(
                        session.getMapper(io.saasforge.file.adapter.persistence.mybatis.FileObjectDeletionMapper.class)),
                fileRepository, storage, tx.getTransactionManager(),
                new io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard(
                        new io.saasforge.retention.adapter.persistence.mybatis.PostgresRetentionExecutionLock(holdMapper),
                        new io.saasforge.retention.adapter.persistence.mybatis.MybatisPlusDataRetentionHoldRepository(holdMapper),
                        stagingClock, tx.getTransactionManager()));
    }

    io.saasforge.retention.core.RetentionCleanupContext cleanupContext(long app) {
        long jobId = ids.incrementAndGet();
        var now = stagingClock.instant();
        var command = new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L, app,
                "data_retention_cleanup", "DATA_RETENTION", "file-deletion-test", Map.of(), 3,
                "file-deletion-" + jobId, io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED, 0,
                java.time.Duration.ofMinutes(5));
        jobs.insert(io.saasforge.asynctask.core.AsyncJob.create(command, jobId,
                new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER, 9L), null, now));
        assertThat(jobs.claimById(jobId, now)).isPresent();
        return new io.saasforge.retention.core.RetentionCleanupContext(7L, app, jobId, now, now, false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
    }

    static void assertWaitingForLock(java.util.concurrent.Future<?> contender,String table) throws InterruptedException {
        List<String> queries=List.of();
        for(int n=0;n<100 && !contender.isDone();n++) {
            queries=jdbc.queryForList("select query from pg_stat_activity where datname=current_database() and wait_event_type='Lock'",String.class);
            if(!queries.isEmpty()) break; Thread.sleep(20);
        }
        assertThat(queries).isNotEmpty().allSatisfy(query -> assertThat(query).contains(table));
    }

    static void await(java.util.concurrent.CountDownLatch latch) {
        try { if(!latch.await(10,java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("test barrier timed out"); }
        catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
    }

    static class DelegatingFiles implements io.saasforge.fileparsing.port.FileParseDebugFilePort {
        final io.saasforge.fileparsing.port.FileParseDebugFilePort delegate;
        DelegatingFiles(io.saasforge.fileparsing.port.FileParseDebugFilePort delegate) { this.delegate=delegate; }
        public Staged reserveExpected(io.saasforge.security.SecurityContext c,Long owner,Long revision,List<Long> sourceIds,byte[] bytes,int max) { return delegate.reserveExpected(c,owner,revision,sourceIds,bytes,max); }
        public void uploadExpected(io.saasforge.security.SecurityContext c,Staged staged,byte[] bytes) { delegate.uploadExpected(c,staged,bytes); }
        public void lockAndComplete(io.saasforge.security.SecurityContext c,io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource source,Staged expected) { delegate.lockAndComplete(c,source,expected); }
        public List<FileParseDebugRecords.Dependency> lockReferences(io.saasforge.security.SecurityContext c,List<io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource> sources,List<FileParseDebugRecords.Revision> revisions) { return delegate.lockReferences(c,sources,revisions); }
        public void lockForRelease(io.saasforge.security.SecurityContext c,List<String> codes) { delegate.lockForRelease(c,codes); }
        public void discardExpected(io.saasforge.security.SecurityContext c,Staged staged) { delegate.discardExpected(c,staged); }
        public byte[] readExpected(io.saasforge.security.SecurityContext c,FileParseDebugRecords.Revision revision,int max) { return delegate.readExpected(c,revision,max); }
    }
}
