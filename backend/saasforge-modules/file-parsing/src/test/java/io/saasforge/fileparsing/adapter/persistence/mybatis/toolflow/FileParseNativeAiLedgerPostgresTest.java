package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec;
import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationAttemptMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationDebugSnapshotMapper;
import io.saasforge.ai.adapter.persistence.mybatis.JdbcAiNativeModelRepository;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisPlusAiInvocationDebugRepository;
import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiMessageRole;
import io.saasforge.ai.port.AiModelInvocationContext;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.ai.port.AiNativeModelTargetResolver;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.security.PrincipalType;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParseNativeAiLedgerPostgresTest extends FileParseFlowPostgresSupport {
    JdbcAiNativeModelRepository repository;
    AiModelProvider provider;
    AiNativeModelTargetResolver targets;
    @BeforeEach void nativeLedger() {
        jdbc.execute("truncate ai_invocation,ai_invocation_attempt,ai_invocation_debug_snapshot");
        for(var mapper:List.of(AiInvocationAttemptMapper.class,AiInvocationDebugSnapshotMapper.class))
            if(!sql.getConfiguration().hasMapper(mapper))sql.getConfiguration().addMapper(mapper);
        var attempts=new MybatisPlusAiInvocationDebugRepository(sql.getMapper(AiInvocationDebugSnapshotMapper.class),sql.getMapper(AiInvocationAttemptMapper.class));
        repository=new JdbcAiNativeModelRepository(jdbc,tx,JSON,IDS::incrementAndGet,CLOCK,new JsonAiInvocationPayloadCodec(JSON),attempts,Duration.ofDays(30));
        provider=mock(AiModelProvider.class);when(provider.providerCode()).thenReturn("controlled");when(provider.capabilities()).thenReturn(Set.of(AiProviderCapability.STRUCTURED_OUTPUT));
        targets=(app,code,version) -> new AiNativeModelTargetResolver.Binding(new AiResolvedModelProfile(profile(),provider,provider.capabilities()),HASH);
    }
    AiModelProfile profile() {return new AiModelProfile("multimodal-secondary","controlled","fixture-model",10000,1000,Set.of(AiInputModality.TEXT,AiInputModality.IMAGE),4096,8192);}
    AiModelRequest request(List<AiNativeModelCall.Media> media) {
        var message=media.isEmpty()?AiMessage.userText("controlled extraction prompt"):new AiMessage(AiMessageRole.USER,List.of(AiContentPart.text("extract"),AiContentPart.imageUrl(media.getFirst().identity().semanticReference())));
        return new AiModelRequest(profile().code(),profile().modelName(),List.of(message),0,1000,Duration.ofSeconds(60),JSON.readTree("{\"type\":\"object\"}"),List.of(),AiToolChoiceMode.NONE,new AiModelInvocationContext(10L,7L,"actual-trace"));
    }
    AiNativeModelCall call(List<AiNativeModelCall.Media> media) {
        return new AiNativeModelCall(7L,10L,"native:ai:actual",HASH,AiNativeModelCall.requestDigest(request(media)),DEADLINE,
                new AiNativeModelCall.Origin(901L,1,"async-job:901/attempt:1",new AsyncJobRequester(PrincipalType.SYS_USER,8L)),
                new AiNativeModelCall.Target("registered-1",profile(),HASH),media);
    }
    AiModelResponse raw() {return new AiModelResponse("provider-actual",JSON.readTree("{\"unprojectedProviderBody\":true}"),10,5);}
    @Test void prepareFreezesTheRealRequestCallerAndTargetWithoutAnyProviderCall() {
        var saved=repository.prepare(call(List.of()),request(List.of()));
        assertThat(saved.firstPreparation()).isTrue();assertThat(repository.prepare(call(List.of()),request(List.of())).firstPreparation()).isFalse();
        assertThat(repository.find(7L,20L,saved.fact().id())).isEmpty();verify(provider,never()).generate(any());
        assertThat(new io.saasforge.ai.adapter.persistence.mybatis.JdbcAiNativeIdentityLookup(jdbc,repository).findByIdentity(7L,10L,call(List.of()).callIdentity())).contains(saved.fact());
        assertThat(new io.saasforge.ai.adapter.persistence.mybatis.JdbcAiNativeIdentityLookup(jdbc,repository).findByIdentity(7L,20L,call(List.of()).callIdentity())).isEmpty();
        assertThat(new io.saasforge.ai.adapter.persistence.mybatis.JdbcAiNativeIdentityLookup(jdbc,repository).findByIdentity(8L,10L,call(List.of()).callIdentity())).isEmpty();
        assertThat(jdbc.queryForObject("select async_job_id from ai_invocation where id=?",Long.class,saved.fact().id())).isNull();
        assertThatThrownBy(() -> jdbc.update("update ai_invocation set model_name='different' where id=?",saved.fact().id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void rawReturnSurvivesFailedLocalProjectionAndRestartWithoutAnotherModelCall() {
        var count=new AtomicInteger();when(provider.generate(any())).thenAnswer(invocation -> {count.incrementAndGet();return raw();});
        var original=repository.prepare(call(List.of()),request(List.of())).fact();
        var service=new NativeAiModelTurnService(repository,targets);
        assertThat(service.dispatch(original,identity -> {throw new AssertionError("no media");},() -> {}).result()).isEqualTo(raw());
        // The caller loses its local acceptance after this durable raw return.
        var restart=new NativeAiModelTurnService(repository,(app,code,version) -> {throw new AssertionError("no re-resolution on replay");});
        assertThat(restart.dispatch(original,identity -> {throw new AssertionError("no File IO on replay");},() -> {throw new AssertionError("no caller work on replay");}).result()).isEqualTo(raw());
        assertThat(count).hasValue(1);
        assertThat(jdbc.queryForObject("select status from ai_invocation_attempt where invocation_id=?",String.class,original.id())).isEqualTo("SUCCEEDED");
    }
    @Test void lateRawReturnDoesNotRewriteTheTerminalUnknownAttempt() {
        var original=repository.prepare(call(List.of()),request(List.of())).fact();assertThat(repository.claim(original)).isTrue();
        repository.unknown(original,"AI_NATIVE_RESPONSE_LOST");assertThat(repository.claim(original)).isFalse();
        assertThatThrownBy(() -> jdbc.update("update ai_invocation set native_state='DISPATCHED' where id=?",original.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
        jdbc.update("update async_job set status='CANCELLED' where job_id=901");repository.returned(original,raw());
        var known=repository.find(7L,10L,original.id()).orElseThrow();assertThat(known.state()).isEqualTo(AiNativeModelRepository.State.RETURNED);
        assertThat(known.result()).isEqualTo(raw());assertThat(known.unknownCode()).isEqualTo("AI_NATIVE_RESPONSE_LOST");
        assertThat(jdbc.queryForObject("select status from ai_invocation where id=?",String.class,original.id())).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("select status from ai_invocation_attempt where invocation_id=?",String.class,original.id())).isEqualTo("OUTCOME_UNKNOWN");
        assertThatThrownBy(() -> jdbc.update("update ai_invocation set native_returned_payload='{}' where id=?",original.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void mediaTransportIsRegeneratedWithoutPersistingItsSignedUrl() {
        var media=List.of(new AiNativeModelCall.Media(0,1,new AiVerifiedMediaIdentity(10L,7L,450L,HASH,"image/png",100,200)));
        var fact=repository.prepare(call(media),request(media)).fact();
        when(provider.generate(any())).thenAnswer(invocation -> {
            AiModelRequest dispatched=invocation.getArgument(0);assertThat(dispatched.messages().getFirst().contentParts().get(1).url()).isEqualTo(URI.create("https://controlled.invalid/image?signature=private"));return raw();
        });
        var service=new NativeAiModelTurnService(repository,targets);
        assertThat(service.dispatch(fact,identity -> URI.create("https://controlled.invalid/image?signature=private"),() -> {}).state()).isEqualTo(AiNativeModelRepository.State.RETURNED);
        assertThat(jdbc.queryForObject("select request_payload from ai_invocation where id=?",String.class,fact.id())).contains("urn:ai-media:").doesNotContain("signature","https://");
    }
    @Test void ownedInspectionUsesOriginalRawAfterCancellationAndRejectsAnotherIdentity() {
        var run=freeze();var lease=nodes.claim(ready(run),authority(),CLOCK).orElseThrow();
        var original=repository.prepare(call(List.of()),request(List.of())).fact();repository.claim(original);repository.returned(original,raw());
        var target=original.call().target();
        var plan=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("AI_INVOCATION",target.profile().code(),target.profileVersion(),target.bindingDigest(),HASH,"ai",1,DEADLINE);
        var ref=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference("AI_INVOCATION",original.id(),io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());
        var preparation=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(1L,plan,ref,original.call().callIdentity());
        var candidate=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.Candidate(run,nodes.find(lease.node()).orElseThrow(),attempts.find(lease.node().run(),lease.attemptId()).orElseThrow(),List.of(preparation));
        var inspector=new io.saasforge.fileparsing.adapter.toolflow.extract.AiNativeInspection(repository,mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class));
        jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
        assertThat(inspector.inspect(candidate,preparation)).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        var forged=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(1L,plan,ref,"forged:identity");
        assertThatThrownBy(() -> inspector.inspect(candidate,forged)).hasMessageContaining("NATIVE_AI_SOURCE_BINDING_DRIFT");
    }
    @Test void anExplicitKnownResponseAndARetryableUnknownResponseRemainDifferentFacts() {
        var original=repository.prepare(call(List.of()),request(List.of())).fact();
        when(provider.generate(any())).thenThrow(new io.saasforge.ai.adapter.provider.ProviderException("AI_PROVIDER_REJECTED","safe",true,true));
        var service=new NativeAiModelTurnService(repository,targets);
        assertThat(service.dispatch(original,identity -> {throw new AssertionError();},() -> {}).state()).isEqualTo(AiNativeModelRepository.State.KNOWN_FAILED);
        assertThat(repository.find(7L,10L,original.id()).orElseThrow().failureRetryable()).isTrue();
        assertThat(repository.claim(original)).isFalse();
    }
    @Test void aChangedServerProviderBindingIsRejectedBeforeProviderIo() {
        var fact=repository.prepare(call(List.of()),request(List.of())).fact();
        var service=new NativeAiModelTurnService(repository,(app,code,version) -> new AiNativeModelTargetResolver.Binding(new AiResolvedModelProfile(profile(),provider,provider.capabilities()),"b".repeat(64)));
        assertThat(service.dispatch(fact,identity -> {throw new AssertionError();},() -> {}).state()).isEqualTo(AiNativeModelRepository.State.KNOWN_FAILED);
        verify(provider,never()).generate(any());
    }
    @Test void anotherAppsContextCannotPrepareOrCompleteTheOriginalAppsCall() {
        var original=repository.prepare(call(List.of()),request(List.of())).fact();var accepted=request(List.of());
        var foreignRequest=new AiModelRequest(accepted.modelProfileCode(),accepted.modelName(),accepted.messages(),accepted.temperature(),accepted.maxOutputTokens(),accepted.timeout(),accepted.responseSchema(),accepted.tools(),accepted.toolChoiceMode(),new AiModelInvocationContext(20L,7L,"other-app"));
        var previous=original.call();var foreign=new AiNativeModelCall(7L,20L,previous.callIdentity(),previous.inputDigest(),AiNativeModelCall.requestDigest(foreignRequest),previous.deadline(),previous.origin(),previous.target(),List.of());
        assertThatThrownBy(() -> repository.prepare(foreign,foreignRequest)).hasMessageContaining("AI_NATIVE_CALLER_NOT_CURRENT");
        var forged=new AiNativeModelRepository.Fact(original.id(),foreign,foreignRequest,original.producerToken(),original.state(),null,null,null,null,null);
        assertThatThrownBy(() -> repository.returned(forged,raw())).hasMessageContaining("AI_NATIVE_NOT_FOUND");
        assertThat(repository.find(7L,10L,original.id()).orElseThrow().state()).isEqualTo(AiNativeModelRepository.State.RESERVED);
        assertThat(jdbc.queryForObject("select count(*) from ai_invocation where source_app_id=20",Integer.class)).isZero();
    }

}
