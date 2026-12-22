package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Real frozen ROOT inputs and accepted native representations; no File/provider/dispatch capability exists here. */
public final class FileParseProductionExtractionInputs implements FileParseProductionUnitFlowAdmission.Inputs {
    private record Page(Long anchor,int page) { }
    private final FileParseStageReceiptRepository receipts;
    private final FileParseFlowStageSchemas schemas;
    private final ObjectMapper json;
    public FileParseProductionExtractionInputs(FileParseStageReceiptRepository receipts,FileParseFlowStageSchemas schemas,ObjectMapper json) {
        this.receipts=Objects.requireNonNull(receipts);this.schemas=Objects.requireNonNull(schemas);this.json=Objects.requireNonNull(json);
    }
    @Override public JsonNode prepare(FileParseProductionUnitFlowAdmission.Selection selection) {
        var context=selection.context();var owner=selection.owner();var unit=selection.unit();var root=selection.originalRoot();
        var scope=unit.scope();var workspace=context.requireWorkspace();var request=workspace.request();
        require(scope.equals(root.scope()) && scope.tenantId().equals(context.tenantId()) && scope.sourceAppId().equals(context.sourceAppId())
                && scope.requestId().equals(context.requestId()) && scope.tenantId().equals(request.tenantId()) && scope.sourceAppId().equals(request.sourceAppId())
                && scope.requestId().equals(request.requestId()) && owner.unitId().equals(unit.unitId()) && owner.originalRootUnitId().equals(root.unitId())
                && owner.scope().tenantId().equals(scope.tenantId()) && owner.scope().sourceAppId().equals(scope.sourceAppId()) && owner.requestId().equals(scope.requestId())
                && scope.sourceAppId().equals(selection.target().appId()) && unit.plan().profileVersionId().equals(selection.target().profileVersionId())
                && root.plan().groupId().equals(unit.plan().groupId()) && root.plan().profileVersionId().equals(unit.plan().profileVersionId()));
        var groups=workspace.groups().stream().filter(group->group.groupId().equals(unit.plan().groupId())).toList();
        require(groups.size()==1 && groups.getFirst().tenantId().equals(scope.tenantId()) && groups.getFirst().sourceAppId().equals(scope.sourceAppId())
                && groups.getFirst().requestId().equals(scope.requestId()) && groups.getFirst().state()==FileParseGroupState.CONFIRMED);
        var exports = new FileParseAcceptedStageArtifacts(receipts, json).preprocess(scope, unit.generation());
        var receipt = exports.receipt(); var accepted = exports.artifactIds();
        require(accepted.containsAll(root.plan().artifactIds()));
        var available=index(scope,workspace.artifacts());var evidence=index(scope,workspace.sourceEvidenceArtifacts());
        available.forEach((id,value)->{var previous=evidence.putIfAbsent(id,value);require(previous==null || previous.equals(value));});
        var texts=new HashMap<Page,List<FileParseArtifact>>();
        for(var artifact:evidence.values())if(artifact.artifactRole()==FileParseArtifactRole.NATIVE_TEXT && accepted.contains(artifact.artifactId())
                && Objects.equals(receipt.receiptId(),artifact.stageReceiptId())) {
            var anchor=anchor(artifact,evidence);Integer page=physicalPage(artifact,false);
            if(page!=null)texts.computeIfAbsent(new Page(anchor.artifactId(),page),ignored->new java.util.ArrayList<>()).add(artifact);
        }
        var target=json.valueToTree(Map.of("groupId",unit.plan().groupId().toString(),"profileVersionId",unit.plan().profileVersionId().toString(),"rootCode",root.plan().unitCode()));
        var result=json.createObjectNode();result.set("target",target);var pages=result.putArray("pages");
        require(!unit.plan().artifactIds().isEmpty() && unit.plan().artifactIds().size()<=10000);
        for(Long id:unit.plan().artifactIds()) {
            var source=available.get(id);require(source!=null && Set.of(FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRole.NATIVE_TEXT,FileParseArtifactRole.ARCHIVE_MEMBER).contains(source.artifactRole()));
            int page=Objects.requireNonNull(physicalPage(source,true));var anchor=anchor(source,evidence);
            var item=pages.addObject().put("itemKey","artifact:"+source.artifactId()+":page:"+page).put("order",pages.size()-1).put("pageIndex",page);
            item.set("source",reference(source));item.set("target",target);
            FileParseArtifact text;
            if(source.artifactRole()==FileParseArtifactRole.NATIVE_TEXT)text=source;
            else {var compatible=texts.getOrDefault(new Page(anchor.artifactId(),page),List.of());require(compatible.size()<=1);text=compatible.isEmpty()?null:compatible.getFirst();}
            if(text==null)item.put("nativeTextLength",0);
            else {
                item.set("nativeText",reference(text));var length=text.safeSummary().get("textLength");
                if(length!=null) {require(length instanceof Number);int measured=new java.math.BigDecimal(length.toString()).intValueExact();require(measured>=0 && measured<=67108864);item.put("nativeTextLength",measured);}
            }
        }
        schemas.require(FileParseStageCode.EXTRACT).input().validateValue(result);selection.plan().inputSchema().validateValue(result);return result;
    }
    private Map<Long,FileParseArtifact> index(FileParseExecutionScope scope,List<FileParseArtifact> artifacts) {
        var values=new LinkedHashMap<Long,FileParseArtifact>();
        for(var artifact:artifacts) {require(artifact.tenantId().equals(scope.tenantId()) && artifact.sourceAppId().equals(scope.sourceAppId()) && artifact.requestId().equals(scope.requestId()));require(values.putIfAbsent(artifact.artifactId(),artifact)==null);}
        return values;
    }
    private FileParseArtifact anchor(FileParseArtifact artifact,Map<Long,FileParseArtifact> evidence) {
        var binding=json.valueToTree(artifact.safeSummary().get("preprocessBinding"));if(binding.isNull())return artifact;
        require(binding.isObject() && binding.path("sourceArtifactId").isString());
        var parent=evidence.get(InternalIdStrings.requirePositive(binding.path("sourceArtifactId").asString()));
        require(parent!=null && parent.checksumSha256().equals(binding.path("inputDigest").asString()));return parent;
    }
    private Integer physicalPage(FileParseArtifact artifact,boolean required) {
        if(artifact.pageIndex()!=null) {require(artifact.pageIndex()>=0 && artifact.pageIndex()<10000);return artifact.pageIndex();}
        if(artifact.contentType().startsWith("image/"))return 0;
        var count=artifact.safeSummary().get("sourceDocumentPageCount");
        if(artifact.artifactRole()==FileParseArtifactRole.NATIVE_TEXT && count instanceof Number
                && new java.math.BigDecimal(count.toString()).compareTo(java.math.BigDecimal.ONE)==0)return 0;
        if(required)throw new IllegalArgumentException("FLOW_EXTRACTION_PHYSICAL_PAGE_REQUIRED");return null;
    }
    private JsonNode reference(FileParseArtifact artifact) {return json.valueToTree(Map.of("artifactId",artifact.artifactId().toString(),"checksumSha256",artifact.checksumSha256()));}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_EXTRACTION_INPUT_SOURCE_INVALID");}
}
