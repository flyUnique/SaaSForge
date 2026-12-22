package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.ocr.adapter.persistence.mybatis.JdbcOcrNativeRecognitionRepository;
import io.saasforge.ocr.adapter.persistence.mybatis.MybatisPlusOcrRecognitionRepository;
import io.saasforge.ocr.adapter.persistence.mybatis.OcrRecognitionMapper;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.OcrCapabilityException;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrExecutionProfile;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.security.PrincipalType;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseNativeOcrLedgerPostgresTest extends FileParseFlowPostgresSupport {
    JdbcOcrNativeRecognitionRepository repository;
    @BeforeEach void nativeLedger() {
        jdbc.execute("truncate ocr_recognition");
        if(!sql.getConfiguration().hasMapper(OcrRecognitionMapper.class))sql.getConfiguration().addMapper(OcrRecognitionMapper.class);
        repository=new JdbcOcrNativeRecognitionRepository(jdbc,tx,JSON,IDS::incrementAndGet,CLOCK,
                new MybatisPlusOcrRecognitionRepository(sql.getMapper(OcrRecognitionMapper.class)));
    }
    OcrNativeRecognitionCall call(long app) {
        return new OcrNativeRecognitionCall(7L,app,"native:ocr:test",HASH,DEADLINE,
                new OcrNativeRecognitionCall.Origin(901L,1,"async-job:901/attempt:1",new AsyncJobRequester(PrincipalType.SYS_USER,8L)),
                new OcrNativeRecognitionCall.Source("actual-source",HASH,"image/png",100,200),
                new OcrNativeRecognitionCall.Target(OcrRecognitionType.GENERAL_TEXT,
                        new OcrExecutionProfile(app,"text-primary","registered-1","local",Map.of(),null),HASH));
    }
    OcrProviderResult raw() {return new OcrProviderResult("provider-actual","text",List.of(),List.of(new OcrTextBlock("actual returned text",0.94)),List.of(),List.of());}
    @Test void preparationIsScopedImmutableAndDoesNotFabricateAnOcrJob() {
        var prepared=repository.prepare(call(10));
        assertThat(prepared.firstPreparation()).isTrue();assertThat(repository.prepare(call(10)).firstPreparation()).isFalse();
        assertThat(repository.prepare(call(10)).fact().id()).isEqualTo(prepared.fact().id());
        assertThat(repository.find(7L,20L,prepared.fact().id())).isEmpty();
        assertThat(new io.saasforge.ocr.adapter.persistence.mybatis.JdbcOcrNativeIdentityLookup(jdbc,repository).findByIdentity(7L,10L,call(10).callIdentity())).contains(prepared.fact());
        assertThat(new io.saasforge.ocr.adapter.persistence.mybatis.JdbcOcrNativeIdentityLookup(jdbc,repository).findByIdentity(7L,20L,call(10).callIdentity())).isEmpty();
        assertThat(new io.saasforge.ocr.adapter.persistence.mybatis.JdbcOcrNativeIdentityLookup(jdbc,repository).findByIdentity(8L,10L,call(10).callIdentity())).isEmpty();
        assertThatThrownBy(() -> repository.prepare(call(20))).hasMessageContaining("OCR_NATIVE_CALLER_NOT_CURRENT");
        assertThat(jdbc.queryForObject("select async_job_id from ocr_recognition where id=?",Long.class,prepared.fact().id())).isNull();
        assertThat(jdbc.queryForObject("select native_requested_by_id from ocr_recognition where id=?",Long.class,prepared.fact().id())).isEqualTo(8L);
        assertThatThrownBy(() -> jdbc.update("update ocr_recognition set file_code='changed' where id=?",prepared.fact().id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void aLostOrUnknownDispatchIsNeverClaimedAgainAndALateOriginalReturnIsKept() {
        var fact=repository.prepare(call(10)).fact();assertThat(repository.claim(fact)).isTrue();assertThat(repository.claim(fact)).isFalse();
        repository.unknown(fact,"OCR_NATIVE_RESPONSE_LOST");assertThat(repository.claim(fact)).isFalse();
        assertThatThrownBy(() -> jdbc.update("update ocr_recognition set native_state='DISPATCHED' where id=?",fact.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
        jdbc.update("update async_job set status='CANCELLED' where job_id=901");
        repository.returned(fact,raw());
        var returned=repository.find(7L,10L,fact.id()).orElseThrow();
        assertThat(returned.state()).isEqualTo(OcrNativeRecognitionRepository.State.RETURNED);
        assertThat(returned.result()).isEqualTo(raw());assertThat(returned.unknownCode()).isEqualTo("OCR_NATIVE_RESPONSE_LOST");
        assertThat(returned.quality().meanConfidence()).isEqualByComparingTo("0.94");
        assertThat(repository.claim(fact)).isFalse();assertThat(repository.find(7L,20L,fact.id())).isEmpty();
        assertThatThrownBy(() -> jdbc.update("update ocr_recognition set result_payload='{}' where id=?",fact.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void returnedRawIsAcceptedAfterLocalCrashWithoutNewProviderCall() {
        var calls=new AtomicInteger();var sync=mock(SynchronousOcrRecognitionService.class);
        when(sync.recognize(any(SynchronousOcrCommand.class))).thenAnswer(invocation -> {calls.incrementAndGet();return raw();});
        var original=repository.prepare(call(10)).fact();var service=new NativeOcrRecognitionService(repository,sync);
        var command=new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT,URI.create("https://controlled.invalid/source"),"page.png","image/png",100,200,"local",call(10).target().executionProfile());
        assertThat(service.dispatch(original,() -> command).result()).isEqualTo(raw());
        // Rebuild the caller after a lost local acceptance. Source inspection uses the same owned raw fact.
        var restarted=new NativeOcrRecognitionService(repository,sync);
        assertThat(restarted.dispatch(original,() -> {throw new AssertionError("no source IO on replay");}).result()).isEqualTo(raw());
        assertThat(calls).hasValue(1);
    }
    @Test void onlyAnExplicitKnownProviderFailureAllowsTechnicalRetry() {
        var sync=mock(SynchronousOcrRecognitionService.class);
        when(sync.recognize(any(SynchronousOcrCommand.class))).thenThrow(new OcrCapabilityException("OCR_PROVIDER_UNAVAILABLE","safe",true,false));
        var fact=repository.prepare(call(10)).fact();var service=new NativeOcrRecognitionService(repository,sync);
        var command=new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT,URI.create("https://controlled.invalid/source"),"page.png","image/png",100,200,"local",call(10).target().executionProfile());
        assertThat(service.dispatch(fact,() -> command).state()).isEqualTo(OcrNativeRecognitionRepository.State.UNKNOWN);
        assertThat(repository.claim(fact)).isFalse();
    }
    @Test void ownedInspectionAfterCancellationReadsOnlyTheOriginalScopedFact() {
        var run=freeze();var lease=nodes.claim(ready(run),authority(),CLOCK).orElseThrow();
        var fact=repository.prepare(call(10)).fact();repository.claim(fact);repository.returned(fact,raw());
        var plan=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("OCR_RECOGNITION","text-primary","registered-1",call(10).target().bindingDigest(),HASH,"ocr",1,DEADLINE);
        var reference=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference("OCR_RECOGNITION",fact.id(),io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());
        var preparation=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(1L,plan,reference,call(10).callIdentity());
        var candidate=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.Candidate(run,nodes.find(lease.node()).orElseThrow(),attempts.find(lease.node().run(),lease.attemptId()).orElseThrow(),List.of(preparation));
        var resources=mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        var inspector=new io.saasforge.fileparsing.adapter.toolflow.extract.OcrNativeInspection(repository,resources);
        jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
        assertThat(inspector.inspect(candidate,preparation)).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        var wrong=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(1L,plan,reference,"forged:identity");
        assertThatThrownBy(() -> inspector.inspect(candidate,wrong)).hasMessageContaining("NATIVE_OCR_SOURCE_BINDING_DRIFT");
    }
    @Test void aDefiniteProviderRejectionAndALowConfidenceReturnRemainDifferentFacts() {
        var fact=repository.prepare(call(10)).fact();repository.claim(fact);
        var low=new OcrProviderResult("actual","text",List.of(),List.of(new OcrTextBlock("uncertain text",0.1)),List.of(),List.of());
        repository.returned(fact,low);var returned=repository.find(7L,10L,fact.id()).orElseThrow();
        assertThat(returned.state()).isEqualTo(OcrNativeRecognitionRepository.State.RETURNED);
        assertThat(returned.quality().meanConfidence()).isEqualByComparingTo("0.1");
        assertThat(returned.failureCode()).isNull();
        var other=call(10);other=new OcrNativeRecognitionCall(other.tenantId(),other.sourceAppId(),"native:ocr:rejected",other.inputDigest(),other.deadline(),other.origin(),other.source(),other.target());
        var rejected=repository.prepare(other).fact();repository.claim(rejected);repository.knownFailure(rejected,"OCR_PROVIDER_UNAVAILABLE",true);
        assertThat(repository.find(7L,10L,rejected.id()).orElseThrow().failureRetryable()).isTrue();
        assertThat(repository.claim(rejected)).isFalse();
    }
    @Test void aSourceFenceFailureBeforeProviderDispatchIsAKnownHardFailure() {
        var sync=mock(SynchronousOcrRecognitionService.class);var original=repository.prepare(call(10)).fact();
        var service=new NativeOcrRecognitionService(repository,sync);
        var result=service.dispatch(original,() -> {throw new IllegalStateException("actual source access was revoked");});
        assertThat(result.state()).isEqualTo(OcrNativeRecognitionRepository.State.KNOWN_FAILED);
        assertThat(result.failureRetryable()).isFalse();org.mockito.Mockito.verifyNoInteractions(sync);
    }
    @Test void anExpiredCallerCannotClaimEvenAReservedCall() {
        var fact=repository.prepare(call(10)).fact();jdbc.update("update async_job set attempts=2 where job_id=901");
        assertThat(repository.claim(fact)).isFalse();
        assertThat(repository.find(7L,10L,fact.id()).orElseThrow().state()).isEqualTo(OcrNativeRecognitionRepository.State.RESERVED);
    }
}
