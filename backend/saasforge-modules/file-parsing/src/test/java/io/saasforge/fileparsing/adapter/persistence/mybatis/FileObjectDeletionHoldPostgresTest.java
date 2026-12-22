package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor;
import io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor;
import io.saasforge.retention.application.CreateRetentionHoldCommand;
import io.saasforge.retention.application.DataRetentionProperties;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.application.RetentionPolicyRegistry;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.security.SecurityContext;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/** Actual Golden publication/discard, real Hold service/coordinator and observable object bytes. */
class FileObjectDeletionHoldPostgresTest extends FileParseDebugTerminalRetentionPostgresSupport {
    FileObjectDeletionRetentionContributor cleaner() {
        var config=new com.baomidou.mybatisplus.core.MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new org.apache.ibatis.mapping.Environment("physical",new org.mybatis.spring.transaction.SpringManagedTransactionFactory(),jdbc.getDataSource()));
        config.addMapper(io.saasforge.file.adapter.persistence.mybatis.FileObjectDeletionMapper.class);
        var session=new org.mybatis.spring.SqlSessionTemplate(new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(config));
        return new FileObjectDeletionRetentionContributor(
                new io.saasforge.file.adapter.persistence.mybatis.MybatisFileObjectDeletionRepository(session.getMapper(io.saasforge.file.adapter.persistence.mybatis.FileObjectDeletionMapper.class)),
                fileRepository,storage,tx.getTransactionManager(),
                new io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard(
                        new io.saasforge.retention.adapter.persistence.mybatis.PostgresRetentionExecutionLock(holdMapper),holds,clock,tx.getTransactionManager()));
    }
    RetentionHoldService holdService() {
        var repository=new io.saasforge.retention.adapter.persistence.mybatis.MybatisPlusDataRetentionHoldRepository(holdMapper);
        var policies=new RetentionPolicyRegistry(List.of(cleaner(),
                new InternalFileUploadRetentionContributor(org.mockito.Mockito.mock(io.saasforge.file.port.InternalFileUploadCleanupRepository.class),fileRepository,List.of()),
                new io.saasforge.fileparsing.adapter.retention.FileParseDebugRunRetentionContributor(new io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRetentionRepository(jdbc),cleanup()),
                new io.saasforge.fileparsing.adapter.retention.FileParseDebugExpectedRetentionContributor(new io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRetentionRepository(jdbc),cleanup()),
                new io.saasforge.fileparsing.adapter.retention.FileParseDebugStagingRetentionContributor(stagingRepository,staging)),new DataRetentionProperties());
        return new RetentionHoldService(repository,ids::incrementAndGet,clock,policies,
                new io.saasforge.retention.adapter.persistence.mybatis.PostgresRetentionExecutionLock(holdMapper));
    }
    SecurityContext operator(long app) {
        var current=context(app,1);
        return new SecurityContext(current.tenantContext(),current.appContext(),current.actor(),Set.of(),
                Set.of("maintenance:data-retention:hold"),List.of(),"hold-fixture").withSessionId(90L);
    }
    RetentionCleanupContext cleanupContext(long app) {
        long id=ids.incrementAndGet();
        var command=new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,app,"data_retention_cleanup","DATA_RETENTION","physical-test",
                java.util.Map.of(),3,"physical-test-"+id,io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(5));
        jobs.insert(io.saasforge.asynctask.core.AsyncJob.create(command,id,
                new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,9L),null,clock.instant()));
        assertThat(jobs.claimById(id,clock.instant())).isPresent();
        return new RetentionCleanupContext(7L,app,id,clock.instant(),clock.instant(),false,RetentionResourceScope.APP);
    }
    @ParameterizedTest
    @CsvSource({"true,RUN,false","true,RUN,true","false,STAGING,false","false,STAGING,true",
            "true,FILE,false","true,FILE,true","false,EXPECTED,false","false,EXPECTED,true"})
    void goldenOwnerRetainsHeldFailedDiscardsThroughBothGenericRoutes(boolean owned,String kind,boolean coordinator) {
        if(owned) { terminal(); clock.now=NOW.plus(Duration.ofDays(30)); }
        else { var execution=running(); outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024); clock.now=NOW.plusSeconds(121); }
        doAnswer(call -> { throw new IllegalStateException("physical delete unavailable"); }).when(storage).deleteObject(any());
        if(owned) assertThat(cleanRuns().deletedCount()).isEqualTo(1); else assertThat(sweep().deletedCount()).isEqualTo(2);
        var row=jdbc.queryForMap("select s.id,s.file_id,s.revision_id,a.object_key from file_parse_debug_staging s join file_asset a on a.id=s.file_id where s.run_id=800 and s.role='OUTPUT'");
        long file=((Number)row.get("file_id")).longValue(); String key=(String)row.get("object_key");
        assertThat(jdbc.queryForObject("select status from file_asset where id=?",String.class,file)).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("select state from file_parse_debug_staging where id=?",String.class,row.get("id")))
                .isEqualTo(owned?"OWNED_RECONCILING":"RECONCILING");
        String target=switch(kind) { case "RUN" -> "file-parse-debug-run"; case "STAGING" -> "file-parse-debug-staging"; case "EXPECTED" -> "file-parse-debug-expected"; default -> "file-internal-upload"; };
        long resource=switch(kind) { case "RUN" -> 800L; case "STAGING" -> ((Number)row.get("id")).longValue(); case "EXPECTED" -> ((Number)row.get("revision_id")).longValue(); default -> file; };
        var hold=tx.execute(status -> holdService().create(operator(10),new CreateRetentionHoldCommand(10L,7L,target,resource,"retain failed discard",null)));
        var before=new java.util.HashMap<>(objects);
        doAnswer(call -> { assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); objects.remove(call.getArgument(0)); return null; }).when(storage).deleteObject(any());
        clock.now=clock.now.plusSeconds(3601);
        if(coordinator) assertThat(sweepContributor(cleaner()).failedTargetCount()).isZero();
        else cleaner().apply(cleanupContext(10),RetentionAction.DELETE,List.of(file));
        assertThat(objects.keySet()).isEqualTo(before.keySet());
        before.forEach((object,bytes) -> assertThat(objects.get(object)).containsExactly(bytes));
        assertThat(jdbc.queryForObject("select object_deleted_at from file_asset where id=?",java.sql.Timestamp.class,file)).isNull();
        sweep(); assertThat(objects.get(key)).containsExactly(before.get(key));
        tx.executeWithoutResult(status -> holdService().release(operator(10),hold.id()));
        clock.now=clock.now.plusSeconds(3601); sweep();
        assertThat(objects).doesNotContainKey(key);
        assertThat(jdbc.queryForObject("select object_deleted_at from file_asset where id=?",java.sql.Timestamp.class,file)).isNull();
        assertThat(jdbc.queryForObject("select state from file_parse_debug_staging where id=?",String.class,row.get("id")))
                .isEqualTo(owned?"OWNED_RECONCILING":"RECONCILING");
    }

    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void ordinaryFileHoldUsesEstablishedNamespaceForDirectAndCoordinator(boolean coordinator) {
        var asset=fileRepository.findAssetByCode(7L,image.fileCode()).orElseThrow();
        tx.executeWithoutResult(status -> nativeFiles.deleteInternal(new io.saasforge.file.application.DeleteInternalFilesCommand(7L,"FILE_PARSE_REQUEST","100",Set.of(image.artifactRole().name()),"cleanup"),
                new io.saasforge.file.application.InternalFileExecutionContext(context(10,7).appContext(),"hold-safety:delete")));
        var hold=tx.execute(status -> holdService().create(operator(10),new CreateRetentionHoldCommand(10L,7L,"file-internal-upload",asset.fileId(),"retain ordinary file",null)));
        byte[] before=objects.get(asset.objectKey()); assertThat(before).isNotEmpty();
        if(coordinator) assertThat(sweepContributor(cleaner()).failedTargetCount()).isZero();
        else cleaner().apply(cleanupContext(10),RetentionAction.DELETE,List.of(asset.fileId()));
        assertThat(objects.get(asset.objectKey())).containsExactly(before);
        assertThat(jdbc.queryForObject("select object_deleted_at from file_asset where id=?",java.sql.Timestamp.class,asset.fileId())).isNull();
        tx.executeWithoutResult(status -> holdService().release(operator(10),hold.id()));
        if(coordinator) assertThat(sweepContributor(cleaner()).deletedCount()).isEqualTo(1);
        else assertThat(cleaner().apply(cleanupContext(10),RetentionAction.DELETE,List.of(asset.fileId())).deletedCount()).isEqualTo(1);
        assertThat(objects).doesNotContainKey(asset.objectKey());
        assertThat(jdbc.queryForObject("select object_deleted_at is not null from file_asset where id=?",Boolean.class,asset.fileId())).isTrue();
    }
    io.saasforge.file.domain.FileAsset ordinaryDeleted() {
        var asset=fileRepository.findAssetByCode(7L,image.fileCode()).orElseThrow();
        tx.executeWithoutResult(status -> nativeFiles.deleteInternal(new io.saasforge.file.application.DeleteInternalFilesCommand(7L,"FILE_PARSE_REQUEST","100",Set.of(image.artifactRole().name()),"cleanup"),
                new io.saasforge.file.application.InternalFileExecutionContext(context(10,7).appContext(),"hold-safety:delete")));
        return asset;
    }
    @org.junit.jupiter.api.Test void historicalAppCannotClaimLastDeletingAppsTombstoneOrBypassItsHold() {
        var asset=fileRepository.findAssetByCode(7L,image.fileCode()).orElseThrow();
        fileRepository.saveBinding(new io.saasforge.file.domain.FileBinding(ids.incrementAndGet(),7L,20L,asset.fileId(),"FILE_PARSE_REQUEST","other","INPUT",
                io.saasforge.file.domain.FileVisibility.INTERNAL,0,io.saasforge.file.domain.FileActorType.SYS_USER,8L,NOW,null,null,null,null,null));
        ordinaryDeleted(); assertThat(fileRepository.findAssetById(7L,asset.fileId()).orElseThrow().isAvailable()).isTrue();
        tx.executeWithoutResult(status -> nativeFiles.deleteInternal(new io.saasforge.file.application.DeleteInternalFilesCommand(7L,"FILE_PARSE_REQUEST","other",Set.of("INPUT"),"cleanup"),
                new io.saasforge.file.application.InternalFileExecutionContext(context(20,7).appContext(),"hold-safety:last-owner")));
        var hold=tx.execute(status -> holdService().create(operator(20),new CreateRetentionHoldCommand(20L,7L,"file-internal-upload",asset.fileId(),"retain last owner",null)));
        byte[] bytes=objects.get(asset.objectKey());
        assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).isEmpty();
        assertThat(cleaner().apply(cleanupContext(10),RetentionAction.DELETE,List.of(asset.fileId())).deletedCount()).isZero();
        assertThat(sweepContributor(cleaner()).deletedCount()).isZero();
        assertThat(cleaner().findCandidates(cleanupContext(20),null,100).candidates()).hasSize(1);
        assertThat(cleaner().apply(cleanupContext(20),RetentionAction.DELETE,List.of(asset.fileId())).deletedCount()).isZero();
        assertThat(objects.get(asset.objectKey())).containsExactly(bytes);
        assertThat(jdbc.queryForObject("select object_deleted_at from file_asset where id=?",java.sql.Timestamp.class,asset.fileId())).isNull();
        tx.executeWithoutResult(status -> holdService().release(operator(20),hold.id()));
        assertThat(cleaner().apply(cleanupContext(20),RetentionAction.DELETE,List.of(asset.fileId())).deletedCount()).isEqualTo(1);
        assertThat(objects).doesNotContainKey(asset.objectKey());
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void holdCreationSerializesBeforeDirectOrCoordinatorPhysicalCleanup(boolean coordinator) throws Exception {
        var asset=ordinaryDeleted(); byte[] bytes=objects.get(asset.objectKey());
        var entered=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var holder=pool.submit(() -> tx.execute(status -> {
                var hold=holdService().create(operator(10),new CreateRetentionHoldCommand(10L,7L,"file-internal-upload",asset.fileId(),"concurrent hold",null));
                entered.countDown(); await(release); return hold;
            })); await(entered);
            var removal=pool.submit(() -> coordinator?sweepContributor(cleaner()):cleaner().apply(cleanupContext(10),RetentionAction.DELETE,List.of(asset.fileId())));
            try { assertWaitingForLock(removal,"pg_advisory_xact_lock"); assertThat(objects.get(asset.objectKey())).containsExactly(bytes); }
            finally { release.countDown(); }
            holder.get(10,java.util.concurrent.TimeUnit.SECONDS); removal.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(objects.get(asset.objectKey())).containsExactly(bytes);
        assertThat(jdbc.queryForObject("select object_deleted_at from file_asset where id=?",java.sql.Timestamp.class,asset.fileId())).isNull();
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void physicalIoRetainsHoldLockWhileDatabaseTransactionIsSuspended(boolean coordinator) throws Exception {
        var asset=ordinaryDeleted();
        var entered=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        doAnswer(call -> { assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            entered.countDown(); await(release); objects.remove(call.getArgument(0)); return null;
        }).when(storage).deleteObject(any());
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var removal=pool.submit(() -> coordinator?sweepContributor(cleaner()):cleaner().apply(cleanupContext(10),RetentionAction.DELETE,List.of(asset.fileId())));
            await(entered);
            var holder=pool.submit(() -> tx.execute(status -> holdService().create(operator(10),new CreateRetentionHoldCommand(10L,7L,"file-internal-upload",asset.fileId(),"concurrent hold",null))));
            try { assertWaitingForLock(holder,"pg_advisory_xact_lock"); assertThat(objects).containsKey(asset.objectKey()); }
            finally { release.countDown(); }
            removal.get(10,java.util.concurrent.TimeUnit.SECONDS); holder.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(objects).doesNotContainKey(asset.objectKey());
        assertThat(jdbc.queryForObject("select object_deleted_at is not null from file_asset where id=?",Boolean.class,asset.fileId())).isTrue();
    }

}
