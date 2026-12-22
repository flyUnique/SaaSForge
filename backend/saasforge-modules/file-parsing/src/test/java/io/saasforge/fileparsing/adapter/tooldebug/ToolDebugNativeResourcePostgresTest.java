package io.saasforge.fileparsing.adapter.tooldebug;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.fileparsing.adapter.ai.ToolDebugAiRequests;
import io.saasforge.fileparsing.adapter.persistence.mybatis.resource.PostgresFileParseResourceAdmission;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.security.PrincipalType;
import io.saasforge.testsupport.PlatformSchemaFixture;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static io.saasforge.fileparsing.adapter.tooldebug.ToolDebugNativeOperationsTest.HASH;
import static io.saasforge.fileparsing.adapter.tooldebug.ToolDebugNativeOperationsTest.JSON;
import static io.saasforge.fileparsing.adapter.tooldebug.ToolDebugNativeOperationsTest.MANIFEST;
import static io.saasforge.fileparsing.adapter.tooldebug.ToolDebugNativeOperationsTest.NOW;
import static io.saasforge.fileparsing.adapter.tooldebug.ToolDebugNativeOperationsTest.POLICY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Actual PostgreSQL quota admission; supplier and native ledger are controlled in memory. */
@Testcontainers(disabledWithoutDocker = true)
class ToolDebugNativeResourcePostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static JdbcTemplate jdbc;
    static PostgresFileParseResourceAdmission resources;
    @BeforeAll static void setup() throws Exception {
        var source=new DriverManagerDataSource(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);jdbc=new JdbcTemplate(source);
        resources=new PostgresFileParseResourceAdmission(jdbc,new TransactionTemplate(new DataSourceTransactionManager(source)),Clock.fixed(NOW,ZoneOffset.UTC));
    }
    @BeforeEach void reset() { jdbc.execute("truncate file_parse_resource_lease,file_parse_resource_pool_state"); }

    @Test void ocrNewCallAndKnownReturnReconciliationUseTheSameRealPostgresSlot() throws Exception {
        org.assertj.core.api.Assertions.assertThatCode(()->ocr(false)).doesNotThrowAnyException();
        reset();
        ocr(true);
    }
    private void ocr(boolean loseAssociation) throws Exception {
        var ledger=new ToolDebugNativeOperationsTest.OcrLedger();var sync=mock(SynchronousOcrRecognitionService.class);var calls=new AtomicInteger();
        when(sync.recognize(any())).thenAnswer(call->{calls.incrementAndGet();return ToolDebugNativeOperationsTest.raw();});
        var fixture=new ToolDebugNativeOperationsTest.Fixture(ledger,new NativeOcrRecognitionService(ledger,sync),resources);
        var context=fixture.context("document.ocr-extract");
        var execution=fixture.freeze("document.ocr-extract",JSON.readTree("{\"executionProfile\":{\"code\":\"text\",\"version\":\"1\"}}"));
        var tool=new io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool();
        if(loseAssociation) {
            var failures=new AtomicInteger();org.mockito.Mockito.doAnswer(call->{if("RETURNED".equals(call.getArgument(3)) && failures.getAndIncrement()==0)throw new org.springframework.dao.DataAccessResourceFailureException("controlled crash");return null;})
                    .when(context).associateNative(anyString(),anyString(),any(),anyString(),any());
            assertThatThrownBy(()->ToolDebugLocalOperations.executeExternal(fixture.ports,tool,context,JSON.createObjectNode(),JSON.createObjectNode(),execution)).isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
            assertLease("recognize:1",true);
            var reconciled=ToolDebugNativeOperations.reconcile(fixture.ports,"document.ocr-extract",context);
            assertThat(reconciled.pendingFailure()).isNull();assertThat(reconciled.returnedCallIdentities()).containsExactly("tool-debug:101:ocr");
            assertLease("recognize:1",false);
        }
        var result=ToolDebugLocalOperations.executeExternal(fixture.ports,tool,context,JSON.createObjectNode(),JSON.createObjectNode(),execution);
        assertThat(result.at("/candidate/fields/amount").asString()).isEqualTo("12.50");assertThat(calls).hasValue(1);assertLease("recognize:1",false);
    }

    @Test void aiNewCallAndKnownReturnReconciliationUseTheSameRealPostgresSlot() throws Exception {
        org.assertj.core.api.Assertions.assertThatCode(()->ai(false,false)).doesNotThrowAnyException();
        reset();
        ai(true,false);
    }
    @Test void legacyAiBareSlotRemainsUnchangedAfterKnownFactReconciliation() throws Exception {
        ai(true,true);
    }
    private void ai(boolean loseAssociation,boolean legacy) throws Exception {
        var fixture=new ToolDebugNativeOperationsTest.Fixture(new ToolDebugNativeOperationsTest.OcrLedger(),mock(NativeOcrRecognitionService.class),resources);
        var ledger=new ToolDebugNativeOperationsTest.AiLedger();var provider=mock(AiModelProvider.class);var calls=new AtomicInteger();
        var profile=new AiModelProfile("vision-model","controlled","actual-model",10000,1000,Set.of(AiInputModality.TEXT,AiInputModality.IMAGE),4096,8192);
        var target=new AiNativeModelCall.Target("1",profile,HASH);var useCase=new AiUseCase(11L,10L,null,"vision",AiExecutionMode.SYNC,false,null,"vision-model",1,true,88L,88L,NOW,NOW,1L);
        var template=new AiPromptTemplate(12L,10L,null,"vision",1,"Extract for {{customer}}","Page {{page}} schema {{outputSchema}}",
                "{\"type\":\"object\",\"properties\":{\"page\":{\"type\":\"object\"},\"outputSchema\":{\"type\":\"object\"},\"customer\":{\"type\":\"string\"}},\"required\":[\"page\",\"outputSchema\",\"customer\"],\"additionalProperties\":false}","{\"type\":\"object\"}",BigDecimal.ZERO,1000,AiPromptTemplate.Status.ACTIVE,88L,88L,NOW,NOW,1L);
        var targets=mock(FileParseAiNativeTargets.class);when(targets.resolve(eq(10L),anyMap(),any())).thenReturn(new FileParseAiNativeTargets.Resolved(target,POLICY,MANIFEST,HASH,useCase,template));
        when(provider.providerCode()).thenReturn("controlled");when(provider.capabilities()).thenReturn(Set.of(AiProviderCapability.STRUCTURED_OUTPUT));
        when(provider.generate(any())).thenAnswer(call->{calls.incrementAndGet();return new AiModelResponse("supplier",JSON.readTree("{\"amount\":12}"),10,5);});
        var service=new NativeAiModelTurnService(ledger,(app,code,version)->new io.saasforge.ai.port.AiNativeModelTargetResolver.Binding(new AiResolvedModelProfile(profile,provider,provider.capabilities()),HASH));
        var requests=new ToolDebugAiRequests((value,schema)->{},JSON,new FileParsingProperties.Ai());var deps=fixture.withAi(targets,requests,ledger,service);
        var context=fixture.context("document.ai-extract");var submitted=JSON.readTree("{\"executionProfile\":{\"code\":\"vision\",\"version\":\"1\"},\"outputSchema\":{\"type\":\"object\",\"properties\":{\"amount\":{\"type\":\"integer\"}},\"required\":[\"amount\"]},\"variables\":{\"customer\":\"Acme\"}}");
        var execution=ToolDebugNativeOperations.freeze(deps,"document.ai-extract",ToolDebugNativeOperationsTest.user(),JSON.createObjectNode(),JSON.createObjectNode(),submitted);
        var tool=new io.saasforge.fileparsing.adapter.toolflow.extract.MultimodalExtractTool();
        if(loseAssociation) {
            var failures=new AtomicInteger();org.mockito.Mockito.doAnswer(call->{if("RETURNED".equals(call.getArgument(3)) && failures.getAndIncrement()==0)throw new org.springframework.dao.DataAccessResourceFailureException("controlled crash");return null;})
                    .when(context).associateNative(anyString(),anyString(),any(),anyString(),any());
            assertThatThrownBy(()->ToolDebugLocalOperations.executeExternal(deps,tool,context,JSON.createObjectNode(),JSON.createObjectNode(),execution)).isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
            assertLease("generate:1",true);
            // Seed the persisted v2 crash state in the test-owned database; production never rewrites this slot.
            if(legacy)jdbc.update("update file_parse_resource_lease set native_slot='generate'");
            var reconciled=ToolDebugNativeOperations.reconcile(deps,"document.ai-extract",context);
            assertThat(reconciled.pendingFailure()).isNull();assertThat(reconciled.returnedCallIdentities()).containsExactly("tool-debug:101:ai");
            if(legacy) {
                assertLease("generate",true);assertThat(calls).hasValue(1);
                org.mockito.Mockito.verify(context,org.mockito.Mockito.never()).store(anyString(),anyString(),any());
                return;
            }
            assertLease("generate:1",false);
        }
        var result=ToolDebugLocalOperations.executeExternal(deps,tool,context,JSON.createObjectNode(),JSON.createObjectNode(),execution);
        assertThat(result.at("/candidate/amount").intValue()).isEqualTo(12);assertThat(calls).hasValue(1);assertLease("generate:1",false);
    }

    @Test void unknownOcrRemainsUnconfirmedAndCannotDispatchAgainAgainstRealAdmission() throws Exception {
        var ledger=new ToolDebugNativeOperationsTest.OcrLedger();var sync=mock(SynchronousOcrRecognitionService.class);var calls=new AtomicInteger();
        when(sync.recognize(any())).thenAnswer(call->{calls.incrementAndGet();throw new io.saasforge.ocr.application.OcrCapabilityException("OCR_PROVIDER_UNAVAILABLE","controlled response lost",false,false);});
        var fixture=new ToolDebugNativeOperationsTest.Fixture(ledger,new NativeOcrRecognitionService(ledger,sync),resources);var context=fixture.context("document.ocr-extract");
        var execution=fixture.freeze("document.ocr-extract",JSON.readTree("{\"executionProfile\":{\"code\":\"text\",\"version\":\"1\"}}"));
        var tool=new io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool();
        for(int attempt=0;attempt<2;attempt++)assertThatThrownBy(()->ToolDebugLocalOperations.executeExternal(fixture.ports,tool,context,JSON.createObjectNode(),JSON.createObjectNode(),execution)).hasMessage("TOOL_DEBUG_NATIVE_UNKNOWN");
        var reconciliation=ToolDebugNativeOperations.reconcile(fixture.ports,"document.ocr-extract",context);
        assertThat(reconciliation.knownCallIdentities()).isEmpty();assertThat(calls).hasValue(1);assertLease("recognize:1",true);
        org.mockito.Mockito.verify(context,org.mockito.Mockito.never()).store(anyString(),anyString(),any());
    }

    @Test void legacyBareSlotRemainsUnchangedAndUnconfirmedEvenWhenItsNativeFactIsKnown() throws Exception {
        var ledger=new ToolDebugNativeOperationsTest.OcrLedger();var sync=mock(SynchronousOcrRecognitionService.class);
        var fixture=new ToolDebugNativeOperationsTest.Fixture(ledger,new NativeOcrRecognitionService(ledger,sync),resources);var context=fixture.context("document.ocr-extract");
        var source=new OcrNativeRecognitionCall.Source("input", "b".repeat(64),"image/png",20,10);
        var call=new OcrNativeRecognitionCall(7L,10L,"tool-debug:101:ocr","c".repeat(64),context.run().deadline(),
                new OcrNativeRecognitionCall.Origin(501L,1,context.executionReference(),new AsyncJobRequester(PrincipalType.SYS_USER,88L)),source,ToolDebugNativeOperationsTest.OCR_TARGET);
        var fact=ledger.prepare(call).fact();ledger.returned(fact,ToolDebugNativeOperationsTest.raw());
        var permit=resources.tryAcquire(FileParseResourceContext.forToolDebug(context,"provider:tool-debug:101:ocr"),POLICY,call.deadline());
        resources.markNativeDispatched(permit,new NativeReference("OCR_RECOGNITION",fact.id(),NativeUse.DISPATCH,"recognize",call.target().bindingDigest()));
        var reconciled=ToolDebugNativeOperations.reconcile(fixture.ports,"document.ocr-extract",context);
        assertThat(reconciled.pendingFailure()).isNull();assertThat(reconciled.returnedCallIdentities()).containsExactly("tool-debug:101:ocr");
        assertLease("recognize",true);
        org.mockito.Mockito.verifyNoInteractions(sync);org.mockito.Mockito.verify(context,org.mockito.Mockito.never()).store(anyString(),anyString(),any());
    }
    private static void assertLease(String slot,boolean unknown) {
        var row=jdbc.queryForMap("select native_slot,outcome_unknown from file_parse_resource_lease");
        assertThat(row.get("native_slot")).isEqualTo(slot);assertThat(row.get("outcome_unknown")).isEqualTo(unknown);
    }
}
