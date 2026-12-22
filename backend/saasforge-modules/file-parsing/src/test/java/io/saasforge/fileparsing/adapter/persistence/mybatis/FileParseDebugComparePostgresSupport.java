package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugCompareService;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalPlanner;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseRuleReplayEngine;
import io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalFiles;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.port.OcrProvider;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Shared real PostgreSQL fixture; contains no executable test methods. */
abstract class FileParseDebugComparePostgresSupport extends FileParseDebugTerminalRetentionPostgresSupport {
    @org.junit.jupiter.api.BeforeEach void clearTechnical() { jdbc.execute("truncate file_parse_debug_ocr_call,file_parse_debug_technical_file,file_parse_resource_lease,file_parse_resource_pool_state"); }

    FileParseDebugPlanFactory runPlans;

    FileParseDebugExecutionOwner runOwners;

    io.saasforge.fileparsing.application.debug.FileParseRuleReplayService runReplay;

    Long compareVersion=31L;

    Long selectedRequest=100L;

    long maximumInputBytes=20L*1024*1024;

    int maximumPages=10;

    long maximumPixels=40_000_000;

    List<Long> selectedInputs=List.of(101L);

    Map<String,Object> extractParameters=Map.of();

    boolean aiEnabled;

    boolean alternateTemplate;

    boolean normalSource;
    boolean ordinaryReceiptSource;
    io.saasforge.fileparsing.core.stage.FileParseProcessorResult ordinaryStageResult;
    io.saasforge.fileparsing.core.stage.FileParseStageExecutionException ordinaryStageFailure;

    boolean normalNative;

    boolean normalPdf;

    boolean normalSecondRoot;

    boolean normalLayout;

    boolean normalFailure;

    boolean normalCrop;

    boolean normalStrategy;

    boolean normalReuseRaw;

    java.util.function.Consumer<io.saasforge.fileparsing.core.flow.FileParseDiagnosticFailureException> normalFailureBeforeConverge=ignored -> { };

    io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot normalFailureLease;

    boolean provideLayout;

    boolean provideNativeLayout=true;

    String extractionVersion="1";

    tools.jackson.databind.JsonNode compareSchema;

    tools.jackson.databind.JsonNode candidateSchema;

    io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection selectedRoot=selection();

    final java.util.List<io.saasforge.ai.port.AiModelRequest> aiSent=new java.util.ArrayList<>();

    io.saasforge.ai.port.AiUseCaseRepository aiUseCases;

    io.saasforge.ai.port.AiPromptTemplateRepository aiTemplates;

    io.saasforge.ai.port.AiModelProfileCapabilityResolver aiModels;

    Runnable aiEffect=() -> {};

    Map<String,Object> imageRecipeParameters=Map.of("maxWidth",1,"maxHeight",2);

    Fixture fixture(boolean recipe) { return fixture(recipe,false); }

    Fixture fixture(boolean recipe,boolean exact) { return fixture(recipe,exact,false); }

    Fixture fixture(boolean recipe,boolean exact,boolean inputOnly) { return fixture(recipe,exact,inputOnly,null); }

    Fixture fixture(boolean recipe,boolean exact,boolean inputOnly,OcrProvider actualProvider) {
        var count=new AtomicInteger();
        var onCall=new java.util.concurrent.atomic.AtomicReference<Runnable>(() -> {});
        var provider=actualProvider != null ? actualProvider : org.mockito.Mockito.spy(new OcrProvider() {
            public String providerCode() { return "fixture"; }
            public io.saasforge.ocr.domain.OcrProviderResult recognize(OcrProviderRequest request) {
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                count.incrementAndGet(); onCall.get().run();
                try {
                    var content=objects.get(request.fileUrl().getPath().substring(1));
                    var image=javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(content));
                    assertThat(image.getWidth()).isEqualTo(request.imageWidth());
                    assertThat(image.getHeight()).isEqualTo(request.imageHeight());
                    if(provideLayout) return layoutResult(image.getWidth(),image.getHeight());
                    return new io.saasforge.ocr.domain.OcrProviderResult("actual-"+count.get(),"document",
                            List.of(new io.saasforge.ocr.domain.OcrField("width",Integer.toString(image.getWidth()),1.0)),List.of(),List.of(),List.of());
                } catch(java.io.IOException failure) { throw new IllegalStateException(failure); }
            }
        });
        var providers=org.mockito.Mockito.spy(new OcrProviderRegistry(List.of(provider),null));
        var profiles=org.mockito.Mockito.spy(new OcrExecutionProfileRegistry(exact?List.of(new OcrExecutionProfileRegistry.RegisteredProfile(10L,"fast","v1","fixture",Map.of(),true)):List.of()));
        var transforms=FileParseProjectionTransformRegistry.builtins(JSON);
        var imageOperation=new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(new io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer());
        var recipes=new FileParsePreprocessRegistry(List.of(imageOperation, new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(false, io.saasforge.fileparsing.port.FileParseWorkloadGuard.unlimited()),new io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation(),new io.saasforge.fileparsing.adapter.preprocess.LocalNativeContentPreprocessOperation()));
        if(recipe || exact) {
            var recipeValue=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe("small","1",List.of(
                    new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(imageOperation.identity(),imageRecipeParameters)));
            var old=targets.published(context(10,7),compareVersion).definition();
            var definition=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition(10L,"small","Small",1,"handler",old.inputPolicy(),
                    List.of(new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,
                            "document.ocr-extract","1","IN_PROCESS",1,false,exact?Map.of("executionProfile",Map.of("code","fast","version","v1")):Map.of("inputRecipe",JSON.convertValue(JSON.valueToTree(recipeValue),new tools.jackson.core.type.TypeReference<Map<String,Object>>(){})))),
                    candidateSchema==null?old.outputSchema():candidateSchema,old.qualityPolicy(),old.reviewPolicy(),old.retentionPolicy());
            var version=new io.saasforge.fileparsing.core.profile.FileParseProfileVersion(32L,33L,10L,"small",1,"handler",
                    io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.PUBLISHED,definition.inputPolicy(),definition.stages(),definition.outputSchema(),
                    definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
            tx.executeWithoutResult(status -> profiles().savePublishedSnapshot(new io.saasforge.fileparsing.core.profile.FileParseProfile(null,10L,"small","Small","handler",null,
                    io.saasforge.fileparsing.core.profile.FileParseProfile.Status.ACTIVE),version,io.saasforge.fileparsing.port.FileParseProfilePublication.system(10L,"compare-test"),NOW));
        }
        var properties=new io.saasforge.fileparsing.config.FileParsingProperties();
        var planner=new FileParseDebugTechnicalPlanner(transforms,recipes,profiles,providers,JSON,20*1024*1024);
        var dependencies=aiEnabled?aiDependencies(properties):AiModuleFileParseDebugAiDependencies.providerFree(properties.getAi());
        var factory=new FileParseDebugPlanFactory(caseSource,targets,dependencies,planner,JSON,cases);
        runPlans=factory;
        if(normalSource) normalProcessorSource(providers,profiles);
        var current=context(10,7);
        var owner=cases.create(current,new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Create("compare","Compare",List.of()));
        var revision=cases.append(current,owner.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(0,normalFailure?new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection(100L,List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection.Root(201L,"root",rootPlan.artifactIds(),List.of()))):inputOnly?new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection(selectedRequest,List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection.Root(null,null,selectedInputs,List.of()))):selectedRoot,FileParseDebugRecords.Mode.PARSE_COMPARE,JSON.readTree("{}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()));
        var prepared=factory.prepareRevisionHttp(current,revision.revisionId(),FileParseDebugRecords.Mode.PARSE_COMPARE,List.of(
                new FileParseDebugPlanFactory.TargetChoice(FileParseDebugPlan.Side.CANDIDATE,
                        io.saasforge.fileparsing.core.debug.FileParseDebugTarget.Kind.PUBLISHED,recipe || exact?32L:compareVersion,0,null,alternateTemplate?List.of(new AiModuleFileParseDebugAiDependencies.TemplateSelection("extract",102L,null)):List.of()),
                new FileParseDebugPlanFactory.TargetChoice(FileParseDebugPlan.Side.BASELINE,
                        io.saasforge.fileparsing.core.debug.FileParseDebugTarget.Kind.PUBLISHED,compareVersion,0,null,List.of())));
        var frozen=JSON.valueToTree(Map.of("cases",List.of(new FileParseDebugPlan.Case(0,revision.revisionId(),prepared.plans()))));
        String digest=CanonicalJson.sha256Hex(frozen);
        var run=new FileParseDebugRecords.Run(800L,revision.scope(),FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.RunState.PENDING,
                "compare",digest,frozen,9L,801L,null,0,0,1,0,0,0,0,0,NOW,NOW.plusSeconds(600),null,null,null);
        var job=io.saasforge.asynctask.core.AsyncJob.create(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,10L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN","800",
                Map.of("runId","800","frozenDigest",digest,"mediaIdentityContractVersion",1),3,"compare-job",io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofMinutes(10)),
                801L,new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,9L),null,NOW);
        tx.executeWithoutResult(status -> {
            jobs.insert(job); debug.insertRun(run);
            debug.insertRunCase(new FileParseDebugRecords.RunCase(802L,run.scope(),800L,0,revision.revisionId(),FileParseDebugRecords.CaseState.PENDING,0,null,null,null,null,null,null,null,0,null,null));
            new io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService(debug,jobs,cases,caseSource,debugFiles,clock).acquireAdmission(current,800L);
        });
        jobs.claimById(801L,NOW).orElseThrow();
        var lease=debug.claimCase(run.scope(),800L,802L,0,NOW,NOW.plusSeconds(60)).orElseThrow();
        var execution=new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(run.scope(),800L,802L,801L,0,lease.attempt(),lease.runCase().leaseToken(), 1);
        var auth=new FileParseDebugAuthorization((scope,requester) -> {
            var a=context(scope.sourceAppId(),scope.tenantId());
            return new io.saasforge.security.SecurityContext(a.tenantContext(),a.appContext(),a.actor(),a.roleCodes(),a.permissionCodes(),a.dataScopes(),a.traceId());
        },requests,() -> new FileParseBusinessHandlerRegistry(List.of(handler,otherHandler)),() -> targets);
        var owners=new FileParseDebugExecutionOwner(debug,jobs,clock,() -> auth);
        runOwners=owners;
        runReplay=new io.saasforge.fileparsing.application.debug.FileParseRuleReplayService(owners,caseSource,factory,new FileParseRuleReplayEngine(transforms,JSON));
        org.mockito.Mockito.doAnswer(invocation -> {
                    var request=(io.saasforge.file.port.PresignedAccessRequest)invocation.getArgument(0);
                    return new io.saasforge.file.port.PresignedAccessResponse(java.net.URI.create("https://storage.example/"+request.objectKey()),"GET",Map.of(),NOW.plusSeconds(600));
                }).when(storage).createPresignedAccess(org.mockito.ArgumentMatchers.any());
        var admission=new io.saasforge.fileparsing.adapter.persistence.mybatis.resource.PostgresFileParseResourceAdmission(jdbc,tx,clock);
        var resources=new FileParseResourceCalls(admission,requests,properties,clock,List.of(),owners);
            var technical=new FileParseDebugTechnicalFiles(debug,owners,outputService(),caseSource,auth,debugFiles,debugFiles,tx,clock);
            var compare=new FileParseDebugCompareService(owners,caseSource,factory,new FileParseRuleReplayEngine(transforms,JSON),technical,
                    new SynchronousOcrRecognitionService(providers,profiles),profiles,resources,recipes,JSON);
        if(aiEnabled) {
            var lifecycle=new io.saasforge.ai.application.AiInvocationLifecycleService(aiInvocations,new io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec(JSON),
                    new io.saasforge.ai.port.AiInvocationRetentionPolicy(java.time.Duration.ofDays(30)),clock,org.mockito.Mockito.mock(io.saasforge.ai.port.AiInvocationDebugRepository.class),null);
            var turns=new io.saasforge.ai.application.GovernedModelTurnService(aiModels,lifecycle,new io.saasforge.ai.application.AiPlannerEnvelopeCodec(JSON,new io.saasforge.ai.adapter.schema.NetworkntAiOutputValidator(JSON)),JSON,java.time.Duration.ofSeconds(30));
            compare.withAi(new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService(dependencies,owners,caseSource,factory,technical,recipes,turns,resources,auth,aiInvocations,new io.saasforge.ai.adapter.schema.NetworkntAiOutputValidator(JSON),JSON));
        }
        return new Fixture(execution,compare,prepared.plans(),count,resources,onCall,technical,providers,profiles,provider);
    }

    io.saasforge.fileparsing.port.FileParseProfileRepository profiles() { return profiles; }

    record Fixture(io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,FileParseDebugCompareService compare,
            List<FileParseDebugPlan> plans,AtomicInteger count,FileParseResourceCalls resources,java.util.concurrent.atomic.AtomicReference<Runnable> onCall,FileParseDebugTechnicalFiles technical,OcrProviderRegistry providers,OcrExecutionProfileRegistry profiles,OcrProvider provider) implements AutoCloseable {
        FileParseDebugPlan candidate() { return plans.stream().filter(p -> p.side()==FileParseDebugPlan.Side.CANDIDATE).findFirst().orElseThrow(); }
        FileParseDebugPlan baseline() { return plans.stream().filter(p -> p.side()==FileParseDebugPlan.Side.BASELINE).findFirst().orElseThrow(); }
        public void close() { resources.close(); }
    }

    void sourceFormat(String type, byte[] bytes, String processor) {
        String hash=io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
        jdbc.update("update file_parse_artifact set content_type=?,size_bytes=?,checksum_sha256=?,width=null,height=null where artifact_id=101",type,bytes.length,hash);
        jdbc.update("update file_parse_input_item set content_type=?,size_bytes=?,checksum_sha256=? where input_item_id=102",type,bytes.length,hash);
        jdbc.update("update file_asset set content_type=?,size_bytes=?,checksum_sha256=? where file_code='image'",type,bytes.length,hash);
        objects.put("image",bytes);
        files.put("image",new io.saasforge.fileparsing.port.FileParseArtifactContent("image","source",type,bytes.length,hash,bytes));
        var old=target.definition();
        var definition=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition(10L,"format","Format",1,"handler",
                new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.InputPolicy(java.util.Set.of(type),maximumInputBytes,maximumPages,maximumPixels),
                List.of(new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,
                        processor,extractionVersion,"IN_PROCESS",1,false,extractParameters)),compareSchema==null?old.outputSchema():compareSchema,old.qualityPolicy(),old.reviewPolicy(),old.retentionPolicy());
        var version=new io.saasforge.fileparsing.core.profile.FileParseProfileVersion(34L,35L,10L,"format",1,"handler",io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.PUBLISHED,
                definition.inputPolicy(),definition.stages(),definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
        tx.executeWithoutResult(status -> profiles.savePublishedSnapshot(new io.saasforge.fileparsing.core.profile.FileParseProfile(null,10L,"format","Format","handler",null,
                io.saasforge.fileparsing.core.profile.FileParseProfile.Status.ACTIVE),version,io.saasforge.fileparsing.port.FileParseProfilePublication.system(10L,"format-test"),NOW));
        compareVersion=34L;
    }

    io.saasforge.ocr.domain.OcrProviderResult layoutResult(int width,int height) {
        var region=new io.saasforge.ocr.domain.OcrLayout.Region(io.saasforge.ocr.domain.OcrLayout.Frame.INPUT_IMAGE,List.of(
                new io.saasforge.ocr.domain.OcrLayout.Point(0,0),new io.saasforge.ocr.domain.OcrLayout.Point(width,0),new io.saasforge.ocr.domain.OcrLayout.Point(width,height),new io.saasforge.ocr.domain.OcrLayout.Point(0,height)),List.of());
        var block=new io.saasforge.ocr.domain.OcrLayout.Block("line",io.saasforge.ocr.domain.OcrLayout.BlockKind.TEXT,"Width 2",1.0,region,0,"/line");
        var layout=new io.saasforge.ocr.domain.OcrLayout(1,"fixture",List.of(new io.saasforge.ocr.domain.OcrLayout.Page("page",width,height,0.0,List.of(block),List.of(),List.of())));
        return new io.saasforge.ocr.domain.OcrProviderResult("actual","document",List.of(new io.saasforge.ocr.domain.OcrField("width",Integer.toString(width),1.0)),List.of(),List.of(),List.of(),layout,
                provideNativeLayout?new io.saasforge.ocr.domain.OcrNativeEvidence("fixture","1","recognize","{\"line\":\"Width 2\"}"):null);
    }

    Map<String,Object> missingLayout() {
        return Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/reference","anchor",Map.of("text","Missing"),"required",true))));
    }

    byte[] textPdf() throws Exception {
        byte[] bytes;
        try(var document=new org.apache.pdfbox.pdmodel.PDDocument(); var out=new java.io.ByteArrayOutputStream()) {
            for(String text:List.of("alpha","beta")) {
                var page=new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(144,144)); document.addPage(page);
                try(var stream=new org.apache.pdfbox.pdmodel.PDPageContentStream(document,page)) {
                    stream.beginText(); stream.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA),12); stream.newLineAtOffset(10,80); stream.showText(text); stream.endText();
                }
            }
            document.save(out); bytes=out.toByteArray();
        }
        return bytes;
    }

    void secondInput(String type,byte[] bytes) {
        String hash=io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
        jdbc.update("insert into file_parse_artifact select 104,tenant_id,source_app_id,request_id,105,stage_receipt_id,artifact_role,'second',content_type,size_bytes,checksum_sha256,1,'2',width,height,groupable,restricted,safe_summary,produced_by_type,produced_by_id,produced_by_ref,created_at from file_parse_artifact where artifact_id=101");
        jdbc.update("update file_parse_artifact set content_type=?,size_bytes=?,checksum_sha256=? where artifact_id=104",type,bytes.length,hash);
        var asset=io.saasforge.file.domain.FileAsset.availableDirect(ids.incrementAndGet(),7L,"second","second",type,"json",(long)bytes.length,hash,"test","test","second","source-second",io.saasforge.file.domain.FileSensitivityLevel.NORMAL,io.saasforge.file.domain.FileActorType.SYS_USER,8L,NOW);
        fileRepository.saveAsset(asset);
        fileRepository.saveBinding(new io.saasforge.file.domain.FileBinding(ids.incrementAndGet(),7L,10L,asset.fileId(),"FILE_PARSE_REQUEST","100","INPUT",io.saasforge.file.domain.FileVisibility.INTERNAL,0,io.saasforge.file.domain.FileActorType.SYS_USER,8L,NOW,null,null,null,null,null));
        objects.put("second",bytes); files.put("second",new io.saasforge.fileparsing.port.FileParseArtifactContent("second","second",type,bytes.length,hash,bytes));
        inputs.save(new io.saasforge.fileparsing.core.workspace.FileParseInputItem(105L,7L,10L,100L,null,io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind.BOUND_FILE,"second",null,null,type,bytes.length,hash,null,1,io.saasforge.fileparsing.core.workspace.FileParseInputItemState.INSPECTED,Map.of(),"SYS_USER",8L,NOW));
        selectedInputs=List.of(101L,104L);
    }

    AiModuleFileParseDebugAiDependencies aiDependencies(io.saasforge.fileparsing.config.FileParsingProperties properties) {
        properties.getAi().setStructuredTextUseCaseCode("extract");
        properties.getAi().setImageTransferMode(io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode.URL);
        aiUseCases=org.mockito.Mockito.mock(io.saasforge.ai.port.AiUseCaseRepository.class);
        aiTemplates=org.mockito.Mockito.mock(io.saasforge.ai.port.AiPromptTemplateRepository.class);
        aiModels=org.mockito.Mockito.mock(io.saasforge.ai.port.AiModelProfileCapabilityResolver.class);
        var useCase=new io.saasforge.ai.core.AiUseCase(100L,10L,null,"extract",io.saasforge.ai.core.AiExecutionMode.SYNC,false,null,"vision",1,true,9L,9L,NOW,NOW,0L);
        var template=new io.saasforge.ai.core.AiPromptTemplate(101L,10L,null,"extract",1,"frozen compare system","read {{documentText}}","{\"type\":\"object\"}","{\"type\":\"object\"}",java.math.BigDecimal.ZERO,100,io.saasforge.ai.core.AiPromptTemplate.Status.ACTIVE,9L,9L,NOW,NOW,0L);
        org.mockito.Mockito.when(aiUseCases.findEffectiveEnabled(10L,7L,"extract")).thenReturn(java.util.Optional.of(useCase));
        org.mockito.Mockito.when(aiTemplates.findEffectiveActive(10L,7L,"extract",1)).thenReturn(java.util.Optional.of(template));
        org.mockito.Mockito.when(aiTemplates.findExactById(10L,null,"extract",101L)).thenReturn(java.util.Optional.of(template));
        if(alternateTemplate) {
            var candidateTemplate=new io.saasforge.ai.core.AiPromptTemplate(102L,10L,null,"extract",2,"candidate frozen system","read {{documentText}}","{\"type\":\"object\"}","{\"type\":\"object\"}",java.math.BigDecimal.ZERO,100,io.saasforge.ai.core.AiPromptTemplate.Status.ACTIVE,9L,9L,NOW,NOW,0L);
            org.mockito.Mockito.when(aiTemplates.findExactById(10L,null,"extract",102L)).thenReturn(java.util.Optional.of(candidateTemplate));
        }
        var provider=new io.saasforge.ai.port.AiModelProvider() {
            public String providerCode() { return "gateway"; }
            public java.util.Set<io.saasforge.ai.port.AiProviderCapability> capabilities() { return java.util.Set.of(io.saasforge.ai.port.AiProviderCapability.STRUCTURED_OUTPUT); }
            public io.saasforge.ai.port.AiModelResponse generate(io.saasforge.ai.port.AiModelRequest request) {
                aiSent.add(request); aiEffect.run();
                return new io.saasforge.ai.port.AiModelResponse("native-call-"+aiSent.size(),alternateTemplate?JSON.createObjectNode().put("answer",request.messages().getFirst().contentParts().getFirst().text()):JSON.readTree("{\"answer\":\"actual\"}"),10,2);
            }
        };
        var model=new io.saasforge.ai.core.AiModelProfile("vision","gateway","frozen-model",4000,500,java.util.Set.of(io.saasforge.ai.core.AiInputModality.TEXT,io.saasforge.ai.core.AiInputModality.IMAGE),100,100);
        org.mockito.Mockito.when(aiModels.resolve(10L,"vision")).thenReturn(new io.saasforge.ai.port.AiResolvedModelProfile(model,provider,provider.capabilities()));
        return new AiModuleFileParseDebugAiDependencies(aiUseCases,aiTemplates,aiModels,properties.getAi());
    }

    void normalProcessorSource(OcrProviderRegistry providers,OcrExecutionProfileRegistry executionProfiles) {
        if (normalPdf || normalNative) image=artifacts.findByRequestId(7L,10L,100L).stream().filter(value -> value.artifactId().equals(101L)).findFirst().orElseThrow();
        jdbc.update("update file_asset set content_type=?,size_bytes=?,checksum_sha256=? where file_code='image'",image.contentType(),image.sizeBytes(),image.checksumSha256());
        org.mockito.Mockito.doAnswer(call -> {
            String key=call.getArgument(0); byte[] bytes=objects.get(key);
            return new io.saasforge.file.port.GetObjectResponse(key,jdbc.queryForObject("select content_type from file_asset where object_key=?",String.class,key),(long)bytes.length,io.saasforge.common.crypto.Sha256Digests.bytes(bytes),bytes);
        }).when(storage).getObject(org.mockito.ArgumentMatchers.any());
        jdbc.update("delete from file_parse_execution_unit"); jdbc.update("delete from file_parse_artifact_relation"); jdbc.update("delete from file_parse_artifact where artifact_id<>101");
        jdbc.update("update file_parse_stage_receipt set status='PREPARED',completed_at=null where id=401");
        org.mockito.Mockito.when(storage.createPresignedAccess(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
            var request=(io.saasforge.file.port.PresignedAccessRequest)invocation.getArgument(0);
            return new io.saasforge.file.port.PresignedAccessResponse(java.net.URI.create("https://storage.example/"+request.objectKey()),"GET",Map.of(),NOW.plusSeconds(600));
        });
        io.saasforge.security.AppContextResolver apps=id -> context(id,7).appContext();
        var internal=new io.saasforge.file.application.InternalArtifactApplicationService(fileRepository,storage,ids::incrementAndGet,() -> "normal-"+ids.incrementAndGet(),clock,
                new io.saasforge.file.application.FileProperties(),new io.saasforge.file.application.InternalArtifactBindingPolicyRegistry(List.of(new io.saasforge.fileparsing.adapter.file.FileParsingInternalArtifactBindingPolicy())),apps,List.of());
        var artifactPort=new io.saasforge.fileparsing.adapter.file.FileParseArtifactAdapter(nativeFiles,internal,apps);
        var writer=new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter(artifacts,relations,inputs,groups,
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseCandidateItemRepository.class),org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseIssueRepository.class),org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseCheckpointRepository.class),ids::incrementAndGet,clock);
        var workspace=new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(requests.findSnapshotById(7L,10L,100L).orElseThrow(),inputs.findByRequestId(7L,10L,100L),artifacts.findByRequestId(7L,10L,100L),groups.findByRequestId(7L,10L,100L),groups.findItemsByRequestId(7L,10L,100L),List.of(),List.of(),java.util.Optional.empty());
        receipts.save(new io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot(402L,7L,10L,100L,900L,io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS,1,"builtin.document-preprocess","1",1,1,"normal-prep",io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS,null,io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.PREPARED,image.checksumSha256(),null,Map.of(),Map.of(),Map.of(),null,false,null,NOW,null,null,0,1,null,null,null,Map.of(),null));
        io.saasforge.fileparsing.port.FileParsePreprocessOperation operation=normalNative
                ?new io.saasforge.fileparsing.adapter.preprocess.LocalNativeContentPreprocessOperation():normalPdf
                ?new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(false,io.saasforge.fileparsing.port.FileParseWorkloadGuard.unlimited())
                :new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(new io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer());
        var recipe=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe("normal-image","1",List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(operation.identity(),normalPdf?Map.of("dpi",72):Map.of("maxWidth",2,"maxHeight",3))));
        var preparePlan=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan("normal-page",101L,image.checksumSha256(),0,0,recipe,io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE,normalPdf?io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.PDF_RENDERED_PAGE:io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.IMAGE_NORMALIZED_TO);
        var transactionalUnits=(io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class},(proxy,method,args) -> tx.execute(status -> {
            try { return method.invoke(preprocess,args); } catch(java.lang.reflect.InvocationTargetException failure) { throw (RuntimeException)failure.getCause(); } catch(ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
        }));
        var cropOperation=new io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation();
        var preparation=new io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService(transactionalUnits,new FileParsePreprocessRegistry(List.of(operation,cropOperation,new io.saasforge.fileparsing.adapter.preprocess.ZipMemberPreprocessOperation(new io.saasforge.fileparsing.adapter.capability.FileParseZipInspector()))),artifactPort,artifacts,receipts,writer,clock,new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions());
        var preparationPlans=new java.util.ArrayList<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan>(); preparationPlans.add(preparePlan);
        if (normalPdf) preparationPlans.add(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan("normal-page-1",101L,image.checksumSha256(),1,1,recipe,preparePlan.outputRole(),preparePlan.relationType()));
        List<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult> preparedPages;
        if (normalNative) {
            var nativeProcessor=new io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor(artifactPort,
                    new io.saasforge.fileparsing.adapter.capability.FileParseZipInspector(),new io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector(),
                    new io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer(),new io.saasforge.fileparsing.config.FileParsingProperties(),preparation);
            var result=nativeProcessor.execute(new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,10L,100L,
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS,Map.of(),Map.of("groupingMode","PER_INPUT"),workspace,writer,402L));
            assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
            preparedPages=preprocess.findByRequest(SCOPE).stream().filter(value -> value.plan().outputRole()==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.NATIVE_TEXT)
                    .map(value -> value.result()).toList();
        } else preparedPages=preparation.prepare(new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,10L,100L,io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS,Map.of(),Map.of(),workspace,writer,402L),preparationPlans);
        var page=preparedPages.getFirst().artifact();
        if(normalCrop) {
            var bounds=new io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle(0,0,.5,.5);
            var geometry=new io.saasforge.fileparsing.core.region.FileParseRegionGeometry(101L,page.artifactId(),0,page.width(),page.height(),"diagnostic-crop","fixture",bounds,bounds.toPixels(page.width(),page.height()));
            var cropRecipe=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe("diagnostic-crop","1",List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(cropOperation.identity(),Map.of("geometry",geometry.toSummary()))));
            var cropPlan=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan("diagnostic-crop",page.artifactId(),page.checksumSha256(),0,0,cropRecipe,io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE,io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.IMAGE_DERIVED_TO);
            var cropWorkspace=new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(workspace.request(),workspace.inputItems(),artifacts.findByRequestId(7L,10L,100L),workspace.groups(),workspace.groupItems(),List.of(),List.of(),java.util.Optional.empty());
            page=preparation.prepare(new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,10L,100L,io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS,Map.of(),Map.of(),cropWorkspace,writer,402L),List.of(cropPlan)).getFirst().artifact();
        }
        jdbc.update("update file_parse_stage_receipt set status='SUCCEEDED',completed_at=? where id=402",java.sql.Timestamp.from(NOW));
        var normalPages=(normalPdf || normalNative)?preparedPages.stream().map(value -> value.artifact()).toList():List.of(page);
        var normalItems=new java.util.ArrayList<io.saasforge.fileparsing.core.workspace.FileParseGroupItem>();
        for (int i=0;i<normalPages.size();i++) normalItems.add(new io.saasforge.fileparsing.core.workspace.FileParseGroupItem(ids.incrementAndGet(),7L,10L,100L,201L,normalPages.get(i).artifactId(),i,io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole.PAGE,"SYS_USER",8L,null,NOW));
        groups.replaceGroupItems(7L,10L,100L,201L,normalItems);
        var normalTarget=(normalLayout || normalNative)?targets.published(context(10,7),compareVersion):target;
        String normalProcessor=normalNative?"builtin.native-extract":normalStrategy?"document.strategy-extract":normalLayout?"document.layout-extract":"document.ocr-extract";
        String normalProcessorVersion=normalLayout && !normalStrategy?"2":"1";
        Map<String,Object> normalParameters=normalLayout?extractParameters:Map.of();
        if (ordinaryReceiptSource) {
            jdbc.update("update file_parse_request set profile_id=?,profile_version_id=?,profile_code=? where id=100",normalTarget.profileId(),normalTarget.versionId(),normalTarget.definition().profileCode());
            String inputDigest=CanonicalJson.sha256Hex(JSON.valueToTree(Map.of("profileVersionId",normalTarget.versionId().toString(),"sourceDigest",page.checksumSha256())));
            jdbc.update("update file_parse_stage_receipt set processor_code='document.layout-extract',processor_version='2',input_digest=? where id=401",inputDigest);
            var ordinaryWorkspace=new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(
                    requests.findSnapshotById(7L,10L,100L).orElseThrow(),workspace.inputItems(),artifacts.findByRequestId(7L,10L,100L),
                    workspace.groups(),groups.findItemsByRequestId(7L,10L,100L),List.of(),List.of(),java.util.Optional.empty());
            var ordinaryOcr=new io.saasforge.fileparsing.adapter.capability.DocumentOcrExtractProcessor(
                    new SynchronousOcrRecognitionService(providers,executionProfiles),JSON,nativeFiles,apps,artifactPort,executionProfiles).withResourceRelations(relations);
            var ordinaryLayout=new io.saasforge.fileparsing.adapter.capability.DocumentLayoutExtractProcessor(ordinaryOcr,new io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine(),JSON);
            var ordinaryContext=new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,10L,100L,
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,productionStageInputs(Map.of("profileVersionId",normalTarget.versionId().toString()),1,NOW.plusNanos(1000)),normalParameters,ordinaryWorkspace,writer,401L);
            try {
                ordinaryStageResult=ordinaryLayout.execute(ordinaryContext);
                var outputs=new io.saasforge.fileparsing.application.pipeline.FileParseStageOutputService(receipts,
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(JSON),JSON);
                var output=outputs.snapshot(7L,10L,100L,401L,normalTarget.versionId(),io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,1,1,ordinaryStageResult.safePayload());
                String digest=productionStageDigest(ordinaryStageResult.safePayload());
                tx.executeWithoutResult(status -> {
                    outputs.save(7L,10L,401L,0,output);
                    assertThat(receipts.completePrepared(7L,10L,401L,0,io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.SUCCEEDED,digest,
                            Map.of("stageCode","EXTRACT","outputDigest",digest,"createdArtifactIds",ordinaryStageResult.createdArtifactIds().stream().map(Object::toString).toList(),
                                    "createdGroupIds",List.of(),"createdCandidateItemIds",List.of()),Map.of(),null,false,NOW.plusSeconds(1))).isTrue();
                });
            } catch (io.saasforge.fileparsing.core.stage.FileParseStageExecutionException failure) {
                ordinaryStageFailure=failure;
                tx.executeWithoutResult(status -> assertThat(receipts.completePrepared(7L,10L,401L,0,
                        io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.FAILED,null,Map.of(),Map.of(),failure.getMessage(),failure.retryable(),NOW.plusSeconds(1))).isTrue());
            }
            raw=artifacts.findByRequestId(7L,10L,100L).stream().filter(value -> value.artifactRole()==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.OCR_RAW).findFirst().orElseThrow();
            return;
        }
        rootPlan=new io.saasforge.fileparsing.core.flow.FileParseUnitPlan("root",201L,normalPages.stream().map(value -> value.artifactId()).toList(),normalTarget.versionId(),"handler",normalProcessor,normalProcessorVersion,normalParameters,
                io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest.compute(normalTarget.versionId(),normalTarget.originalContentHash(),normalProcessor,normalProcessorVersion,normalParameters,normalPages.stream().map(value -> new io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest.Source(value.artifactId(),value.checksumSha256())).toList(),JSON),null,io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT,null);
        tx.executeWithoutResult(status -> units.freeze(SCOPE,rootPlan,1,NOW));
        var lease=(normalFailure || normalStrategy)?null:tx.execute(status -> units.claim(SCOPE,"root",1,NOW,NOW.plusSeconds(60)).orElseThrow());
        workspace=new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(workspace.request(),inputs.findByRequestId(7L,10L,100L),artifacts.findByRequestId(7L,10L,100L),groups.findByRequestId(7L,10L,100L).stream().filter(value -> !normalNative || value.groupId().equals(201L)).toList(),groups.findItemsByRequestId(7L,10L,100L),List.of(),List.of(),java.util.Optional.empty());
        var processor=new io.saasforge.fileparsing.adapter.capability.DocumentOcrExtractProcessor(new SynchronousOcrRecognitionService(providers,executionProfiles),JSON,nativeFiles,apps,artifactPort,executionProfiles).withResourceRelations(relations);
        var layoutProcessor=new io.saasforge.fileparsing.adapter.capability.DocumentLayoutExtractProcessor(processor,new io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine(),JSON);
        var registry=new io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry(List.of(processor,layoutProcessor,new io.saasforge.fileparsing.adapter.capability.NativeDocumentExtractProcessor(artifactPort)),java.util.Optional.empty());
        var normalContext = new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,10L,100L,io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,
                (normalFailure || normalStrategy)?Map.of():Map.of("executionUnitCode","root","profileVersionId",normalTarget.versionId().toString(),"_fileParseUnitId",lease.unitId().toString(),
                        "_fileParseUnitAttempt",lease.attempt(),"_fileParseUnitGeneration",Long.toString(lease.generation()),"_fileParseUnitPlanDigest",CanonicalJson.sha256Hex(JSON.valueToTree(lease.plan()))),normalParameters,workspace,writer,401L);
        if (normalFailure || normalStrategy) {
            var registryReference=new java.util.concurrent.atomic.AtomicReference<io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry>(registry);
            var transactionalExecution=(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class},(proxy,method,args) -> tx.execute(status -> {
                try { return method.invoke(units,args); } catch(java.lang.reflect.InvocationTargetException failure) { throw (RuntimeException)failure.getCause(); } catch(ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
            }));
            var registered = new io.saasforge.fileparsing.application.flow.RegisteredFileParseUnitExecutor(registryReference::get,
                    (scope,group,fallback) -> this.profiles.findVersionById(scope.sourceAppId(),normalTarget.versionId()).orElseThrow(),
                    new FileParseBusinessHandlerRegistry(List.of(handler)), execution -> {
                        var current=context(10,7);
                        return new io.saasforge.security.SecurityContext(current.tenantContext(),current.appContext(),
                                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER,execution.requireWorkspace().request().requestedById(),"Requester","INTERNAL"),
                                current.roleCodes(),current.permissionCodes(),current.dataScopes(),current.traceId());
                    });
            var firstDiagnostic=new java.util.concurrent.atomic.AtomicBoolean(normalReuseRaw);
            var execution = new io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService(transactionalExecution,(plan,ctx) -> {
                normalFailureLease=units.findByUnitCode(SCOPE,plan.unitCode()).orElseThrow();
                try {
                    var result = registered.execute(plan,ctx);
                    if (result instanceof io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Failure failure) throw failure.cause();
                    return result;
                }
                catch(io.saasforge.fileparsing.core.flow.FileParseDiagnosticFailureException failure) {
                    if(firstDiagnostic.getAndSet(false)) throw new io.saasforge.fileparsing.core.stage.FileParseStageExecutionException("CONTROLLED_RETRYABLE_POST_OCR",true);
                    normalFailureBeforeConverge.accept(failure); throw failure;
                }
            },JSON,clock);
            if(normalStrategy) {
                var proofs=new io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier(() -> units,() -> artifacts,JSON);
                registryReference.set(new io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry(List.of(processor,layoutProcessor,
                        new io.saasforge.fileparsing.adapter.capability.DocumentExtractionAttemptProcessor(registryReference::get,units,JSON,clock,proofs),
                        new io.saasforge.fileparsing.adapter.capability.DocumentStrategyExtractProcessor(execution,units,JSON,clock,proofs)),java.util.Optional.empty()));
            }
            var nextContext=normalContext;
            if(normalReuseRaw) {
                assertThatThrownBy(() -> execution.execute(normalContext,List.of(rootPlan))).hasMessage("CONTROLLED_RETRYABLE_POST_OCR");
                assertThat(units.findByUnitCode(SCOPE,"root").orElseThrow().retryable()).isTrue();
                jdbc.update("update file_parse_stage_receipt set status='FAILED',error_code='CONTROLLED_RETRYABLE_POST_OCR',completed_at=? where id=401",java.sql.Timestamp.from(NOW));
                clock.now=NOW.plusSeconds(1);
                receipts.save(new io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot(403L,7L,10L,100L,900L,io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,2,"builtin.document-extract","1",2,1,"normal-retry",io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS,null,io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.PREPARED,image.checksumSha256(),null,Map.of(),Map.of(),Map.of(),null,false,null,clock.instant(),null,null,0,1,null,null,null,Map.of(),null));
                var retryWorkspace=new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(workspace.request(),inputs.findByRequestId(7L,10L,100L),artifacts.findByRequestId(7L,10L,100L),groups.findByRequestId(7L,10L,100L),groups.findItemsByRequestId(7L,10L,100L),List.of(),List.of(),java.util.Optional.empty());
                nextContext=new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,10L,100L,io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,Map.of(),normalParameters,retryWorkspace,writer,403L);
            }
            final var executionContext=nextContext;
            if(normalFailure) assertThatThrownBy(() -> execution.execute(executionContext,List.of(rootPlan)))
                    .isInstanceOf(io.saasforge.fileparsing.core.flow.FileParseDiagnosticFailureException.class);
            else assertThat(io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(execution.execute(executionContext,List.of(rootPlan))).getFirst().state()).isEqualTo(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.SUCCEEDED);
            jdbc.update("update file_parse_stage_receipt set status=?,completed_at=? where id=?",normalFailure?"FAILED":"SUCCEEDED",java.sql.Timestamp.from(clock.instant()),normalReuseRaw?403L:401L);
        } else {
            var result=registry.require(normalProcessor,normalProcessorVersion,io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS).execute(normalContext);
            assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
            var payload=JSON.valueToTree(result.safePayload());
            tx.executeWithoutResult(status -> assertThat(units.complete(lease,payload,CanonicalJson.sha256Hex(payload),result.createdArtifactIds(),NOW.plusSeconds(1))).isTrue());
            if (normalSecondRoot) {
                var originalGroup=groups.findByRequestId(7L,10L,100L).stream().filter(value -> value.groupId().equals(201L)).findFirst().orElseThrow();
                long secondGroup=ids.incrementAndGet(); var last=normalPages.getLast();
                groups.save(new io.saasforge.fileparsing.core.workspace.FileParseGroup(secondGroup,7L,10L,100L,"catalog-second",originalGroup.groupType(),1,
                        originalGroup.state(),originalGroup.confidence(),Map.of(),0,"SYS_USER",8L,null,NOW,"SYS_USER",8L,null,NOW));
                groups.replaceGroupItems(7L,10L,100L,secondGroup,List.of(new io.saasforge.fileparsing.core.workspace.FileParseGroupItem(ids.incrementAndGet(),7L,10L,100L,secondGroup,last.artifactId(),0,
                        io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole.PAGE,"SYS_USER",8L,null,NOW)));
                var secondPlan=new io.saasforge.fileparsing.core.flow.FileParseUnitPlan("root.second",secondGroup,List.of(last.artifactId()),normalTarget.versionId(),"handler",normalProcessor,normalProcessorVersion,normalParameters,
                        io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest.compute(normalTarget.versionId(),normalTarget.originalContentHash(),normalProcessor,normalProcessorVersion,normalParameters,
                                List.of(new io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest.Source(last.artifactId(),last.checksumSha256())),JSON),null,io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT,null);
                tx.executeWithoutResult(status -> units.freeze(SCOPE,secondPlan,1,NOW));
                var secondLease=tx.execute(status -> units.claim(SCOPE,"root.second",1,NOW,NOW.plusSeconds(60)).orElseThrow());
                var secondWorkspace=new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(workspace.request(),workspace.inputItems(),artifacts.findByRequestId(7L,10L,100L),
                        groups.findByRequestId(7L,10L,100L).stream().filter(value -> value.groupId().equals(secondGroup)).toList(),
                        groups.findItemsByRequestId(7L,10L,100L).stream().filter(value -> value.groupId().equals(secondGroup)).toList(),List.of(),List.of(),java.util.Optional.empty());
                var secondContext=new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,10L,100L,io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,
                        Map.of("executionUnitCode","root.second","profileVersionId",normalTarget.versionId().toString(),"_fileParseUnitId",secondLease.unitId().toString(),"_fileParseUnitGeneration","1","_fileParseUnitAttempt",1,
                                "_fileParseUnitPlanDigest",CanonicalJson.sha256Hex(JSON.valueToTree(secondPlan))),normalParameters,secondWorkspace,writer,401L);
                var secondResult=registry.require(normalProcessor,normalProcessorVersion,io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS).execute(secondContext);
                var secondPayload=JSON.valueToTree(secondResult.safePayload());
                tx.executeWithoutResult(status -> assertThat(units.complete(secondLease,secondPayload,CanonicalJson.sha256Hex(secondPayload),secondResult.createdArtifactIds(),NOW.plusSeconds(1))).isTrue());
            }
            jdbc.update("update file_parse_stage_receipt set status='SUCCEEDED',completed_at=? where id=401",java.sql.Timestamp.from(NOW));
        }
        raw=artifacts.findByRequestId(7L,10L,100L).stream().filter(a -> a.artifactRole()==(normalNative?io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EXTRACTED_JSON:io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.OCR_RAW)).findFirst().orElseThrow();
        selectedRoot=new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection(100L,List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection.Root(201L,"root",normalNative?rootPlan.artifactIds():List.of(page.artifactId()),List.of(raw.artifactId()))));
        var preparedUnit=preprocess.findByOutputArtifactId(SCOPE,page.artifactId()).orElseThrow();
        Long finalPageId=page.artifactId();
        var persistedPage=artifacts.findByRequestId(7L,10L,100L).stream().filter(v -> v.artifactId().equals(finalPageId)).findFirst().orElseThrow();
        var persistedFact=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(persistedPage); persistedFact.remove("createdAt");
        var resultFact=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(preparedUnit.result().artifact()); resultFact.remove("createdAt");
        assertThat(CanonicalJson.toCanonicalString(persistedFact)).isEqualTo(CanonicalJson.toCanonicalString(resultFact));
    }

    static Map<String,Object> productionStageInputs(Map<String,Object> upstream,int order,java.time.Instant startedAt) {
        var job=org.mockito.Mockito.mock(io.saasforge.asynctask.core.AsyncJob.class);
        org.mockito.Mockito.when(job.jobId()).thenReturn(900L);org.mockito.Mockito.when(job.attempts()).thenReturn(1);
        return org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                io.saasforge.fileparsing.application.pipeline.FileParsePipelineOrchestrator.class,"stageSafeInputs",job,order,upstream,startedAt);
    }
    /** Executes the exact production Orchestrator digest path, without constructing a worker or invoking a provider. */
    static String productionStageDigest(Map<String,Object> payload) {
        var orchestrator=org.mockito.Mockito.mock(io.saasforge.fileparsing.application.pipeline.FileParsePipelineOrchestrator.class,
                org.mockito.Mockito.CALLS_REAL_METHODS);
        org.springframework.test.util.ReflectionTestUtils.setField(orchestrator,"objectMapper",JSON);
        return org.springframework.test.util.ReflectionTestUtils.invokeMethod(orchestrator,"outputDigest",
                io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,payload);
    }
    Map<String,List<String>> formalFacts() {
        var snapshot=new java.util.TreeMap<String,List<String>>();
        var tables=jdbc.queryForList("select table_name from information_schema.tables where table_schema='public' and (table_name like 'file_parse_%' or table_name='messaging_outbox_message') and table_name not like 'file_parse_debug_%' and table_name not like 'file_parse_resource_%'",String.class);
        for(String table:tables) snapshot.put(table,jdbc.queryForList("select to_jsonb(t)::text from "+table+" t order by to_jsonb(t)::text",String.class));
        return snapshot;
    }

    void aiSource(boolean text) {
        aiEnabled=true;
        extractParameters=text?Map.of():Map.of("aiUseCaseCode","extract","contextVariables",Map.of("documentText","images"),"outputSchema",Map.of("type","object"));
        sourceFormat(text?"text/plain":"image/png",text?"owned text".getBytes():files.get("image").bytes(),text?"structured-text.ai-extract":"builtin.document-multimodal-ai-extract-v1");
    }
}
