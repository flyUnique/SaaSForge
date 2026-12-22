package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Read-only qualification of committed ordinary layout output. Never substitutes for a missing unit. */
final class FileParseReceiptDiagnosticQualifier {
    static final Set<String> UNIT_FIELDS=Set.of("executionUnitCode","_fileParseUnitId","_fileParseUnitAttempt","_fileParseUnitGeneration","_fileParseUnitPlanDigest");
    record Qualified(FileParseArtifact source,FileParseArtifact raw,FileParseArtifact evidence,
            FileParseStageReceiptSnapshot receipt,FileParseStageReceiptSnapshot rawReceipt,FileParseProfileDefinition.StageDefinition stage,FileParseDebugTarget profile) { }
    private final FileParseStageReceiptRepository receipts;
    private final FileParseArtifactRelationRepository relations;
    private final FileParseExecutionUnitRepository units;
    private final JsonMapper json=new JsonMapper();
    FileParseReceiptDiagnosticQualifier(FileParseStageReceiptRepository receipts,FileParseArtifactRelationRepository relations,FileParseExecutionUnitRepository units) {
        this.receipts=receipts;this.relations=relations;this.units=units;
    }
    Qualified qualify(FileParseRequestSnapshot request,FileParseDebugTarget profile,List<FileParseArtifact> artifacts,Long evidenceId) {
        var scope=new FileParseExecutionScope(request.tenantId(),request.sourceAppId(),request.requestId());
        var evidence=artifact(scope,artifacts,evidenceId);
        require(evidence.artifactRole()==FileParseArtifactRole.EVIDENCE && "layout-diagnostics-v2".equals(evidence.safeSummary().get("schema"))
                && UNIT_FIELDS.stream().noneMatch(evidence.safeSummary()::containsKey));
        require(units.countRoots(scope)==0 && units.failedDiagnostic(scope,evidenceId).isEmpty());
        require(profile.kind()==FileParseDebugTarget.Kind.PUBLISHED && request.profileId().equals(profile.profileId())
                && request.profileVersionId().equals(profile.versionId()) && request.businessHandlerCode().equals(profile.businessHandlerCode()));
        var stages=profile.definition().stages();
        var extraction=stages.stream().filter(value -> value.stageCode()==FileParseStageCode.EXTRACT).toList();
        require(extraction.size()==1);var stage=extraction.getFirst();
        require(!stage.skipped() && "document.layout-extract".equals(stage.processorCode()) && "2".equals(stage.processorVersion()) && stage.frozenFlow()==null);
        var source=artifact(scope,artifacts,id(evidence.safeSummary().get("sourceArtifactId")));
        var raw=artifact(scope,artifacts,id(evidence.safeSummary().get("rawArtifactId")));
        require(source.artifactRole()==FileParseArtifactRole.PREPROCESS_PAGE && source.inputItemId()!=null && source.contentType().startsWith("image/")
                && raw.artifactRole()==FileParseArtifactRole.OCR_RAW && "application/json".equals(raw.contentType()) && "application/json".equals(evidence.contentType()));
        require(source.artifactId().toString().equals(raw.safeSummary().get("sourceArtifactId"))
                && Objects.equals(source.inputItemId(),raw.inputItemId()) && Objects.equals(source.inputItemId(),evidence.inputItemId()));
        nativeProducer(raw);nativeProducer(evidence);
        var receipt=receipt(request,evidence.stageReceiptId(),stage,stages.indexOf(stage)+1);
        require(receipt.status()==FileParseStageReceiptStatus.SUCCEEDED && receipt.completedAt()!=null && receipt.errorCode()==null && !receipt.retryable());
        committedOutput(request,profile,receipt,raw,evidence,artifacts);
        var rawReceipt=receipt(request,raw.stageReceiptId(),stage,stages.indexOf(stage)+1);
        require(Set.of(FileParseStageReceiptStatus.SUCCEEDED,FileParseStageReceiptStatus.FAILED).contains(rawReceipt.status())
                && rawReceipt.completedAt()!=null && rawReceipt.requestGeneration()<=receipt.requestGeneration());
        directRelation(scope,source.artifactId(),raw);directRelation(scope,raw.artifactId(),evidence);
        String type=Objects.toString(stage.safeParameters().get("ocrRecognitionType"),"GENERAL_TEXT");
        String call="ocr:"+io.saasforge.common.crypto.Sha256Digests.framed(source.artifactId().toString(),source.checksumSha256(),type,
                "stage",profile.versionId().toString(),CanonicalJson.sha256Hex(json.valueToTree(stage.safeParameters())));
        require(call.equals(raw.safeSummary().get("callIdentity")));
        return new Qualified(source,raw,evidence,receipt,rawReceipt,stage,profile);
    }
    private FileParseStageReceiptSnapshot receipt(FileParseRequestSnapshot request,Long id,FileParseProfileDefinition.StageDefinition stage,int order) {
        require(id!=null);
        var value=receipts.findById(request.tenantId(),request.sourceAppId(),id).orElseThrow(FileParseReceiptDiagnosticQualifier::invalid);
        require(id.equals(value.receiptId()) && request.tenantId().equals(value.tenantId()) && request.sourceAppId().equals(value.sourceAppId())
                && request.requestId().equals(value.requestId()) && request.asyncJobId().equals(value.asyncJobId())
                && value.requestGeneration()<=request.versionNo() && value.stageCode()==FileParseStageCode.EXTRACT && value.stageOrder()==order
                && stage.processorCode().equals(value.processorCode()) && stage.processorVersion().equals(value.processorVersion())
                && value.executionTarget()==FileParseExecutionTarget.IN_PROCESS && value.stageAttempt()>0 && value.jobAttempt()>0 && digest(value.inputDigest()));
        return value;
    }
    private void committedOutput(FileParseRequestSnapshot request,FileParseDebugTarget profile,FileParseStageReceiptSnapshot receipt,FileParseArtifact raw,FileParseArtifact evidence,List<FileParseArtifact> artifacts) {
        require(receipt.outputRedactedAt()==null && receipt.outputPayload()!=null && receipt.outputPayload().length()<=20*1024*1024
                && digest(receipt.outputPayloadDigest()) && digest(receipt.outputDigest()) && "file-parse-stage-output/v1".equals(receipt.outputSchemaVersion()));
        var envelope=json.readTree(receipt.outputPayload());QualityJsonBounds.requireBounded(envelope,64,200_000,20*1024*1024);
        var payload=new FileParseStageProofPayloads(json).read(receipt,profile.versionId());
        // outputDigest is the original stage-result fact, whose transient inputs are absent from the durable envelope.
        // Verify the complete native envelope above; bind this separate digest to its receipt refs and full source pin below.
        var context=envelope.path("safeContext");
        require(CanonicalJson.sha256Hex(context).equals(CanonicalJson.sha256Hex(json.valueToTree(receipt.outputSafeContext())))
                && request.tenantId().toString().equals(context.path("tenantId").asString()) && request.sourceAppId().toString().equals(context.path("sourceAppId").asString())
                && request.requestId().toString().equals(context.path("requestId").asString()) && profile.versionId().toString().equals(context.path("profileVersionId").asString())
                && receipt.receiptId().toString().equals(context.path("receiptId").asString()) && "EXTRACT".equals(context.path("stageCode").asString())
                && context.path("requestGeneration").isIntegralNumber() && context.path("requestGeneration").longValue()==receipt.requestGeneration()
                && context.path("stageAttempt").isIntegralNumber() && context.path("stageAttempt").intValue()==receipt.stageAttempt());
        require(profile.versionId().toString().equals(payload.path("profileVersionId").asString()));
        var refs=json.valueToTree(receipt.outputArtifactRefs());var created=refs.path("createdArtifactIds");
        require("EXTRACT".equals(refs.path("stageCode").asString()) && receipt.outputDigest().equals(refs.path("outputDigest").asString())
                && created.isArray() && created.size()>0 && created.size()<=20_000);
        var ids=new java.util.HashSet<Long>();for(var node:created) {require(node.isString());require(ids.add(id(node.asString())));}
        require(ids.contains(raw.artifactId()) && ids.contains(evidence.artifactId()));
        var scope=new FileParseExecutionScope(request.tenantId(),request.sourceAppId(),request.requestId());
        ids.forEach(value -> artifact(scope,artifacts,value));
    }
    private void directRelation(FileParseExecutionScope scope,Long parent,FileParseArtifact child) {
        var links=relations.findByChild(scope.tenantId(),scope.sourceAppId(),scope.requestId(),child.artifactId());
        require(links.size()==1);var link=links.getFirst();
        require(scope.tenantId().equals(link.tenantId()) && scope.sourceAppId().equals(link.sourceAppId()) && scope.requestId().equals(link.requestId())
                && parent.equals(link.parentArtifactId()) && child.artifactId().equals(link.childArtifactId()) && link.relationType()==FileParseArtifactRelationType.OCR_EXTRACTED_TO
                && "SYSTEM".equals(link.createdByType()) && link.createdById()==null && child.producedByRef().equals(link.createdByRef()));
    }
    private static FileParseArtifact artifact(FileParseExecutionScope scope,List<FileParseArtifact> values,Long id) {
        var value=values.stream().filter(item -> id.equals(item.artifactId())).findFirst().orElseThrow(FileParseReceiptDiagnosticQualifier::invalid);
        require(scope.tenantId().equals(value.tenantId()) && scope.sourceAppId().equals(value.sourceAppId()) && scope.requestId().equals(value.requestId()));return value;
    }
    private static void nativeProducer(FileParseArtifact value) {
        require(value.stageReceiptId()!=null && "SYSTEM".equals(value.producedByType()) && value.producedById()==null
                && ("file-parse-stage:ocr-extract:"+value.stageReceiptId()).equals(value.producedByRef()));
    }
    private static Long id(Object value) {require(value instanceof String);return InternalIdStrings.requirePositive((String)value);}
    private static boolean digest(String value) {return value!=null && value.matches("[0-9a-f]{64}");}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FILE_PARSE_RECEIPT_DIAGNOSTIC_INVALID");}
}
