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
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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

/** Shared real PostgreSQL fixture; contains no executable test methods. */
@Testcontainers(disabledWithoutDocker = true)
abstract class FileParseDebugSourcePostgresSupport {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");

    static final JsonMapper JSON = new JsonMapper();

    static final Instant NOW = Instant.parse("2026-10-27T15:00:00Z");

    static final FileParseExecutionScope SCOPE = new FileParseExecutionScope(7L,10L,100L);

    private static PooledDataSource source;
    static JdbcTemplate jdbc;

    static TransactionTemplate tx;

    static MybatisFileParseProfileRepository profiles;

    static MybatisFileParseRequestRepository requests;

    static MybatisFileParseInputItemRepository inputs;

    static MybatisFileParseArtifactRepository artifacts;

    static MybatisFileParseArtifactRelationRepository relations;

    static MybatisFileParseGroupRepository groups;

    static MybatisFileParseStageReceiptRepository receipts;

    static MybatisFileParseExecutionUnitRepository units;

    static FileParseDebugTargetService targets;
    static FileParseProfileDefinitionValidator definitionValidator;

    static io.saasforge.ai.port.AiInvocationRepository aiInvocations;

    static io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParsePreprocessUnitRepository preprocess;

    final Map<String,FileParseArtifactContent> files = new HashMap<>();

    final FileParseBusinessHandler handler = mock(FileParseBusinessHandler.class);

    final FileParseBusinessHandler otherHandler = mock(FileParseBusinessHandler.class);

    final List<FileParseDebugSourceContentPort.Read> reads = new java.util.ArrayList<>();

    FileParseDebugSourceService service;

    FileParseDebugTarget target;

    FileParseUnitPlan rootPlan;

    FileParseArtifact image;

    FileParseArtifact raw;

    @BeforeAll static void setup() throws Exception {
        source = new PooledDataSource("org.postgresql.Driver", DATABASE.getJdbcUrl(),
                DATABASE.getUsername(), DATABASE.getPassword());
        // Keep short repository calls on a bounded set of physical forwarded connections.
        source.setPoolMaximumActiveConnections(8);
        source.setPoolMaximumIdleConnections(5);
        PlatformSchemaFixture.initialize(source); jdbc = new JdbcTemplate(source); tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var config = new MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("source-test",new SpringManagedTransactionFactory(),source));
        for (Class<?> mapper : List.of(FileParseProfileMapper.class,FileParseProfileVersionMapper.class,FileParseRequestMapper.class,
                FileParseInputItemMapper.class,FileParseArtifactMapper.class,FileParseArtifactRelationMapper.class,FileParseGroupMapper.class,
                FileParseGroupItemMapper.class,FileParseStageReceiptMapper.class,FileParseExecutionUnitMapper.class,io.saasforge.ai.adapter.persistence.mybatis.AiInvocationMapper.class,io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.FileParsePreprocessMapper.class)) config.addMapper(mapper);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config)); var converter = new FileParsingEntityConverter(JSON);
        aiInvocations = new io.saasforge.ai.adapter.persistence.mybatis.MybatisPlusAiInvocationRepository(session.getMapper(io.saasforge.ai.adapter.persistence.mybatis.AiInvocationMapper.class),new io.saasforge.ai.adapter.persistence.mybatis.AiInvocationEntityConverter(JSON));
        profiles = new MybatisFileParseProfileRepository(session.getMapper(FileParseProfileMapper.class),session.getMapper(FileParseProfileVersionMapper.class),converter);
        requests = new MybatisFileParseRequestRepository(session.getMapper(FileParseRequestMapper.class),converter);
        inputs = new MybatisFileParseInputItemRepository(session.getMapper(FileParseInputItemMapper.class),converter);
        artifacts = new MybatisFileParseArtifactRepository(session.getMapper(FileParseArtifactMapper.class),converter);
        relations = new MybatisFileParseArtifactRelationRepository(session.getMapper(FileParseArtifactRelationMapper.class),session.getMapper(FileParseArtifactMapper.class),converter);
        groups = new MybatisFileParseGroupRepository(session.getMapper(FileParseGroupMapper.class),session.getMapper(FileParseGroupItemMapper.class),session.getMapper(FileParseArtifactMapper.class),converter);
        receipts = new MybatisFileParseStageReceiptRepository(session.getMapper(FileParseStageReceiptMapper.class),converter);
        units = new MybatisFileParseExecutionUnitRepository(session.getMapper(FileParseExecutionUnitMapper.class),JSON,new AtomicLong(1000)::incrementAndGet,java.time.Clock.fixed(NOW,java.time.ZoneOffset.UTC));
        preprocess = new io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParsePreprocessUnitRepository(session.getMapper(io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.FileParsePreprocessMapper.class),JSON,new AtomicLong(2000)::incrementAndGet);
        definitionValidator = mock(FileParseProfileDefinitionValidator.class); when(definitionValidator.freezeImplementations(any())).thenAnswer(c -> c.getArgument(0));
        targets = new FileParseDebugTargetService(profiles,definitionValidator);
    }

    @AfterAll static void closeTestConnections() {
        if (source != null) { source.forceCloseAll(); }
    }

    @BeforeEach void seed() throws Exception {
        jdbc.execute("truncate ai_invocation,file_parse_preprocess_unit_output,file_parse_preprocess_unit,file_parse_execution_unit,file_parse_stage_receipt,file_parse_artifact_relation,file_parse_group_item,file_parse_group,file_parse_artifact,file_parse_input_item,file_parse_request,file_parse_profile_version,file_parse_profile");
        var definition = new FileParseProfileDefinition(10L,"source","Source",1,"handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"),10000,10,10000),
                List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"document.ocr-extract","1","IN_PROCESS",1,false,Map.of())),
                JSON.createObjectNode().put("type","object"),new FileParseProfileDefinition.QualityPolicy(0),new FileParseProfileDefinition.ReviewPolicy(false),new FileParseProfileDefinition.RetentionPolicy(1));
        var version = new FileParseProfileVersion(31L,30L,10L,"source",1,"handler",FileParseProfileVersion.Status.PUBLISHED,
                definition.inputPolicy(),definition.stages(),definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
        tx.executeWithoutResult(s -> profiles.savePublishedSnapshot(new FileParseProfile(null,10L,"source","Source","handler",null,FileParseProfile.Status.ACTIVE),version,FileParseProfilePublication.system(10L,"test-source"),NOW));
        target = targets.published(context(10,7),31L);
        var out = new java.io.ByteArrayOutputStream(); javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,3,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",out);
        byte[] bytes = out.toByteArray(); String hash = Sha256Digests.bytes(bytes);
        image = new FileParseArtifact(101L,7L,10L,100L,102L,null,FileParseArtifactRole.INPUT,"image","image/png",bytes.length,hash,0,"1",2,3,true,true,Map.of(),"SYS_USER",8L,null,NOW);
        inputs.save(new FileParseInputItem(102L,7L,10L,100L,null,FileParseInputSourceKind.BOUND_FILE,"image",null,null,"image/png",bytes.length,hash,null,0,FileParseInputItemState.INSPECTED,Map.of(),"SYS_USER",8L,NOW));
        artifacts.save(image); files.put("image",new FileParseArtifactContent("image","image.png","image/png",bytes.length,hash,bytes));
        requests.save(new FileParseRequestSnapshot(100L,7L,10L,target.profileId(),31L,"source","handler","image",hash,"GENERIC","source",900L,"source-key",FileParseSubmissionMode.SINGLE_FILE,FileParseStageCode.EXTRACT,1,2,1,0,0,0,FileParseRequestStatus.PROCESSING,"SYS_USER",8L,NOW,null,null,null,1));
        groups.save(new FileParseGroup(201L,7L,10L,100L,"group","DOCUMENT",0,FileParseGroupState.CONFIRMED,null,Map.of(),0,"SYS_USER",8L,null,NOW,"SYS_USER",8L,null,NOW));
        groups.replaceGroupItems(7L,10L,100L,201L,List.of(new FileParseGroupItem(202L,7L,10L,100L,201L,101L,0,FileParseGroupItemRole.PAGE,"SYS_USER",8L,null,NOW)));
        rootPlan = new FileParseUnitPlan("root",201L,List.of(101L),31L,"handler","document.ocr-extract","1",Map.of(),
                FileParseUnitInputDigest.compute(31L,version.contentHash(),"document.ocr-extract","1",Map.of(),List.of(new FileParseUnitInputDigest.Source(101L,hash)),JSON),null,FileParseUnitKind.ROOT,null);
        tx.executeWithoutResult(s -> units.freeze(SCOPE,rootPlan,1,NOW));
        var lease = tx.execute(s -> units.claim(SCOPE,"root",1,NOW,NOW.plusSeconds(60)).orElseThrow());
        receipts.save(new FileParseStageReceiptSnapshot(401L,7L,10L,100L,900L,FileParseStageCode.EXTRACT,1,"document.ocr-extract","1",1,1,"receipt",FileParseExecutionTarget.IN_PROCESS,null,FileParseStageReceiptStatus.SUCCEEDED,rootPlan.inputDigest(),null,Map.of(),Map.of(),Map.of(),null,false,null,NOW,null,NOW,0,1,null,null,null,Map.of(),null));
        String call = "ocr:" + Sha256Digests.framed("101",hash,"GENERAL_TEXT","root","31",CanonicalJson.sha256Hex(JSON.valueToTree(Map.of())));
        byte[] rawBytes = JSON.writeValueAsBytes(new io.saasforge.ocr.domain.OcrProviderResult("provider-result","document",List.of(),List.of(),List.of(),List.of()));
        raw = new FileParseArtifact(103L,7L,10L,100L,102L,401L,FileParseArtifactRole.OCR_RAW,"raw","application/json",rawBytes.length,Sha256Digests.bytes(rawBytes),0,"1",2,3,false,true,Map.of("sourceArtifactId","101","callIdentity",call),"SYSTEM",null,"stage:401",NOW);
        artifacts.save(raw); files.put("raw",new FileParseArtifactContent("raw","raw.json","application/json",rawBytes.length,raw.checksumSha256(),rawBytes));
        relations.save(new FileParseArtifactRelation(501L,7L,10L,100L,101L,103L,FileParseArtifactRelationType.OCR_EXTRACTED_TO,0,"SYSTEM",null,"stage:401",NOW));
        var result = JSON.createObjectNode().put("value","saved");
        tx.executeWithoutResult(s -> assertThat(units.complete(lease,result,CanonicalJson.sha256Hex(result),List.of(103L),NOW.plusSeconds(1))).isTrue());
        when(handler.handlerCode()).thenReturn("handler");
        when(otherHandler.handlerCode()).thenReturn("other-handler");
        var auth = new FileParseDebugAuthorization((scope,requester) -> context(scope.sourceAppId(),scope.tenantId()),requests,() -> new FileParseBusinessHandlerRegistry(List.of(handler,otherHandler)),() -> targets);
        var content = new FileParseDebugSourceContentPort() {
            public FileParseArtifactContent read(Read command) { reads.add(command); requireAvailable(command); return files.get(command.artifact().fileCode()); }
            public void requireAvailable(Read command) { if (!files.containsKey(command.artifact().fileCode())) throw new IllegalArgumentException("FILE_CLEANED"); }
        };
        service = new FileParseDebugSourceService(requests,inputs,artifacts,groups,relations,receipts,units,preprocess,content,new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugSourceEvidenceAdapter(aiInvocations,new io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec(JSON)),targets,auth,
                new FileParseExpectedChildPlanner(null,null,null,null,JSON));
    }

    static FileParseDebugSourceSelection selection() { return new FileParseDebugSourceSelection(100L,List.of(new FileParseDebugSourceSelection.Root(201L,"root",List.of(101L),List.of(103L)))); }

    static SecurityContext context(long app,long tenant) { return new SecurityContext(new TenantContext(tenant,"tenant","GENERIC","Tenant",0L),new AppContext(app,"app","App",0L),new SecurityActor(PrincipalType.SYS_USER,9L,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"trace").withSessionId(90L); }
}
