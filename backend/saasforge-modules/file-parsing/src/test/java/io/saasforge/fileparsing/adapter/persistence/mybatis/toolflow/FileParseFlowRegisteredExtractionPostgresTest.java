package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseArtifactMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseArtifactRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.resource.PostgresFileParseResourceAdmission;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionArtifacts;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionInvocation;
import io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool;
import io.saasforge.fileparsing.adapter.toolflow.extract.OcrNativeInspection;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.PreprocessNativeInspection;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.ocr.adapter.persistence.mybatis.JdbcOcrNativeRecognitionRepository;
import io.saasforge.ocr.adapter.persistence.mybatis.MybatisPlusOcrRecognitionRepository;
import io.saasforge.ocr.adapter.persistence.mybatis.OcrRecognitionMapper;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProfileSelection;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.security.ExecutionScope;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Actual registered Tool/native/SQL/quota/workspace/recovery protocol, with controlled supplier and File facades. */
class FileParseFlowRegisteredExtractionPostgresTest extends FileParseFlowPostgresSupport {
    @TempDir Path storage;
    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true"})
    void aLostLocalAcceptanceRecoversNativeFactsAndOptionalQualityFallbackPreservesItsActualPrefix(boolean fallback, boolean preciseConfidence) throws Exception {
        jdbc.execute("truncate ocr_recognition,file_parse_artifact_relation,file_parse_artifact,file_parse_preprocess_unit_output,file_parse_preprocess_unit,file_parse_resource_lease,file_parse_resource_pool_state");
        for(var mapper:List.of(OcrRecognitionMapper.class,FileParseArtifactMapper.class))if(!sql.getConfiguration().hasMapper(mapper))sql.getConfiguration().addMapper(mapper);
        byte[] image;try(var bytes=new ByteArrayOutputStream()) {ImageIO.write(new BufferedImage(100,200,BufferedImage.TYPE_INT_RGB),"png",bytes);image=bytes.toByteArray();}
        String imageHash=io.saasforge.common.crypto.Sha256Digests.bytes(image);Files.write(storage.resolve("source"),image);
        var source=new FileParseArtifact(31L,7L,10L,100L,null,400L,FileParseArtifactRole.PREPROCESS_PAGE,"controlled-source","image/png",image.length,imageHash,0,null,100,200,true,true,Map.of(),"SYSTEM",null,"async-job:900",NOW);
        var artifactRepository=new MybatisFileParseArtifactRepository(sql.getMapper(FileParseArtifactMapper.class),new FileParsingEntityConverter(JSON));artifactRepository.save(source);
        var profiles=new OcrExecutionProfileRegistry(List.of(new OcrExecutionProfileRegistry.RegisteredProfile(10L,"text-primary","registered-1","local",Map.of(),true)));
        var target=new OcrNativeRecognitionCall.Target(OcrRecognitionType.GENERAL_TEXT,profiles.freeze(10L,new OcrProfileSelection("text-primary","registered-1")),HASH);
        var providerCalls=new AtomicInteger();var provider=new OcrProvider() {
            @Override public String providerCode() {return "local";}
            @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();providerCalls.incrementAndGet();
                assertThat(request.executionProfile()).isEqualTo(target.executionProfile());
                // The exact mean of these two doubles is not itself representable as a double.
                return new OcrProviderResult("controlled-return","text",List.of(
                        new OcrField("amount","10.00",preciseConfidence ? 0.9909241193849028 : 0.99),
                        new OcrField("confidence","1",preciseConfidence ? 0.9909241193849029 : 0.99)),
                        List.of(new OcrTextBlock("actual controlled page text",preciseConfidence ? null : 0.99)),List.of(),List.of());
            }
        };
        var ocrFacts=new JdbcOcrNativeRecognitionRepository(jdbc,tx,JSON,IDS::incrementAndGet,CLOCK,new MybatisPlusOcrRecognitionRepository(sql.getMapper(OcrRecognitionMapper.class)));
        var ocrService=new NativeOcrRecognitionService(ocrFacts,new SynchronousOcrRecognitionService(new OcrProviderRegistry(List.of(provider),"local"),profiles));
        var sourcePage=Map.<String,Object>of("itemKey","page-0","order",0,"pageIndex",0,"source",Map.of("artifactId","31","checksumSha256",imageHash),"target",Map.of("groupId","150","profileVersionId","500","rootCode","root"),"nativeTextLength",0);
        var tool=new OcrExtractTool();var tools=new FileParseToolRegistry(List.of(tool));
        String primary = """
                {"type":"TOOL","id":"recognize","tool":{"code":"document.ocr-extract","version":"1"},
                 "inputs":{"page":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/page"}},
                 "parameters":{"executionProfile":{"code":"text-primary","version":"registered-1"}},"retry":{"maxAttempts":2}}
                """;
        String body = fallback ? """
                {"type":"FALLBACK","id":"fallback","attempts":[{"code":"primary","acceptance":{"minimumConfidence":1},"body":%s},
                 {"code":"backup","body":%s}],"continueOn":{"qualityRejected":true,"contentReasons":[]}}
                """.formatted(primary, primary.replace("\"recognize\"", "\"backup\"")) : primary;
        var definition=FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":" + body + "}");
        try(var engine=new FileParseToolFlowTestRuntime()) {
            var structural=new FileParseFlowCompiler(tools,engine.expressions).compile(new FileParseFlowCompileRequest(definition,FileParseStageCode.EXTRACT,new FileParseFlowPortSchema(tool.descriptor().inputSchema()),ExpressionScopeKey.app(10L),"profile:500",1L,FileParseFlowLimits.defaults(),FileParseFlowCompileRequest.Mode.PUBLISH));
            var pins = new java.util.LinkedHashMap<String,io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding>();
            for (var candidate : io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex.of(definition.body()).values())
                if (candidate instanceof io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool entry) pins.put(entry.id(),
                    new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding(10L,
                    tool.descriptor().code(),"1",CanonicalJson.sha256Hex(JSON.valueToTree(entry.parameters())),
                    io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind.OCR,"text-primary","registered-1",HASH,target.bindingDigest(),
                    new io.saasforge.expression.model.ExpressionImplementationManifest(Map.of("controlled-provider","sha256:"+HASH),Map.of(),Map.of())));
            var compiled=structural.bindTargets(pins);
            var input=new FileParseToolInput(Map.of("page",sourcePage),Map.of("executionProfile",Map.of("code","text-primary","version","registered-1")),List.of());
            var run=runs.freeze(owner(),compiled,new FileParseFlowInputSnapshot(input().definition(),new FileParseFlowRuntimeRecords.Payload(JSON.valueToTree(input.values()),262144)),window());
            var ref=new FileParseFlowRunRef(SCOPE,run.id());
            var root = fallback ? nodes.activate(ref,"body",FileParseFlowNodeIdentity.key(compiled.digest(),"body",Map.of()),null,null,null,
                    io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.FALLBACK,null,"async-job:900") : null;
            String nodePath = fallback ? "body/attempts/primary" : "body";
            var node=nodes.activate(ref,nodePath,FileParseFlowNodeIdentity.key(compiled.digest(),nodePath,Map.of()),root==null?null:root.id(),null,null,
                    io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.TOOL,901L,"async-job:900");
            FileParseFlowPlanResolver plans=ignored -> new FileParseFlowPlanResolver.Resolved(compiled,false,false);
            var calls=new FileParseFlowNativeCallService(new MybatisFileParseFlowNativeCallRepository(store,plans,tools));
            var resources=new PostgresFileParseResourceAdmission(jdbc,tx,CLOCK);var cpu=policy("cpu:extraction");var vendor=policy("ocr:controlled");
            var files=mock(FileParseArtifactPort.class);var stores=new AtomicInteger();
            when(files.resolveInput(any())).thenAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();ResolveFileParseInputArtifactCommand command=invocation.getArgument(0);
                assertThat(command.fileCode()).isEqualTo(source.fileCode());return new ResolvedFileParseInputArtifact(command.fileCode(),source.artifactRole().name(),"page.png",source.contentType(),source.sizeBytes(),source.checksumSha256(),URI.create("https://controlled.invalid/page"),DEADLINE);
            });
            when(files.readContent(any())).thenAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();ReadFileParseArtifactContentCommand command=invocation.getArgument(0);
                var path=storage.resolve(command.fileCode().equals(source.fileCode())?"source":command.fileCode());byte[] bytes=Files.readAllBytes(path);
                return new FileParseArtifactContent(command.fileCode(),path.getFileName().toString(),command.fileCode().equals(source.fileCode())?"image/png":"application/json",bytes.length,io.saasforge.common.crypto.Sha256Digests.bytes(bytes),bytes);
            });
            when(files.storeArtifact(any())).thenAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();StoreFileParseArtifactCommand command=invocation.getArgument(0);String code="stored-"+stores.incrementAndGet();Files.write(storage.resolve(code),command.bytes());
                return new StoredFileParseArtifact(code,code+".json",command.contentType(),command.bytes().length,io.saasforge.common.crypto.Sha256Digests.bytes(command.bytes()));
            });
            var actualJob=mock(AsyncJob.class);when(actualJob.jobId()).thenReturn(901L);when(actualJob.tenantId()).thenReturn(7L);when(actualJob.sourceAppId()).thenReturn(10L);when(actualJob.executionScope()).thenReturn(ExecutionScope.APP);when(actualJob.status()).thenReturn(AsyncJobStatus.RUNNING);when(actualJob.attempts()).thenReturn(1);
            var authority=new MybatisFileParseFlowArtifactAuthority(store);var nativeFiles=preprocessRepository();
            var inspection=new FileParseFlowNativeInspectionRegistry(List.of(new OcrNativeInspection(ocrFacts,resources),new PreprocessNativeInspection(nativeFiles,resources)));
            var quality=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowOwnedQualityEvidence(
                    new MybatisFileParseFlowRecoveryRepository(store),inspection,tools,
                    List.of(new io.saasforge.fileparsing.adapter.toolflow.extract.OcrNativeQualitySource(ocrFacts)));
            try(var runner=new FileParseResourceCalls(resources,mock(FileParseRequestRepository.class),new FileParsingProperties(),CLOCK,List.of())) {
                var artifactOutput=new FileParseExtractionArtifacts(calls,nativeFiles,authority,files,productionArtifactAdapter(files),runner);
                var invocation=new FileParseExtractionInvocation((r,n,t,i) -> new FileParseExtractionInvocation.Binding(JSON.valueToTree(sourcePage),source,new FileParseExtractionInvocation.Ocr(target,vendor,null),new FileParseFlowPreprocessBudget(1000000,100000),Duration.ofSeconds(60)),
                        calls,ocrFacts,ocrService,mock(AiNativeModelRepository.class),mock(NativeAiModelTurnService.class),authority,files,artifactOutput,resources,cpu,runner);
                FileParseFlowNodeLease original;List<Long> outputIds;String inputDigest;
                try(var prepared=invocation.prepare(run,node,tool,input,actualJob,NOW.plusSeconds(60))) {
                    inputDigest=CanonicalJson.sha256Hex(JSON.valueToTree(prepared.input()));
                    original=nodes.claim(new FlowNodeRef(ref,node.id()),new FlowExecutionAuthority(7,1,900L,1,DEADLINE,901L,1,null,null,inputDigest,compiled.tools().getFirst().descriptorDigest(),NOW.plusSeconds(60)),CLOCK).orElseThrow();
                    var result=prepared.execute(original);assertThat(result.failure()).isNull();assertThat(result.value().at("/candidate/fields/amount").asText()).isEqualTo("10.00");outputIds=result.createdArtifactIds();assertThat(outputIds).hasSize(2);
                    // Drop the actual Node acceptance after both native source and File publication have committed.
                }
                jdbc.update("update async_job set attempts=2 where job_id=901");when(actualJob.attempts()).thenReturn(2);
                var current=new FlowExecutionAuthority(7,1,900L,1,DEADLINE,901L,2,null,null,inputDigest,compiled.tools().getFirst().descriptorDigest(),NOW.plusSeconds(60));
                new FileParseFlowNativeRecoveryService(new MybatisFileParseFlowRecoveryRepository(store),plans,tools,inspection).recover(ref,current);
                assertThat(attempts.find(ref,original.attemptId()).orElseThrow().outcome()).isEqualTo(FileParseFlowRuntimeRecords.AttemptOutcome.KNOWN_FAILED);
                assertThat(attempts.find(ref,original.attemptId()).orElseThrow().errorCode()).isEqualTo("FLOW_ACCEPTANCE_LOST");
                var recoveredNode=nodes.find(original.node()).orElseThrow();
                try(var prepared=invocation.prepare(runs.find(ref).orElseThrow(),recoveredNode,tool,input,actualJob,NOW.plusSeconds(60))) {
                    var recovered=nodes.claim(original.node(),current,CLOCK).orElseThrow();var result=prepared.execute(recovered);
                    assertThat(result.failure()).isNull();assertThat(result.createdArtifactIds()).containsExactlyElementsOf(outputIds);
                    attempts.accept(recovered,result);
                }
                assertThat(providerCalls).hasValue(1);assertThat(stores).hasValue(2);
                assertThat(jdbc.queryForObject("select count(*) from ocr_recognition",Integer.class)).isEqualTo(1);
                assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit",Integer.class)).isEqualTo(2);
                assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit_output",Integer.class)).isEqualTo(2);
                assertThat(resources.hasUnknownCalls(7L,10L,100L)).isFalse();
                if (fallback) {
                    var coordinator = new FlowExecutionAuthority(7,1,900L,1,DEADLINE,900L,1,null,null,run.inputDigest(),compiled.digest(),DEADLINE);
                    var fallbackControls = new MybatisFileParseFlowRuntimeRepository(store,(r,n) -> 902L,
                            (r,n,values) -> { throw new AssertionError("no page loop"); },quality);
                    FileParseFlowRuntimeRecords.NodeSnapshot backup = null;
                    for (int tick=0;tick<6 && backup==null;tick++) {
                        var state = fallbackControls.load(ref,coordinator);
                        var delta = new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer().advance(state.run(),compiled,state.facts());
                        assertThat(fallbackControls.commit(ref,coordinator,state.run().versionNo(),delta)).isTrue();
                        backup = fallbackControls.load(ref,coordinator).facts().nodes().values().stream()
                                .map(FileParseFlowRuntimeRecords.NodeFact::node).filter(n -> n.nodePath().equals("body/attempts/backup")).findFirst().orElse(null);
                    }
                    assertThat(backup).isNotNull();
                    when(actualJob.jobId()).thenReturn(902L); when(actualJob.attempts()).thenReturn(1);
                    try (var prepared=invocation.prepare(runs.find(ref).orElseThrow(),backup,tool,input,actualJob,NOW.plusSeconds(60))) {
                        var digest=CanonicalJson.sha256Hex(JSON.valueToTree(prepared.input()));
                        var lease=nodes.claim(new FlowNodeRef(ref,backup.id()),new FlowExecutionAuthority(7,1,900L,1,DEADLINE,902L,1,null,null,
                                digest,compiled.tools().getFirst().descriptorDigest(),NOW.plusSeconds(60)),CLOCK).orElseThrow();
                        var result=prepared.execute(lease);assertThat(result.failure()).isNull();attempts.accept(lease,result);
                    }
                    assertThat(providerCalls).hasValue(2);assertThat(stores).hasValue(4);
                }
                var retained = new MybatisFileParseFlowProofRepository(store,quality).read(owner(),ref);
                var originalCandidate = new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.Candidate(retained.run(),
                        retained.facts().nodes().get(node.instanceKey()).node(),retained.attempts().stream().filter(a -> a.id().equals(original.attemptId())).findFirst().orElseThrow(),
                        retained.decisions().stream().filter(d -> original.attemptId().equals(d.attemptId()) && d.type()==FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION)
                            .map(d -> new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(d.id(),
                                JSON.treeToValue(d.evidence().json().path("nativePlan"),io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan.class),
                                JSON.treeToValue(d.evidence().json().path("nativeReference"),FileParseFlowRuntimeRecords.NativeReference.class),d.evidence().json().path("callIdentity").asText())).toList());
                var quotaBefore = jdbc.queryForList("select * from file_parse_resource_lease order by id");
                for (var preparation : originalCandidate.preparations())
                    assertThat(inspection.readOnly(originalCandidate,preparation))
                            .isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
                var successful = retained.attempts().stream().filter(a -> a.outcome()==FileParseFlowRuntimeRecords.AttemptOutcome.SUCCEEDED).findFirst().orElseThrow();
                var nativeProof = new io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier(retained,inspection);
                assertThat(nativeProof.verify(originalCandidate.node(),successful)).hasSize(3);
                var forgedQuality=retained.decisions().stream().map(decision->{
                    var evidenceBody=decision.evidence().json();
                    if(decision.type()!=FileParseFlowRuntimeRecords.DecisionType.NATIVE_CONFIRMATION || !evidenceBody.path("nativeQuality").isObject())return decision;
                    ((tools.jackson.databind.node.ObjectNode)evidenceBody.path("nativeQuality")).put("confidence",1);
                    return new FileParseFlowRuntimeRecords.DecisionSnapshot(decision.id(),decision.scope(),decision.flowRunId(),decision.nodeId(),decision.attemptId(),
                            decision.flowGeneration(),decision.type(),decision.slot(),decision.selectedCode(),decision.inputDigest(),decision.ruleDigest(),
                            CanonicalJson.sha256Hex(evidenceBody),new FileParseFlowRuntimeRecords.Payload(evidenceBody,decision.evidence().maximumBytes()),decision.originalAttemptId(),
                            decision.reuseSourceDecisionId(),decision.recognitionPathDigest(),decision.occurredAt(),decision.executionRef());
                }).toList();
                var forgedSnapshot=new io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository.Snapshot(retained.run(),retained.facts(),retained.attempts(),
                        forgedQuality,retained.dependencies());
                org.assertj.core.api.Assertions.assertThatThrownBy(()->new io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier(forgedSnapshot,inspection)
                        .verify(originalCandidate.node(),successful)).isInstanceOf(IllegalArgumentException.class);
                for (var missing : List.of(FileParseFlowRuntimeRecords.DecisionType.REUSE,FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION,
                        FileParseFlowRuntimeRecords.DecisionType.NATIVE_CONFIRMATION)) {
                    var incomplete = new io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository.Snapshot(retained.run(),retained.facts(),retained.attempts(),
                            retained.decisions().stream().filter(d -> d.type()!=missing).toList(),retained.dependencies());
                    org.assertj.core.api.Assertions.assertThatThrownBy(() -> new io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier(incomplete,inspection)
                            .verify(originalCandidate.node(),successful)).isInstanceOf(IllegalArgumentException.class);
                }
                var proofMetadata = new io.saasforge.fileparsing.adapter.toolflow.proof.ProductionFlowProofMetadata(JSON,artifactRepository,nativeFiles,
                        ocrFacts,mock(AiNativeModelRepository.class),inspection,tools,
                        value -> assertThat(value.owner()).isEqualTo(owner()), (value,plan) -> assertThat(plan.targetBindings().get("recognize").bindingDigest()).isEqualTo(target.bindingDigest()));
                var proofSession = proofMetadata.open(retained,compiled);
                var acceptedResult = JSON.treeToValue(successful.outputPayload().json(),io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.class);
                assertThat(acceptedResult.value().at("/candidate/fields/confidence").asString()).isEqualTo("1");
                var observed=quality.observed(retained.run(),successful,acceptedResult);
                assertThat(observed.confidence()).isEqualByComparingTo(preciseConfidence ? "0.99092411938490285" : "0.99");assertThat(observed.textLength()).isEqualTo(27);
                assertThat(observed.fieldCount()).isEqualTo(2);
                var noReads=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.class);
                org.mockito.Mockito.when(noReads.nativeCallsForFlow(any(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyInt()))
                        .thenThrow(new AssertionError("coordination must use immutable confirmed quality facts"));
                var cachedQuality=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowOwnedQualityEvidence(
                        noReads,(candidate,preparation)->{throw new AssertionError("coordination must not re-inspect sources");},tools,List.of());
                assertThat(cachedQuality.observedFromFacts(retained.run(),successful,acceptedResult,retained.decisions()))
                        .isEqualTo(observed);
                var unavailableQuality=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowOwnedQualityEvidence(
                        new MybatisFileParseFlowRecoveryRepository(store),(candidate,preparation)->new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.Unknown(preparation.reference(),"SOURCE_UNAVAILABLE"),tools,
                        List.of(new io.saasforge.fileparsing.adapter.toolflow.extract.OcrNativeQualitySource(ocrFacts)));
                org.assertj.core.api.Assertions.assertThatThrownBy(()->unavailableQuality.observed(retained.run(),successful,acceptedResult))
                        .hasMessage("FLOW_QUALITY_NATIVE_SOURCE_UNCONFIRMED");
                var verifiedSource = proofSession.verifyInvocation(originalCandidate.node(),successful,input,acceptedResult);
                assertThat(verifiedSource.input().artifacts()).containsExactly(source);
                assertThat(verifiedSource.dependencies().stream().filter(d -> d.role().equals("OUTPUT")).map(d -> d.referenceId()).toList())
                        .containsExactlyInAnyOrderElementsOf(outputIds);
                var controls = new MybatisFileParseFlowRuntimeRepository(store,(r,n) -> { throw new AssertionError("no new Tool"); },
                        (r,n,values) -> { throw new AssertionError("no new manifest"); },quality);
                var coordinator = new FlowExecutionAuthority(7,1,900L,1,DEADLINE,900L,1,null,null,run.inputDigest(),compiled.digest(),DEADLINE);
                var loaded = controls.load(ref,coordinator);
                var completed = new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer().advance(loaded.run(),compiled,loaded.facts());
                assertThat(controls.commit(ref,coordinator,loaded.run().versionNo(),completed)).isTrue();
                var verifier = new io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier(
                        new MybatisFileParseFlowProofRepository(store,quality),plans,tools,proofMetadata,JSON);
                var fullProof = verifier.prove(owner(),ref);
                assertThat(verifier.verify(owner(),fullProof.proof()).result()).isEqualTo(fullProof.result());
                if (fallback) {
                    assertThat(fullProof.proof().nodes()).hasSize(2);
                    assertThat(fullProof.proof().decisions()).anyMatch(d -> d.kind().equals("FALLBACK_PREFIX"));
                    var all = new MybatisFileParseFlowProofRepository(store,quality).read(owner(),ref);
                    var missingPrefix = new io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository.Snapshot(all.run(),all.facts(),all.attempts(),
                            all.decisions().stream().filter(d -> d.type()!=FileParseFlowRuntimeRecords.DecisionType.FALLBACK_PREFIX).toList(),all.dependencies());
                    var incomplete = new io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier((o,r) -> missingPrefix,plans,tools,proofMetadata,JSON);
                    org.assertj.core.api.Assertions.assertThatThrownBy(() -> incomplete.verify(owner(),fullProof.proof())).isInstanceOf(IllegalArgumentException.class);
                }

                var rawArtifact = outputIds.stream().map(id -> artifactRepository.findById(7L,10L,100L,id).orElseThrow())
                        .filter(value -> value.artifactRole()==FileParseArtifactRole.OCR_RAW).findFirst().orElseThrow();
                jdbc.update("delete from file_parse_artifact where artifact_id=?",rawArtifact.artifactId());
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> verifier.verify(owner(),fullProof.proof()))
                        .isInstanceOf(IllegalStateException.class).hasMessageContaining("provenance");
                artifactRepository.save(rawArtifact);
                var changed = acceptedResult.value(); ((tools.jackson.databind.node.ObjectNode)changed.path("candidate").path("fields")).put("amount","99.00");
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> proofSession.verifyInvocation(originalCandidate.node(),successful,input,
                        new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult(changed,outputIds,List.of(),null))).isInstanceOf(IllegalArgumentException.class);
                jdbc.update("update file_parse_artifact set width=101 where artifact_id=31");
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> proofSession.verifyInvocation(originalCandidate.node(),successful,input,acceptedResult))
                        .isInstanceOf(IllegalArgumentException.class);
                jdbc.update("update file_parse_artifact set width=100 where artifact_id=31");
                assertThat(jdbc.queryForList("select * from file_parse_resource_lease order by id")).isEqualTo(quotaBefore);
                assertThat(providerCalls).hasValue(fallback ? 2 : 1); assertThat(stores).hasValue(fallback ? 4 : 2);
            }
        }
    }
    private static FileParseResourcePolicy policy(String key) {return new FileParseResourcePolicy(false,Set.of(),key,4,4,100,Duration.ofMinutes(1),Duration.ofSeconds(30));}
}
