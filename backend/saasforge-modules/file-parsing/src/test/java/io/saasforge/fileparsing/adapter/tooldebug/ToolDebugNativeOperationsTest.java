package io.saasforge.fileparsing.adapter.tooldebug;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.ai.ToolDebugAiRequests;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugContext;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.OcrCapabilityException;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrExecutionProfile;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolDebugNativeOperationsTest {
    static final tools.jackson.databind.ObjectMapper JSON=JsonContractSupport.strictMapper();
    static final String HASH="a".repeat(64);
    static final Instant NOW=Instant.parse("2026-11-06T00:00:00Z");
    static final FileParseResourcePolicy POLICY=new FileParseResourcePolicy(false,Set.of(),"provider:shared",2,2,100,Duration.ofMinutes(1),Duration.ofSeconds(30));
    static final ExpressionImplementationManifest MANIFEST=new ExpressionImplementationManifest(Map.of("test","sha256:"+HASH),Map.of(),Map.of());
    static final OcrExecutionProfile PROFILE=new OcrExecutionProfile(10L,"text","1","local",Map.of(),null);
    static final OcrNativeRecognitionCall.Target OCR_TARGET=new OcrNativeRecognitionCall.Target(OcrRecognitionType.GENERAL_TEXT,PROFILE,HASH);
    @Test void returnedOcrSurvivesLostLocalAcceptanceAndIsProjectedWithoutAnotherDispatch() throws Exception {
        var ledger=new OcrLedger();var sync=mock(SynchronousOcrRecognitionService.class);var calls=new AtomicInteger();
        when(sync.recognize(any())).thenAnswer(invocation->{calls.incrementAndGet();return raw();});
        var fixture=new Fixture(ledger,new NativeOcrRecognitionService(ledger,sync));
        var context=fixture.context("document.ocr-extract");var tool=org.mockito.Mockito.spy(new io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool());var execution=fixture.freeze("document.ocr-extract",JSON.readTree("{\"executionProfile\":{\"code\":\"text\",\"version\":\"1\"}}"));
        var failures=new AtomicInteger();when(context.store(eq("OCR_RAW"),anyString(),any(byte[].class))).thenAnswer(call->{if(failures.getAndIncrement()==0)throw new IllegalStateException("LOCAL_ACCEPTANCE_LOST");return fixture.artifact(call.getArgument(0),call.getArgument(1),call.getArgument(2));});
        assertThatThrownBy(()->ToolDebugLocalOperations.executeExternal(fixture.ports,tool,context,JSON.createObjectNode(),JSON.createObjectNode(),execution)).hasMessage("LOCAL_ACCEPTANCE_LOST");
        assertThat(ledger.fact.state()).isEqualTo(OcrNativeRecognitionRepository.State.RETURNED);
        var result=ToolDebugLocalOperations.executeExternal(fixture.ports,tool,context,JSON.createObjectNode(),JSON.createObjectNode(),JSON.readTree(execution.toString()));
        assertThat(result.at("/candidate/fields/amount").asString()).isEqualTo("12.50");assertThat(calls).hasValue(1);assertThat(fixture.admissions).hasValue(1);
        assertThat(result.path("raw").has("artifactId")).isFalse();assertThat(ledger.fact.id()).isEqualTo(900L);
        org.mockito.Mockito.verify(tool,org.mockito.Mockito.times(2)).execute(any(),any());
        var removed=new io.saasforge.fileparsing.port.tooldebug.ToolDebugOperationRegistry(List.of(),null,c->BuiltinToolDebugOperations.reconcileNative(fixture.ports,c));
        assertThat(removed.reconcileNative(context).returnedCallIdentities()).containsExactly("tool-debug:101:ocr");assertThat(calls).hasValue(1);
    }
    @Test void unknownOcrIsNeverRedispatchedAfterQuotaExpiryOrRepeatedExecution() throws Exception {
        var ledger=new OcrLedger();var sync=mock(SynchronousOcrRecognitionService.class);var calls=new AtomicInteger();
        when(sync.recognize(any())).thenAnswer(invocation->{calls.incrementAndGet();throw new OcrCapabilityException("OCR_PROVIDER_UNAVAILABLE","controlled response lost",false,false);});
        var fixture=new Fixture(ledger,new NativeOcrRecognitionService(ledger,sync));var context=fixture.context("document.ocr-extract");var tool=org.mockito.Mockito.spy(new io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool());
        var execution=fixture.freeze("document.ocr-extract",JSON.readTree("{\"executionProfile\":{\"code\":\"text\",\"version\":\"1\"}}"));
        for(int attempt=0;attempt<2;attempt++)assertThatThrownBy(()->ToolDebugLocalOperations.executeExternal(fixture.ports,tool,context,JSON.createObjectNode(),JSON.createObjectNode(),execution)).hasMessage("TOOL_DEBUG_NATIVE_UNKNOWN");
        assertThat(ledger.fact.state()).isEqualTo(OcrNativeRecognitionRepository.State.UNKNOWN);assertThat(calls).hasValue(1);assertThat(fixture.admissions).hasValue(1);
        org.mockito.Mockito.verify(tool,org.mockito.Mockito.times(2)).execute(any(),any());
    }
    @Test void layoutUsesRealNativeBlocksAndPreservesIndependentEvidence() throws Exception {
        var ledger=new OcrLedger();var sync=mock(SynchronousOcrRecognitionService.class);
        var blocks=new java.util.ArrayList<io.saasforge.ocr.domain.OcrLayout.Block>();
        for(int index=0;index<2;index++)blocks.add(new io.saasforge.ocr.domain.OcrLayout.Block("b"+index,
                io.saasforge.ocr.domain.OcrLayout.BlockKind.TEXT,index==0?"Label":"25.00",0.99,
                io.saasforge.ocr.adapter.provider.OcrGeometry.polygon(io.saasforge.ocr.adapter.provider.OcrGeometry.rectangle(1+10*index,1,5,2),
                        io.saasforge.ocr.domain.OcrLayout.Frame.INPUT_IMAGE,20,10),index,"/native/"+index));
        var layout=new io.saasforge.ocr.domain.OcrLayout(1,"controlled",List.of(new io.saasforge.ocr.domain.OcrLayout.Page("page",20,10,null,blocks,List.of(),List.of())));
        var raw=new OcrProviderResult("returned","text",List.of(),List.of(),List.of(),List.of(),layout,
                new io.saasforge.ocr.domain.OcrNativeEvidence("controlled","1","recognize","{\"native\":[\"Label\",\"25.00\"]}"));
        when(sync.recognize(any())).thenReturn(raw);var fixture=new Fixture(ledger,new NativeOcrRecognitionService(ledger,sync));
        var parameters=JSON.valueToTree(Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/amount","anchor",Map.of("text","Label"),"required",true,"direction","RIGHT")))));
        var submitted=JSON.readTree("{\"executionProfile\":{\"code\":\"text\",\"version\":\"1\"},\"outputSchema\":{\"type\":\"object\",\"required\":[\"fields\"]}}");
        var execution=ToolDebugNativeOperations.freeze(fixture.ports,"document.layout-extract",user(),JSON.createObjectNode(),parameters,submitted);
        var tool=org.mockito.Mockito.spy(new io.saasforge.fileparsing.adapter.toolflow.extract.LayoutExtractTool());
        var result=ToolDebugLocalOperations.executeExternal(fixture.ports,tool,fixture.context("document.layout-extract"),JSON.createObjectNode(),parameters,execution);
        org.mockito.Mockito.verify(tool).execute(any(),any());
        assertThat(result.at("/candidate/fields/amount").asString()).isEqualTo("25.00");assertThat(result.path("fieldEvidence")).hasSize(1);
        assertThat(result.at("/page/source").has("toolDebugArtifactId")).isTrue();assertThat(result.toString()).doesNotContain("sourceArtifactId","rawArtifactId","runCaseId");
    }
    @Test void nativeReturnAssociationAndQuotaConfirmationFailuresReconcileWithoutAnotherProviderCall() throws Exception {
        for(int failurePoint=0;failurePoint<3;failurePoint++) {
            var ledger=new OcrLedger();var sync=mock(SynchronousOcrRecognitionService.class);var count=new AtomicInteger();
            when(sync.recognize(any())).thenAnswer(call->{count.incrementAndGet();return raw();});
            var fixture=new Fixture(ledger,new NativeOcrRecognitionService(ledger,sync));var context=fixture.context("document.ocr-extract");
            var execution=fixture.freeze("document.ocr-extract",JSON.readTree("{\"executionProfile\":{\"code\":\"text\",\"version\":\"1\"}}"));
            var failures=new AtomicInteger();var recorded=new java.util.concurrent.atomic.AtomicReference<String>();
            final int point=failurePoint;
            org.mockito.Mockito.doAnswer(call->{String state=call.getArgument(3);if(point==0 && "RETURNED".equals(state) && failures.getAndIncrement()==0)throw new org.springframework.dao.DataAccessResourceFailureException("association lost");recorded.set(state);return null;})
                    .when(context).associateNative(anyString(),anyString(),anyLong(),anyString(),any());
            if(point==1)when(fixture.ports.resources().confirmNativeOutcome(any(),any())).thenAnswer(call->{if(failures.getAndIncrement()==0)throw new org.springframework.dao.DataAccessResourceFailureException("first quota confirmation lost");return true;});
            if(point==2)when(fixture.ports.resources().confirmOwnedNativeOutcome(anyLong(),anyLong(),any(),anyLong(),any(),any())).thenAnswer(call->{if(failures.getAndIncrement()==0)throw new org.springframework.dao.DataAccessResourceFailureException("owned quota confirmation lost");return 1;});
            assertThatThrownBy(()->ToolDebugNativeOperations.execute(fixture.ports,"document.ocr-extract",context,JSON.createObjectNode(),JSON.createObjectNode(),execution)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(ledger.fact.state()).isEqualTo(OcrNativeRecognitionRepository.State.RETURNED);
            if(point!=0)assertThat(recorded.get()).isEqualTo("RETURNED");
            var proof=ToolDebugNativeOperations.reconcile(fixture.ports,"document.ocr-extract",context);
            assertThat(proof.returnedCallIdentities()).containsExactly("tool-debug:101:ocr");assertThat(proof.pendingFailure()).isNull();assertThat(recorded.get()).isEqualTo("RETURNED");
            var result=ToolDebugNativeOperations.execute(fixture.ports,"document.ocr-extract",context,JSON.createObjectNode(),JSON.createObjectNode(),execution);
            assertThat(result.at("/candidate/fields/amount").asString()).isEqualTo("12.50");assertThat(count).hasValue(1);
        }
    }
    @Test void stricterSourcePixelsRejectTheActualDirectImageBeforeAnyOcrDispatch() throws Exception {
        var ledger=new OcrLedger();var sync=mock(SynchronousOcrRecognitionService.class);var calls=new AtomicInteger();when(sync.recognize(any())).thenAnswer(invocation->{calls.incrementAndGet();return raw();});
        var fixture=new Fixture(ledger,new NativeOcrRecognitionService(ledger,sync));var p=fixture.ports;var properties=new FileParsingProperties();properties.setMaxPixelsPerPage(1000);properties.getPreprocess().setMaxImageSourcePixels(100);
        var tight=new BuiltinToolDebugOperations.Dependencies(p.preprocess(),p.transforms(),p.resources(),p.cpu(),p.calls(),p.ocrTargets(),p.ocrProfiles(),p.ocrFacts(),p.ocr(),p.aiTargets(),p.useCases(),p.requests(),p.aiFacts(),p.ai(),p.compiler(),p.evaluator(),p.expressionProviders(),p.ocrIdentityLookup(),p.aiIdentityLookup(),p.json(),new BuiltinToolDebugOperations.ExecutionPolicy(properties,null,sync));
        var execution=ToolDebugNativeOperations.freeze(tight,"document.ocr-extract",user(),JSON.createObjectNode(),JSON.createObjectNode(),JSON.readTree("{\"executionProfile\":{\"code\":\"text\",\"version\":\"1\"}}"));
        assertThat(execution.path("_frozenLimits").path("maximumSourcePixels").longValue()).isEqualTo(100);
        assertThatThrownBy(()->ToolDebugNativeOperations.execute(tight,"document.ocr-extract",fixture.context("document.ocr-extract"),JSON.createObjectNode(),JSON.createObjectNode(),execution)).hasMessage("TOOL_DEBUG_IMAGE_INVALID");
        assertThat(calls).hasValue(0);assertThat(ledger.fact).isNull();
    }
    @Test void resourceOriginUsesItsActualIndependentRunAndRejectsAnotherAppJob() throws Exception {
        var fixture=new Fixture(new OcrLedger(),mock(NativeOcrRecognitionService.class));var context=fixture.context("document.ocr-extract");
        var resource=FileParseResourceContext.forToolDebug(context,"actual-call");
        assertThat(resource.ownerType()).isEqualTo(FileParseResourceContext.OwnerType.TOOL_DEBUG_RUN);assertThat(resource.ownerId()).isEqualTo(101L);assertThat(resource.requestId()).isNull();
        var other=AsyncJob.create(7L,20L,501L,new AsyncJobRequester(PrincipalType.SYS_USER,88L),"tool-debug","TOOL_DEBUG","101",Map.of(),1,null,AsyncJobTriggerMode.SCHEDULED,0,Duration.ofSeconds(300),null,NOW);other.markRunning(NOW);
        when(context.job()).thenReturn(other);assertThatThrownBy(()->FileParseResourceContext.forToolDebug(context,"other-call")).hasMessage("TOOL_DEBUG_RESOURCE_ORIGIN_INVALID");
    }
    @Test void targetCatalogCannotListAnotherAppsActiveOcrProfiles() throws Exception {
        var fixture=new Fixture(new OcrLedger(),mock(NativeOcrRecognitionService.class));
        assertThat(ToolDebugNativeOperations.targets(fixture.ports,user(),"OCR")).extracting(value->value.targetId()).containsExactly("text@1");
    }
    @Test void explicitAiVariablesUseTheSelectedTemplateAndReturnedNativeFactIsReusableAcrossContextTraces() throws Exception {
        var fixture=new Fixture(new OcrLedger(),mock(NativeOcrRecognitionService.class));var ledger=new AiLedger();var provider=mock(AiModelProvider.class);var calls=new AtomicInteger();
        var profile=new AiModelProfile("vision-model","controlled","actual-model",10000,1000,Set.of(AiInputModality.TEXT,AiInputModality.IMAGE),4096,8192);
        var target=new AiNativeModelCall.Target("1",profile,HASH);var useCase=new AiUseCase(11L,10L,null,"vision",AiExecutionMode.SYNC,false,null,"vision-model",1,true,88L,88L,NOW,NOW,1L);
        var template=new AiPromptTemplate(12L,10L,null,"vision",1,"Extract for {{customer}}","Page {{page}} schema {{outputSchema}}",
                "{\"type\":\"object\",\"properties\":{\"page\":{\"type\":\"object\"},\"outputSchema\":{\"type\":\"object\"},\"customer\":{\"type\":\"string\"}},\"required\":[\"page\",\"outputSchema\",\"customer\"],\"additionalProperties\":false}","{\"type\":\"object\"}",BigDecimal.ZERO,1000,AiPromptTemplate.Status.ACTIVE,88L,88L,NOW,NOW,1L);
        var resolved=new FileParseAiNativeTargets.Resolved(target,POLICY,MANIFEST,HASH,useCase,template);var targets=mock(FileParseAiNativeTargets.class);when(targets.resolve(eq(10L),anyMap(),any())).thenReturn(resolved);
        when(provider.providerCode()).thenReturn("controlled");when(provider.capabilities()).thenReturn(Set.of(AiProviderCapability.STRUCTURED_OUTPUT));when(provider.generate(any())).thenAnswer(call->{calls.incrementAndGet();AiModelRequest request=call.getArgument(0);
            assertThat(request.messages().getFirst().textContent()).isEqualTo("Extract for Acme");return new AiModelResponse("supplier",JSON.readTree("{\"amount\":900719925474099312345}"),10,5);});
        var service=new NativeAiModelTurnService(ledger,(app,code,version)->new io.saasforge.ai.port.AiNativeModelTargetResolver.Binding(new AiResolvedModelProfile(profile,provider,provider.capabilities()),HASH));
        var requests=new ToolDebugAiRequests((value,schema)->{if(!com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance()).getSchema(JSON.readTree(schema)).validate(value).isEmpty())throw new IllegalArgumentException("VARIABLES_INVALID");},JSON,new FileParsingProperties.Ai());
        var deps=fixture.withAi(targets,requests,ledger,service);var context=fixture.context("document.ai-extract");var submitted=JSON.readTree("{\"executionProfile\":{\"code\":\"vision\",\"version\":\"1\"},\"outputSchema\":{\"type\":\"object\",\"properties\":{\"amount\":{\"type\":\"integer\"}},\"required\":[\"amount\"]},\"variables\":{\"customer\":\"Acme\"}}");
        var execution=ToolDebugNativeOperations.freeze(deps,"document.ai-extract",user(),JSON.createObjectNode(),JSON.createObjectNode(),submitted);
        var tool=org.mockito.Mockito.spy(new io.saasforge.fileparsing.adapter.toolflow.extract.MultimodalExtractTool());
        for(int repeat=0;repeat<2;repeat++) {
            var result=ToolDebugLocalOperations.executeExternal(deps,tool,context,JSON.createObjectNode(),JSON.createObjectNode(),JSON.readTree(execution.toString()));
            assertThat(result.at("/candidate/amount").bigIntegerValue().toString()).isEqualTo("900719925474099312345");
        }
        assertThat(calls).hasValue(1);assertThat(ledger.fact.state()).isEqualTo(AiNativeModelRepository.State.RETURNED);
        org.mockito.Mockito.verify(tool,org.mockito.Mockito.times(2)).execute(any(),any());
    }
    static OcrProviderResult raw(){return new OcrProviderResult("supplier","text",List.of(new OcrField("amount","12.50",0.9)),List.of(),List.of(),List.of());}
    static SecurityContext user(){return new SecurityContext(new TenantContext(7L,"tenant","BUSINESS","Tenant",0),new AppContext(10L,"app","App",0),new SecurityActor(PrincipalType.SYS_USER,88L,"User","ADMIN"),Set.of(),Set.of(),List.of(),"current-trace");}
    static final class Fixture {
        final AtomicInteger admissions=new AtomicInteger();final AtomicLong ids=new AtomicLong(600);final BuiltinToolDebugOperations.Dependencies ports;final byte[] bytes;
        Fixture(OcrLedger ledger,NativeOcrRecognitionService ocr) throws Exception { this(ledger,ocr,null); }
        Fixture(OcrLedger ledger,NativeOcrRecognitionService ocr,FileParseResourceAdmission actualResources) throws Exception {
            var out=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(20,10,BufferedImage.TYPE_INT_RGB),"png",out);bytes=out.toByteArray();
            var resources=actualResources==null?mock(FileParseResourceAdmission.class):actualResources;
            if(actualResources==null)when(resources.tryAcquire(any(),any(),any())).thenAnswer(call->{admissions.incrementAndGet();return new FileParseResourcePermit(801L,802L,call.getArgument(0),"permit",call.getArgument(2),((Instant)call.getArgument(2)).plusSeconds(30));});
            var targets=mock(FileParseOcrNativeTargets.class);when(targets.resolve(eq(10L),anyMap(),any())).thenReturn(new FileParseOcrNativeTargets.Resolved(OCR_TARGET,POLICY,MANIFEST));
            io.saasforge.ocr.port.OcrExecutionProfileCatalog profiles=app->app.equals(10L)?List.of(PROFILE):List.of();
            ports=new BuiltinToolDebugOperations.Dependencies(null,FileParseProjectionTransformRegistry.builtins(JSON),resources,POLICY,ToolDebugAlgorithmsTest.synchronousCalls(),targets,profiles,ledger,ocr,null,null,null,null,null,null,null,null,ledger,null,JSON);
        }
        BuiltinToolDebugOperations.Dependencies withAi(FileParseAiNativeTargets targets,ToolDebugAiRequests requests,AiLedger ledger,NativeAiModelTurnService ai){return new BuiltinToolDebugOperations.Dependencies(null,ports.transforms(),ports.resources(),POLICY,ports.calls(),ports.ocrTargets(),ports.ocrProfiles(),ports.ocrFacts(),ports.ocr(),targets,null,requests,ledger,ai,null,null,null,ports.ocrIdentityLookup(),ledger,JSON);}
        JsonNode freeze(String code,JsonNode value){return ToolDebugNativeOperations.freeze(ports,code,user(),JSON.createObjectNode(),JSON.createObjectNode(),value);}
        ToolDebugContext context(String code) {
            var context=mock(ToolDebugContext.class);var scope=new ToolDebugScope(7L,10L,88L);var file=new ToolDebugRecords.FileInput(301L,401L,"input","input.png","image/png",bytes.length,Sha256Digests.bytes(bytes));
            var job=AsyncJob.create(7L,10L,501L,new AsyncJobRequester(PrincipalType.SYS_USER,88L),"tool-debug","TOOL_DEBUG","101",Map.of(),1,null,AsyncJobTriggerMode.SCHEDULED,0,Duration.ofSeconds(60),null,NOW);job.markRunning(NOW);
            when(context.job()).thenReturn(job);when(context.run()).thenReturn(new ToolDebugRecords.Run(101L,scope,201L,code,"2",HASH,"key",JSON.createObjectNode(),"b".repeat(64),501L,ToolDebugRecords.State.RUNNING,NOW,NOW.plusSeconds(60),NOW,null,null,null,1,0,null,null,null));
            when(context.requester()).thenReturn(user());when(context.executionReference()).thenReturn("async-job:501:attempt:1:tool-debug:101");when(context.inputFile()).thenReturn(Optional.of(file));when(context.readFile(file)).thenReturn(bytes);when(context.processingUrl(file)).thenReturn(URI.create("https://controlled.test/input"));
            when(context.store(anyString(),anyString(),any(byte[].class))).thenAnswer(call->artifact(call.getArgument(0),call.getArgument(1),call.getArgument(2)));return context;
        }
        ToolDebugRecords.Artifact artifact(String role,String type,byte[] body){long id=ids.incrementAndGet();return new ToolDebugRecords.Artifact(id,new ToolDebugScope(7L,10L,88L),201L,101L,role,null,id+1000,"output-"+id,"output",type,body.length,Sha256Digests.bytes(body),"async-job:501",NOW);}
    }
    static final class OcrLedger implements OcrNativeRecognitionRepository,io.saasforge.ocr.port.OcrNativeIdentityLookup {
        Fact fact;
        @Override public Preparation prepare(OcrNativeRecognitionCall call){boolean first=fact==null;if(first)fact=new Fact(900L,call,"producer",State.RESERVED,null,null,null,null,null,null);else assertThat(fact.call()).isEqualTo(call);return new Preparation(fact,first);}
        @Override public Optional<Fact> find(Long tenant,Long app,Long id){return fact!=null && fact.id().equals(id) && fact.call().tenantId().equals(tenant) && fact.call().sourceAppId().equals(app)?Optional.of(fact):Optional.empty();}
        @Override public Optional<Fact> findByIdentity(Long tenant,Long app,String identity){return fact!=null && fact.call().callIdentity().equals(identity)?find(tenant,app,fact.id()):Optional.empty();}
        @Override public boolean claim(Fact original){if(fact.state()!=State.RESERVED)return false;set(State.DISPATCHED,null,null,null);return true;}
        @Override public void returned(Fact original,OcrProviderResult raw){set(State.RETURNED,raw,null,null);}
        @Override public void knownFailure(Fact original,String code,boolean retryable){set(State.KNOWN_FAILED,null,code,null);}
        @Override public void unknown(Fact original,String code){set(State.UNKNOWN,null,null,code);}
        private void set(State state,OcrProviderResult result,String failure,String unknown){fact=new Fact(fact.id(),fact.call(),fact.producerToken(),state,result,result==null?null:CanonicalJson.sha256Hex(JSON.valueToTree(result)),result==null?null:new Quality(result.fields().size(),result.textBlocks().size(),result.tables().size(),result.warnings().size(),null),failure,false,unknown);}
    }
    static final class AiLedger implements AiNativeModelRepository,io.saasforge.ai.port.AiNativeIdentityLookup {
        Fact fact;
        @Override public Preparation prepare(AiNativeModelCall call,AiModelRequest request){boolean first=fact==null;if(first)fact=new Fact(901L,call,request,"producer",State.RESERVED,null,null,null,null,null);else assertThat(fact.call()).isEqualTo(call);return new Preparation(fact,first);}
        @Override public Optional<Fact> find(Long tenant,Long app,Long id){return fact!=null && fact.id().equals(id) && fact.call().tenantId().equals(tenant) && fact.call().sourceAppId().equals(app)?Optional.of(fact):Optional.empty();}
        @Override public Optional<Fact> findByIdentity(Long tenant,Long app,String identity){return fact!=null && fact.call().callIdentity().equals(identity)?find(tenant,app,fact.id()):Optional.empty();}
        @Override public boolean claim(Fact original){if(fact.state()!=State.RESERVED)return false;set(State.DISPATCHED,null,null,null);return true;}
        @Override public void returned(Fact original,AiModelResponse raw){set(State.RETURNED,raw,null,null);}
        @Override public void knownFailure(Fact original,String code,boolean retryable){set(State.KNOWN_FAILED,null,code,null);}
        @Override public void unknown(Fact original,String code){set(State.UNKNOWN,null,null,code);}
        private void set(State state,AiModelResponse result,String failure,String unknown){fact=new Fact(fact.id(),fact.call(),fact.request(),fact.producerToken(),state,result,result==null?null:CanonicalJson.sha256Hex(JSON.valueToTree(result)),failure,false,unknown);}
    }
}
