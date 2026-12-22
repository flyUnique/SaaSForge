package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.debug.FileParseDebugTargetService;
import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseDebugSourceContentPort;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

/** Real native source rows and SQL; object content is the explicit controlled test boundary. */
@Testcontainers(disabledWithoutDocker = true)
class FileParseDebugSourcePostgresTest extends FileParseDebugSourcePostgresSupport {

    @Test void verifiesRealSelectedRawAndStableSourceAcrossReviewChanges() {
        var frozen = service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target));
        assertThat(frozen.artifacts()).extracting(FileParseArtifact::artifactId).containsExactly(101L,103L);
        assertThat(frozen.pinDependencies()).hasSize(9);
        assertThat(frozen.roots()).singleElement().satisfies(root -> {
            assertThat(root.plan()).isEqualTo(rootPlan);
            assertThat(root.replayInputs()).singleElement().satisfies(replay -> assertThat(replay.sourceArtifactIds()).contains(101L));
        });
        jdbc.update("update file_parse_request set status='ACCEPTED',version_no=9 where id=100");
        jdbc.update("update file_parse_group set state='CANDIDATE_READY',version_no=3 where group_id=201");
        assertThat(service.revalidateHttp(context(10,7),frozen,List.of(target)).sourceDigest()).isEqualTo(frozen.sourceDigest());
        assertThat(reads).allSatisfy(read -> { assertThat(read.debugRequester()).isEqualTo(9L); assertThat(read.executionReference()).startsWith("debug-http:session:90"); });
        tx.executeWithoutResult(s -> service.requireMetadataFreshInTransaction(context(10,7),frozen,List.of(target)));
    }
    @Test void scopeRevocationCleanedFileAndCorruptRelationFailClosed() {
        var frozen = service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target));
        assertThatThrownBy(() -> service.prepareHttp(context(20,7),selection(),Mode.RULE_REPLAY,List.of(target))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.prepareHttp(context(10,8),selection(),Mode.RULE_REPLAY,List.of(target))).isInstanceOf(RuntimeException.class);
        jdbc.update("delete from file_parse_artifact_relation where relation_id=501");
        assertThatThrownBy(() -> service.revalidateHttp(context(10,7),frozen,List.of(target))).hasMessageContaining("RELATION");
        files.remove("image");
        assertThatThrownBy(() -> service.revalidateHttp(context(10,7),frozen,List.of(target))).hasMessageContaining("FILE_CLEANED");
        doThrow(new SecurityException("REVOKED")).when(handler).requireAccess(any(),any(),any());
        assertThatThrownBy(() -> service.revalidateHttp(context(10,7),frozen,List.of(target))).hasMessage("REVOKED");
    }
    @Test void wrongReceiptAndResultDigestAreRejected() {
        jdbc.update("update file_parse_stage_receipt set request_id=999 where id=401");
        assertThatThrownBy(() -> service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target))).hasMessageContaining("SCOPE");
        jdbc.update("update file_parse_stage_receipt set request_id=100 where id=401");
        jdbc.update("update file_parse_execution_unit set result_digest=? where unit_code='root'","f".repeat(64));
        assertThatThrownBy(() -> service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target))).isInstanceOf(RuntimeException.class);
    }
    @Test void savedRawMustHaveActualCallIdentityNotJustAProviderLookingJson() {
        jdbc.update("update file_parse_artifact set safe_summary=jsonb_set(safe_summary,'{callIdentity}','\"forged\"') where artifact_id=103");
        assertThatThrownBy(() -> service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target))).hasMessageContaining("CALL_IDENTITY");
    }
    @Test void mismatchedRelationTypeCannotSupplyRawProvenance() {
        jdbc.update("update file_parse_artifact_relation set relation_type='PDF_RENDERED_PAGE' where relation_id=501");
        assertThatThrownBy(() -> service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target))).hasMessageContaining("RELATION");
    }
    @Test void savedProviderSuccessSurvivesContentFailureButWrongAttemptWitnessIsRejected() {
        jdbc.update("delete from file_parse_execution_unit");
        var policies = List.of(Map.of("code","first","processorCode","document.ocr-extract","processorVersion","1","parameters",Map.of(),
                        "quality",Map.of("minimumFieldCount",1),"onContentFailure",List.of("FIELD_MISSING")),
                Map.of("code","second","processorCode","document.ocr-extract","processorVersion","1","parameters",Map.of(),"quality",Map.of("minimumFieldCount",1)));
        var parameters = Map.<String,Object>of("strategies",policies);
        var old = target.definition();
        var definition = new FileParseProfileDefinition(10L,"source","Source",2,"handler",old.inputPolicy(),
                List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"document.strategy-extract","1","IN_PROCESS",1,false,parameters)),
                old.outputSchema(),old.qualityPolicy(),old.reviewPolicy(),old.retentionPolicy());
        var version = new FileParseProfileVersion(32L,target.profileId(),10L,"source",2,"handler",FileParseProfileVersion.Status.PUBLISHED,
                definition.inputPolicy(),definition.stages(),definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
        tx.executeWithoutResult(s -> profiles.savePublishedSnapshot(profiles.findProfile(10L,"source").orElseThrow(),version,FileParseProfilePublication.system(10L,"test-failure-source"),NOW.plusSeconds(1)));
        target = targets.published(context(10,7),32L);
        jdbc.update("update file_parse_request set profile_version_id=32 where id=100");
        rootPlan = new FileParseUnitPlan("root",201L,List.of(101L),32L,"handler","document.strategy-extract","1",parameters,
                FileParseUnitInputDigest.compute(32L,target.originalContentHash(),"document.strategy-extract","1",parameters,List.of(new FileParseUnitInputDigest.Source(101L,image.checksumSha256())),JSON),null,FileParseUnitKind.ROOT,null);
        tx.executeWithoutResult(s -> units.freeze(SCOPE,rootPlan,1,NOW));
        var root = tx.execute(s -> units.claim(SCOPE,"root",1,NOW,NOW.plusSeconds(60)).orElseThrow());
        var strategy = io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.parseFrozenRoot(rootPlan,JSON).getFirst();
        var childPlan = io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.childPlan(rootPlan,strategy,JSON);
        tx.executeWithoutResult(s -> units.freeze(SCOPE,childPlan,1,NOW));
        var child = tx.execute(s -> units.claim(SCOPE,childPlan.unitCode(),1,NOW,NOW.plusSeconds(60)).orElseThrow());
        var unrelated = io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.childPlan(rootPlan,
                io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.parseFrozenRoot(rootPlan,JSON).getLast(),JSON);
        tx.executeWithoutResult(s -> units.freeze(SCOPE,unrelated,1,NOW));
        var unrelatedLease = tx.execute(s -> units.claim(SCOPE,unrelated.unitCode(),1,NOW,NOW.plusSeconds(60)).orElseThrow());
        tx.executeWithoutResult(s -> units.fail(unrelatedLease,io.saasforge.fileparsing.core.flow.FileParseUnitFailure.standard("UNRELATED_FAILED",false),NOW.plusSeconds(1)));
        jdbc.update("update file_parse_execution_unit set plan_snapshot='{}' where unit_code=?",unrelated.unitCode());
        String call = "ocr:" + Sha256Digests.framed("101",image.checksumSha256(),"GENERAL_TEXT",childPlan.unitCode(),"32",CanonicalJson.sha256Hex(JSON.valueToTree(Map.of())));
        jdbc.update("update file_parse_artifact set safe_summary=cast(? as jsonb) where artifact_id=103",JSON.writeValueAsString(Map.of("sourceArtifactId","101","callIdentity",call)));
        var evidence = io.saasforge.fileparsing.core.flow.FileParseContentFailureEvidence.capture(root,child,
                List.of(new io.saasforge.fileparsing.core.quality.FileParseContentProblem(io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING,"REQUIRED_FIELD_MISSING","/value")),
                List.of(new io.saasforge.fileparsing.core.flow.FileParseContentFailureEvidence.ArtifactReference(101L,FileParseArtifactRole.INPUT,image.checksumSha256())),
                List.of(new io.saasforge.fileparsing.core.flow.FileParseContentFailureEvidence.ArtifactReference(103L,FileParseArtifactRole.OCR_RAW,raw.checksumSha256())),List.of(101L),JSON);
        var failure = io.saasforge.fileparsing.core.flow.FileParseUnitFailure.content("FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING",evidence,JSON);
        tx.executeWithoutResult(s -> assertThat(units.fail(child,failure,NOW.plusSeconds(1))).isTrue());
        tx.executeWithoutResult(s -> assertThat(units.fail(root,io.saasforge.fileparsing.core.flow.FileParseUnitFailure.standard("FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING",false),NOW.plusSeconds(1))).isTrue());
        jdbc.update("update file_parse_stage_receipt set status='FAILED',error_code='FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING' where id=401");
        var frozen = service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target));
        assertThat(frozen.pinDependencies()).filteredOn(p -> p.kind() == io.saasforge.fileparsing.core.debug.FileParseDebugRecords.DependencyKind.UNIT).hasSize(2);
        assertThat(CanonicalJson.sha256Hex(JSON.valueToTree(frozen.roots().getFirst().replayInputs().getFirst().producerPlan())))
                .isEqualTo(CanonicalJson.sha256Hex(JSON.valueToTree(childPlan)));
        jdbc.update("update file_parse_execution_unit set attempt=2 where unit_code=?",childPlan.unitCode());
        assertThatThrownBy(() -> service.revalidateHttp(context(10,7),frozen,List.of(target))).isInstanceOf(RuntimeException.class);
    }
    @Test void transformedPageIncludesActualPreprocessOutputAndRejectsWrongSourceGeometry() {
        receipts.save(new FileParseStageReceiptSnapshot(402L,7L,10L,100L,900L,FileParseStageCode.PREPROCESS,1,"builtin.document-preprocess","1",1,1,"prep-receipt",FileParseExecutionTarget.IN_PROCESS,null,FileParseStageReceiptStatus.PREPARED,image.checksumSha256(),null,Map.of(),Map.of(),Map.of(),null,false,null,NOW,null,null,0,1,null,null,null,Map.of(),null));
        var recipe = new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe("image","1",List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(
                io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation.descriptor(),Map.of("maxWidth",2,"maxHeight",3))));
        var plan = new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan("prepared",101L,image.checksumSha256(),0,0,recipe,FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRelationType.IMAGE_NORMALIZED_TO);
        var context = new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext(SCOPE,402L,1);
        tx.executeWithoutResult(s -> preprocess.freezeBatch(context,List.of(plan),NOW));
        var lease = tx.execute(s -> preprocess.claim(context,"prepared",NOW,NOW.plusSeconds(60)).orElseThrow());
        var prepared = new FileParseArtifact(104L,7L,10L,100L,102L,402L,FileParseArtifactRole.PREPROCESS_PAGE,"prepared","image/png",image.sizeBytes(),image.checksumSha256(),0,"1",2,3,true,true,Map.of(),"SYSTEM",null,lease.executionRef(),NOW);
        tx.executeWithoutResult(s -> preprocess.complete(lease,() -> {
            artifacts.save(prepared);
            relations.save(new FileParseArtifactRelation(502L,7L,10L,100L,101L,104L,FileParseArtifactRelationType.IMAGE_NORMALIZED_TO,0,"SYSTEM",null,lease.executionRef(),NOW));
            return new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult(lease.id(),plan.digest(),1,1,prepared,io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(2,3,2,3),null);
        },NOW.plusSeconds(1)));
        files.put("prepared",new FileParseArtifactContent("prepared","prepared.png","image/png",image.sizeBytes(),image.checksumSha256(),files.get("image").bytes()));
        jdbc.update("update file_parse_stage_receipt set status='SUCCEEDED' where id=402");
        jdbc.update("delete from file_parse_execution_unit");
        groups.replaceGroupItems(7L,10L,100L,201L,List.of(new FileParseGroupItem(203L,7L,10L,100L,201L,104L,0,FileParseGroupItemRole.PAGE,"SYS_USER",8L,null,NOW)));
        rootPlan = new FileParseUnitPlan("root",201L,List.of(104L),31L,"handler","document.ocr-extract","1",Map.of(),
                FileParseUnitInputDigest.compute(31L,target.originalContentHash(),"document.ocr-extract","1",Map.of(),List.of(new FileParseUnitInputDigest.Source(104L,image.checksumSha256())),JSON),null,FileParseUnitKind.ROOT,null);
        tx.executeWithoutResult(s -> units.freeze(SCOPE,rootPlan,1,NOW));
        var root = tx.execute(s -> units.claim(SCOPE,"root",1,NOW,NOW.plusSeconds(60)).orElseThrow());
        tx.executeWithoutResult(s -> units.complete(root,JSON.createObjectNode(),CanonicalJson.sha256Hex(JSON.createObjectNode()),List.of(103L),NOW.plusSeconds(1)));
        jdbc.update("update file_parse_artifact_relation set parent_artifact_id=104 where relation_id=501");
        String call = "ocr:" + Sha256Digests.framed("104",image.checksumSha256(),"GENERAL_TEXT","root","31",CanonicalJson.sha256Hex(JSON.valueToTree(Map.of())));
        jdbc.update("update file_parse_artifact set safe_summary=cast(? as jsonb) where artifact_id=103",JSON.writeValueAsString(Map.of("sourceArtifactId","104","callIdentity",call)));
        var selection = new FileParseDebugSourceSelection(100L,List.of(new FileParseDebugSourceSelection.Root(201L,"root",List.of(104L),List.of(103L))));
        var frozen = service.prepareHttp(context(10,7),selection,Mode.RULE_REPLAY,List.of(target));
        assertThat(frozen.pinDependencies()).filteredOn(p -> p.kind() == io.saasforge.fileparsing.core.debug.FileParseDebugRecords.DependencyKind.PREPROCESS_OUTPUT)
                .singleElement().satisfies(pin -> assertThat(pin.dependencyId()).isEqualTo(preprocess.findOutputs(SCOPE,lease.id()).getFirst().outputId()));
        var row = jdbc.queryForObject("select result_payload::text from file_parse_preprocess_unit where id=?",String.class,lease.id());
        var changed = (tools.jackson.databind.node.ObjectNode) JSON.readTree(row);
        ((tools.jackson.databind.node.ObjectNode) changed.path("geometry")).put("sourceWidth",4).put("a",2.0);
        jdbc.update("update file_parse_preprocess_unit set result_payload=cast(? as jsonb),result_digest=? where id=?",JSON.writeValueAsString(changed),CanonicalJson.sha256Hex(changed),lease.id());
        assertThatThrownBy(() -> service.revalidateHttp(context(10,7),frozen,List.of(target))).hasMessageContaining("GEOMETRY");
        var compressed = (tools.jackson.databind.node.ObjectNode) JSON.readTree(row);
        ((tools.jackson.databind.node.ObjectNode) compressed.path("geometry")).put("a",0.5);
        jdbc.update("update file_parse_preprocess_unit set result_payload=cast(? as jsonb),result_digest=? where id=?",JSON.writeValueAsString(compressed),CanonicalJson.sha256Hex(compressed),lease.id());
        assertThatThrownBy(() -> service.revalidateHttp(context(10,7),frozen,List.of(target))).hasMessageContaining("GEOMETRY");
    }
    @Test void realUnitMustMatchItsExactPublishedProcessor() {
        jdbc.update("delete from file_parse_execution_unit");
        var wrong = new FileParseUnitPlan("root",201L,List.of(101L),31L,"handler","document.layout-extract","1",Map.of(),
                FileParseUnitInputDigest.compute(31L,target.originalContentHash(),"document.layout-extract","1",Map.of(),List.of(new FileParseUnitInputDigest.Source(101L,image.checksumSha256())),JSON),null,FileParseUnitKind.ROOT,null);
        tx.executeWithoutResult(s -> units.freeze(SCOPE,wrong,1,NOW));
        var lease = tx.execute(s -> units.claim(SCOPE,"root",1,NOW,NOW.plusSeconds(60)).orElseThrow());
        tx.executeWithoutResult(s -> units.complete(lease,JSON.createObjectNode(),CanonicalJson.sha256Hex(JSON.createObjectNode()),List.of(103L),NOW.plusSeconds(1)));
        assertThatThrownBy(() -> service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target))).hasMessageContaining("UNIT_PROFILE");
    }
    @Test void nativeAiSourceUsesRealInvocationWithoutInventingRelationsOrHistoricalUseCaseMapping() throws Exception {
        var processor = new io.saasforge.fileparsing.adapter.capability.DocumentMultimodalAiExtractProcessor(
                mock(io.saasforge.fileparsing.port.FileParseMultimodalAiService.class),
                mock(io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver.class),
                mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class),JSON);
        var registry = new io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry(List.of(processor),java.util.Optional.empty());
        var descriptor = registry.require(processor.descriptor().processorCode(),processor.descriptor().processorVersion(),
                io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS).descriptor();
        var params = Map.<String,Object>of("aiUseCaseCode","extract","outputSchema",Map.of("type","object"));
        var definition = new FileParseProfileDefinition(10L,"ai-source","AI",1,"handler",target.definition().inputPolicy(),
                List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,descriptor.processorCode(),descriptor.processorVersion(),"IN_PROCESS",1,false,params)),
                target.definition().outputSchema(),target.definition().qualityPolicy(),target.definition().reviewPolicy(),target.definition().retentionPolicy());
        var version = new FileParseProfileVersion(32L,30L,10L,"ai-source",1,"handler",FileParseProfileVersion.Status.PUBLISHED,definition.inputPolicy(),definition.stages(),definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
        tx.executeWithoutResult(s -> profiles.savePublishedSnapshot(new FileParseProfile(null,10L,"ai-source","AI","handler",null,FileParseProfile.Status.ACTIVE),version,FileParseProfilePublication.system(10L,"test-ai-source"),NOW));
        target = targets.published(context(10,7),32L);
        jdbc.update("update file_parse_request set profile_id=?,profile_version_id=32,profile_code='ai-source' where id=100",target.profileId());
        jdbc.update("delete from file_parse_execution_unit"); jdbc.update("delete from file_parse_artifact_relation");
        artifacts.save(new FileParseArtifact(105L,7L,10L,100L,102L,null,FileParseArtifactRole.INPUT,"image","image/png",image.sizeBytes(),image.checksumSha256(),1,"2",2,3,true,true,Map.of(),"SYS_USER",8L,null,NOW));
        groups.replaceGroupItems(7L,10L,100L,201L,List.of(new FileParseGroupItem(202L,7L,10L,100L,201L,101L,0,FileParseGroupItemRole.PAGE,"SYS_USER",8L,null,NOW),new FileParseGroupItem(203L,7L,10L,100L,201L,105L,1,FileParseGroupItemRole.PAGE,"SYS_USER",8L,null,NOW)));
        rootPlan = new FileParseUnitPlan("root",201L,List.of(101L,105L),32L,"handler",descriptor.processorCode(),descriptor.processorVersion(),params,
                FileParseUnitInputDigest.compute(32L,version.contentHash(),descriptor.processorCode(),descriptor.processorVersion(),params,List.of(new FileParseUnitInputDigest.Source(101L,image.checksumSha256()),new FileParseUnitInputDigest.Source(105L,image.checksumSha256())),JSON),null,FileParseUnitKind.ROOT,null);
        tx.executeWithoutResult(s -> units.freeze(SCOPE,rootPlan,1,NOW));
        var lease = tx.execute(s -> units.claim(SCOPE,"root",1,NOW,NOW.plusSeconds(60)).orElseThrow());
        var result = JSON.createObjectNode().put("aiUseCaseCode","extract");
        result.set("groups",JSON.valueToTree(List.of(Map.of("groupId","201","aiInvocationId","601","pageCount",2))));
        tx.executeWithoutResult(s -> units.complete(lease,result,CanonicalJson.sha256Hex(result),List.of(103L),NOW.plusSeconds(1)));
        jdbc.update("update file_parse_stage_receipt set processor_code=?,output_safe_context=cast(? as jsonb) where id=401",descriptor.processorCode(),JSON.writeValueAsString(Map.of("aiUseCaseCode","extract")));
        byte[] bytes = JSON.writeValueAsBytes(JSON.createObjectNode().put("invocationId","601").put("providerRequestId","provider-ai").set("output",JSON.createObjectNode().put("field","saved")));
        String hash = Sha256Digests.bytes(bytes);
        jdbc.update("update file_parse_artifact set artifact_role='AI_RAW',safe_summary=cast(? as jsonb),size_bytes=?,checksum_sha256=? where artifact_id=103",JSON.writeValueAsString(Map.of("groupId","201","pageCount",2,"aiInvocationId","601")),bytes.length,hash);
        files.put("raw",new FileParseArtifactContent("raw","raw.json","application/json",bytes.length,hash,bytes));
        String response = JSON.writeValueAsString(JSON.createObjectNode().set("plannerOutput",JSON.createObjectNode().put("field","saved")));
        jdbc.update("insert into ai_invocation(id,tenant_id,source_app_id,invocation_type,biz_type,biz_id,provider_code,model_name,idempotency_key,status,attempt_count,request_digest,request_redacted_at,response_payload,response_digest,result_summary_payload,provider_request_id,retention_expires_at,created_at,completed_at,updated_at) values(601,7,10,'AGENT_MODEL_TURN','FILE_PARSE_REQUEST','100','provider','model','file-parse-ai:v2:opaque','SUCCEEDED',1,?,now(),?,?,cast(? as jsonb),'provider-ai',now()-interval '1 day',now(),now(),now())", "a".repeat(64),response,Sha256Digests.bytes(response.getBytes(java.nio.charset.StandardCharsets.UTF_8)),"{\"status\":\"FINAL\"}");
        assertThatThrownBy(() -> service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target))).hasMessageContaining("AI_PARTIAL_REPLAY");
        var allPages = new FileParseDebugSourceSelection(100L,List.of(new FileParseDebugSourceSelection.Root(201L,"root",List.of(101L,105L),List.of(103L))));
        var frozen = service.prepareHttp(context(10,7),allPages,Mode.RULE_REPLAY,List.of(target));
        assertThat(frozen.roots().getFirst().replayInputs().getFirst().sourceArtifactIds()).contains(101L,105L);
        assertThat(frozen.pinDependencies()).filteredOn(pin -> pin.kind().name().equals("AI_INVOCATION")).singleElement().satisfies(pin -> assertThat(pin.dependencyId()).isEqualTo(601L));
        jdbc.update("update ai_invocation set source_app_id=20 where id=601");
        assertThatThrownBy(() -> service.revalidateHttp(context(10,7),frozen,List.of(target))).hasMessageContaining("AI_INVOCATION");
        jdbc.update("update ai_invocation set source_app_id=10,biz_id='999' where id=601");
        assertThatThrownBy(() -> service.revalidateHttp(context(10,7),frozen,List.of(target))).hasMessageContaining("AI_INVOCATION");
        jdbc.update("update ai_invocation set biz_id='100',response_payload=null,response_redacted_at=now() where id=601");
        assertThat(service.revalidateHttp(context(10,7),frozen,List.of(target)).sourceDigest()).isEqualTo(frozen.sourceDigest());
        jdbc.update("update ai_invocation set response_redacted_at=null,response_payload='{}' where id=601");
        assertThatThrownBy(() -> service.revalidateHttp(context(10,7),frozen,List.of(target))).isInstanceOf(RuntimeException.class);
    }
    @Test void metadataFreshnessRejectsChangesAfterCallerSessionRead() {
        var frozen = service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target));
        tx.executeWithoutResult(s -> {
            groups.findByRequestId(7L,10L,100L);
            jdbc.update("update file_parse_group set group_code='changed' where group_id=201");
            assertThatThrownBy(() -> service.requireMetadataFreshInTransaction(context(10,7),frozen,List.of(target))).hasMessageContaining("FROZEN_FACTS");
        });
    }
    @Test void actualImageDimensionsAreFrozenEvenWhenInputMetadataHasNone() {
        jdbc.update("update file_parse_artifact set width=null,height=null where artifact_id=101");
        var frozen = service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target));
        assertThat(frozen.media()).filteredOn(media -> media.artifactId().equals(101L)).singleElement().satisfies(media -> {
            assertThat(media.width()).isEqualTo(2); assertThat(media.height()).isEqualTo(3); assertThat(media.frames()).isEqualTo(1);
        });
        tx.executeWithoutResult(s -> service.requireMetadataFreshInTransaction(context(10,7),frozen,List.of(target)));
    }
    @Test void workerChecksCurrentRequesterWithItsActualExecutionReference() {
        var frozen = service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target));
        org.mockito.Mockito.doAnswer(call -> {
            var business = (io.saasforge.fileparsing.core.business.FileParseBusinessContext) call.getArgument(0);
            assertThat(business.principalId()).isEqualTo(9L); assertThat(business.sessionId()).isNull();
            assertThat(business.executionReference()).isEqualTo("debug:run-case:501"); return null;
        }).when(handler).requireAccess(any(),any(),any());
        service.revalidateExecution(frozen.scope(),9L,"debug:run-case:501",frozen,List.of(target));
        assertThat(reads.getLast().executionReference()).isEqualTo("debug:run-case:501");
        tx.executeWithoutResult(s -> service.requireMetadataFreshExecutionInTransaction(frozen.scope(),9L,"debug:run-case:501",frozen,List.of(target)));
    }
    @Test void independentlyRevokedTargetHandlerStopsFrozenSourceRead() {
        var old = target.definition();
        var definition = new FileParseProfileDefinition(10L,"other","Other",1,"other-handler",old.inputPolicy(),old.stages(),old.outputSchema(),old.qualityPolicy(),old.reviewPolicy(),old.retentionPolicy());
        var version = new FileParseProfileVersion(32L,30L,10L,"other",1,"other-handler",FileParseProfileVersion.Status.PUBLISHED,definition.inputPolicy(),definition.stages(),definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
        tx.executeWithoutResult(s -> profiles.savePublishedSnapshot(new FileParseProfile(null,10L,"other","Other","other-handler",null,FileParseProfile.Status.ACTIVE),version,FileParseProfilePublication.system(10L,"test-target"),NOW));
        var candidate = targets.published(context(10,7),32L);
        var frozen = service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(candidate));
        int readCount = reads.size();
        doThrow(new SecurityException("TARGET_REVOKED")).when(otherHandler).requireAccess(any(),any(),any());
        assertThatThrownBy(() -> service.readHttp(context(10,7),frozen,List.of(candidate),103L)).hasMessage("TARGET_REVOKED");
        assertThat(reads).hasSize(readCount);
    }
    @Test void selectedRootSubsetIsExplicitlyPartialWithoutDecodingUnselectedRootPayload() {
        var other = new FileParseUnitPlan("other-root",201L,List.of(101L),31L,"handler","document.ocr-extract","1",Map.of(),rootPlan.inputDigest(),null,FileParseUnitKind.ROOT,null);
        tx.executeWithoutResult(s -> units.freeze(SCOPE,other,1,NOW));
        jdbc.update("update file_parse_execution_unit set plan_snapshot='{}' where unit_code='other-root'");
        assertThat(service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target)).completeness()).isEqualTo("PARTIAL_DEBUG");
    }
    @Test void unrelatedSiblingOutputDoesNotExpandSelectedRawClosure() {
        var unused = new FileParseArtifact(104L,7L,10L,100L,102L,401L,FileParseArtifactRole.EXTRACTED_JSON,"gone","application/json",2L,"a".repeat(64),0,"1",null,null,false,true,Map.of(),"SYSTEM",null,"stage:401",NOW);
        artifacts.save(unused);
        relations.save(new FileParseArtifactRelation(502L,7L,10L,100L,101L,104L,FileParseArtifactRelationType.OCR_EXTRACTED_TO,0,"SYSTEM",null,"stage:401",NOW));
        jdbc.update("update file_parse_execution_unit set created_artifact_ids=cast(? as jsonb) where unit_code='root'",JSON.writeValueAsString(List.of(103L,104L)));
        var frozen = service.prepareHttp(context(10,7),selection(),Mode.RULE_REPLAY,List.of(target));
        assertThat(frozen.artifacts()).extracting(FileParseArtifact::artifactId).containsExactly(101L,103L);
    }
}
