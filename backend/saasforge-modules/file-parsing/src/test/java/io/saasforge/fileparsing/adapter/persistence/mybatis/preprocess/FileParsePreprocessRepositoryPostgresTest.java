package io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseArtifactMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseArtifactRelationMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseInputItemMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseArtifactRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseArtifactRelationRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseInputItemRepository;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class FileParsePreprocessRepositoryPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static final Instant NOW = Instant.parse("2026-10-27T10:00:00Z");
    static final FileParseExecutionScope SCOPE = new FileParseExecutionScope(1L, 10L, 100L);
    static final FileParsePreprocessContext CONTEXT = new FileParsePreprocessContext(SCOPE, 500L, 7);
    static JdbcTemplate jdbc;
    static FileParsePreprocessUnitRepository units;
    static FileParseStageWorkspaceWriter writer;
    static Long sourceId;
    static MybatisFileParseArtifactRepository artifactRepository;
    static MybatisFileParseInputItemRepository inputRepository;
    static DataSourceTransactionManager transactionManager;
    static io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions stageTransactions;
    static final AtomicLong IDS = new AtomicLong(10000);
    @BeforeAll static void initialize() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        jdbc = new JdbcTemplate(source);
        var configuration = new MybatisConfiguration(); configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), source));
        configuration.addMapper(FileParsePreprocessMapper.class); configuration.addMapper(FileParseArtifactMapper.class);
        configuration.addMapper(FileParseArtifactRelationMapper.class); configuration.addMapper(FileParseInputItemMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        var json = new JsonMapper();
        var target = new MybatisFileParsePreprocessUnitRepository(session.getMapper(FileParsePreprocessMapper.class), json, IDS::incrementAndGet);
        transactionManager = new DataSourceTransactionManager(source);
        var advice = new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(target); proxy.addAdvice(advice);
        var stages = new ProxyFactory(new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()); stages.addAdvice(advice);
        stageTransactions = (io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions) stages.getProxy();
        units = (FileParsePreprocessUnitRepository) proxy.getProxy();
        var converter = new FileParsingEntityConverter(json);
        artifactRepository = new MybatisFileParseArtifactRepository(session.getMapper(FileParseArtifactMapper.class), converter);
        inputRepository = new MybatisFileParseInputItemRepository(session.getMapper(FileParseInputItemMapper.class), converter);
        writer = new FileParseStageWorkspaceWriter(artifactRepository,
                new MybatisFileParseArtifactRelationRepository(session.getMapper(FileParseArtifactRelationMapper.class), session.getMapper(FileParseArtifactMapper.class), converter),
                inputRepository,
                mock(FileParseGroupRepository.class), mock(FileParseCandidateItemRepository.class), mock(FileParseIssueRepository.class),
                mock(FileParseCheckpointRepository.class), IDS::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC));
    }
    @BeforeEach void seed() {
        jdbc.execute("truncate file_parse_input_item, file_parse_preprocess_unit_output, file_parse_preprocess_unit, file_parse_artifact_relation, file_parse_artifact, file_parse_stage_receipt, file_parse_request");
        for (long[] values : List.of(new long[]{100,1,10,500}, new long[]{200,1,20,600}, new long[]{300,2,10,700})) {
            jdbc.update("""
                insert into file_parse_request(id,tenant_id,source_app_id,profile_id,profile_version_id,profile_code,business_handler_code,
                    input_file_code,input_digest,biz_type,biz_id,async_job_id,idempotency_key,status,requested_by_type,requested_by_id,created_at,version_no)
                values(?,?,?,1,2,'test','generic','input',?,'GENERIC','x',?,?,'PROCESSING','SYS_USER',88,now(),7)
                """, values[0], values[1], values[2], "a".repeat(64), values[0] + 900, "request-" + values[0]);
            jdbc.update("""
                insert into file_parse_stage_receipt(id,tenant_id,source_app_id,request_id,async_job_id,stage_code,stage_order,
                    processor_code,processor_version,stage_attempt,job_attempt,stage_idempotency_key,execution_target,status,input_digest,
                    input_artifact_refs,output_artifact_refs,safe_metrics,retryable,created_at,version_no,request_generation)
                values(?,?,?,?,?,'PREPROCESS',2,'builtin.document-preprocess','1',1,1,?,'IN_PROCESS','PREPARED',?,
                    '{}'::jsonb,'{}'::jsonb,'{}'::jsonb,false,now(),0,7)
                """, values[3], values[1], values[2], values[0], values[0] + 900, "receipt-" + values[0], "a".repeat(64));
        }
        sourceId = writer.addArtifact(new FileParseArtifactWrite(1L,10L,100L,null,null,FileParseArtifactRole.INPUT,"source","image/png",10,
                "a".repeat(64),0,"page",20,20,true,true,Map.of(),"SYS_USER",88L,null)).artifactId();
    }
    @Test void exactArtifactBatchesRemainScopedToBothAppsTenantsAndRequestsWithoutTruncation() {
        var other=writer.addArtifact(new FileParseArtifactWrite(1L,20L,200L,null,null,FileParseArtifactRole.INPUT,"other","image/png",10,
                "c".repeat(64),0,"page",20,20,true,true,Map.of(),"SYS_USER",99L,null));
        var ids=List.of(sourceId,other.artifactId());
        assertThat(artifactRepository.findByIds(1L,10L,100L,ids)).extracting(io.saasforge.fileparsing.core.workspace.FileParseArtifact::artifactId).containsExactly(sourceId);
        assertThat(artifactRepository.findByIds(1L,20L,200L,ids)).containsExactly(other);
        assertThat(artifactRepository.findByIds(2L,10L,100L,ids)).isEmpty();
        assertThat(artifactRepository.findByIds(1L,10L,200L,ids)).isEmpty();
        assertThat(artifactRepository.findByIds(1L,10L,100L,List.of())).isEmpty();
        assertThatThrownBy(()->artifactRepository.findByIds(1L,10L,100L,List.of(sourceId,sourceId))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->artifactRepository.findByIds(1L,10L,100L,List.of(0L))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void completePublishesArtifactRelationAndSuccessInOneTransactionAndPreservesSuccessfulHistory() {
        var lease = freezeAndClaim();
        var result = units.complete(lease, () -> publish(lease), NOW.plusSeconds(1));
        assertThat(units.findByRequest(SCOPE).getFirst().result()).isEqualTo(result);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit_output", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForMap("select requested_by_type,requested_by_id,execution_ref,lease_token from file_parse_preprocess_unit"))
                .containsEntry("requested_by_type", "SYS_USER").containsEntry("requested_by_id", 88L).containsEntry("lease_token", null);
        jdbc.update("update file_parse_request set version_no=8 where id=100");
        jdbc.update("update file_parse_stage_receipt set request_generation=8 where id=500");
        var reused = units.freezeBatch(new FileParsePreprocessContext(SCOPE, 500L, 8), List.of(plan("page-0")), NOW.plusSeconds(2)).getFirst();
        assertThat(reused.context().generation()).isEqualTo(7);
        assertThat(reused.attempt()).isEqualTo(1);
        assertThat(reused.result().artifact().artifactId()).isEqualTo(result.artifact().artifactId());
    }
    @Test void committedPreprocessPublicationIsVisibleThroughTheExistingSnapshotBoundaryDespiteOuterSessionCache() {
        var plan = new FileParsePreprocessPlan("member", sourceId,"a".repeat(64),null,0,plan("page-0").recipe(),
                FileParseArtifactRole.ARCHIVE_MEMBER,FileParseArtifactRelationType.ARCHIVE_CONTAINS);
        units.freezeBatch(CONTEXT,List.of(plan),NOW);
        var lease = units.claim(CONTEXT,"member",NOW,NOW.plusSeconds(60)).orElseThrow();
        var outer = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        outer.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        outer.executeWithoutResult(status -> {
            assertThat(artifactRepository.findByRequestId(1L,10L,100L)).hasSize(1);
            assertThat(inputRepository.findByRequestId(1L,10L,100L)).isEmpty();
            var result = units.complete(lease, () -> {
                var item = writer.addInputItem(new io.saasforge.fileparsing.core.stage.FileParseInputItemWrite(1L,10L,100L,null,
                        io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind.ARCHIVE_MEMBER,"member",null,"member.png",
                        "image/png",10,"b".repeat(64),"member.png",0,io.saasforge.fileparsing.core.workspace.FileParseInputItemState.INSPECTED,Map.of(),"SYSTEM",null));
                var artifact = writer.addArtifact(new FileParseArtifactWrite(1L,10L,100L,item.inputItemId(),500L,FileParseArtifactRole.ARCHIVE_MEMBER,
                        "member","image/png",10,"b".repeat(64),null,null,null,null,true,true,Map.of(),"SYSTEM",null,lease.executionRef()));
                writer.addArtifactRelation(new FileParseArtifactRelationWrite(1L,10L,100L,sourceId,artifact.artifactId(),FileParseArtifactRelationType.ARCHIVE_CONTAINS,0,"SYSTEM",null,lease.executionRef()));
                return new FileParsePreprocessResult(lease.id(),plan.digest(),7,1,artifact,null,item);
            }, NOW.plusSeconds(1));
            assertThat(artifactRepository.findByRequestId(1L,10L,100L)).hasSize(1);
            assertThat(inputRepository.findByRequestId(1L,10L,100L)).isEmpty();
            assertThat(stageTransactions.readSnapshot(() -> artifactRepository.findByRequestId(1L,10L,100L)))
                    .hasSize(2).extracting(a -> a.artifactId()).contains(result.artifact().artifactId());
            assertThat(stageTransactions.readSnapshot(() -> inputRepository.findByRequestId(1L,10L,100L)))
                    .containsExactly(result.derivedInput());
            assertThat(stageTransactions.readSnapshot(() -> units.findByRequest(SCOPE))).singleElement()
                    .satisfies(unit -> assertThat(unit.result()).isEqualTo(result));
        });
        jdbc.update("delete from file_parse_input_item");
        assertThatThrownBy(() -> units.findByRequest(SCOPE)).isInstanceOf(IllegalStateException.class);
    }
    @Test void sameStagePrepareReadsNewSourceThroughSnapshotBoundaryAfterAnotherUnitPublishes() throws Exception {
        var output = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(10,10,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",output);
        byte[] image = output.toByteArray(); String digest = io.saasforge.common.crypto.Sha256Digests.bytes(image);
        var lease = freezeAndClaim();
        var outer = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        outer.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        outer.executeWithoutResult(status -> {
            assertThat(artifactRepository.findByRequestId(1L,10L,100L)).hasSize(1);
            var prepared = units.complete(lease, () -> {
                var artifact = writer.addArtifact(new FileParseArtifactWrite(1L,10L,100L,null,500L,FileParseArtifactRole.PREPROCESS_PAGE,
                        "first-page","image/png",image.length,digest,0,"page",10,10,true,true,Map.of(),"SYSTEM",null,lease.executionRef()));
                writer.addArtifactRelation(new FileParseArtifactRelationWrite(1L,10L,100L,sourceId,artifact.artifactId(),FileParseArtifactRelationType.IMAGE_NORMALIZED_TO,0,"SYSTEM",null,lease.executionRef()));
                return new FileParsePreprocessResult(lease.id(),lease.plan().digest(),7,1,artifact,FileParseAffineGeometry.scale(20,20,10,10),null);
            },NOW.plusSeconds(1));
            var files = mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class);
            var contents = new java.util.HashMap<String,io.saasforge.fileparsing.port.FileParseArtifactContent>();
            contents.put("first-page",new io.saasforge.fileparsing.port.FileParseArtifactContent("first-page","page.png","image/png",image.length,digest,image));
            org.mockito.Mockito.when(files.readContent(org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
                var command = (io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand)call.getArgument(0);
                return contents.get(command.fileCode());
            });
            org.mockito.Mockito.when(files.storeArtifact(org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
                var command = (io.saasforge.fileparsing.port.StoreFileParseArtifactCommand)call.getArgument(0);
                var stored = new io.saasforge.fileparsing.port.StoredFileParseArtifact("second-page","second.png",command.contentType(),command.bytes().length,io.saasforge.common.crypto.Sha256Digests.bytes(command.bytes()));
                contents.put(stored.fileCode(),new io.saasforge.fileparsing.port.FileParseArtifactContent(stored.fileCode(),stored.safeFilename(),stored.contentType(),stored.sizeBytes(),stored.checksumSha256(),command.bytes()));
                return stored;
            });
            var receipt = mock(io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot.class);
            org.mockito.Mockito.when(receipt.requestId()).thenReturn(100L); org.mockito.Mockito.when(receipt.receiptId()).thenReturn(500L);
            org.mockito.Mockito.when(receipt.requestGeneration()).thenReturn(7L);
            org.mockito.Mockito.when(receipt.stageCode()).thenReturn(io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS);
            var receipts = mock(io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class);
            org.mockito.Mockito.when(receipts.findById(1L,10L,500L)).thenReturn(java.util.Optional.of(receipt));
            var context = mock(io.saasforge.fileparsing.core.stage.FileParseProcessorContext.class);
            org.mockito.Mockito.when(context.tenantId()).thenReturn(1L); org.mockito.Mockito.when(context.sourceAppId()).thenReturn(10L);
            org.mockito.Mockito.when(context.requestId()).thenReturn(100L); org.mockito.Mockito.when(context.stageReceiptId()).thenReturn(500L);
            org.mockito.Mockito.when(context.stageCode()).thenReturn(io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS);
            var workspace = mock(io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView.class);
            org.mockito.Mockito.when(workspace.sourceEvidenceArtifacts()).thenReturn(List.of());
            org.mockito.Mockito.when(context.requireWorkspace()).thenReturn(workspace);
            var operation = new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(new io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer());
            var service = new io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService(units,
                    new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry(List.of(operation)),files,artifactRepository,receipts,writer,Clock.fixed(NOW.plusSeconds(2),ZoneOffset.UTC),stageTransactions);
            var recipe = new FileParsePreprocessRecipe("derived-image","1",List.of(new FileParsePreprocessRecipe.Step(operation.identity(),Map.of("maxWidth",5,"maxHeight",5))));
            var plan = new FileParsePreprocessPlan("derived-image",prepared.artifact().artifactId(),digest,0,0,recipe,FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRelationType.IMAGE_DERIVED_TO);
            var result = service.prepare(context,List.of(plan)).getFirst();
            assertThat(result.artifact().width()).isEqualTo(5);
            assertThat(result.geometry().toSource(5,5)).containsExactly(10,10);
            assertThat(stageTransactions.readSnapshot(() -> artifactRepository.findByRequestId(1L,10L,100L))).hasSize(3);
        });
    }
    @Test void recoveryAttemptRoundTripsWithDigestAndScopedLookupAndCannotBeRebound() {
        var primary = plan("page-0"); units.freezeBatch(CONTEXT, List.of(primary), NOW);
        var relation = new FileParsePreprocessPlan.PdfRecoveryAttempt(primary.unitCode(), primary.digest(), "d".repeat(64), 1);
        var recipe = new FileParsePreprocessRecipe("backup", "1", primary.recipe().steps());
        var backup = new FileParsePreprocessPlan("backup-0", sourceId, primary.inputDigest(), primary.pageIndex(), primary.order(), recipe,
                primary.outputRole(), primary.relationType(), null, relation);
        units.freezeBatch(CONTEXT, List.of(backup), NOW);
        var lease = units.claim(CONTEXT, backup.unitCode(), NOW, NOW.plusSeconds(60)).orElseThrow();
        units.complete(lease, () -> publish(lease), NOW.plusSeconds(1));
        var read = units.findByUnitCode(SCOPE, backup.unitCode()).orElseThrow();
        assertThat(read.plan().recoveryAttempt()).isEqualTo(relation);
        assertThat(read.plan().digest()).isEqualTo(backup.digest());
        assertThat(jdbc.queryForObject("select plan_snapshot #>> '{recoveryAttempt,primaryUnitCode}' from file_parse_preprocess_unit where id=?", String.class, lease.id()))
                .isEqualTo(primary.unitCode());
        assertThat(units.findByUnitCode(new FileParseExecutionScope(1L, 20L, 100L), backup.unitCode())).isEmpty();
        var forged = new FileParsePreprocessPlan(backup.unitCode(), sourceId, primary.inputDigest(), primary.pageIndex(), primary.order(), recipe,
                primary.outputRole(), primary.relationType(), null, new FileParsePreprocessPlan.PdfRecoveryAttempt("another-primary", primary.digest(), "d".repeat(64), 1));
        assertThat(forged.digest()).isNotEqualTo(backup.digest());
        assertThatThrownBy(() -> units.freezeBatch(CONTEXT, List.of(forged), NOW.plusSeconds(2))).isInstanceOf(IllegalStateException.class);
        assertThat(units.findByUnitCode(SCOPE, backup.unitCode()).orElseThrow().plan()).isEqualTo(backup);
        jdbc.update("update file_parse_preprocess_unit set plan_snapshot=jsonb_set(plan_snapshot, '{recoveryAttempt,attemptIndex}', '2'::jsonb) where id=?", lease.id());
        assertThatThrownBy(() -> units.findByUnitCode(SCOPE, backup.unitCode())).hasMessageContaining("plan digest mismatch");
    }

    @Test void cumulativeFrozenBudgetIsEnforcedAtomicallyEvenWhenTwoUnitsWereAlreadyClaimed() {
        var first = plan("first");
        first = new FileParsePreprocessPlan(first.unitCode(),first.sourceArtifactId(),first.inputDigest(),first.pageIndex(),0,
                first.recipe(),first.outputRole(),first.relationType(),100L);
        var second = new FileParsePreprocessPlan("second",sourceId,"a".repeat(64),0,1,first.recipe(),first.outputRole(),first.relationType(),100L);
        units.freezeBatch(CONTEXT,List.of(first,second),NOW);
        var one = units.claim(CONTEXT,"first",NOW,NOW.plusSeconds(60)).orElseThrow();
        var two = units.claim(CONTEXT,"second",NOW,NOW.plusSeconds(60)).orElseThrow();
        units.complete(one,() -> publish(one,75),NOW.plusSeconds(1));
        assertThatThrownBy(() -> units.complete(two,() -> publish(two,75),NOW.plusSeconds(2)))
                .isInstanceOf(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.class)
                .hasMessage("FILE_PARSE_PREPROCESS_BATCH_BYTE_LIMIT");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit_output",Integer.class)).isEqualTo(1);
        assertThat(units.findByRequest(SCOPE)).allSatisfy(unit -> assertThat(unit.plan().maximumBatchOutputBytes()).isEqualTo(100));
    }
    @Test void typedFailureIsAtomicAndSameCodeCannotReclassifyAuthorizationAsRecoverable() {
        var lease = freezeAndClaim();
        var denied = new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(
                io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.AUTHORIZATION, "FILE_PARSE_PDF_RENDER_FAILED", null);
        assertThatThrownBy(() -> new org.springframework.transaction.support.TransactionTemplate(transactionManager).execute(status -> {
            assertThat(units.fail(lease, denied, NOW.plusSeconds(1))).isTrue();
            throw new IllegalStateException("rollback failure fact");
        })).hasMessage("rollback failure fact");
        assertThat(units.findByRequest(SCOPE).getFirst().state()).isEqualTo(FileParsePreprocessUnit.State.RUNNING);
        assertThat(units.fail(lease, denied, NOW.plusSeconds(1))).isTrue();
        var recorded = units.findByRequest(SCOPE).getFirst();
        assertThat(recorded.failureKind()).isEqualTo(denied.kind());
        assertThat(recorded.safeErrorCode()).isEqualTo(denied.code());
        assertThat(recorded.retryable()).isFalse();
        assertThatThrownBy(() -> jdbc.update("update file_parse_preprocess_unit set retryable=true where id=?", lease.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test void rollbackLeavesNoFormalArtifactAndLeaseCanBeFailedAndRetried() {
        var lease = freezeAndClaim();
        assertThatThrownBy(() -> units.complete(lease, () -> { publish(lease); throw new IllegalStateException("storage transaction failure"); }, NOW.plusSeconds(1)))
                .hasMessage("storage transaction failure");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact_relation", Integer.class)).isZero();
        assertThat(units.fail(lease,new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.TEMPORARY,"RETRY",null),NOW.plusSeconds(2))).isTrue();
        var retry = units.claim(CONTEXT,"page-0",NOW.plusSeconds(3),NOW.plusSeconds(60)).orElseThrow();
        assertThat(retry.attempt()).isEqualTo(2);
        assertThat(retry.failureKind()).isNull();
        assertThat(units.fail(lease, new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(
                io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.FONT_RENDER, "FILE_PARSE_PDF_RENDER_FAILED", null), NOW.plusSeconds(4))).isFalse();
        assertThatThrownBy(() -> units.complete(lease, () -> publish(lease), NOW.plusSeconds(4))).isInstanceOf(IllegalStateException.class);
        assertThat(units.complete(retry, () -> publish(retry), NOW.plusSeconds(4)).attempt()).isEqualTo(2);
    }
    @Test void rejectsCrossAppTenantSourceAndBatchMutationWithoutPartialFreeze() {
        assertThatThrownBy(() -> units.freezeBatch(new FileParsePreprocessContext(new FileParseExecutionScope(1L,20L,200L),600L,7),List.of(plan("page-0")),NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> units.freezeBatch(new FileParsePreprocessContext(new FileParseExecutionScope(2L,10L,300L),700L,7),List.of(plan("page-0")),NOW))
                .isInstanceOf(IllegalArgumentException.class);
        var wrong = new FileParsePreprocessPlan("page-1", sourceId,"b".repeat(64),1,1,plan("page-0").recipe(),FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRelationType.IMAGE_NORMALIZED_TO);
        assertThatThrownBy(() -> units.freezeBatch(CONTEXT,List.of(plan("page-0"),wrong),NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThat(units.findByRequest(SCOPE)).isEmpty();
        units.freezeBatch(CONTEXT,List.of(plan("page-0")),NOW);
        assertThatThrownBy(() -> units.freezeBatch(CONTEXT,List.of(plan("page-0"),plan("page-1")),NOW)).isInstanceOf(IllegalStateException.class);
    }
    @Test void separateAppsPersistIndependentSameNamedPlansWithoutDefaultScope() {
        var otherScope = new FileParseExecutionScope(1L,20L,200L);
        var otherContext = new FileParsePreprocessContext(otherScope,600L,7);
        var otherSource = writer.addArtifact(new FileParseArtifactWrite(1L,20L,200L,null,null,FileParseArtifactRole.INPUT,"other","image/png",10,
                "c".repeat(64),0,"page",20,20,true,true,Map.of(),"SYS_USER",99L,null));
        var otherPlan = new FileParsePreprocessPlan("page-0",otherSource.artifactId(),"c".repeat(64),0,0,plan("page-0").recipe(),FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRelationType.IMAGE_NORMALIZED_TO);
        freezeAndClaim(); units.freezeBatch(otherContext,List.of(otherPlan),NOW);
        assertThat(units.claim(otherContext,"page-0",NOW,NOW.plusSeconds(60))).isPresent();
        assertThat(units.findByRequest(otherScope)).singleElement().satisfies(unit -> assertThat(unit.plan().sourceArtifactId()).isEqualTo(otherSource.artifactId()));
        assertThat(units.findByRequest(SCOPE)).singleElement().satisfies(unit -> assertThat(unit.plan().sourceArtifactId()).isEqualTo(sourceId));
        assertThat(units.findByRequest(new FileParseExecutionScope(1L,20L,100L))).isEmpty();
        assertThat(units.findByRequest(new FileParseExecutionScope(2L,20L,200L))).isEmpty();
    }
    @Test void cancellationExpiredReceiptGenerationAndOldLeaseCannotPublish() {
        var lease = freezeAndClaim();
        jdbc.update("update file_parse_request set version_no=8 where id=100");
        assertThatThrownBy(() -> units.complete(lease, () -> publish(lease),NOW.plusSeconds(1))).isInstanceOf(IllegalStateException.class);
        jdbc.update("update file_parse_request set version_no=7 where id=100");
        assertThatThrownBy(() -> units.complete(lease, () -> publish(lease),NOW.plusSeconds(61))).isInstanceOf(IllegalStateException.class);
        jdbc.update("update file_parse_stage_receipt set status='FAILED' where id=500");
        assertThatThrownBy(() -> units.complete(lease, () -> publish(lease),NOW.plusSeconds(1))).isInstanceOf(IllegalStateException.class);
        jdbc.update("update file_parse_stage_receipt set status='PREPARED' where id=500");
        jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
        assertThatThrownBy(() -> units.complete(lease, () -> publish(lease),NOW.plusSeconds(1))).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact", Integer.class)).isEqualTo(1);
    }
    @Test void outputLossDigestTamperAndProvenanceLossRejectSuccessfulReuse() {
        var lease = freezeAndClaim(); var result = units.complete(lease, () -> publish(lease),NOW.plusSeconds(1));
        jdbc.update("update file_parse_artifact set checksum_sha256=? where artifact_id=?", "c".repeat(64), result.artifact().artifactId());
        assertThatThrownBy(() -> units.findByRequest(SCOPE)).isInstanceOf(IllegalStateException.class);
        jdbc.update("update file_parse_artifact set checksum_sha256=? where artifact_id=?", "b".repeat(64), result.artifact().artifactId());
        jdbc.update("update file_parse_artifact set width=11 where artifact_id=?", result.artifact().artifactId());
        assertThatThrownBy(() -> units.findByRequest(SCOPE)).isInstanceOf(IllegalStateException.class);
        jdbc.update("update file_parse_artifact set width=10,safe_summary='{\"tampered\":true}'::jsonb where artifact_id=?", result.artifact().artifactId());
        assertThatThrownBy(() -> units.findByRequest(SCOPE)).isInstanceOf(IllegalStateException.class);
        jdbc.update("update file_parse_artifact set safe_summary='{}'::jsonb where artifact_id=?", result.artifact().artifactId());
        jdbc.update("update file_parse_preprocess_unit_output set checksum_sha256=?", "d".repeat(64));
        assertThatThrownBy(() -> units.findByRequest(SCOPE)).isInstanceOf(IllegalStateException.class);
        jdbc.update("update file_parse_preprocess_unit_output set checksum_sha256=?", "b".repeat(64));
        jdbc.update("delete from file_parse_artifact_relation where child_artifact_id=?", result.artifact().artifactId());
        assertThatThrownBy(() -> units.findByRequest(SCOPE)).isInstanceOf(IllegalStateException.class);
    }
    @Test void deferReleasesOnlyCurrentLeaseAndWaitsUntilDeclaredTime() {
        var lease = freezeAndClaim();
        assertThat(units.defer(lease,"RESOURCE_WAIT",NOW.plusSeconds(10),NOW.plusSeconds(1))).isTrue();
        assertThat(units.claim(CONTEXT,"page-0",NOW.plusSeconds(2),NOW.plusSeconds(60))).isEmpty();
        assertThat(units.claim(CONTEXT,"page-0",NOW.plusSeconds(11),NOW.plusSeconds(60))).isPresent();
        assertThat(units.defer(lease,"RESOURCE_WAIT",NOW.plusSeconds(20),NOW.plusSeconds(12))).isFalse();
    }
    @Test void fullSchemaHasZeroForeignKeysAndProcessTablesAreTenantScoped() {
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where table_name in ('file_parse_preprocess_unit','file_parse_preprocess_unit_output') and column_name in ('tenant_id','source_app_id') and is_nullable='NO'",Integer.class)).isEqualTo(4);
    }
    @Test void exactDebugSourceQueryReturnsActualOutputRowAndRejectsDeletedOutput() {
        var lease = freezeAndClaim();
        var result = units.complete(lease, () -> publish(lease), NOW.plusSeconds(1));
        var restored = units.findByOutputArtifactId(SCOPE,result.artifact().artifactId()).orElseThrow();
        assertThat(restored.id()).isEqualTo(lease.id());
        var output = units.findOutputs(SCOPE,lease.id()).getFirst();
        assertThat(output.outputId()).isEqualTo(jdbc.queryForObject("select id from file_parse_preprocess_unit_output where unit_id=?",Long.class,lease.id()));
        assertThat(output.artifactId()).isEqualTo(result.artifact().artifactId());
        assertThat(units.findByOutputArtifactId(new FileParseExecutionScope(1L,20L,100L),result.artifact().artifactId())).isEmpty();
        assertThat(units.findOutputs(new FileParseExecutionScope(2L,10L,100L),lease.id())).isEmpty();
        jdbc.update("delete from file_parse_preprocess_unit_output where unit_id=?",lease.id());
        assertThatThrownBy(() -> units.findByOutputArtifactId(SCOPE,result.artifact().artifactId())).isInstanceOf(IllegalStateException.class);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"10,100,500", "20,200,600"})
    void fractionalPdfPagesPublishAndRestoreExactProvenanceWithinEachApp(long appId, long requestId, long receiptId) throws Exception {
        var scope = new FileParseExecutionScope(1L, appId, requestId);
        var results = publishFractionalPdf(scope, receiptId);
        assertThat(results).hasSize(2);
        for (int page = 0; page < 2; page++) {
            var result = results.get(page);
            var restored = units.findByOutputArtifactId(scope, result.artifact().artifactId()).orElseThrow();
            assertThat(restored.state()).isEqualTo(FileParsePreprocessUnit.State.SUCCEEDED);
            assertThat(restored.attempt()).isEqualTo(1);
            assertThat(restored.result().artifact().pageIndex()).isEqualTo(page);
            assertThat(restored.result().artifact().checksumSha256()).isEqualTo(result.artifact().checksumSha256());
            assertThat(restored.result().artifact().producedByType()).isEqualTo("SYSTEM");
            assertThat(restored.result().artifact().producedById()).isNull();
            assertThat(restored.result().artifact().producedByRef()).isEqualTo(restored.executionRef());
            assertThat(io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(new JsonMapper()
                    .valueToTree(restored.result().artifact().safeSummary()).path("pdfPageBox")))
                    .isEqualTo("[0,0,576,364.8,0,0,576,364.8,0,1]");
            units.verifyPublishedResult(scope, restored.plan(), restored.result(), restored.executionRef());
            assertThat(units.findOutputs(scope, restored.id())).singleElement().satisfies(output -> {
                assertThat(output.artifactId()).isEqualTo(result.artifact().artifactId());
                assertThat(output.checksumSha256()).isEqualTo(result.artifact().checksumSha256());
            });
            assertThat(units.findByOutputArtifactId(new FileParseExecutionScope(1L, appId == 10 ? 20L : 10L, requestId),
                    result.artifact().artifactId())).isEmpty();
            assertThat(units.findOutputs(new FileParseExecutionScope(2L, appId, requestId), restored.id())).isEmpty();
        }
    }

    @Test void fractionalPdfSummaryTamperStillRejectsPublishedSourceReplay() throws Exception {
        var result = publishFractionalPdf(SCOPE, 500L).getFirst();
        var restored = units.findByOutputArtifactId(SCOPE, result.artifact().artifactId()).orElseThrow();
        jdbc.update("update file_parse_artifact set safe_summary=jsonb_set(safe_summary,'{pdfPageBox,3}','365'::jsonb) where artifact_id=?",
                result.artifact().artifactId());
        assertThatThrownBy(() -> units.findByOutputArtifactId(SCOPE, result.artifact().artifactId()))
                .hasMessage("preprocessing output or provenance missing");
        assertThatThrownBy(() -> units.verifyPublishedResult(SCOPE, restored.plan(), restored.result(), restored.executionRef()))
                .hasMessage("preprocessing output or provenance missing");
    }

    private List<FileParsePreprocessResult> publishFractionalPdf(FileParseExecutionScope scope, long receiptId) throws Exception {
        byte[] bytes;
        try (var document = new org.apache.pdfbox.pdmodel.PDDocument(); var buffer = new java.io.ByteArrayOutputStream()) {
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(576, 364.8f)));
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(576, 364.8f)));
            document.save(buffer);
            bytes = buffer.toByteArray();
        }
        var digest = io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
        var source = writer.addArtifact(new FileParseArtifactWrite(scope.tenantId(), scope.sourceAppId(), scope.requestId(), null, null,
                FileParseArtifactRole.INPUT, "fractional-pdf", "application/pdf", bytes.length, digest, null, null, null, null,
                false, true, Map.of(), "SYS_USER", 88L, null));
        var operation = new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(false,
                io.saasforge.fileparsing.port.FileParseWorkloadGuard.unlimited());
        var recipe = new FileParsePreprocessRecipe("pdf-pages", "1", List.of(new FileParsePreprocessRecipe.Step(operation.identity(), Map.of("dpi", 96))));
        var plans = java.util.stream.IntStream.range(0, 2).mapToObj(page -> new FileParsePreprocessPlan("fractional-" + page,
                source.artifactId(), digest, page, page, recipe, FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRelationType.PDF_RENDERED_PAGE)).toList();
        var context = new FileParsePreprocessContext(scope, receiptId, 7);
        units.freezeBatch(context, plans, NOW);
        var results = new java.util.ArrayList<FileParsePreprocessResult>();
        for (var plan : plans) {
            var lease = units.claim(context, plan.unitCode(), NOW, NOW.plusSeconds(60)).orElseThrow();
            var output = operation.executeAdmitted(new io.saasforge.fileparsing.port.FileParsePreprocessOperation.Input(bytes, "application/pdf", plan.pageIndex()), Map.of("dpi", 96));
            var stored = new io.saasforge.fileparsing.port.StoredFileParseArtifact("fractional-page-" + plan.pageIndex(), "page.png",
                    output.contentType(), output.bytes().length, io.saasforge.common.crypto.Sha256Digests.bytes(output.bytes()));
            org.assertj.core.api.Assertions.assertThatCode(() -> results.add(units.complete(lease, () -> io.saasforge.fileparsing.application.preprocess.FileParsePreprocessPublication.publish(writer,
                    new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPublicationContext(scope, receiptId, 7, lease.executionRef()),
                    lease, source, stored, output.geometry(), output.metadata()), NOW.plusSeconds(1)))).doesNotThrowAnyException();
        }
        return List.copyOf(results);
    }

    private FileParsePreprocessUnit freezeAndClaim() { units.freezeBatch(CONTEXT,List.of(plan("page-0")),NOW); return units.claim(CONTEXT,"page-0",NOW,NOW.plusSeconds(60)).orElseThrow(); }
    private FileParsePreprocessPlan plan(String code) {
        return new FileParsePreprocessPlan(code,sourceId,"a".repeat(64),0,0,new FileParsePreprocessRecipe("image","1",List.of(
                new FileParsePreprocessRecipe.Step(new FileParsePreprocessIdentity("test.image","1","d".repeat(64)),Map.of()))),
                FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRelationType.IMAGE_NORMALIZED_TO);
    }
    private FileParsePreprocessResult publish(FileParsePreprocessUnit lease) { return publish(lease,10); }
    private FileParsePreprocessResult publish(FileParsePreprocessUnit lease,long size) {
        var artifact = writer.addArtifact(new FileParseArtifactWrite(1L,10L,100L,null,500L,FileParseArtifactRole.PREPROCESS_PAGE,
                "result","image/png",size,"b".repeat(64),0,"page-1",10,10,true,true,Map.of(),"SYSTEM",null,lease.executionRef()));
        writer.addArtifactRelation(new FileParseArtifactRelationWrite(1L,10L,100L,sourceId,artifact.artifactId(),FileParseArtifactRelationType.IMAGE_NORMALIZED_TO,0,"SYSTEM",null,lease.executionRef()));
        return new FileParsePreprocessResult(lease.id(),lease.plan().digest(),lease.context().generation(),lease.attempt(),artifact,FileParseAffineGeometry.scale(20,20,10,10),null);
    }
}
