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
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Native Run/Job/Case/File/staging/PG; controlled OCR and object store, no external vendor. */
class FileParseDebugComparePostgresTest extends FileParseDebugComparePostgresSupport {
    @Test void ordinaryExtractionFrontierDoesNotRunTheLaterOutputSchemaOrPublishFormalState() {
        compareSchema=JSON.readTree("{\"type\":\"object\",\"required\":[\"mapped\"]}");
        sourceFormat("application/json","{\"source\":\"frontier\"}".getBytes(),"builtin.native-extract");
        try(var f=fixture(false,false,true)) {
            var before=formalFacts();
            var extracted=f.compare().extract(f.execution(),f.candidate().selection());
            assertThat(extracted.candidates().getFirst().value().at("/fields/source").asString()).isEqualTo("frontier");
            assertThat(extracted.transformations()).isEmpty();assertThat(extracted.issues()).isEmpty();
            assertThat(f.compare().execute(f.execution(),f.candidate().selection()).issues()).anyMatch(issue->issue.code().equals("OUTPUT_SCHEMA_INVALID"));
            assertThat(f.count()).hasValue(0);assertThat(formalFacts()).isEqualTo(before);
        }
    }
    @Test void importedSignedUrlUsesRetainedNativeFileAfterOriginalUrlBecomesUnavailable() {
        byte[] body="{\"origin\":\"retained-import\"}".getBytes();
        sourceFormat("application/json",body,"builtin.native-extract");
        var business=new io.saasforge.fileparsing.core.business.FileParseBusinessReference("CASE","source-import");
        var binding=new io.saasforge.fileparsing.core.business.FileParseSourceBinding(business.bizType(),business.bizId(),"ATTACHMENT");
        org.mockito.Mockito.when(handler.authorizeSourceImport(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(business))).thenReturn(binding);
        org.mockito.Mockito.when(handler.authorizeSubmission(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(business),org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> new io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization(call.getArgument(2),business,binding));
        var bindingService=new io.saasforge.file.application.InternalProcessingBindingService(fileRepository,ids::incrementAndGet,clock,List.of());
        var bindingPort=new io.saasforge.fileparsing.adapter.file.FileParseInputBindingAdapter(nativeFiles,bindingService,id -> context(id,7).appContext());
        var properties=new io.saasforge.fileparsing.config.FileParsingProperties(); properties.setRequestTriggerMode(io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED);
        var jobService=new io.saasforge.asynctask.core.AsyncJobService(jobs,ids::incrementAndGet,clock,io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());
        var submission=new io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService(profiles,requests,inputs,artifacts,bindingPort,jobService,ids::incrementAndGet,clock,properties);
        var handlers=new FileParseBusinessHandlerRegistry(List.of(handler));
        var businessSubmissions=new io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService(profiles,handlers,bindingPort,submission,requests) {
            @Override public io.saasforge.fileparsing.application.request.SubmitFileParseRequestResult submit(io.saasforge.fileparsing.application.request.SubmitBusinessFileParseCommand command) { return tx.execute(status -> super.submit(command)); }
        };
        var downloaded=new AtomicInteger();
        io.saasforge.fileparsing.port.FileParseUrlDownloader downloader=uri -> {
            if(downloaded.incrementAndGet()>1) throw new IllegalStateException("ORIGINAL_SIGNED_URL_EXPIRED");
            return new io.saasforge.fileparsing.port.FileParseUrlDownloader.Download("application/json",body);
        };
        var intake=new io.saasforge.fileparsing.adapter.file.FileParseSourceIntakeAdapter(nativeFiles,bindingPort,fileRepository) {
            @Override public io.saasforge.fileparsing.port.FileParseSourceInputDescriptor create(io.saasforge.fileparsing.port.CreateFileParseSourceInputCommand command) { return tx.execute(status -> super.create(command)); }
        };
        // The normal import adapter owns its existing transaction; debug upload assertions resume after import.
        org.mockito.Mockito.doAnswer(call -> { var put=(io.saasforge.file.port.PutObjectRequest)call.getArgument(0); objects.put(put.objectKey(),put.inputStream().readAllBytes()); return null; }).when(storage).putObject(org.mockito.ArgumentMatchers.any());
        var urlService=new io.saasforge.fileparsing.application.source.FileParseUrlSubmissionService(profiles,handlers,intake,downloader,businessSubmissions);
        var command=new io.saasforge.fileparsing.application.source.SubmitUrlFileParseCommand(context(10,7),"format",business,"import-one","retained.json",java.net.URI.create("https://expired.example/source?token=fixture-signature"));
        selectedRequest=urlService.submit(command).requestId();
        assertThat(urlService.submit(command).requestId()).isEqualTo(selectedRequest);
        selectedInputs=artifacts.findByRequestId(7L,10L,selectedRequest).stream().map(io.saasforge.fileparsing.core.workspace.FileParseArtifact::artifactId).toList();
        org.mockito.Mockito.doAnswer(call -> { assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); var put=(io.saasforge.file.port.PutObjectRequest)call.getArgument(0); objects.put(put.objectKey(),put.inputStream().readAllBytes()); return null; }).when(storage).putObject(org.mockito.ArgumentMatchers.any());
        try(var f=fixture(false,false,true)) {
            var before=formalFacts();
            assertThat(f.compare().execute(f.execution(),f.candidate().selection()).candidates().getFirst().value().at("/fields/origin").asText()).isEqualTo("retained-import");
            assertThat(f.compare().execute(f.execution(),f.baseline().selection()).candidates()).hasSize(1);
            assertThat(formalFacts()).isEqualTo(before); assertThat(downloaded).hasValue(1); assertThat(f.count()).hasValue(0);
            assertThat(jdbc.queryForObject("select to_jsonb(r)::text from file_parse_request r where id=?",String.class,selectedRequest)).doesNotContain("fixture-signature");
        }
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(strings={"pages","pixels","bytes"})
    void compareHonorsLowerActualPagePixelAndFileLimitsBeforeProvider(String kind) throws Exception {
        if(kind.equals("pages")) { maximumPages=1; sourceFormat("application/pdf",textPdf(),"document.ocr-extract"); }
        else { if(kind.equals("pixels")) maximumPixels=5; else maximumInputBytes=32; sourceFormat("image/png",files.get("image").bytes(),"document.ocr-extract"); }
        assertThatThrownBy(() -> { try(var f=fixture(false,false,true)) { f.compare().execute(f.execution(),f.candidate().selection()); } }).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("BUDGET");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_technical_file",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_resource_lease",Integer.class)).isZero();
    }
    @Test void nativeJsonCompareUsesNativeCandidateAndActualSourceReferences() {
        sourceFormat("application/json","{\"amount\":123.45}".getBytes(java.nio.charset.StandardCharsets.UTF_8),"builtin.native-extract");
        try(var f=fixture(false,false,true)) {
            var result=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(result.candidates()).hasSize(1);
            var value=result.candidates().getFirst().value();
            assertThat(value.at("/fields/amount").decimalValue()).isEqualByComparingTo("123.45");
            assertThat(value.at("/sourceReferences/0/artifactId").asText()).isEqualTo("101");
            assertThat(value.has("pages")).isFalse();
            assertThat(f.count()).hasValue(0);
            assertThat(result.completeness()).isEqualTo("PARTIAL_DEBUG");
        }
    }
    @Test void pdfCompareRendersActualPagesAndReusesPreparedPagesAndKnownSuccess() throws Exception {
        byte[] bytes;
        try(var document=new org.apache.pdfbox.pdmodel.PDDocument(); var out=new java.io.ByteArrayOutputStream()) {
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(72,144)));
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(144,72)));
            document.save(out); bytes=out.toByteArray();
        }
        sourceFormat("application/pdf",bytes,"document.ocr-extract");
        try(var f=fixture(false,false,true)) {
            var result=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(result.counts().pageCount()).isEqualTo(2);
            assertThat(result.candidates().getFirst().value().path("pages")).hasSize(2);
            assertThat(f.count()).hasValue(2);
            var technical=debug.technicalFiles(f.execution().scope(),800L,802L);
            assertThat(technical).hasSize(4);
            assertThat(technical.stream().filter(t -> t.role()==io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.INPUT_PNG).map(t -> t.geometry().outputWidth())).containsExactlyInAnyOrder(150,300);
            assertThat(f.compare().execute(f.execution(),f.candidate().selection())).isEqualTo(result);
            assertThat(f.count()).hasValue(2);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L)).isEqualTo(technical);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.CsvSource({"true,true,2","true,false,1","false,true,1"})
    void compareLayoutContentFallbackRequiresDeclarationAndValidNativeEvidence(boolean nativeEvidence,boolean permitted,int calls) {
        provideLayout=true; provideNativeLayout=nativeEvidence;
        var first=new java.util.LinkedHashMap<String,Object>(Map.of("code","layout","processorCode","document.layout-extract","processorVersion","2","parameters",missingLayout(),"quality",Map.of("minimumFieldCount",1)));
        if(permitted) first.put("onContentFailure",List.of("FIELD_MISSING"));
        extractParameters=Map.of("strategies",List.of(first,Map.of("code","ocr","processorCode","document.ocr-extract","processorVersion","1","parameters",Map.of(),"quality",Map.of("minimumFieldCount",1))));
        sourceFormat("image/png",files.get("image").bytes(),"document.strategy-extract");
        try(var f=fixture(false,false,true)) {
            if(!nativeEvidence) {
                assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("NATIVE_EVIDENCE_UNAVAILABLE");
                assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("NATIVE_EVIDENCE_UNAVAILABLE");
                assertThat(f.count()).hasValue(1); return;
            }
            var result=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(f.count()).hasValue(calls);
            assertThat(result.candidates()).hasSize(calls==2?1:0);
            assertThat(result.issues().stream().anyMatch(io.saasforge.fileparsing.core.debug.FileParseDebugOutcome.Issue::blocking)).isEqualTo(calls==1);
            assertThat(f.compare().execute(f.execution(),f.candidate().selection())).isEqualTo(result);
            assertThat(f.count()).hasValue(calls);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void compareQualityFallbackAndAllRejectedUseActualCandidate(boolean acceptSecond) {
        extractParameters=Map.of("strategies",List.of(
                Map.of("code","strict","processorCode","document.ocr-extract","processorVersion","1","parameters",Map.of(),"quality",Map.of("minimumFieldCount",2)),
                Map.of("code","next","processorCode","document.ocr-extract","processorVersion","1","parameters",Map.of(),"quality",Map.of("minimumFieldCount",acceptSecond?1:2))));
        sourceFormat("image/png",files.get("image").bytes(),"document.strategy-extract");
        try(var f=fixture(false,false,true)) {
            var result=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(f.count()).hasValue(2); assertThat(result.candidates()).hasSize(acceptSecond?1:0);
            assertThat(result.issues().stream().anyMatch(io.saasforge.fileparsing.core.debug.FileParseDebugOutcome.Issue::blocking)).isEqualTo(!acceptSecond);
        }
    }
    @Test void laterPdfPageWaitReusesFirstPageAndBothPreparedImagesInNewAttempt() throws Exception {
        sourceFormat("application/pdf",textPdf(),"document.ocr-extract");
        try(var f=fixture(false,false,true)) {
            f.onCall().set(() -> { if(f.count().get()==1) jdbc.update("update file_parse_resource_pool_state set window_admissions=100000"); });
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).isInstanceOf(io.saasforge.fileparsing.application.scheduling.FileParseResourceWait.class);
            assertThat(f.count()).hasValue(1);
            var prepared=debug.technicalFiles(f.execution().scope(),800L,802L).stream().filter(v -> v.role().image()).toList();
            assertThat(prepared).hasSize(2);
            var item=debug.pageRunCases(f.execution().scope(),800L,0,100).getFirst();
            debug.deferCase(new FileParseDebugRecords.Lease(item,0),NOW.plusSeconds(60),NOW);
            clock.now=NOW.plusSeconds(60);
            var lease=debug.claimCase(f.execution().scope(),800L,802L,0,clock.instant(),clock.instant().plusSeconds(60)).orElseThrow();
            var resumed=new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(f.execution().scope(),800L,802L,801L,0,lease.attempt(),lease.runCase().leaseToken(), 1);
            jdbc.update("update file_parse_resource_pool_state set window_admissions=0");
            assertThat(f.compare().execute(resumed,f.candidate().selection()).counts().pageCount()).isEqualTo(2);
            assertThat(f.count()).hasValue(2);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L).stream().filter(v -> v.role().image())).containsExactlyElementsOf(prepared);
        }
    }
    @Test void normalizedJpegFallbackUsesActualMimeAndCanBeReused() throws Exception {
        var image=new java.awt.image.BufferedImage(96,96,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var random=new java.util.Random(17);
        for(int y=0;y<96;y++) for(int x=0;x<96;x++) image.setRGB(x,y,random.nextInt());
        var out=new java.io.ByteArrayOutputStream(); javax.imageio.ImageIO.write(image,"png",out);
        sourceFormat("image/png",out.toByteArray(),"document.ocr-extract");
        imageRecipeParameters=Map.of("maxWidth",96,"maxHeight",96,"maxOutputBytes",5000);
        try(var f=fixture(true,false,true)) {
            var result=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(result.candidates().getFirst().value().at("/fields/width").asText()).isEqualTo("96");
            var inputs=debug.technicalFiles(f.execution().scope(),800L,802L).stream().filter(t -> t.role().name().startsWith("INPUT_")).toList();
            assertThat(inputs).hasSize(1);
            assertThat(inputs.getFirst().role().contentType()).isEqualTo("image/jpeg");
            assertThat(f.compare().execute(f.execution(),f.candidate().selection())).isEqualTo(result);
            assertThat(f.count()).hasValue(1);
        }
    }
    @Test void nativeMultipleDocumentsPreserveIndividualReferences() {
        sourceFormat("application/json","{\"first\":1}".getBytes(),"builtin.native-extract");
        secondInput("application/json","{\"second\":2}".getBytes());
        try(var f=fixture(false,false,true)) {
            var value=f.compare().execute(f.execution(),f.candidate().selection()).candidates().getFirst().value();
            assertThat(value.path("documents")).hasSize(2);
            assertThat(value.at("/documents/0/sourceReferences/0/artifactId").asText()).isEqualTo("101");
            assertThat(value.at("/documents/1/sourceReferences/0/artifactId").asText()).isEqualTo("104");
            assertThat(value.at("/documents/1/fields/second").intValue()).isEqualTo(2);
            assertThat(f.count()).hasValue(0);
        }
    }
    @Test void nativeGroupEnforcesTenMebibytesAcrossActualFiles() {
        var bytes="x".repeat(6*1024*1024).getBytes();
        sourceFormat("text/plain",bytes,"builtin.native-extract"); secondInput("text/plain","y".repeat(6*1024*1024).getBytes());
        try(var f=fixture(false,false,true)) {
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("NATIVE_GROUP_BUDGET");
            assertThat(f.count()).hasValue(0);
        }
    }
    @Test void baselineAndCandidateUseTheirExactFrozenAiTemplateAndDistinctNativeProvenance() {
        aiSource(true); alternateTemplate=true;
        try(var f=fixture(false,false,true)) {
            org.mockito.Mockito.when(aiTemplates.findEffectiveActive(10L,7L,"extract",1)).thenThrow(new AssertionError("latest template forbidden after freeze"));
            var baseline=f.compare().execute(f.execution(),f.baseline().selection()).candidates().getFirst();
            var candidate=f.compare().execute(f.execution(),f.candidate().selection()).candidates().getFirst();
            assertThat(baseline.value().path("answer").asText()).isEqualTo("frozen compare system");
            assertThat(candidate.value().path("answer").asText()).isEqualTo("candidate frozen system");
            assertThat(baseline.evidence()).isNotEqualTo(candidate.evidence());
            assertThat(aiSent).hasSize(2);
            assertThat(jdbc.queryForObject("select count(distinct ai_invocation_id) from file_parse_debug_technical_file where role='AI_RAW'",Integer.class)).isEqualTo(2);
        }
    }
    @Test void ownedAiCurrentAuthorizationTargetModelAndExactCallAreRecheckedBeforeKnownSuccess() {
        aiSource(false);
        try(var f=fixture(false,false,true)) {
            f.compare().execute(f.execution(),f.candidate().selection());
            assertThatThrownBy(() -> f.compare().execute(f.execution(),new FileParseDebugPlan.Selection(FileParseDebugPlan.Side.BASELINE,f.candidate().digest()))).hasMessageContaining("MISMATCH");
            for(var scope:List.of(new FileParseDebugRecords.Scope(7L,20L),new FileParseDebugRecords.Scope(8L,10L)))
                assertThatThrownBy(() -> f.compare().execute(new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(scope,800L,802L,801L,0,1,f.execution().leaseToken(), 1),f.candidate().selection())).hasMessageContaining("INACTIVE");
            org.mockito.Mockito.doThrow(new SecurityException("SOURCE_REVOKED")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("REVOKED");
            org.mockito.Mockito.doNothing().when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            jdbc.update("update file_parse_profile set status='DISABLED' where profile_code='format' and app_id=10");
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).isInstanceOf(RuntimeException.class);
            jdbc.update("update file_parse_profile set status='ACTIVE' where profile_code='format' and app_id=10");
            org.mockito.Mockito.when(aiModels.resolve(10L,"vision")).thenThrow(new IllegalStateException("MODEL_REVOKED"));
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).isInstanceOf(RuntimeException.class);
            assertThat(aiSent).hasSize(1);
        }
    }
    @Test void lateCancelPreservesNativeAiSuccessButCannotPublishDebugRawOrReplayIt() {
        aiSource(true);
        try(var f=fixture(false,false,true)) {
            aiEffect=() -> debug.cancel(f.execution().scope(),800L,9L,NOW);
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).isInstanceOf(RuntimeException.class);
            assertThat(aiSent).hasSize(1);
            assertThat(jdbc.queryForObject("select count(*) from ai_invocation where status='SUCCEEDED'",Integer.class)).isEqualTo(1);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L)).hasSize(1);
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("INACTIVE");
        }
    }
    @Test void aiStrategyQualityFallbackPersistsEachExactLogicalCall() {
        aiEnabled=true;
        extractParameters=Map.of("strategies",List.of(
                Map.of("code","strict","processorCode","structured-text.ai-extract","processorVersion","1","parameters",Map.of(),"quality",Map.of("minimumFieldCount",2)),
                Map.of("code","next","processorCode","structured-text.ai-extract","processorVersion","1","parameters",Map.of(),"quality",Map.of("minimumFieldCount",1))));
        sourceFormat("text/plain","retained".getBytes(),"document.strategy-extract");
        try(var f=fixture(false,false,true)) {
            var result=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(result.candidates()).hasSize(1); assertThat(aiSent).hasSize(2);
            assertThat(f.compare().execute(f.execution(),f.candidate().selection())).isEqualTo(result); assertThat(aiSent).hasSize(2);
            assertThat(jdbc.queryForObject("select count(distinct idempotency_key) from ai_invocation where status='SUCCEEDED'",Integer.class)).isEqualTo(2);
        }
    }
    @Test void frozenAiSchemaFailureCannotBecomeContentFallbackOrNewProviderCall() {
        compareSchema=JSON.readTree("{\"type\":\"object\",\"required\":[\"missing\"]}");
        aiEnabled=true;
        extractParameters=Map.of("strategies",List.of(
                Map.of("code","first","processorCode","structured-text.ai-extract","processorVersion","1","parameters",Map.of(),"quality",Map.of("minimumFieldCount",1)),
                Map.of("code","next","processorCode","structured-text.ai-extract","processorVersion","1","parameters",Map.of(),"quality",Map.of("minimumFieldCount",1))));
        sourceFormat("text/plain","retained".getBytes(),"document.strategy-extract");
        try(var f=fixture(false,false,true)) {
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).isInstanceOf(RuntimeException.class);
            assertThat(aiSent).hasSize(1);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void frozenAiCompareUsesActualOwnedInputAndDurableNativeSuccess(boolean text) {
        aiEnabled=true;
        extractParameters=text?Map.of():Map.of("aiUseCaseCode","extract","contextVariables",Map.of("documentText","images"),"outputSchema",Map.of("type","object"));
        sourceFormat(text?"text/plain":"image/png",text?"retained text α".getBytes(java.nio.charset.StandardCharsets.UTF_8):files.get("image").bytes(),text?"structured-text.ai-extract":"builtin.document-multimodal-ai-extract-v1");
        try(var f=fixture(false,false,true)) {
            var result=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(result.candidates().getFirst().value().path("answer").asText()).isEqualTo("actual");
            assertThat(aiSent).hasSize(1);
            assertThat(aiSent.getFirst().modelName()).isEqualTo("frozen-model");
            assertThat(aiSent.getFirst().messages().getFirst().contentParts().getFirst().text()).isEqualTo("frozen compare system");
            assertThat(aiSent.getFirst().messages().get(1).contentParts().getFirst().text()).isEqualTo(text?"read retained text α":"read images");
            assertThat(aiSent.getFirst().messages().stream().flatMap(m -> m.contentParts().stream()).filter(v -> v.type()==io.saasforge.ai.port.AiContentPartType.IMAGE_URL)).hasSize(text?0:1);
            assertThat(jdbc.queryForObject("select count(*) from ai_invocation where status='SUCCEEDED'",Integer.class)).isEqualTo(1);
            assertThat(f.compare().execute(f.execution(),f.candidate().selection())).isEqualTo(result);
            assertThat(aiSent).hasSize(1);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L)).hasSize(2);
        }
    }
    @Test void mixedQualifiedAiInputsKeepFrozenPageOrderAndReuseTheKnownNativeCall() throws Exception {
        aiSource(false);
        var bytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(3,3,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",bytes);
        secondInput("image/png",bytes.toByteArray());
        try(var f=fixture(false,false,true)) {
            var original=f.compare().extract(f.execution(),f.candidate().selection());
            assertThat(aiSent).hasSize(1);
            var root=io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.parse(f.candidate()).roots().getFirst();
            var call=root.calls().getFirst();
            var choice=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.CallSelection(f.candidate().selection(),root.rootCode(),call.location(),call.digest());
            var first=org.mockito.Mockito.mock(io.saasforge.fileparsing.application.debug.FileParseDebugPreparedFlowInput.class);
            var second=org.mockito.Mockito.mock(io.saasforge.fileparsing.application.debug.FileParseDebugPreparedFlowInput.class);
            var source=artifacts.findById(7L,10L,100L,101L).orElseThrow();
            var next=artifacts.findById(7L,10L,100L,104L).orElseThrow();
            var input=debug.technicalFiles(f.execution().scope(),800L,802L).stream().filter(value->value.role()==io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.INPUT_PNG && value.sourceArtifactId().equals(104L)).findFirst().orElseThrow();
            // The proof boundary is controlled here; the actual File/AI/known-result machinery is real PostgreSQL.
            org.mockito.Mockito.when(first.source()).thenReturn(source);org.mockito.Mockito.when(first.file()).thenReturn(null);
            org.mockito.Mockito.when(second.source()).thenReturn(next);org.mockito.Mockito.when(second.file()).thenReturn(input);
            var actual=f.compare().extract(f.execution(),f.candidate().selection(),Map.of(choice,List.of(first,second)));
            assertThat(actual.candidates()).isEqualTo(original.candidates());
            assertThat(aiSent).hasSize(1);
            assertThat(jdbc.queryForObject("select count(*) from ai_invocation",Integer.class)).isEqualTo(1);
        }
    }
    @Test void normalSourceNumericRepresentationStillRequiresEveryArtifactFact() {
        normalSource=true;
        try(var f=fixture(true)) {
            var accepted=runOwners.requireCompare(f.execution(),f.candidate().selection());
            var fresh=caseSource.revalidateExecution(f.execution().scope(),accepted.run().requestedBy(),f.execution().executionReference(),accepted.source(),List.of(accepted.plan().target()));
            var root=io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.parse(f.candidate()).roots().getFirst();
            var call=root.calls().getFirst();
            var selected=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.CallSelection(f.candidate().selection(),root.rootCode(),call.location(),call.digest());
            var actual=fresh.artifacts().stream().filter(a -> a.artifactId().equals(call.inputArtifactIds().getFirst())).findFirst().orElseThrow();
            var frozen=accepted.source().artifacts().stream().filter(a -> a.artifactId().equals(actual.artifactId())).findFirst().orElseThrow();
            assertThat(CanonicalJson.toCanonicalString(JSON.valueToTree(actual))).isEqualTo(CanonicalJson.toCanonicalString(JSON.valueToTree(frozen)));
            assertThat(f.technical().find(f.execution(),selected,actual,actual.checksumSha256(),io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.OCR_RAW)).isNull();
            for(String field:List.of("safeSummary","createdAt")) {
                var changed=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(actual);
                if(field.equals("safeSummary")) ((tools.jackson.databind.node.ObjectNode)changed.path(field)).put("tampered",true);
                else changed.put(field,actual.createdAt().plusSeconds(1).toString());
                var forged=JSON.treeToValue(changed,io.saasforge.fileparsing.core.workspace.FileParseArtifact.class);
                assertThatThrownBy(() -> f.technical().find(f.execution(),selected,forged,forged.checksumSha256(),io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.OCR_RAW)).hasMessageContaining("MEMBERSHIP");
            }
            assertThat(f.count()).hasValue(1);
        }
    }

    @Test void compareConsumesActualRegisteredNormalProcessorSourceWithoutMutatingFormalFacts() {
        normalSource=true;
        candidateSchema=JSON.readTree("{\"type\":\"object\",\"properties\":{\"fields\":{\"type\":\"object\",\"properties\":{\"width\":{\"type\":\"integer\"}}}}}");
        try(var f=fixture(true)) {
            assertThat(f.count()).hasValue(1);
            var before=formalFacts(); org.mockito.Mockito.clearInvocations(handler,otherHandler);
            var baseline=f.compare().execute(f.execution(),f.baseline().selection());
            var candidate=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(baseline.candidates().getFirst().value().at("/fields/width").asText()).isEqualTo("2");
            assertThat(baseline.candidates().getFirst().value().at("/fields/width").isTextual()).isTrue();
            assertThat(candidate.candidates().getFirst().value().at("/fields/width").asText()).isEqualTo("1");
            assertThat(baseline.issues()).noneMatch(io.saasforge.fileparsing.core.debug.FileParseDebugOutcome.Issue::blocking);
            assertThat(candidate.issues()).anyMatch(i -> i.blocking() && i.code().equals("OUTPUT_SCHEMA_INVALID"));
            assertThat(f.count()).hasValue(3);
            assertThat(formalFacts()).isEqualTo(before);
            assertThat(org.mockito.Mockito.mockingDetails(handler).getInvocations()).allSatisfy(i -> assertThat(i.getMethod().getName()).isIn("requireAccess","handlerCode"));
        }
    }
    @Test void aiNativeSuccessSurvivesRawUploadCrashWithoutNewProviderEffect() {
        aiSource(false);
        try(var f=fixture(false,false,true)) {
            var crash=new java.util.concurrent.atomic.AtomicBoolean(true);
            org.mockito.Mockito.doAnswer(c -> {
                var put=(io.saasforge.file.port.PutObjectRequest)c.getArgument(0); byte[] bytes=put.inputStream().readAllBytes(); objects.put(put.objectKey(),bytes);
                if(put.contentType().equals("application/json") && crash.getAndSet(false)) throw new AssertionError("crash after native success"); return null;
            }).when(storage).putObject(org.mockito.ArgumentMatchers.any());
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("crash after native success");
            assertThat(aiSent).hasSize(1);
            assertThat(jdbc.queryForObject("select count(*) from ai_invocation where status='SUCCEEDED'",Integer.class)).isEqualTo(1);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L)).hasSize(1);
            var result=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(result.candidates().getFirst().value().path("answer").asText()).isEqualTo("actual");
            assertThat(aiSent).hasSize(1);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L)).hasSize(2);
        }
    }
    @Test void aiUnknownKeepsOriginalInvocationAndOwnedInputAcrossNewAttempt() {
        aiSource(true); aiEffect=() -> { throw new AssertionError("provider outcome unknown"); };
        try(var f=fixture(false,false,true)) {
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("RESOURCE_CALL_FAILED");
            assertThat(aiSent).hasSize(1);
            var before=jdbc.queryForList("select id,idempotency_key from ai_invocation");
            clock.now=NOW.plusSeconds(400);
            var lease=debug.claimCase(f.execution().scope(),800L,802L,0,clock.instant(),clock.instant().plusSeconds(60)).orElseThrow();
            var resumed=new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(f.execution().scope(),800L,802L,801L,0,lease.attempt(),lease.runCase().leaseToken(), 1);
            assertThatThrownBy(() -> f.compare().execute(resumed,f.candidate().selection())).hasMessageContaining("UNKNOWN");
            assertThatThrownBy(() -> f.compare().execute(resumed,f.candidate().selection())).hasMessageContaining("UNKNOWN");
            assertThat(jdbc.queryForList("select id,idempotency_key from ai_invocation")).isEqualTo(before);
            assertThat(new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugInflightCallLookup(aiInvocations).hasInflight(f.execution().scope(),800L)).isTrue();
            debug.cancel(f.execution().scope(),800L,9L,clock.instant());
            jdbc.update("update async_job set status='CANCELLED',finished_at=? where job_id=801",java.sql.Timestamp.from(clock.instant()));
            clock.now=NOW.plus(java.time.Duration.ofDays(30));
            assertThat(cleanRuns().deletedCount()).isZero();
            assertThat(jdbc.queryForObject("select references_released_at from file_parse_debug_run where id=800",java.sql.Timestamp.class)).isNull();
            assertThat(aiSent).hasSize(1);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L)).hasSize(1);
        }
    }
    @Test void ownedAiRechecksTemplateAndPreparedParentBeforeKnownSuccessReuse() {
        aiSource(false);
        try(var f=fixture(false,false,true)) {
            f.compare().execute(f.execution(),f.candidate().selection());
            jdbc.update("update file_parse_debug_technical_file set parent_technical_file_id=999 where role='INPUT_PNG'");
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("MEMBERSHIP");
            jdbc.update("update file_parse_debug_technical_file set parent_technical_file_id=null where role='INPUT_PNG'");
            org.mockito.Mockito.when(aiTemplates.findExactById(10L,null,"extract",101L)).thenReturn(java.util.Optional.empty());
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("AI_DEPENDENCIES");
            assertThat(aiSent).hasSize(1);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(strings={"builtin.native-extract","structured-text.ai-extract","builtin.document-multimodal-ai-extract-v1"})
    void pdfNativeAndAiUseActualTwoPagesOrNativeText(String processor) throws Exception {
        byte[] bytes=textPdf();
        aiEnabled=!processor.equals("builtin.native-extract");
        extractParameters=processor.equals("builtin.document-multimodal-ai-extract-v1")?Map.of("aiUseCaseCode","extract","contextVariables",Map.of("documentText","pdf"),"outputSchema",Map.of("type","object")):Map.of();
        sourceFormat("application/pdf",bytes,processor);
        try(var f=fixture(false,false,true)) {
            var result=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(result.counts().pageCount()).isEqualTo(2);
            if(aiEnabled) {
                assertThat(aiSent).hasSize(1);
                if(processor.startsWith("structured")) assertThat(aiSent.getFirst().messages().get(1).contentParts().getFirst().text()).isEqualTo("read alpha\nbeta");
                else assertThat(aiSent.getFirst().messages().stream().flatMap(m -> m.contentParts().stream()).filter(p -> p.type()==io.saasforge.ai.port.AiContentPartType.IMAGE_URL)).hasSize(2);
            } else assertThat(result.candidates().getFirst().value().path("text").asText()).isEqualTo("alpha\nbeta");
            assertThat(f.compare().execute(f.execution(),f.candidate().selection())).isEqualTo(result);
            assertThat(aiSent).hasSize(aiEnabled?1:0);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void executesActualOcrOnceAndReusesDurableSuccessBeforeFinalPublication(boolean recipe) {
        try(var f=fixture(recipe)) {
            var execution=f.execution(); var compare=f.compare(); var plan=f.candidate(); var count=f.count();
            var before=jdbc.queryForList("select to_jsonb(a)::text from file_parse_artifact a order by artifact_id");
            var first=compare.execute(execution,plan.selection());
            assertThat(first.candidates()).hasSize(1);
            assertThat(first.candidates().getFirst().value().at("/fields/width").asText()).isEqualTo(recipe?"1":"2");
            var baseline=compare.execute(execution,f.baseline().selection());
            assertThat(baseline.candidates().getFirst().value().at("/fields/width").asText()).isEqualTo("2");
            assertThat(count).hasValue(2);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_technical_file",Integer.class)).isEqualTo(recipe?3:2);
            var facts=debug.technicalFiles(execution.scope(),800L,802L);
            if(recipe) {
                var input=facts.stream().filter(t -> t.role()==io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.INPUT_PNG).findFirst().orElseThrow();
                assertThat(input.geometry().toSource(1,2)).containsExactly(2.0,3.0);
                assertThat(input.digest()).isNotEqualTo(image.checksumSha256());
                assertThat(facts).anyMatch(t -> input.id().equals(t.parentTechnicalFileId()) && t.inputDigest().equals(input.digest()));
                assertThatThrownBy(() -> tx.executeWithoutResult(status -> nativeFiles.unbindActiveRole(context(10,7),"FILE_PARSE_DEBUG_RUN","800","CASE_802_INPUT_PNG"))).isInstanceOf(RuntimeException.class);
            }
            long technicalBytes=debug.findRun(execution.scope(),800L).orElseThrow().outputBytes();
            assertThat(technicalBytes).isPositive();
            assertThat(compare.execute(execution,plan.selection())).isEqualTo(first);
            assertThat(count).hasValue(2);
            assertThat(debug.findRun(execution.scope(),800L).orElseThrow().outputBytes()).isEqualTo(technicalBytes);
            var outputs=outputService();
            outputs.publish(outputs.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024),FileParseDebugRecords.CaseState.PASS,() -> {});
            assertThat(debug.findRun(execution.scope(),800L).orElseThrow().outputBytes()).isEqualTo(technicalBytes+4);
            assertThat(debug.pageRunCases(execution.scope(),800L,0,100).getFirst().outputBytes()).isEqualTo(technicalBytes+4);
            assertThat(jdbc.queryForList("select to_jsonb(a)::text from file_parse_artifact a order by artifact_id")).isEqualTo(before);
            assertThatThrownBy(() -> compare.execute(execution,plan.selection())).hasMessageContaining("INACTIVE");
        }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void publishedOcrCanBeReusedAfterItsProviderAndProfileAreUnavailable(boolean managedProviderStillRegistered) {
        try (var f=fixture(false,true)) {
            var selection=f.candidate().selection();
            var published=f.compare().execute(f.execution(),selection);
            var unavailable=new io.saasforge.ocr.application.OcrCapabilityException("OCR_PROFILE_UNAVAILABLE","fixture profile retired",false);
            org.mockito.Mockito.doThrow(unavailable).when(f.profiles()).freeze(10L,
                    new io.saasforge.ocr.application.OcrProfileSelection("fast","v1"));
            if (managedProviderStillRegistered) org.mockito.Mockito.doReturn(true).when(f.provider()).requiresManagedCredentialProof();
            else org.mockito.Mockito.doThrow(unavailable).when(f.providers()).select("fixture");
            assertThat(f.compare().execute(f.execution(),selection)).isEqualTo(published);
            assertThat(f.count()).hasValue(1);
        }
    }

    @Test void successSurvivesActualResourceWaitAndNewAttemptWithoutRecallingEitherSide() {
        try(var f=fixture(false)) {
            var expected=f.compare().execute(f.execution(),f.candidate().selection());
            jdbc.update("update file_parse_resource_pool_state set window_admissions=100000");
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.baseline().selection()))
                    .isInstanceOf(io.saasforge.fileparsing.application.scheduling.FileParseResourceWait.class);
            var item=debug.pageRunCases(f.execution().scope(),800L,0,100).getFirst();
            assertThat(debug.deferCase(new FileParseDebugRecords.Lease(item,0),NOW.plusSeconds(60),NOW)).isTrue();
            clock.now=NOW.plusSeconds(60);
            var lease=debug.claimCase(f.execution().scope(),800L,802L,0,clock.instant(),clock.instant().plusSeconds(60)).orElseThrow();
            var resumed=new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(f.execution().scope(),800L,802L,801L,0,lease.attempt(),lease.runCase().leaseToken(), 1);
            assertThat(f.compare().execute(resumed,f.candidate().selection())).isEqualTo(expected);
            assertThat(f.count()).hasValue(1);
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("INACTIVE");
            jdbc.update("update file_parse_resource_pool_state set window_admissions=0");
            assertThat(f.compare().execute(resumed,f.baseline().selection()).candidates().getFirst().value().at("/fields/width").asText()).isEqualTo("2");
            assertThat(f.count()).hasValue(2);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_resource_lease l join file_parse_resource_pool_state p on p.id=l.pool_id where l.tenant_id=7 and l.source_app_id=10 and l.owner_type='DEBUG_RUN' and l.owner_id=800 and l.state='RELEASED' and p.resource_key like 'ocr:%'",Integer.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_resource_lease l join file_parse_resource_pool_state p on p.id=l.pool_id where l.tenant_id=7 and l.source_app_id=10 and l.owner_type='DEBUG_RUN' and l.owner_id=800 and l.state='RELEASED' and p.resource_key like 'budget-owner:%'",Integer.class)).isEqualTo(2);
        }
    }
    @Test void currentSourceRevocationCrossScopeAndWrongSideCannotReuseRawSuccess() {
        try(var f=fixture(false)) {
            f.compare().execute(f.execution(),f.candidate().selection());
            for(var scope:List.of(new FileParseDebugRecords.Scope(7L,20L),new FileParseDebugRecords.Scope(8L,10L)))
                assertThatThrownBy(() -> f.compare().execute(new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(scope,800L,802L,801L,0,1,f.execution().leaseToken(), 1),f.candidate().selection())).hasMessageContaining("INACTIVE");
            assertThatThrownBy(() -> f.compare().execute(f.execution(),new FileParseDebugPlan.Selection(FileParseDebugPlan.Side.BASELINE,f.candidate().digest()))).hasMessageContaining("MISMATCH");
            org.mockito.Mockito.doThrow(new SecurityException("SOURCE_REVOKED")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("REVOKED");
            assertThat(f.count()).hasValue(1);
        }
    }
    @Test void lateProviderSuccessCannotPublishAfterCancellation() {
        try(var f=fixture(false)) {
            f.onCall().set(() -> debug.cancel(f.execution().scope(),800L,9L,NOW));
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("INACTIVE");
            assertThat(f.count()).hasValue(1);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L)).isEmpty();
            assertThat(debug.findRun(f.execution().scope(),800L).orElseThrow().outputBytes()).isZero();
        }
    }
    @Test void technicalFileBudgetRejectsReservationBeforeStorageAndSupplierCalls() {
        try(var f=fixture(true)) {
            jdbc.update("update file_parse_debug_run set output_bytes=209715200 where id=800");
            jdbc.update("update file_parse_debug_run_case set output_bytes=209715200 where id=802");
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("BUDGET");
            assertThat(f.count()).hasValue(0);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L)).isEmpty();
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where role='INPUT_PNG'",Integer.class)).isZero();
            assertThat(objects).hasSize(3);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void terminalRetentionDeletesRawAndGeneratedMediaWithExactBudgetAndKeepsOriginalSource(boolean withAi) {
        if(withAi) aiSource(false);
        try(var f=withAi?fixture(false,false,true):fixture(true)) {
            f.compare().execute(f.execution(),f.candidate().selection());
            var output=outputService();
            output.publish(output.prepare(f.execution(),"{}".getBytes(),"[]".getBytes(),1024),FileParseDebugRecords.CaseState.PASS,() -> {});
            debug.finish(f.execution().scope(),800L,0,NOW);
            jdbc.update("update async_job set status='SUCCEEDED',finished_at=? where job_id=801",java.sql.Timestamp.from(NOW));
            clock.now=NOW.plus(java.time.Duration.ofDays(30));
            assertThat(cleanRuns().deletedCount()).isEqualTo(1);
            assertThat(objects).hasSize(3);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where run_id=800 and state='OWNED_RECONCILING'",Integer.class)).isEqualTo(4);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L)).hasSize(2);
        }
    }
    @Test void exactOcrProfileUsesTheSameNativeResourcePoolKey() {
        try(var f=fixture(false,true)) {
            f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(jdbc.queryForList("select resource_key from file_parse_resource_pool_state where resource_key like 'ocr:%'",String.class)).containsExactly("ocr:fixture:fast.v1:fixture");
            assertThat(jdbc.queryForObject("select count(*) from file_parse_resource_pool_state where resource_key like 'budget-owner:%'",Integer.class)).isOne();
        }
    }
    @Test void rawSuccessMustRetainItsExactDerivedInputParentOnRead() {
        try(var f=fixture(true)) {
            f.compare().execute(f.execution(),f.candidate().selection());
            jdbc.update("update file_parse_debug_technical_file set parent_technical_file_id=null where role='OCR_RAW'");
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).hasMessageContaining("MEMBERSHIP");
            assertThat(f.count()).hasValue(1);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void terminalReuseCarriesTechnicalClosureAndChargesBytesOncePerNewRun(boolean withAi) {
        if(withAi) aiSource(false);
        try(var f=withAi?fixture(false,false,true):fixture(true)) {
            f.compare().execute(f.execution(),f.candidate().selection());
            var output=outputService();
            output.publish(output.prepare(f.execution(),"{}".getBytes(),"[]".getBytes(),1024),FileParseDebugRecords.CaseState.PASS,() -> {});
            debug.finish(f.execution().scope(),800L,0,NOW);
            jdbc.update("update async_job set status='SUCCEEDED',finished_at=? where job_id=801",java.sql.Timestamp.from(NOW));
            var service=new io.saasforge.fileparsing.application.debug.FileParseDebugReuseService(debug,jobs,output,caseSource,debugFiles,debugFiles,clock,new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugInflightCallLookup(aiInvocations));
            var prepared=service.prepare(context(10,7),800L,10000);
            var old=debug.findRun(f.execution().scope(),800L).orElseThrow();
            tx.executeWithoutResult(status -> {
                var run=new FileParseDebugRecords.Run(900L,old.scope(),old.mode(),FileParseDebugRecords.RunState.PENDING,"resume-900",old.frozenDigest(),old.frozenDefinition(),
                        9L,901L,800L,1,0,1,0,0,0,0,0,NOW,NOW.plusSeconds(600),null,null,null);
                jobs.insert(io.saasforge.asynctask.core.AsyncJob.create(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,10L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN","900",
                        Map.of("runId","900","frozenDigest",run.frozenDigest(),"mediaIdentityContractVersion",1),3,"resume-job-900",io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofMinutes(10)),
                        901L,new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,9L),null,NOW));
                debug.insertRun(run); service.admit(context(10,7),prepared,900L,List.of(902L));
            });
            assertThat(debug.findRun(old.scope(),900L).orElseThrow().outputBytes()).isEqualTo(old.outputBytes());
            for(var technical:debug.technicalFiles(old.scope(),800L,802L))
                assertThat(debug.pinnedDependencies(old.scope(),FileParseDebugRecords.OwnerType.RUN,900L)).contains(technical.dependency());
            if(withAi) assertThat(debug.pinnedDependencies(old.scope(),FileParseDebugRecords.OwnerType.RUN,900L)).anyMatch(p -> p.kind()==FileParseDebugRecords.DependencyKind.AI_INVOCATION);
            assertThat(debug.technicalFiles(old.scope(),900L,902L)).isEmpty();
            assertThat(output.read(context(10,7),900L,902L,false,1024)).isEqualTo("{}".getBytes());
            clock.now=NOW.plus(java.time.Duration.ofDays(30));
            assertThat(cleanRuns().deletedCount()).isZero();
            assertThat(debug.pinnedDependencies(old.scope(),FileParseDebugRecords.OwnerType.RUN,800L)).isNotEmpty();
            assertThat(f.count()).hasValue(withAi?0:1);
        }
    }
    @Test void inputOnlyImageUsesNoProductionRootIdentity() {
        try(var f=fixture(false,false,true)) {
            var result=f.compare().execute(f.execution(),f.candidate().selection());
            assertThat(result.candidates().getFirst().rootCode()).isEqualTo("input");
            assertThat(result.candidates().getFirst().sourceGroupId()).isNull();
            assertThat(result.candidates().getFirst().value().at("/fields/width").asText()).isEqualTo("2");
            assertThat(f.count()).hasValue(1);
            assertThat(debug.technicalFiles(f.execution().scope(),800L,802L).getFirst().sourceArtifactId()).isEqualTo(101L);
        }
    }
    @Test void disabledCurrentCandidateTargetCannotReadKnownSuccess() {
        try(var f=fixture(true)) {
            f.compare().execute(f.execution(),f.candidate().selection());
            jdbc.update("update file_parse_profile set status='DISABLED' where profile_code='small' and app_id=10");
            assertThatThrownBy(() -> f.compare().execute(f.execution(),f.candidate().selection())).isInstanceOf(RuntimeException.class);
            assertThat(f.count()).hasValue(1);
        }
    }
}
