package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.asynctask.adapter.security.HmacAsyncJobWritebackTokenService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionToolExecutor;
import io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionToolSource;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseResourceProfile;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.adapter.persistence.mybatis.JdbcManagedFunctionNativeInvocationRepository;
import io.saasforge.managedfunction.adapter.remote.DirectHttpRemoteFunctionInvoker;
import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.application.FunctionDefinitionRegistry;
import io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSelector;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.security.PrincipalType;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real HTTP + original HMAC + PostgreSQL native source. Suppliers are controlled loopback fixtures, not real providers. */
class FileParseNativeFunctionHttpPostgresTest extends FileParseFlowPostgresSupport {
    @Test void synchronousToolV1ReturnIsPersistedBeforeLocalAcceptanceAndASecondLookupNeverDispatches() throws Exception {exercise(false);}
    @Test void asynchronousProtectedReturnAfterCancellationDoesNotReviveTheOriginalJobOrFlow() throws Exception {exercise(true);}
    @Test void functionLevelFailureAfterRemoteExecutionDoesNotClaimThatEffectsAreKnown() throws Exception {exercise(false,1);}
    @Test void transportRejectionBeforeExecutionIsASeparateKnownNativeFailure() throws Exception {exercise(false,2);}
    @Test void malformedButActuallyReturnedToolBodyIsKnownHardFailureAndNeverRedispatched() throws Exception {exercise(false,3);}
    void exercise(boolean asynchronous) throws Exception {exercise(asynchronous,0);}
    void exercise(boolean asynchronous,int failureMode) throws Exception {
        jdbc.execute("truncate managed_function_invocation");
        var codec=new FileParseToolEnvelopeCodec(JSON);
        var nativeRepository=new JdbcManagedFunctionNativeInvocationRepository(jdbc,tx,JSON,IDS::incrementAndGet,CLOCK);
        var tokens=new HmacAsyncJobWritebackTokenService(JSON,CLOCK,"fixture",Map.of("fixture",java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("controlled-test-native-function-http-key-material".getBytes(StandardCharsets.UTF_8))),Duration.ofHours(1),Duration.ZERO);
        var calls=new AtomicInteger();var callbacks=new AtomicInteger();var callbackEnvelope=new AtomicReference<JsonNode>();
        var failure=new AtomicReference<Throwable>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var client=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(5)).build();
        var nativeService=new AtomicReference<ManagedFunctionNativeInvocationService>();
        var source=new ManagedFunctionToolSource(nativeRepository,codec);
        var acceptance=new FileParseRemoteToolCompletionService(source);
        server.createContext("/invoke",exchange -> {
            try {
                calls.incrementAndGet();var outer=JSON.readTree(exchange.getRequestBody().readAllBytes());
                var invocation=codec.readToolInvocation(outer.path("input").toString());
                assertThat(invocation.input().values().get("text")).isEqualTo("controlled original business value");
                assertThat(invocation.identity().nativeReference().id()).isPositive();
                assertThat(outer.path("issuedAt").asString()).isEqualTo(invocation.identity().issuedAt().toString());
                assertThat(outer.path("expiresAt").asString()).isEqualTo(invocation.identity().deadline().toString());
                var completion=new FileParseToolCompletion(FileParseToolInvocation.VERSION,invocation.identity(),
                        new FileParseToolCompletion.Result(JSON.readTree("{\"extracted\":\"controlled actual return\"}"),null),List.of());
                if(failureMode==2) {exchange.sendResponseHeaders(400,-1);return;}
                if(asynchronous) {
                    var delayed=JSON.createObjectNode();delayed.set("writeback",outer.path("writeback"));delayed.set("completion",JSON.readTree(codec.writeToolCompletion(completion)));
                    callbackEnvelope.set(delayed);exchange.sendResponseHeaders(202,-1);
                } else {
                    var result=JSON.createObjectNode();result.put("schemaVersion","v1");result.put("functionCode",outer.path("functionCode").asString());
                    result.put("invocationCode",outer.path("invocationCode").asString());result.put("executionStatus","COMPLETED");result.put("runtimeRequestId","actual-http-runtime");
                    if(failureMode==1) {
                        result.put("executionStatus","FAILED");result.putNull("output");
                        result.set("error",JSON.readTree("{\"code\":\"FUNCTION_PROCESS_FAILED\",\"message\":\"controlled outer failure\",\"retryable\":true}"));
                    } else {
                        var body=(tools.jackson.databind.node.ObjectNode)JSON.readTree(codec.writeToolCompletion(completion));
                        if(failureMode==3)body.put("unexpectedField",true);
                        result.set("output",body);result.putNull("error");
                    }
                    byte[] bytes=JSON.writeValueAsBytes(result);exchange.getResponseHeaders().add("Content-Type","application/json");exchange.sendResponseHeaders(200,bytes.length);
                    try(var out=exchange.getResponseBody()){out.write(bytes);}
                }
            } catch(Throwable rejected) {failure.set(rejected);exchange.sendResponseHeaders(500,-1);}
            finally {exchange.close();}
        });
        // The actual Spring controller is separately covered by the real-HMAC MVC tests. This fixture exercises the real owning services over HTTP.
        server.createContext("/completion/",exchange -> {
            try {
                callbacks.incrementAndGet();var authenticated=tokens.verify(exchange.getRequestHeaders().getFirst("Authorization").substring(7),NOW);
                var body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);var completion=codec.readToolCompletion(body);
                Long id=Long.valueOf(exchange.getRequestURI().getPath().substring("/completion/".length()));
                var verified=new VerifiedRemoteExecution(VerifiedRemoteExecution.Producer.MANAGED_FUNCTION,SCOPE,id,CanonicalJson.sha256Hex(JSON.valueToTree(completion)));
                acceptance.validateSource(verified,completion);nativeService.get().complete(authenticated,id,JSON.readTree(body));
                assertThat(acceptance.accept(verified,completion)).isInstanceOf(NativeCallOutcome.KnownReturned.class);
                exchange.sendResponseHeaders(204,-1);
            } catch(Throwable rejected) {failure.set(rejected);exchange.sendResponseHeaders(400,-1);}
            finally {exchange.close();}
        });
        server.start();
        try {
            var endpoint=URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/invoke");
            var target=new ManagedFunctionTargetSnapshot("controlled-http",ManagedFunctionPlatform.GENERIC,ManagedFunctionTransport.DIRECT_HTTP,
                    asynchronous?InvocationMode.ASYNC:InvocationMode.SYNC,1,true,null,null,null,null,endpoint,ManagedFunctionSessionRouting.none(),Duration.ofSeconds(60),"registered-1");
            var definition=new FunctionDefinition("tool.fixture",Set.of(target.invocationMode()),Set.of(target.transport()),Duration.ofSeconds(60),1048576,1048576,
                    value -> "file-parse-tool/v1".equals(value.get("contractVersion")),value -> "file-parse-tool/v1".equals(value.get("contractVersion")));
            var routes=mock(ManagedFunctionRouteSource.class);when(routes.targetSnapshots(eq(10L),eq("tool.fixture"))).thenReturn(List.of(target));
            var functionCodec=new ManagedFunctionEnvelopeCodec(JSON);
            var functions=new ManagedFunctionService(new FunctionDefinitionRegistry(List.of(() -> List.of(definition))),new ManagedFunctionRouteSelector(),routes,List.of(),
                    List.of(new DirectHttpRemoteFunctionInvoker(client,functionCodec,ignored -> {})),functionCodec,java.time.Clock.offset(CLOCK,Duration.ofSeconds(1)),null);
            nativeService.set(new ManagedFunctionNativeInvocationService(nativeRepository,functions,tokens,"fixture",CLOCK));
            var input=new FileParseToolInput(Map.of("text","controlled original business value"),Map.of(),List.of());
            String inputDigest=CanonicalJson.sha256Hex(JSON.valueToTree(input));var run=freeze();var a=authority();
            var authority=new FlowExecutionAuthority(a.ownerGeneration(),a.flowGeneration(),a.parentJobId(),a.executionWindowNo(),a.deadline(),a.childJobId(),a.childJobAttempt(),
                    a.supervisionGeneration(),a.supervisionAttempt(),inputDigest,a.toolDigest(),a.leaseUntil());
            var lease=nodes.claim(ready(run),authority,CLOCK).orElseThrow();var node=nodes.find(lease.node()).orElseThrow();
            var plan=new NativeCallPlan("MANAGED_FUNCTION_INVOCATION","tool.fixture","registered-1",HASH,inputDigest,"tool",1,lease.authority().leaseUntil());
            var snapshot=FileParseRemoteToolSourceSnapshot.from(run,node,lease,"remote.fixture","1",plan,List.of(),NOW);
            var operation=new ManagedFunctionToolExecutor(lease,snapshot,target,new AsyncJobRequester(PrincipalType.SYS_USER,8L),nativeRepository,nativeService.get(),codec,() -> {},
                    identity -> JSON.convertValue(JSON.readTree(codec.writeToolInvocation(new FileParseToolInvocation("file-parse-tool/v1",identity,input,
                            new FileParseResourceProfile(1,1,1024,60),List.of(),List.of()))),new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}),
                    id -> URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/completion/"+id));
            var prepared=operation.prepare("native:http:tool:"+(asynchronous?"async":"sync"),plan);
            var result=operation.dispatch(prepared.reference(),plan);
            assertThat(failure.get()).isNull();assertThat(calls).hasValue(1);
            if(failureMode==1) {
                assertThat(result).isInstanceOf(NativeCallOutcome.Unknown.class);
                assertThat(operation.dispatch(prepared.reference(),plan)).isInstanceOf(NativeCallOutcome.Unknown.class);
                assertThat(calls).hasValue(1);return;
            }
            if(failureMode==2) {
                assertThat(result).isInstanceOf(NativeCallOutcome.KnownFailure.class);
                assertThat(((NativeCallOutcome.KnownFailure)result).failure().code()).isEqualTo("DIRECT_HTTP_RESPONSE_REJECTED");
                assertThat(operation.dispatch(prepared.reference(),plan)).isEqualTo(result);assertThat(calls).hasValue(1);return;
            }
            if(failureMode==3) {
                assertThat(result).isInstanceOf(NativeCallOutcome.KnownFailure.class);
                var invalid=(NativeCallOutcome.KnownFailure)result;
                assertThat(invalid.failure().kind()).isEqualTo(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.HARD);
                assertThat(invalid.failure().code()).isEqualTo("FLOW_REMOTE_TOOL_OUTPUT_INVALID");
                assertThat(nativeRepository.find(7L,10L,prepared.reference().id()).orElseThrow().state())
                        .isEqualTo(io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository.State.RETURNED);
                assertThat(operation.dispatch(prepared.reference(),plan)).isEqualTo(result);assertThat(calls).hasValue(1);return;
            }
            if(asynchronous) {
                assertThat(result).isInstanceOf(NativeCallOutcome.Unknown.class);
                jdbc.update("update async_job set status='CANCELLED',attempts=2 where job_id=901");
                jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
                var delayed=callbackEnvelope.get();assertThat(delayed).isNotNull();
                var callback=HttpRequest.newBuilder(URI.create(delayed.path("writeback").path("baseUrl").asString())).timeout(Duration.ofSeconds(5))
                        .header("Authorization","Bearer "+delayed.path("writeback").path("token").asString()).header("Content-Type","application/json")
                        .PUT(HttpRequest.BodyPublishers.ofString(delayed.path("completion").toString())).build();
                assertThat(client.send(callback,HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(204);
                assertThat(client.send(callback,HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(204);
                assertThat(failure.get()).isNull();assertThat(callbacks).hasValue(2);
                assertThat(jdbc.queryForObject("select status from async_job where job_id=901",String.class)).isEqualTo("CANCELLED");
                assertThat(jdbc.queryForObject("select state from file_parse_flow_node where id=?",String.class,node.id())).isEqualTo("RUNNING");
            }
            assertThat(operation.lookup(prepared.reference(),plan)).isInstanceOf(NativeCallOutcome.KnownReturned.class);
            assertThat(operation.dispatch(prepared.reference(),plan)).isInstanceOf(NativeCallOutcome.KnownReturned.class);
            assertThat(calls).hasValue(1);
            var stored=nativeRepository.find(7L,10L,prepared.reference().id()).orElseThrow();
            assertThat(stored.call().sourceSnapshot().toString()).doesNotContain("http:","Authorization","token","writeback");
            assertThat(nativeRepository.find(7L,20L,prepared.reference().id())).isEmpty();
        } finally {server.stop(0);}
    }
}
