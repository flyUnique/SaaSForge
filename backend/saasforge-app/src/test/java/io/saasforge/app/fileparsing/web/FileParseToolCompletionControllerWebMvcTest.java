package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.asynctask.adapter.security.HmacAsyncJobWritebackTokenService;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers=FileParseToolCompletionController.class,properties={"saasforge.auth.token-secret=tool-completion-controlled-auth-secret-with-enough-length","saasforge.auth.token-ttl=30m"})
@Import(FileParseToolCompletionControllerWebMvcTest.Contracts.class)
class FileParseToolCompletionControllerWebMvcTest extends AbstractWebMvcSliceTest {
    static final String HASH="a".repeat(64);
    static final String PATH="/api/v1/file-parsing/tool-completions/managed-functions/300";
    @MockitoBean ManagedFunctionNativeInvocationService nativeFunctions;
    @MockitoBean FileParseRemoteToolSourcePort sources;
    @Autowired AsyncJobWritebackTokenService callbacks;
    @Autowired FileParseToolEnvelopeCodec codec;
    @Autowired Clock clock;
    FileParseToolCompletion completion;
    AsyncJobWritebackContext context;
    final AtomicBoolean recorded=new AtomicBoolean();
    @BeforeEach void original() {
        var now=clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var scope=new FileParseFlowScope(7L,10L);
        var reference=new FileParseFlowRuntimeRecords.NativeReference("MANAGED_FUNCTION_INVOCATION",300L,FileParseFlowRuntimeRecords.NativeUse.DISPATCH,"tool:1",HASH);
        var identity=new FileParseToolInvocation.Identity("native:actual:invocation",new FileParseFlowOwner.StageOwner(scope,100L,FileParseStageCode.EXTRACT),
                200L,201L,202L,1,0,1,900L,901L,1,1,500L,null,null,"remote.fixture","1",HASH,HASH,reference,now.minusSeconds(1),now.plusSeconds(300));
        completion=new FileParseToolCompletion("file-parse-tool/v1",identity,new FileParseToolCompletion.Result(JsonContractSupport.strictMapper().readTree("{\"actual\":true}"),null),
                List.of(new FileParseToolCompletion.Output("json",new CompletedArtifactRef("reserved-file","EXTRACTED_JSON","application/json",2,HASH))));
        context=new AsyncJobWritebackContext(7L,10L,901L,1,identity.invocationCode(),Set.of(AsyncJobWritebackOperation.NATIVE_RESULT),now,identity.deadline(),"fixture");
        recorded.set(false);
        var plan=new NativeCallPlan(reference.kind(),"function","1",HASH,HASH,"tool",1,identity.deadline());
        var slots=List.of(new FileParseRemoteToolSourcePort.Reservation("json","reserved-file","EXTRACTED_JSON",List.of("application/json"),20,true));
        when(sources.find(any())).thenAnswer(invocation -> {
            var locator=(io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution)invocation.getArgument(0);
            if(!locator.scope().equals(scope) || !locator.nativeId().equals(300L))return Optional.empty();
            return Optional.of(new FileParseRemoteToolSourcePort.Stored(identity,plan,slots,
                    recorded.get()?new NativeCallOutcome.KnownReturned(reference,JsonContractSupport.strictMapper().valueToTree(completion)):
                    new NativeCallOutcome.Unknown(reference,"FUNCTION_NATIVE_OUTCOME_UNCONFIRMED"),recorded.get()?completion:null));
        });
        when(nativeFunctions.complete(any(),eq(300L),any())).thenAnswer(invocation -> {recorded.set(true);return null;});
    }
    String callback(AsyncJobWritebackContext value) {return "Bearer "+callbacks.issue(value);}
    @Test void validDedicatedCallbackRecordsNativeFirstAndDuplicateIsAnAcknowledgementOnly() throws Exception {
        for(int i=0;i<2;i++)mockMvc.perform(put(PATH).header(HttpHeaders.AUTHORIZATION,callback(context)).contentType(MediaType.APPLICATION_JSON).content(codec.writeToolCompletion(completion)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.nativeId").value("300"))
                .andExpect(jsonPath("$.data.state").value("RECORDED")).andExpect(jsonPath("$.data.value").doesNotExist())
                .andExpect(jsonPath("$.data.completionDigest").value(CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(completion))));
        verify(nativeFunctions,times(2)).complete(eq(context),eq(300L),any());
    }
    @Test void noTokenWrongSignatureOrdinaryAdminAndOrdinaryWritebackCannotComplete() throws Exception {
        var body=codec.writeToolCompletion(completion);
        mockMvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(PATH).header(HttpHeaders.AUTHORIZATION,callback(context)+"changed").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(PATH).header(HttpHeaders.AUTHORIZATION,bearer()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        var ordinary=new AsyncJobWritebackContext(7L,10L,901L,1,context.invocationCode(),Set.of(AsyncJobWritebackOperation.RESULT),context.issuedAt(),context.expiresAt(),"fixture");
        mockMvc.perform(put(PATH).header(HttpHeaders.AUTHORIZATION,callback(ordinary)).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        verifyNoInteractions(sources,nativeFunctions);
    }
    @Test void stageV3UnknownFieldsWrongAttemptAndUnreservedFileNeverReachTheNativeRecorder() throws Exception {
        var body=codec.writeToolCompletion(completion);
        for(String rejected:List.of("{\"contractVersion\":\"file-parse-stage/v3\"}",body.replace("\"attemptId\":\"202\"","\"attemptId\":\"203\""),
                body.replace("reserved-file","forged-file"),body.replace("\"result\":{","\"actorId\":\"99\",\"result\":{"))) {
            mockMvc.perform(put(PATH).header(HttpHeaders.AUTHORIZATION,callback(context)).contentType(MediaType.APPLICATION_JSON).content(rejected)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(nativeFunctions);
    }
    @Test void signedForeignAppAndWrongNativeIdHaveNoRecordingAuthority() throws Exception {
        var foreign=new AsyncJobWritebackContext(7L,20L,901L,1,context.invocationCode(),context.allowedOperations(),context.issuedAt(),context.expiresAt(),"fixture");
        mockMvc.perform(put(PATH).header(HttpHeaders.AUTHORIZATION,callback(foreign)).contentType(MediaType.APPLICATION_JSON).content(codec.writeToolCompletion(completion))).andExpect(status().isForbidden());
        mockMvc.perform(put(PATH.replace("300","301")).header(HttpHeaders.AUTHORIZATION,callback(context)).contentType(MediaType.APPLICATION_JSON).content(codec.writeToolCompletion(completion))).andExpect(status().isBadRequest());
        verifyNoInteractions(nativeFunctions);
    }
    @TestConfiguration(proxyBeanMethods=false) static class Contracts {
        @Bean AsyncJobWritebackTokenService toolTokens(Clock clock) {
            return new HmacAsyncJobWritebackTokenService(JsonContractSupport.strictMapper(),clock,"fixture",
                    Map.of("fixture",java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("controlled-test-fixture-secret-for-native-callback".getBytes(java.nio.charset.StandardCharsets.UTF_8))),Duration.ofHours(1),Duration.ZERO);
        }
        @Bean FileParseToolEnvelopeCodec toolCodec() {return new FileParseToolEnvelopeCodec(JsonContractSupport.strictMapper());}
        @Bean FileParseRemoteToolCompletionService toolCompletionService(FileParseRemoteToolSourcePort sources) {return new FileParseRemoteToolCompletionService(sources);}
    }
}
