package io.saasforge.app.metadatarelease;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.SubmitBusinessFileParseCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseInputItemCommand;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;

/** Actual scoped HTTP/IAM, PostgreSQL, File ownership and native Tool runtime; storage and business are explicit controlled ports. */
class FileParseToolFlowHttpIntegrationTest {
    private static final tools.jackson.databind.json.JsonMapper JSON=JsonContractSupport.strictMapper();
    private static final String PROFILE="SCOPED_FLOW";
    private static final String BIZ="SCOPED_NATIVE_FLOW";
    private static final PersistentStorage STORAGE=new PersistentStorage();
    private final HttpClient http=HttpClient.newHttpClient();
    private static final java.util.concurrent.atomic.AtomicReference<Throwable> MATCH_FAILURE=new java.util.concurrent.atomic.AtomicReference<>();
    private record ScopedRequest(long app,long tenant,long request) { }

    @Test void conditionalParallelFallbackRequestsAndCurrentAdoptionAreIsolatedForTwoAppsAndTenants() throws Exception {
        try(var database=new PostgreSQLContainer("postgres:16-alpine");
            var rabbit=new org.testcontainers.containers.GenericContainer<>("rabbitmq:3.13-management-alpine")
                    .withEnv("RABBITMQ_DEFAULT_USER","scoped").withEnv("RABBITMQ_DEFAULT_PASS","synthetic-scoped-only")
                    .withExposedPorts(5672,15672).waitingFor(org.testcontainers.containers.wait.strategy.Wait.forLogMessage(".*Server startup complete.*",1))) {
            database.start();rabbit.start();
            var properties=new java.util.LinkedHashMap<String,String>();
            properties.put("saasforge.ai.enabled","false");properties.put("saasforge.file-parsing.request-trigger-mode","SCHEDULED");
            properties.put("spring.autoconfigure.exclude","io.saasforge.messaging.kafka.autoconfigure.KafkaMessagingAutoConfiguration,io.saasforge.messaging.rocketmq.autoconfigure.RocketMqMessagingAutoConfiguration,org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration");
            properties.put("saasforge.messaging.enabled","true");properties.put("saasforge.messaging.outbox.enabled","true");
            properties.put("saasforge.messaging.consumer.enabled","true");
            properties.put("saasforge.messaging.consumer.worker-group",io.saasforge.app.messaging.RabbitPersistentMessagingFixture.WORKERS);
            var env=TwoEnvironmentMetadataReleaseFixture.local(database,List.of(ExternalConfiguration.class,BusinessController.class),properties);
            try {
                for(long app:List.of(env.appId,env.otherAppId)) {
                    io.saasforge.app.messaging.RabbitPersistentMessagingFixture.configure(env.context,env.caller(app,1L),
                            rabbit.getHost(),rabbit.getMappedPort(5672),rabbit.getMappedPort(15672),"scoped","synthetic-scoped-only","scoped");
                }
                env.jdbc.execute("create table scoped_flow_adoption (tenant_id bigint not null,source_app_id bigint not null,candidate_id bigint not null,adopted_by bigint not null,snapshot jsonb not null,primary key(tenant_id,source_app_id,candidate_id))");
                publish(env,env.appId);publish(env,env.otherAppId);
                var requests=new ArrayList<ScopedRequest>();
                for(long[] scope:List.of(new long[]{env.appId,env.tenantA},new long[]{env.otherAppId,env.tenantA},new long[]{env.appId,env.tenantB})) {
                    var inputs=List.of(upload(env,scope[0],scope[1],"first"),upload(env,scope[0],scope[1],"second"));
                    var submitted=call(env,scope[0],scope[1],"POST","/api/v1/scoped-flow/submit",Map.of("inputs",inputs),200);
                    requests.add(new ScopedRequest(scope[0],scope[1],submitted.path("requestId").asLong()));
                }
                assertThat(requests).extracting(ScopedRequest::request).doesNotHaveDuplicates();
                var first=requests.getFirst();drain(env,first,true);
                var originalPrimary=primaryAttempts(env,first);
                assertThat(originalPrimary).hasSize(2);
                assertThat(env.jdbc.queryForObject("select status from file_parse_request where tenant_id=? and source_app_id=? and id=?",String.class,first.tenant(),first.app(),first.request())).isEqualTo("PROCESSING");
                var previousContext=env.context;
                env=TwoEnvironmentMetadataReleaseFixture.restartLocal(env,database,List.of(ExternalConfiguration.class,BusinessController.class),properties);
                assertThat(previousContext.isActive()).isFalse();assertThat(env.context).isNotSameAs(previousContext);

                for(var request:requests) {
                    drain(env,request);
                    if(request.equals(first))assertThat(primaryAttempts(env,first)).containsAll(originalPrimary);
                    assertThat(call(env,request.app(),request.tenant(),"GET","/api/v1/file-parsing/requests/"+request.request(),null,200).path("status").asText()).isEqualTo("CANDIDATE_READY");
                    assertThat(env.jdbc.queryForObject("select count(*) from file_parse_flow_decision d join file_parse_flow_run r on r.id=d.flow_run_id and r.tenant_id=d.tenant_id and r.source_app_id=d.source_app_id where r.tenant_id=? and r.source_app_id=? and r.production_request_id=? and d.decision_type='SWITCH' and d.selected_code='native'",Integer.class,request.tenant(),request.app(),request.request())).isEqualTo(4);
                    assertThat(env.jdbc.queryForObject("select count(*) from file_parse_flow_decision d join file_parse_flow_run r on r.id=d.flow_run_id and r.tenant_id=d.tenant_id and r.source_app_id=d.source_app_id where r.tenant_id=? and r.source_app_id=? and r.production_request_id=? and d.decision_type='FALLBACK_ACCEPTANCE' and d.selected_code='backup'",Integer.class,request.tenant(),request.app(),request.request())).isEqualTo(4);
                    assertThat(env.jdbc.queryForObject("select exists(select 1 from file_parse_flow_attempt a join file_parse_flow_attempt b on b.flow_run_id=a.flow_run_id and b.tenant_id=a.tenant_id and b.source_app_id=a.source_app_id and b.node_id<>a.node_id and b.id>a.id join file_parse_flow_run r on r.id=a.flow_run_id and r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id where r.tenant_id=? and r.source_app_id=? and r.production_request_id=? and a.started_at<b.completed_at and b.started_at<a.completed_at)",Boolean.class,request.tenant(),request.app(),request.request())).as("actual page attempts overlap under the declared shared concurrency budget").isTrue();
                    verifyHistoricalProjection(env,request);
                    var candidates=env.bean(FileParseCandidateItemRepository.class).findByRequestId(request.tenant(),request.app(),request.request());
                    assertThat(candidates).hasSize(1);
                    for(var candidate:candidates)call(env,request.app(),request.tenant(),"POST","/api/v1/file-parsing/requests/"+request.request()+"/candidate-items/"+candidate.candidateItemId()+"/reviews/accept",
                            Map.of("candidateItemVersionNo",String.valueOf(candidate.versionNo()),"candidateDigest",candidate.candidateDigest(),"reviewedCandidate",candidate.candidatePayload()),200);
                    assertThat(env.jdbc.queryForObject("select count(*) from scoped_flow_adoption where tenant_id=? and source_app_id=?",Integer.class,request.tenant(),request.app())).isEqualTo(1);
                    env.bean(io.saasforge.messaging.core.MessageOutboxDispatcher.class).dispatchBatch(java.time.Instant.now(),100);
                    assertThat(env.jdbc.queryForObject("select count(*) from messaging_outbox_message where tenant_id=? and source_app_id=? and channel_code='domain-event' and status='SENT' and payload::text like ?",Integer.class,
                            request.tenant(),request.app(),"%"+request.request()+"%")).isGreaterThanOrEqualTo(2);
                    for(var other:requests)if(other.app()!=request.app() || other.tenant()!=request.tenant()) {
                        call(env,other.app(),other.tenant(),"GET","/api/v1/file-parsing/requests/"+request.request(),null,400);
                        assertThat(env.bean(FileParseCandidateItemRepository.class).findByRequestId(other.tenant(),other.app(),request.request())).isEmpty();
                    }
                }
            } finally {env.close();}
        }
    }
    private void verifyHistoricalProjection(TwoEnvironmentMetadataReleaseFixture.Environment env,ScopedRequest request) throws Exception {
        var before=env.jdbc.queryForMap("select (select count(*) from file_parse_flow_run where tenant_id=? and source_app_id=? and production_request_id=?) as runs,(select count(*) from file_parse_flow_attempt a join file_parse_flow_run r on r.id=a.flow_run_id and r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id where r.tenant_id=? and r.source_app_id=? and r.production_request_id=?) as attempts",
                request.tenant(),request.app(),request.request(),request.tenant(),request.app(),request.request());
        Long receipt=env.jdbc.queryForObject("select id from file_parse_stage_receipt where tenant_id=? and source_app_id=? and request_id=? and stage_code='BUSINESS_MATCH' and status='SUCCEEDED' order by id desc limit 1",Long.class,request.tenant(),request.app(),request.request());
        String base="/api/v1/file-parsing/requests/"+request.request()+"/stages/"+receipt+"/projections";
        var rows=call(env,request.app(),request.tenant(),"GET",base,null,200).path("items");
        assertThat(rows.size()).isGreaterThanOrEqualTo(2);
        for(var row:rows) {
            assertThat(row.path("purpose").asText()).isEqualTo("PURE_REPLAY");var owner=row.path("owner");
            String selected=base+"/"+owner.path("groupId").asText()+"/"+owner.path("stage").asText();
            var structure=call(env,request.app(),request.tenant(),"GET",selected+"/structure",null,200);
            assertThat(structure.path("planDigest").asText()).isEqualTo(row.path("planDigest").asText());
            assertThat(structure.path("nodes").isEmpty()).isFalse();
            assertThat(call(env,request.app(),request.tenant(),"GET",selected+"/output",null,200).path("value").isObject()).isTrue();
        }
        assertThat(env.jdbc.queryForMap("select (select count(*) from file_parse_flow_run where tenant_id=? and source_app_id=? and production_request_id=?) as runs,(select count(*) from file_parse_flow_attempt a join file_parse_flow_run r on r.id=a.flow_run_id and r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id where r.tenant_id=? and r.source_app_id=? and r.production_request_id=?) as attempts",
                request.tenant(),request.app(),request.request(),request.tenant(),request.app(),request.request())).isEqualTo(before);
    }
    private void publish(TwoEnvironmentMetadataReleaseFixture.Environment env,long app) {
        var flow=JSON.readTree("""
            {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"SEQUENCE","id":"extract","steps":[
             {"type":"FOREACH","id":"pages","parallelism":2,"maximumItems":10,"failurePolicy":"REQUIRE_ALL","items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/pages"},"body":
              {"type":"SWITCH","id":"choose","cases":[{"code":"native","when":{"type":"EVAL","definition":{"providerCode":"AVIATOR","providerContractVersion":"1","dialectVersion":"SAFE_V1","source":"input.order >= 0"},"resultType":"BOOLEAN","inputs":{"order":{"type":"REFERENCE","from":"ITEM","pointer":"/order"}}},"body":
               {"type":"FALLBACK","id":"fallback","attempts":[
                {"code":"primary","acceptance":{"minimumFieldCount":2},"body":{"type":"TOOL","id":"primary","tool":{"code":"document.native-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}},
                {"code":"backup","body":{"type":"TOOL","id":"backup","tool":{"code":"document.native-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}}],"continueOn":{"qualityRejected":true,"contentReasons":[]}}}],
               "default":{"code":"otherwise","body":{"type":"TOOL","id":"other","tool":{"code":"document.native-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}}}},
             {"type":"TOOL","id":"collect","tool":{"code":"candidate.collect-pages","version":"1"},"inputs":{"pages":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"pages","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}],
             "yield":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"collect","pointer":""}}}
            """);
        var clean=JSON.readTree("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"clean","tool":{"code":"builtin.clean","version":"1"},"inputs":{"projection":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/projection"}},"parameters":{"rules":{"version":"1","trim":true}},"retry":{"maxAttempts":1}}}
                """);
        var aggregate=JSON.readTree("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"aggregate","tool":{"code":"builtin.aggregate","version":"1"},"inputs":{"projection":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/projection"}},"parameters":{"rules":{"version":"1","arrayPolicy":"APPEND","collectAt":"/items"}},"retry":{"maxAttempts":1}}}
                """);
        var aggregation=Map.<String,Object>of("rules",Map.of("version","1","arrayPolicy","APPEND","collectAt","/items"));
        publishStages(env,app,PROFILE+"_TARGET",List.of(
                stage(FileParseStageCode.INPUT_VALIDATE,"builtin.input-validate",Map.of()),
                stage(FileParseStageCode.PREPROCESS,"builtin.document-preprocess",Map.of("groupingMode","PER_REQUEST")),
                stage(FileParseStageCode.EXTRACT,"flow.extract",Map.of("flow",flow)),
                stage(FileParseStageCode.CLEAN,"flow.clean",Map.of("flow",clean)),
                stage(FileParseStageCode.AGGREGATE,"flow.aggregate",Map.of("flow",aggregate)),
                stage(FileParseStageCode.BUSINESS_VALIDATE,"business-handler.validate",Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE,"builtin.build-candidate",Map.of())));
        publishStages(env,app,PROFILE,List.of(
                stage(FileParseStageCode.INPUT_VALIDATE,"builtin.input-validate",Map.of()),
                stage(FileParseStageCode.PREPROCESS,"builtin.document-preprocess",Map.of("groupingMode","PER_REQUEST")),
                stage(FileParseStageCode.INITIALIZE,"builtin.initialize",Map.of()),
                stage(FileParseStageCode.PREPARSE,"fixture.scoped-probe",Map.of()),
                stage(FileParseStageCode.ROUTE,"document.route",Map.of("routes",List.of(Map.of("routeCode","scoped","fallback",true,"profileCode",PROFILE+"_TARGET","profileVersionNo",1,"granularity","GROUP")))),
                stage(FileParseStageCode.EXTRACT,"document.routed-extract",Map.of()),
                stage(FileParseStageCode.CLEAN,"builtin.clean",Map.of("rules",Map.of("version","1","trim",true))),
                stage(FileParseStageCode.AGGREGATE,"builtin.aggregate",aggregation),
                stage(FileParseStageCode.BUSINESS_MATCH,"business-handler.match",Map.of("repair",Map.of("rounds",List.of(
                        Map.of("code","native-repair","processorCode","flow.extract","processorVersion","1","parameters",Map.of("flow",flow)))))),
                stage(FileParseStageCode.BUSINESS_VALIDATE,"business-handler.validate",Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE,"builtin.build-candidate",Map.of())));
    }
    private void publishStages(TwoEnvironmentMetadataReleaseFixture.Environment env,long app,String code,List<FileParseProfileDefinition.StageDefinition> stages) {
        var weighted=new ArrayList<FileParseProfileDefinition.StageDefinition>();
        for(int i=0;i<stages.size();i++) {var value=stages.get(i);weighted.add(new FileParseProfileDefinition.StageDefinition(value.stageCode(),value.processorCode(),value.processorVersion(),"local-only-v1",i==stages.size()-1?101-stages.size():1,false,value.safeParameters()));}
        var profiles=env.bean(FileParseProfileManagementApplicationService.class);var caller=env.caller(app,env.tenantA);
        var created=profiles.create(caller,new FileParseProfileManagementApplicationService.CreateProfileCommand(code,code,"scoped.native-flow",
                new FileParseProfileDefinition.InputPolicy(Set.of("application/json"),1048576,10,1000000),weighted,JSON.readTree("{\"type\":\"object\"}"),
                new FileParseProfileDefinition.QualityPolicy(0),new FileParseProfileDefinition.ReviewPolicy(true),new FileParseProfileDefinition.RetentionPolicy(1)));
        profiles.publishDraft(caller,new FileParseProfileManagementApplicationService.PublishDraftCommand(code,created.draftVersion().orElseThrow().rowVersionNo()));
    }
    private static FileParseProfileDefinition.StageDefinition stage(FileParseStageCode code,String processor,Map<String,Object> parameters) {
        return new FileParseProfileDefinition.StageDefinition(code,processor,code==FileParseStageCode.BUSINESS_MATCH?"2":"1","local-only-v1",1,false,parameters);
    }
    private JsonNode upload(TwoEnvironmentMetadataReleaseFixture.Environment env,long app,long tenant,String name) throws Exception {
        String boundary="scoped-upload-boundary";
        String body="--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\""+name+".json\"\r\nContent-Type: application/json\r\n\r\n{\"name\":\""+"shared"+"\"}"+("second".equals(name)?" ":"")+"\r\n--"+boundary+"--\r\n";
        var response=http.send(HttpRequest.newBuilder(env.baseUri().resolve("/api/v1/files/direct-upload?filePurpose=scoped-flow&bizType="+BIZ+"&bizId=same-business&bizRole=INPUT"))
                .header("Authorization","Bearer "+env.bearer(app,tenant)).header("Content-Type","multipart/form-data; boundary="+boundary).POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);var data=JSON.readTree(response.body()).path("data");
        return JSON.valueToTree(Map.of("fileCode",data.path("fileCode").asText(),"filename",name+".json","sizeBytes",data.path("sizeBytes").asText(),"checksumSha256",data.path("checksumSha256").asText()));
    }
    private JsonNode call(TwoEnvironmentMetadataReleaseFixture.Environment env,long app,long tenant,String method,String path,Object body,int expected) throws Exception {
        var request=HttpRequest.newBuilder(env.baseUri().resolve(path)).timeout(Duration.ofSeconds(30)).header("Authorization","Bearer "+env.bearer(app,tenant)).header("Content-Type","application/json");
        request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var response=http.send(request.build(),HttpResponse.BodyHandlers.ofString());assertThat(response.statusCode()).as(response.body()).isEqualTo(expected);return JSON.readTree(response.body()).path("data");
    }
    private void drain(TwoEnvironmentMetadataReleaseFixture.Environment env,ScopedRequest request) throws Exception {drain(env,request,false);}
    private void drain(TwoEnvironmentMetadataReleaseFixture.Environment env,ScopedRequest request,boolean nativeFrontier) throws Exception {
        for(int round=0;round<1200;round++) {
            String status=env.jdbc.queryForObject("select status from file_parse_request where tenant_id=? and source_app_id=? and id=?",String.class,request.tenant(),request.app(),request.request());
            if(nativeFrontier && primaryAttempts(env,request).size()==2)return;
            if("CANDIDATE_READY".equals(status))return;
            if(List.of("FAILED","BLOCKED","CANCELLED").contains(status))throw new IllegalStateException("Scoped request failed: "+status+" "+env.jdbc.queryForList("select error_code from file_parse_flow_node where tenant_id=? and source_app_id=?",request.tenant(),request.app()),MATCH_FAILURE.get());
            var errors=env.jdbc.queryForList("select last_error from async_job where tenant_id=? and source_app_id=? and last_error is not null",String.class,request.tenant(),request.app());
            if(!errors.isEmpty())throw new IllegalStateException("Actual scoped job failure: "+errors);
            var jobs=env.jdbc.queryForList("select job_id from async_job where tenant_id=? and source_app_id=? and status in ('PENDING','WAITING_RETRY') and (next_run_at is null or next_run_at<=now()) order by created_at limit 20",Long.class,request.tenant(),request.app());
            try(var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var pending=jobs.stream().map(job -> workers.submit(() -> env.bean(AsyncJobWorker.class).runById(job))).toList();
                for(var future:pending)future.get(60,java.util.concurrent.TimeUnit.SECONDS);
            }
            if(jobs.isEmpty())Thread.sleep(100);
        }
        throw new IllegalStateException("Scoped request did not complete");
    }
    private List<Map<String,Object>> primaryAttempts(TwoEnvironmentMetadataReleaseFixture.Environment env,ScopedRequest request) {
        return env.jdbc.queryForList("select a.id,a.node_id,a.native_ref_id,a.output_digest from file_parse_flow_attempt a join file_parse_flow_node n on n.id=a.node_id and n.tenant_id=a.tenant_id and n.source_app_id=a.source_app_id join file_parse_flow_run r on r.id=a.flow_run_id and r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id where r.tenant_id=? and r.source_app_id=? and r.production_request_id=? and n.node_path like '%attempts/primary%' and a.outcome='SUCCEEDED' order by a.id",request.tenant(),request.app(),request.request());
    }
    /** Test-owned byte storage survives application restart and issues real expiring loopback download capabilities. */
    static final class PersistentStorage implements ObjectStoragePort {
        private record Download(String key,java.time.Instant expires) { }
        private final TwoEnvironmentMetadataReleaseFixture.ByteStorage bytes=new TwoEnvironmentMetadataReleaseFixture.ByteStorage();
        private final Map<String,Download> downloads=new java.util.concurrent.ConcurrentHashMap<>();
        private final com.sun.net.httpserver.HttpServer server;
        PersistentStorage() {
            try {
                server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
                server.createContext("/objects/",exchange -> {
                    var download=downloads.get(exchange.getRequestURI().getPath().substring("/objects/".length()));
                    if(download==null || !download.expires().isAfter(java.time.Instant.now())) {exchange.sendResponseHeaders(404,-1);exchange.close();return;}
                    var object=bytes.getObject(download.key());exchange.getResponseHeaders().set("Content-Type",object.contentType());
                    exchange.sendResponseHeaders(200,object.sizeBytes());exchange.getResponseBody().write(object.content());exchange.close();
                });server.start();
            } catch(java.io.IOException failure) {throw new IllegalStateException(failure);}
        }
        public io.saasforge.file.port.PresignedUploadResponse createPresignedUpload(io.saasforge.file.port.PresignedUploadRequest request) {throw new UnsupportedOperationException("Controlled native CPU storage has no remote upload transport");}
        public void putObject(io.saasforge.file.port.PutObjectRequest request) {bytes.putObject(request);}
        public io.saasforge.file.port.GetObjectResponse getObject(String key) {return bytes.getObject(key);}
        public io.saasforge.file.port.GetObjectResponse getObjectBounded(String key,int maximum) {return bytes.getObjectBounded(key,maximum);}
        public java.io.InputStream openObjectBounded(String key,int maximum) {return bytes.openObjectBounded(key,maximum);}
        public io.saasforge.file.port.ObjectMetadata getObjectMetadata(String key) {return bytes.getObjectMetadata(key);}
        public io.saasforge.file.port.PresignedAccessResponse createPresignedAccess(io.saasforge.file.port.PresignedAccessRequest request) {
            String token=java.util.UUID.randomUUID().toString();downloads.put(token,new Download(request.objectKey(),request.expiresAt()));
            return new io.saasforge.file.port.PresignedAccessResponse(URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/objects/"+token),"GET",Map.of(),request.expiresAt());
        }
        public void deleteObject(String key) {bytes.deleteObject(key);}
    }
    @org.junit.jupiter.api.AfterAll static void closeStorage() {STORAGE.server.stop(0);}
    @TestConfiguration(proxyBeanMethods=false)
    static class ExternalConfiguration {
        @Bean static org.springframework.beans.factory.config.BeanPostProcessor scopedFlowFailureObservation() {
            return new org.springframework.beans.factory.config.BeanPostProcessor() {
                public Object postProcessAfterInitialization(Object bean,String name) {
                    if(bean instanceof io.saasforge.fileparsing.adapter.capability.BusinessHandlerMatchProcessor actual) {
                        var observed=org.mockito.Mockito.spy(actual);
                        org.mockito.Mockito.doAnswer(call -> {try{return call.callRealMethod();}catch(Throwable failure) {
                            if(MATCH_FAILURE.compareAndSet(null,failure))failure.printStackTrace();throw failure;
                        }}).when(observed).execute(org.mockito.ArgumentMatchers.any());
                        return observed;
                    }
                    return bean;
                }
            };
        }
        @Bean io.saasforge.fileparsing.port.FileParseStageProcessor scopedProbe() {
            return new io.saasforge.fileparsing.port.FileParseStageProcessor() {
                public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
                    return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder("fixture.scoped-probe","1",FileParseStageCode.PREPARSE)
                            .supportedTargets(Set.of(io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS)).build();
                }
                public long maximumInputBytes() {return 1048576;}public long maximumOutputBytes() {return 1048576;}
                public io.saasforge.fileparsing.core.stage.FileParseProcessorResult execute(io.saasforge.fileparsing.core.stage.FileParseProcessorContext context) {
                    var probes=new java.util.LinkedHashMap<String,Object>();
                    for(var group:context.requireWorkspace().groups())probes.put(group.groupId().toString(),Map.of("documentType","synthetic","confidence",1));
                    var output=new java.util.LinkedHashMap<String,Object>(context.safeInputs());output.put("documentProbes",probes);
                    return io.saasforge.fileparsing.core.stage.FileParseProcessorResult.success(output);
                }
            };
        }
        @Bean @Primary ObjectStoragePort scopedFlowStorage() {return STORAGE;}
        @Bean org.springframework.amqp.core.Declarables scopedFlowTopology() {
            var declarations=new ArrayList<org.springframework.amqp.core.Declarable>();
            for(String channel:List.of("domain-event","async-job")) {
                var exchange=new org.springframework.amqp.core.DirectExchange("scoped-"+channel);
                var queue=new org.springframework.amqp.core.Queue("scoped-"+channel);
                declarations.add(exchange);declarations.add(queue);
                declarations.add(org.springframework.amqp.core.BindingBuilder.bind(queue).to(exchange).with(channel));
            }
            return new org.springframework.amqp.core.Declarables(declarations);
        }
        @Bean FileParseBusinessHandler scopedFlowBusiness(JdbcTemplate jdbc) {
            return new FileParseBusinessHandler() {
                public String handlerCode() {return "scoped.native-flow";}
                public void requireAccess(FileParseBusinessContext context,FileParseBusinessReference reference,FileParseBusinessAction action) {if(!BIZ.equals(reference.bizType()))throw new IllegalArgumentException("wrong business");}
                public FileParseSubmissionAuthorization authorizeSubmission(FileParseBusinessContext context,FileParseBusinessReference reference,String code) {requireAccess(context,reference,FileParseBusinessAction.OPERATE);return new FileParseSubmissionAuthorization(code,reference,new FileParseSourceBinding(BIZ,reference.bizId(),"INPUT"));}
                public FileParseBusinessReadScope resolveReadScope(FileParseBusinessContext context,FileParseBusinessAction action,FileParseBusinessReadCriteria criteria) {return FileParseBusinessReadScope.all();}
                public io.saasforge.fileparsing.core.quality.FileParseQualityAssessment assessQuality(FileParseBusinessContext context,FileParseBusinessReference reference,io.saasforge.fileparsing.core.quality.FileParseQualityView view) {
                    var identity=view.candidate().identity();
                    boolean repaired=Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from file_parse_execution_unit where tenant_id=? and source_app_id=? and request_id=? and parent_unit_code is not null)",Boolean.class,context.tenantId(),context.appId(),identity.requestId()));
                    if(repaired)return io.saasforge.fileparsing.core.quality.FileParseQualityAssessment.accepted();
                    return new io.saasforge.fileparsing.core.quality.FileParseQualityAssessment(
                            io.saasforge.fileparsing.core.quality.FileParseQualityAssessment.Decision.REPAIR_REQUIRED,
                            List.of(new io.saasforge.fileparsing.core.quality.FileParseQualityAssessment.Repair(view.units().getFirst().unitCode(),"SCOPED_PROJECTION_ACCEPTANCE")));
                }
                public BusinessMatchResult match(FileParseBusinessContext context,FileParseBusinessReference reference,FileParseCandidateView candidate) {return BusinessMatchResult.matched();}
                public BusinessValidationResult validate(FileParseBusinessContext context,FileParseBusinessReference reference,FileParseCandidateView candidate) {return BusinessValidationResult.valid();}
                public BusinessAdoptionResult adopt(FileParseBusinessContext context,FileParseBusinessReference reference,FileParseReviewedCandidate candidate) {
                    jdbc.update("insert into scoped_flow_adoption values(?,?,?,?,?::jsonb) on conflict do nothing",context.tenantId(),context.appId(),candidate.identity().candidateItemId(),context.principalId(),JSON.writeValueAsString(candidate));
                    return new BusinessAdoptionResult("SCOPED",candidate.identity().candidateItemId().toString(),null);
                }
            };
        }
    }
    @RestController
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    static class BusinessController {
        private final FileParseBusinessSubmissionService service;
        BusinessController(FileParseBusinessSubmissionService service) {this.service=service;}
        record Input(String fileCode,String filename,long sizeBytes,String checksumSha256) { }
        record Submit(List<Input> inputs) { }
        @PostMapping("/api/v1/scoped-flow/submit")
        @RequirePermission(permissionCode="file-parsing:request:submit",resourceCode="file-parsing:request",scope=DataScopeType.ALL)
        public WebResponse<?> submit(@RequestBody Submit body) {
            var inputs=new ArrayList<SubmitFileParseInputItemCommand>();
            for(var file:body.inputs())inputs.add(new SubmitFileParseInputItemCommand(file.fileCode(),file.fileCode(),file.filename(),"application/json",file.sizeBytes(),file.checksumSha256(),inputs.size(),FileParseInputSourceKind.BOUND_FILE));
            return WebResponse.success(service.submit(new SubmitBusinessFileParseCommand(SecurityContextHolder.requireContext(),PROFILE,inputs,new FileParseBusinessReference(BIZ,"same-business"),"same-key")));
        }
    }
}
