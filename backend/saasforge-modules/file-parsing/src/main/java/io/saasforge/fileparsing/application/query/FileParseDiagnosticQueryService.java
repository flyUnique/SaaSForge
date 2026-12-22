package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.application.debug.FileParseDebugDiagnosticAccess;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.security.SecurityContext;
import io.saasforge.ocr.domain.OcrProviderResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Bounded read-only evidence projection. No provider, evaluator or business mutation is called. */
public final class FileParseDiagnosticQueryService {
    private final FileParseDebugSourceService sources;
    private final FileParseArtifactRepository artifacts;
    private final FileParseArtifactRelationRepository relations;
    private final FileParseExecutionUnitRepository units;
    private final FileParsePreprocessUnitRepository preprocess;
    private final FileParseStageReceiptRepository receipts;
    private final FileParseDebugDiagnosticAccess debug;
    private final ObjectMapper json;
    private final FileParseDiagnosticDecoder decoder;
    public FileParseDiagnosticQueryService(FileParseDebugSourceService sources,FileParseArtifactRepository artifacts,
            FileParseArtifactRelationRepository relations,FileParseExecutionUnitRepository units,FileParsePreprocessUnitRepository preprocess,
            FileParseStageReceiptRepository receipts,FileParseDebugDiagnosticAccess debug,ObjectMapper json) {
        this.sources=sources; this.artifacts=artifacts; this.relations=relations; this.units=units;
        this.preprocess=preprocess; this.receipts=receipts; this.debug=debug; this.json=json; this.decoder=new FileParseDiagnosticDecoder(json);
    }
    public FileParseDiagnosticViews.Page production(SecurityContext current,Long requestId,Long evidenceId,FileParseDiagnosticViews.Filter filter) {
        var scope=new FileParseExecutionScope(current.tenantId(),current.appId(),requestId);
        var evidence=artifacts.findByRequestId(scope.tenantId(),scope.sourceAppId(),scope.requestId()).stream()
                .filter(value -> value.artifactId().equals(evidenceId) && value.artifactRole()==FileParseArtifactRole.EVIDENCE
                        && "layout-diagnostics-v2".equals(value.safeSummary().get("schema"))).findFirst().orElseThrow(FileParseDiagnosticGeometry::invalid);
        var summary=json.valueToTree(evidence.safeSummary());
        if (!summary.has("executionUnitCode")) return productionReceipt(current,requestId,evidenceId,filter);
        if (!summary.path("executionUnitCode").isString()) throw FileParseDiagnosticGeometry.invalid();
        Long rawId=FileParseDiagnosticDecoder.id(summary,"rawArtifactId");
        var failed=units.failedDiagnostic(scope,evidenceId).orElse(null);
        var producer=units.findByUnitCode(scope,summary.path("executionUnitCode").asText()).orElseThrow(FileParseDiagnosticGeometry::invalid);
        if(failed!=null && !producer.unitId().equals(failed.unitId()) || failed==null &&
                (!producer.createdArtifactIds().contains(evidenceId) || !producer.createdArtifactIds().contains(rawId))) throw FileParseDiagnosticGeometry.invalid();
        if(failed!=null) {
            if(!failed.planDigest().equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(json.valueToTree(producer.plan())))
                    || !failed.rawArtifactId().equals(rawId) || !failed.sourceArtifactId().equals(FileParseDiagnosticDecoder.id(summary,"sourceArtifactId"))
                    || !failed.stageReceiptId().equals(evidence.stageReceiptId()) || !failed.evidenceDigest().equals(evidence.checksumSha256())) throw FileParseDiagnosticGeometry.invalid();
            var rawMetadata=artifacts.findByRequestId(scope.tenantId(),scope.sourceAppId(),requestId).stream().filter(value -> value.artifactId().equals(rawId)).findFirst().orElseThrow();
            var sourceMetadata=artifacts.findByRequestId(scope.tenantId(),scope.sourceAppId(),requestId).stream().filter(value -> value.artifactId().equals(failed.sourceArtifactId())).findFirst().orElseThrow();
            if(!failed.rawDigest().equals(rawMetadata.checksumSha256()) || !failed.sourceDigest().equals(sourceMetadata.checksumSha256())
                    || !failed.rawStageReceiptId().equals(rawMetadata.stageReceiptId())) throw FileParseDiagnosticGeometry.invalid();
        }
        var root=producer.plan().parentUnitCode()==null?producer:units.findByUnitCode(scope,producer.plan().parentUnitCode()).orElseThrow();
        Set<Long> parents=new LinkedHashSet<>(); ancestors(scope,rawId,parents,0);
        var selected=root.plan().artifactIds().stream().filter(parents::contains).toList();
        var selection=new FileParseDebugSourceSelection(requestId,List.of(new FileParseDebugSourceSelection.Root(
                root.plan().groupId(),root.plan().unitCode(),selected,failed==null?List.of(rawId):List.of())));
        var source=failed==null?sources.prepareCaseHistoricalHttp(current,selection,FileParseDebugRecords.Mode.RULE_REPLAY):sources.prepareDiagnosticHistoricalHttp(current,selection,evidenceId);
        var document=json.readTree((failed==null?sources.readHistoricalHttp(current,source,source.sourceProfiles(),evidenceId):sources.readDiagnosticHistoricalHttp(current,source,evidenceId,evidenceId)).bytes());
        if (!FileParseDiagnosticDecoder.id(document,"sourceArtifactId").equals(FileParseDiagnosticDecoder.id(summary,"sourceArtifactId"))
                || !FileParseDiagnosticDecoder.id(document,"rawArtifactId").equals(rawId)) throw FileParseDiagnosticGeometry.invalid();
        var raw=json.readValue((failed==null?sources.readHistoricalHttp(current,source,source.sourceProfiles(),rawId):sources.readDiagnosticHistoricalHttp(current,source,evidenceId,rawId)).bytes(),OcrProviderResult.class);
        JsonNode parameters=json.valueToTree(producer.plan().parameters());
        if (parameters.path("delegate").isObject()) parameters=parameters.path("delegate").path("parameters");
        ((tools.jackson.databind.node.ObjectNode)document).set("context",json.valueToTree(new FileParseDiagnosticViews.Context(root.plan().unitCode(),producer.plan().unitCode(),
                failed==null?"SUCCEEDED":failed.failureKind().equals("CONTENT")?"CONTENT_FAILED":"HARD_FAILED",failed==null?null:failed.errorCode(),
                producer.unitId(),failed==null?producer.generation():failed.generation(),failed==null?producer.attempt():failed.attempt())));
        return page(decoder.decode(document,evidenceId,source,raw,parameters.path("layoutRules"),null,List.of()),List.of(document),filter);
    }
    private FileParseDiagnosticViews.Page productionReceipt(SecurityContext current,Long requestId,Long evidenceId,FileParseDiagnosticViews.Filter filter) {
        var verified=sources.prepareReceiptDiagnosticHistoricalHttp(current,requestId,evidenceId);
        var document=json.readTree(sources.readReceiptDiagnosticHistoricalHttp(current,verified,evidenceId).bytes());
        if (!FileParseDiagnosticDecoder.id(document,"sourceArtifactId").equals(verified.sourceArtifactId())
                || !FileParseDiagnosticDecoder.id(document,"rawArtifactId").equals(verified.rawArtifactId())) throw FileParseDiagnosticGeometry.invalid();
        var raw=json.readValue(sources.readReceiptDiagnosticHistoricalHttp(current,verified,verified.rawArtifactId()).bytes(),OcrProviderResult.class);
        var receipt=verified.receipt();
        ((tools.jackson.databind.node.ObjectNode)document).set("context",json.valueToTree(new FileParseDiagnosticViews.Context(null,
                "stage:EXTRACT/receipt:"+receipt.receiptId(),receipt.status().name(),null,null,null,receipt.stageAttempt())));
        return page(decoder.decode(document,evidenceId,verified.source(),raw,json.valueToTree(verified.parameters()).path("layoutRules"),null,List.of()),List.of(document),filter);
    }
    public FileParseDiagnosticViews.Page debug(SecurityContext current,Long runId,Long caseId,String side,FileParseDiagnosticViews.Filter filter) {
        if (!Set.of("CANDIDATE","BASELINE").contains(side)) throw new IllegalArgumentException("DEBUG_DIAGNOSTIC_SIDE_INVALID");
        var read=debug.authorize(current,runId,caseId);
        var plan=read.plans().stream().filter(value -> value.side().name().equals(side)).findFirst().orElseThrow();
        var technical=FileParseDebugTechnicalPlan.parse(plan);
        var output=json.readTree(debug.output(current,read)).path(side.toLowerCase(java.util.Locale.ROOT));
        var documents=new ArrayList<JsonNode>(); output.path("diagnostics").forEach(documents::add);
        var result=new ArrayList<FileParseDiagnosticViews.Entry>();
        for (var document:documents) {
            var decision=decision(output,document.path("rootCode").asText(),document.path("location").asText());
            ((tools.jackson.databind.node.ObjectNode)document).set("context",json.valueToTree(new FileParseDiagnosticViews.Context(document.path("rootCode").asText(),document.path("location").asText(),
                    decision==null?"DIAGNOSTIC":decision.path("state").asText(),decision==null?null:decision.path("errorCode").asText(null),null,null,read.owner().attempt())));
            var root=technical.roots().stream().filter(value -> value.rootCode().equals(document.path("rootCode").asText())).findFirst().orElseThrow(FileParseDiagnosticGeometry::invalid);
            var call=root.calls().stream().filter(value -> value.location().equals(document.path("location").asText())).findFirst().orElseThrow(FileParseDiagnosticGeometry::invalid);
            var file=document.has("debugRawFileId")?read.technicalFiles().stream().filter(value -> value.fileId().equals(FileParseDiagnosticDecoder.id(document,"debugRawFileId"))
                    && value.side()==plan.side() && value.callDigest().equals(call.digest()) && value.role()==io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.OCR_RAW)
                    .findFirst().orElseThrow(FileParseDiagnosticGeometry::invalid):null;
            if (document.has("debugRawFileId") != (file!=null) || !call.inputArtifactIds().contains(FileParseDiagnosticDecoder.id(document,"sourceArtifactId"))) throw FileParseDiagnosticGeometry.invalid();
            if (file==null) {
                var sourceRaw=FileParseDiagnosticGeometry.artifact(read.source(),FileParseDiagnosticDecoder.id(document,"rawArtifactId"));
                if (sourceRaw.artifactRole()!=FileParseArtifactRole.OCR_RAW || !FileParseDiagnosticDecoder.id(document,"sourceArtifactId").toString().equals(sourceRaw.safeSummary().get("sourceArtifactId")))
                    throw FileParseDiagnosticGeometry.invalid();
            }
            byte[] bytes=file==null?sources.readHistoricalHttp(current,read.source(),read.targets(),FileParseDiagnosticDecoder.id(document,"rawArtifactId")).bytes():debug.raw(current,read,file);
            var raw=json.readValue(bytes,OcrProviderResult.class);
            result.addAll(decoder.decode(document,null,read.source(),raw,json.valueToTree(call.extraction().safeParameters()).path("layoutRules"),file,read.technicalFiles()));
            if (result.size()>1000) throw FileParseDiagnosticGeometry.invalid();
        }
        return page(result,documents,filter);
    }
    public FileParseDiagnosticViews.Body debugSource(SecurityContext current,Long runId,Long caseId,Long artifactId) {
        var read=debug.authorize(current,runId,caseId);
        var artifact=read.source().artifacts().stream().filter(value -> value.artifactId().equals(artifactId)
                && Set.of(FileParseArtifactRole.INPUT,FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRole.ARCHIVE_MEMBER,FileParseArtifactRole.NATIVE_TEXT).contains(value.artifactRole()))
                .findFirst().orElseThrow(FileParseDiagnosticGeometry::invalid);
        if(!Set.of("image/png","image/jpeg","image/webp","application/pdf","application/json","text/plain","text/csv").contains(artifact.contentType()))
            throw new IllegalArgumentException("FILE_PARSE_DIAGNOSTIC_MEDIA_UNSUPPORTED");
        return new FileParseDiagnosticViews.Body(artifact.contentType(),sources.readHistoricalHttp(current,read.source(),read.targets(),artifactId).bytes());
    }
    public FileParseDiagnosticViews.Body debugTechnical(SecurityContext current,Long runId,Long caseId,Long fileId) {
        var read=debug.authorize(current,runId,caseId);
        var file=read.technicalFiles().stream().filter(value -> value.fileId().equals(fileId)).findFirst().orElseThrow(FileParseDiagnosticGeometry::invalid);
        return new FileParseDiagnosticViews.Body(file.role().contentType(),debug.raw(current,read,file));
    }

    public List<FileParseDiagnosticViews.Timeline> debugTimeline(SecurityContext current,Long runId,Long caseId) {
        var read=debug.authorize(current,runId,caseId);
        var result=new ArrayList<FileParseDiagnosticViews.Timeline>();
        var item=read.item();
        result.add(new FileParseDiagnosticViews.Timeline("RUN_CASE",item.runCaseId(),null,item.state().name(),item.attempt(),null,item.errorCode(),
                null,item.nextRunAt(),read.run().asyncJobId(),null,null));
        if (item.reusedFromRunCaseId()!=null) result.add(new FileParseDiagnosticViews.Timeline("REUSED_FROM",item.runCaseId(),null,"REUSED",item.attempt(),null,null,null,null,read.owner().runCaseId(),null,null));
        for (var call:read.calls()) result.add(new FileParseDiagnosticViews.Timeline("OCR_CALL",call.id(),null,call.state(),call.nativeJobAttempt(),
                "TECHNICAL_CALL",null,call.dispatchedAt(),null,call.technicalFileId(),null,null));
        for (var file:read.technicalFiles()) result.add(new FileParseDiagnosticViews.Timeline("TECHNICAL_FILE",file.id(),file.role().name(),"SUCCEEDED",0,
                file.side().name(),null,file.completedAt(),null,file.sourceArtifactId(),file.inputDigest(),null,file.fileId()));
        if (read.owner().outputFileCode()!=null) {
            var output=json.readTree(debug.output(current,read));
            for (String side:List.of("baseline","candidate")) for (var trace:output.path(side).path("transformations"))
                result.add(new FileParseDiagnosticViews.Timeline("TRANSFORM",null,trace.path("ruleId").asText()+"@"+trace.path("ruleVersion").asText(),trace.path("operation").asText(),read.owner().attempt(),
                        side.toUpperCase(java.util.Locale.ROOT),null,null,null,null,null,null));
            for (String side:List.of("baseline","candidate")) for (var decision:output.path(side).path("decisions"))
                result.add(new FileParseDiagnosticViews.Timeline("STRATEGY",null,decision.path("location").asText(),decision.path("state").asText(),read.owner().attempt(),
                        side.toUpperCase(java.util.Locale.ROOT),decision.path("errorCode").asText(null),null,null,null,null,decision.path("strategyCode").isString()?decision.path("strategyCode").asText():null));
        }
        return List.copyOf(result);
    }
    private static JsonNode decision(JsonNode output,String rootCode,String callLocation) {
        JsonNode matched=null;
        for (var decision:output.path("decisions")) {
            if (!decision.path("rootCode").asText().equals(rootCode)) continue;
            // Missing association is unknown. Never infer membership from a representative location or its prefix.
            for (var location:decision.path("callLocations")) {
                if (!location.isString() || !location.asText().equals(callLocation)) continue;
                if (matched!=null) throw FileParseDiagnosticGeometry.invalid();
                matched=decision;
            }
        }
        return matched;
    }
    public FileParseDiagnosticViews.FailureHistory failureHistory(SecurityContext current,Long requestId,String rootCode,long afterId,int limit) {
        if (limit < 1 || limit > 100 || afterId < 0) throw new IllegalArgumentException("invalid diagnostic history page");
        var scope=new FileParseExecutionScope(current.tenantId(),current.appId(),requestId);
        var root=units.findByUnitCode(scope,rootCode).orElseThrow();
        if(root.plan().parentUnitCode()!=null) throw FileParseDiagnosticGeometry.invalid();
        sources.authorizeHistoricalDiagnosticFactsHttp(current,requestId,root.plan().artifactIds(),List.of(root.plan().profileVersionId()));
        var records=units.failedDiagnostics(scope,rootCode,afterId,limit+1);
        var page=records.subList(0,Math.min(limit,records.size()));
        sources.authorizeHistoricalDiagnosticFactsHttp(current,requestId,page.stream().flatMap(value -> java.util.stream.Stream.of(value.sourceArtifactId(),value.rawArtifactId(),value.evidenceArtifactId())).distinct().toList(),List.of(root.plan().profileVersionId()));
        return new FileParseDiagnosticViews.FailureHistory(page,page.isEmpty()?null:page.getLast().id(),records.size()>limit);
    }

    public List<FileParseDiagnosticViews.Timeline> productionTimeline(SecurityContext current,Long requestId,String rootCode) {
        var scope=new FileParseExecutionScope(current.tenantId(),current.appId(),requestId);
        var allUnits=units.findByRequest(scope).stream().filter(root -> rootCode==null || rootCode.equals(root.plan().unitCode()))
                .flatMap(root -> java.util.stream.Stream.concat(java.util.stream.Stream.of(root),units.findAttempts(scope,root.plan().unitCode()).stream())).toList();
        if(rootCode!=null) {
            var root=allUnits.stream().filter(value -> value.plan().unitCode().equals(rootCode)).findFirst().orElseThrow();
            if(root.plan().parentUnitCode()!=null) throw FileParseDiagnosticGeometry.invalid();
        }
        var selectedUnits=allUnits.stream().filter(value -> rootCode==null || value.plan().unitCode().equals(rootCode) || rootCode.equals(value.plan().parentUnitCode())).toList();
        Set<Long> sourceIds=new LinkedHashSet<>();
        if(rootCode==null) artifacts.findByRequestId(scope.tenantId(),scope.sourceAppId(),requestId).stream()
                .filter(value -> value.artifactRole()==FileParseArtifactRole.INPUT).forEach(value -> sourceIds.add(value.artifactId()));
        for(var unit:selectedUnits) for(Long id:unit.plan().artifactIds()) ancestors(scope,id,sourceIds,0);
        sources.authorizeHistoricalDiagnosticFactsHttp(current,requestId,sourceIds,selectedUnits.stream().map(value -> value.plan().profileVersionId()).distinct().toList());
        var result=new ArrayList<FileParseDiagnosticViews.Timeline>();
        for (var unit:preprocess.findByRequest(scope)) if (rootCode==null || sourceIds.contains(unit.plan().sourceArtifactId()) || unit.result()!=null && sourceIds.contains(unit.result().artifact().artifactId())) {
            result.add(new FileParseDiagnosticViews.Timeline("PREPROCESS",unit.id(),unit.plan().unitCode(),unit.state().name(),unit.attempt(),
                    unit.failureKind()==null?null:unit.failureKind().name(),unit.safeErrorCode(),null,unit.nextRunAt(),
                    unit.plan().sourceArtifactId(),unit.plan().inputDigest(),unit.plan().recipe().code()));
        }
        for (var unit:selectedUnits) {
            var root=unit.plan().parentUnitCode()==null?unit:allUnits.stream().filter(value -> value.plan().unitCode().equals(unit.plan().parentUnitCode())).findFirst().orElseThrow();
            var decision=unit.result()==null?null:unit.result().path(io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.DECISION_KEY);
            String classification=unit.contentFailure()!=null?"CONTENT_FAILURE":unit.state()==io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.FAILED?"HARD_ERROR":null;
            if(decision!=null && decision.path("accepted").isBoolean()) {
                String selected=root.result()==null?null:root.result().path(io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier.PROOF_KEY).path("selectedUnitCode").asText(null);
                boolean isSelected=selected!=null?unit.plan().unitCode().equals(selected):root.state()==io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.SUCCEEDED
                        && !unit.createdArtifactIds().isEmpty() && root.createdArtifactIds().containsAll(unit.createdArtifactIds());
                classification=decision.path("accepted").booleanValue()?isSelected?"SELECTED":"QUALITY_ACCEPTED":"LOW_QUALITY";
            }
            String strategy=unit.plan().parameters().get("strategyCode") instanceof String code?code:null;
            result.add(new FileParseDiagnosticViews.Timeline(unit.plan().kind().name(),unit.unitId(),unit.plan().unitCode(),unit.state().name(),unit.attempt(),
                    classification,unit.errorCode(),null,unit.nextRunAt(),unit.plan().repairSource()==null?null:root.unitId(),unit.plan().inputDigest(),strategy));
        }
        for(var receipt:receipts.findByRequestId(current.tenantId(),current.appId(),requestId))
            result.add(new FileParseDiagnosticViews.Timeline("RECEIPT",receipt.receiptId(),receipt.stageCode().name(),receipt.status().name(),receipt.stageAttempt(),
                    null,receipt.errorCode(),receipt.createdAt(),null,receipt.asyncJobId(),receipt.inputDigest(),null));
        return List.copyOf(result);
    }
    private void ancestors(FileParseExecutionScope scope,Long id,Set<Long> visited,int depth) {
        if(depth>64 || visited.size()>20_000) throw FileParseDiagnosticGeometry.invalid();
        if(!visited.add(id)) return;
        for(var relation:relations.findByChild(scope.tenantId(),scope.sourceAppId(),scope.requestId(),id)) ancestors(scope,relation.parentArtifactId(),visited,depth+1);
    }
    private FileParseDiagnosticViews.Page page(List<FileParseDiagnosticViews.Entry> entries,List<JsonNode> documents,FileParseDiagnosticViews.Filter filter) {
        var selected=entries.stream().filter(value -> filter.rulePath()==null || filter.rulePath().equals(value.rulePath()))
                .filter(value -> filter.pageId()==null || filter.pageId().equals(value.pageId())).filter(value -> filter.layer()==null || filter.layer()==value.layer())
                .filter(value -> filter.ruleDigest()==null || filter.ruleDigest().equals(value.ruleDigest()))
                .filter(value -> filter.originalArtifactId()==null || filter.originalArtifactId().equals(value.geometry().artifactId()))
                .filter(value -> filter.originalPageIndex()==null || filter.originalPageIndex().equals(value.geometry().pageIndex()))
                .filter(value -> filter.rootCode()==null || filter.rootCode().equals(value.rootCode()))
                .filter(value -> filter.location()==null || filter.location().equals(value.location())).toList();
        var truncated=new LinkedHashSet<String>(); documents.forEach(doc -> doc.path("truncatedRules").forEach(value -> truncated.add(value.asText())));
        int start=Math.min(filter.offset(),selected.size()),end=Math.min(start+filter.limit(),selected.size());
        return new FileParseDiagnosticViews.Page(2,"layout-diagnostics-v2",selected.subList(start,end),filter.offset(),filter.limit(),end<selected.size(),
                documents.stream().anyMatch(doc -> doc.path("truncated").booleanValue()),List.copyOf(truncated),
                documents.stream().filter(doc -> doc.path("context").isObject()).map(doc -> json.treeToValue(doc.path("context"),FileParseDiagnosticViews.Context.class)).distinct().toList());
    }
}
