package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugDiagnosticAccess;
import io.saasforge.fileparsing.application.query.FileParseDiagnosticQueryService;
import io.saasforge.fileparsing.application.query.FileParseDiagnosticViews;
import io.saasforge.fileparsing.core.layout.LayoutDiagnostics;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrNativeEvidence;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrProvider;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual ordinary layout processor and native File/preprocess/receipt facts, with no execution ROOT or Flow. */
class FileParseReceiptDiagnosticsPostgresTest extends FileParseDebugComparePostgresSupport {
    @Test void ordinarySuccessfulLayoutReceiptHasReadablePreciseDiagnosticsWithoutAUnit() {
        var calls=ordinary(false);
        assertThat(ordinaryStageFailure).isNull();
        assertThat(ordinaryStageResult.createdArtifactIds()).isNotEmpty();
        assertThat(units.findByRequest(SCOPE)).isEmpty();
        var evidence=artifacts.findByRequestId(7L,10L,100L).stream().filter(value -> value.artifactRole()==FileParseArtifactRole.EVIDENCE
                && "layout-diagnostics-v2".equals(value.safeSummary().get("schema"))).findFirst().orElseThrow();
        assertThat(evidence.safeSummary()).doesNotContainKeys("executionUnitCode","_fileParseUnitId","_fileParseUnitGeneration","_fileParseUnitAttempt","_fileParseUnitPlanDigest");
        var receipt=receipts.findById(7L,10L,evidence.stageReceiptId()).orElseThrow();
        assertThat(receipt.processorCode()).isEqualTo("document.layout-extract");
        assertThat(receipt.processorVersion()).isEqualTo("2");
        assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.SUCCEEDED);
        assertThat(receipt.outputArtifactRefs().get("createdArtifactIds")).asList().contains(evidence.artifactId().toString(),raw.artifactId().toString());
        assertThat(receipt.outputPayloadDigest()).hasSize(64);
        var before=formalFacts();
        var page=diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first());
        assertThat(page.contexts()).singleElement().satisfies(value -> {
            assertThat(value.rootCode()).isNull(); assertThat(value.unitId()).isNull(); assertThat(value.generation()).isNull();
            assertThat(value.location()).isEqualTo("stage:EXTRACT/receipt:"+receipt.receiptId());
            assertThat(value.state()).isEqualTo("SUCCEEDED"); assertThat(value.attempt()).isEqualTo(receipt.stageAttempt());
        });
        assertThat(page.entries()).isNotEmpty().allSatisfy(value -> assertThat(value.rootCode()).isNull());
        assertThat(page.entries()).filteredOn(value -> value.layer()==LayoutDiagnostics.Layer.VALUE).anySatisfy(value -> {
            assertThat(value.providerPath()).isEqualTo("/line");
            assertThat(value.inputBounds().right()).isEqualTo(.5); assertThat(value.inputBounds().bottom()).isEqualTo(.5);
            assertThat(value.geometry().chain()).isNotEmpty(); assertThat(value.geometry().unlocatableReason()).isNull();
        });
        assertThat(calls).hasValue(1); assertThat(formalFacts()).isEqualTo(before);
    }

    @Test void ordinaryMissingRequiredAnchorRetainsOnlyRawAndAnUnpublishedDiagnosticClaim() {
        var calls=ordinary(true);
        assertThat(ordinaryStageResult).isNull();
        assertThat(ordinaryStageFailure).isInstanceOf(io.saasforge.fileparsing.core.flow.FileParsePendingDiagnosticFailure.class);
        assertThat(((io.saasforge.fileparsing.core.flow.FileParsePendingDiagnosticFailure)ordinaryStageFailure).diagnostics()).isNotEmpty();
        assertThat(ordinaryStageFailure.retryable()).isFalse();
        assertThat(units.findByRequest(SCOPE)).isEmpty();
        assertThat(artifacts.findByRequestId(7L,10L,100L)).anyMatch(value -> value.artifactRole()==FileParseArtifactRole.OCR_RAW)
                .noneMatch(value -> value.artifactRole()==FileParseArtifactRole.EVIDENCE && "layout-diagnostics-v2".equals(value.safeSummary().get("schema")))
                .noneMatch(value -> value.artifactRole()==FileParseArtifactRole.EXTRACTED_JSON);
        var receipt=receipts.findById(7L,10L,401L).orElseThrow();
        assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.FAILED);
        assertThat(receipt.outputPayload()).isNull(); assertThat(receipt.outputDigest()).isNull(); assertThat(receipt.outputArtifactRefs()).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_failed_diagnostic_evidence",Integer.class)).isZero();
        assertThat(calls).hasValue(1);
    }

    @Test void receiptOnlyDiagnosticsRejectUncommittedAlteredOrForeignNativeFacts() {
        var calls=ordinary(false);var evidence=evidence();var original=receipts.findById(7L,10L,401L).orElseThrow();
        var prepared=caseSource.prepareReceiptDiagnosticHistoricalHttp(context(10,7),100L,evidence.artifactId());
        assertThat(prepared.source().roots()).allSatisfy(root -> { assertThat(root.unitId()).isNull(); assertThat(root.plan()).isNull(); });
        assertThat(prepared.source().pinDependencies()).anySatisfy(pin -> {
            assertThat(pin.kind()).isEqualTo(io.saasforge.fileparsing.core.debug.FileParseDebugRecords.DependencyKind.RECEIPT);
            assertThat(pin.dependencyId()).isEqualTo(401L);
            assertThat(pin.digest()).isEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(original)));
        });
        var profile=targets.published(context(10,7),compareVersion);
        assertThatThrownBy(() -> caseSource.revalidateHttp(context(10,7),prepared.source(),List.of(profile))).hasMessageContaining("FROZEN_FACTS");
        assertThatThrownBy(() -> caseSource.revalidateExecution(prepared.source().scope(),9L,"test-no-worker",prepared.source(),List.of(profile))).hasMessageContaining("FROZEN_FACTS");
        assertThatThrownBy(() -> diagnostics().production(context(20,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> diagnostics().production(context(10,8),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
        String summary=JSON.writeValueAsString(evidence.safeSummary());
        for(var patch:List.of(Map.of("executionUnitCode",""),Map.of("executionUnitCode","unit-does-not-exist"),Map.of("_fileParseUnitId","123"),Map.of("_fileParseUnitGeneration","1"))) {
            var changed=new java.util.LinkedHashMap<String,Object>(evidence.safeSummary());changed.putAll(patch);
            rejected(evidence,() -> jdbc.update("update file_parse_artifact set safe_summary=?::jsonb where artifact_id=?",JSON.writeValueAsString(changed),evidence.artifactId()),
                    () -> jdbc.update("update file_parse_artifact set safe_summary=?::jsonb where artifact_id=?",summary,evidence.artifactId()));
        }
        for(String status:List.of("FAILED","WAITING_CALLBACK","PREPARED")) rejectedReceiptField(evidence,"status",status,original.status().name());
        rejectedReceiptField(evidence,"request_id",999L,original.requestId());
        rejectedReceiptField(evidence,"async_job_id",901L,original.asyncJobId());
        rejectedReceiptField(evidence,"request_generation",2L,original.requestGeneration());
        rejectedReceiptField(evidence,"stage_order",2,original.stageOrder());
        rejectedReceiptField(evidence,"stage_attempt",2,original.stageAttempt());
        rejectedReceiptField(evidence,"processor_code","builtin.document-extract",original.processorCode());
        rejectedReceiptField(evidence,"processor_version","1",original.processorVersion());
        rejectedReceiptField(evidence,"output_digest","f".repeat(64),original.outputDigest());
        rejectedReceiptField(evidence,"output_payload_digest","f".repeat(64),original.outputPayloadDigest());
        rejected(evidence,() -> jdbc.update("update file_parse_stage_receipt set output_payload=null,output_payload_digest=null,output_schema_version=null,output_safe_context='{}'::jsonb where id=401"),
                () -> jdbc.update("update file_parse_stage_receipt set output_payload=?::jsonb,output_payload_digest=?,output_schema_version=?,output_safe_context=?::jsonb where id=401",
                        original.outputPayload(),original.outputPayloadDigest(),original.outputSchemaVersion(),JSON.writeValueAsString(original.outputSafeContext())));
        rejected(evidence,() -> jdbc.update("update file_parse_stage_receipt set output_artifact_refs='{}'::jsonb where id=401"),
                () -> jdbc.update("update file_parse_stage_receipt set output_artifact_refs=?::jsonb where id=401",JSON.writeValueAsString(original.outputArtifactRefs())));
        rejected(evidence,() -> jdbc.update("update file_parse_stage_receipt set output_safe_context=jsonb_set(output_safe_context,'{profileVersionId}',?::jsonb) where id=401",JSON.writeValueAsString("999")),
                () -> jdbc.update("update file_parse_stage_receipt set output_safe_context=?::jsonb where id=401",JSON.writeValueAsString(original.outputSafeContext())));
        var source=artifacts.findByRequestId(7L,10L,100L).stream().filter(value -> value.artifactId().equals(prepared.sourceArtifactId())).findFirst().orElseThrow();
        rejected(evidence,() -> jdbc.update("update file_parse_artifact set width=99 where artifact_id=?",source.artifactId()),
                () -> jdbc.update("update file_parse_artifact set width=? where artifact_id=?",source.width(),source.artifactId()));
        var preprocessUnit=preprocess.findByOutputArtifactId(SCOPE,source.artifactId()).orElseThrow();
        rejected(evidence,() -> jdbc.update("update file_parse_preprocess_unit set result_digest=? where id=?","f".repeat(64),preprocessUnit.id()),
                () -> jdbc.update("update file_parse_preprocess_unit set result_digest=? where id=?",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(preprocessUnit.result())),preprocessUnit.id()));
        rejected(evidence,() -> jdbc.update("update file_parse_artifact set produced_by_ref='forged' where artifact_id=?",evidence.artifactId()),
                () -> jdbc.update("update file_parse_artifact set produced_by_ref=? where artifact_id=?",evidence.producedByRef(),evidence.artifactId()));
        var relation=relations.findByChild(7L,10L,100L,evidence.artifactId()).getFirst();
        rejected(evidence,() -> jdbc.update("update file_parse_artifact_relation set relation_type='EVIDENCE_OF' where relation_id=?",relation.relationId()),
                () -> jdbc.update("update file_parse_artifact_relation set relation_type='OCR_EXTRACTED_TO' where relation_id=?",relation.relationId()));
        var asset=fileRepository.findAssetByCode(7L,source.fileCode()).orElseThrow();
        rejected(evidence,() -> jdbc.update("update file_binding set unbound_at=?,unbound_by_type='SYS_USER',unbound_by_id=9 where file_id=?",java.sql.Timestamp.from(NOW),asset.fileId()),
                () -> jdbc.update("update file_binding set unbound_at=null,unbound_by_type=null,unbound_by_id=null where file_id=?",asset.fileId()));
        var rawAsset=fileRepository.findAssetByCode(7L,raw.fileCode()).orElseThrow();var rawBytes=objects.get(rawAsset.objectKey());
        rejected(evidence,() -> objects.put(rawAsset.objectKey(),"{}".getBytes(java.nio.charset.StandardCharsets.UTF_8)),() -> objects.put(rawAsset.objectKey(),rawBytes));
        org.mockito.Mockito.doThrow(new SecurityException("revoked")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        try {assertThatThrownBy(() -> diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(SecurityException.class);}
        finally {org.mockito.Mockito.reset(handler);org.mockito.Mockito.when(handler.handlerCode()).thenReturn("handler");}
        rejected(evidence,() -> jdbc.update("update file_parse_profile set status='DISABLED' where id=?",profile.profileId()),
                () -> jdbc.update("update file_parse_profile set status='ACTIVE' where id=?",profile.profileId()));
        var plan=new io.saasforge.fileparsing.core.flow.FileParseUnitPlan("existing-native-root",201L,List.of(source.artifactId()),profile.versionId(),"handler",
                "document.layout-extract","2",prepared.parameters(),io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest.compute(profile.versionId(),profile.originalContentHash(),
                "document.layout-extract","2",prepared.parameters(),List.of(new io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest.Source(source.artifactId(),source.checksumSha256())),JSON),
                null,io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT,null);
        var nativeRoot=tx.execute(status -> units.freeze(SCOPE,plan,1,NOW));
        try { assertThatThrownBy(() -> diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first())).hasMessageContaining("RECEIPT_DIAGNOSTIC_INVALID"); }
        finally {jdbc.update("delete from file_parse_execution_unit where id=?",nativeRoot.unitId());}
        assertThat(diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first()).entries()).isNotEmpty();
        assertThat(calls).hasValue(1);
    }

    @Test void anEarlierReceiptProofCannotAuthorizeCoherentlyChangedDurableOutputOrForgedNativePointers() {
        var calls=ordinary(false);var evidence=evidence();var original=receipts.findById(7L,10L,401L).orElseThrow();
        var proof=caseSource.prepareReceiptDiagnosticHistoricalHttp(context(10,7),100L,evidence.artifactId());
        var envelope=(tools.jackson.databind.node.ObjectNode)JSON.readTree(original.outputPayload());
        ((tools.jackson.databind.node.ObjectNode)envelope.path("payload")).put("diagnosticReadProbe",true);
        String payload=JSON.writeValueAsString(envelope);
        var stageResult=new java.util.LinkedHashMap<String,Object>(ordinaryStageResult.safePayload());stageResult.put("diagnosticReadProbe",true);
        String bodyDigest=productionStageDigest(stageResult);
        String envelopeDigest=io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(envelope);
        var refs=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(original.outputArtifactRefs());refs.put("outputDigest",bodyDigest);
        jdbc.update("update file_parse_stage_receipt set output_payload=?::jsonb,output_payload_digest=?,output_digest=?,output_artifact_refs=?::jsonb where id=401",payload,envelopeDigest,bodyDigest,JSON.writeValueAsString(refs));
        try {
            var current=caseSource.prepareReceiptDiagnosticHistoricalHttp(context(10,7),100L,evidence.artifactId());
            assertThat(current.source().sourceDigest()).isNotEqualTo(proof.source().sourceDigest());
            assertThatThrownBy(() -> caseSource.readReceiptDiagnosticHistoricalHttp(context(10,7),proof,evidence.artifactId())).hasMessageContaining("FROZEN_FACTS");
        } finally {
            jdbc.update("update file_parse_stage_receipt set output_payload=?::jsonb,output_payload_digest=?,output_digest=?,output_artifact_refs=?::jsonb where id=401",
                    original.outputPayload(),original.outputPayloadDigest(),original.outputDigest(),JSON.writeValueAsString(original.outputArtifactRefs()));
        }
        var asset=fileRepository.findAssetByCode(7L,evidence.fileCode()).orElseThrow();byte[] bytes=objects.get(asset.objectKey());
        var body=JSON.readTree(bytes);
        for(var entry:body.path("entries")) if(entry.path("source").isObject()) ((tools.jackson.databind.node.ObjectNode)entry.path("source")).put("providerPath","/not-present");
        byte[] changed=JSON.writeValueAsBytes(body);String hash=io.saasforge.common.crypto.Sha256Digests.bytes(changed);
        rejected(evidence,() -> {
            objects.put(asset.objectKey(),changed);
            jdbc.update("update file_asset set checksum_sha256=?,size_bytes=? where id=?",hash,changed.length,asset.fileId());
            jdbc.update("update file_parse_artifact set checksum_sha256=?,size_bytes=? where artifact_id=?",hash,changed.length,evidence.artifactId());
        },() -> {
            objects.put(asset.objectKey(),bytes);
            jdbc.update("update file_asset set checksum_sha256=?,size_bytes=? where id=?",evidence.checksumSha256(),bytes.length,asset.fileId());
            jdbc.update("update file_parse_artifact set checksum_sha256=?,size_bytes=? where artifact_id=?",evidence.checksumSha256(),bytes.length,evidence.artifactId());
        });
        assertThat(calls).hasValue(1);
    }
    @Test void originalProducerDigestIsNotTheDurableEnvelopePayloadDigest() {
        var upstream=Map.<String,Object>of("profileVersionId","34","stageOrder",1);
        var first=productionStageInputs(upstream,3,NOW.plusNanos(1000));
        var second=productionStageInputs(upstream,3,NOW.plusNanos(2000));
        var outputs=new io.saasforge.fileparsing.application.pipeline.FileParseStageOutputService(receipts,
                new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(JSON),JSON);
        var one=outputs.snapshot(7L,10L,100L,401L,34L,io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,1,1,outputs.merge(upstream,first));
        var two=outputs.snapshot(7L,10L,100L,401L,34L,io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,1,1,outputs.merge(upstream,second));
        assertThat(first).containsKey("stageStartedAt").containsEntry("stageOrder",3);
        var durable=JSON.readTree(one.payload()).path("payload");
        assertThat(durable.has("stageStartedAt")).isFalse();assertThat(durable.has("stageCode")).isFalse();
        assertThat(durable.path("stageOrder").intValue()).isEqualTo(1);
        assertThat(one.payloadDigest()).isEqualTo(two.payloadDigest());
        assertThat(productionStageDigest(first)).isNotEqualTo(productionStageDigest(second));
        assertThat(productionStageDigest(first)).isNotEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(durable));
    }

    private io.saasforge.fileparsing.core.workspace.FileParseArtifact evidence() {
        return artifacts.findByRequestId(7L,10L,100L).stream().filter(value -> value.artifactRole()==FileParseArtifactRole.EVIDENCE && "layout-diagnostics-v2".equals(value.safeSummary().get("schema"))).findFirst().orElseThrow();
    }
    private void rejected(io.saasforge.fileparsing.core.workspace.FileParseArtifact evidence,Runnable mutate,Runnable restore) {
        mutate.run();try { assertThatThrownBy(() -> diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class); }
        finally {restore.run();}
        assertThat(diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first()).entries()).isNotEmpty();
    }
    private void rejectedReceiptField(io.saasforge.fileparsing.core.workspace.FileParseArtifact evidence,String column,Object value,Object original) {
        rejected(evidence,() -> jdbc.update("update file_parse_stage_receipt set "+column+"=? where id=401",value),
                () -> jdbc.update("update file_parse_stage_receipt set "+column+"=? where id=401",original));
    }

    private AtomicInteger ordinary(boolean failed) {
        ordinaryReceiptSource=true; normalLayout=true; extractionVersion="2";
        extractParameters=Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/width","anchor",Map.of("text",failed?"Absent":"Width","match","PREFIX"),
                "direction","SELF","required",true,"value",Map.of("selection","AFTER_ANCHOR","delimiter",":","trim",true)))));
        sourceFormat("image/png",files.get("image").bytes(),"document.layout-extract");
        var calls=new AtomicInteger();
        var provider=new OcrProvider() {
            public String providerCode() { return "fixture"; }
            public OcrProviderResult recognize(OcrProviderRequest request) {
                calls.incrementAndGet();
                var region=new OcrLayout.Region(OcrLayout.Frame.INPUT_IMAGE,List.of(new OcrLayout.Point(0,0),new OcrLayout.Point(request.imageWidth()/2.0,0),
                        new OcrLayout.Point(request.imageWidth()/2.0,request.imageHeight()/2.0),new OcrLayout.Point(0,request.imageHeight()/2.0)),List.of());
                var block=new OcrLayout.Block("field",OcrLayout.BlockKind.TEXT,"Width: 2",1.0,region,0,"/line");
                var layout=new OcrLayout(1,"fixture",List.of(new OcrLayout.Page("page",request.imageWidth(),request.imageHeight(),0.0,List.of(block),List.of(),List.of())));
                return new OcrProviderResult("actual","document",List.of(),List.of(),List.of(),List.of(),layout,new OcrNativeEvidence("fixture","1","recognize","{\"line\":\"Width: 2\"}"));
            }
        };
        normalProcessorSource(new OcrProviderRegistry(List.of(provider),null),OcrExecutionProfileRegistry.empty());
        return calls;
    }
    private FileParseDiagnosticQueryService diagnostics() {
        return new FileParseDiagnosticQueryService(caseSource,artifacts,relations,units,preprocess,receipts,
                new FileParseDebugDiagnosticAccess(debug,outputService(),caseSource,debugFiles,values -> { throw new AssertionError("ordinary receipt cannot invent native Flow files"); }),JSON);
    }
}
