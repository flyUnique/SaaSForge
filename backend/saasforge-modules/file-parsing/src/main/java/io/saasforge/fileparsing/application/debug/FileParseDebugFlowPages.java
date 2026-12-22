package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/** Physical page frames from already proven selected exports. This performs no File read or invocation. */
public final class FileParseDebugFlowPages {
    private FileParseDebugFlowPages() { }
    public record NativeFrame(FileParseDebugTechnicalFile file,io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata metadata) {
        public NativeFrame {
            Objects.requireNonNull(file);Objects.requireNonNull(metadata);
            require(file.sourceArtifactId().equals(metadata.sourceArtifactId()) && file.inputDigest().equals(metadata.inputDigest())
                    && Objects.equals(file.parentTechnicalFileId(),metadata.parentTechnicalFileId()) && Objects.equals(file.geometry(),metadata.geometry())
                    && Objects.equals(file.pageIndex(),metadata.pageIndex()) && Objects.equals(file.media(),metadata.media()));
        }
    }
    public static JsonNode build(FileParseFlowOwner.DebugOwner owner,String targetDigest,FileParseDebugTechnicalPlan.Root root,
            List<Source> selected,Function<Long,NativeFrame> nativeFrames) {
        require(owner.rootCode().equals(root.rootCode()) && !selected.isEmpty() && selected.size()<=10000);
        var grouped=new LinkedHashMap<Long,java.util.ArrayList<Source>>();var identities=new java.util.HashSet<Map<String,Object>>();
        for(var source:selected) {
            var anchor=source.original();require(anchor.tenantId().equals(owner.scope().tenantId()) && anchor.sourceAppId().equals(owner.scope().sourceAppId())
                    && root.pageArtifactIds().contains(anchor.artifactId()) && identities.add(source.reference()));
            if(source.derived()!=null) {
                var file=source.derived();require(file.scope().tenantId().equals(owner.scope().tenantId()) && file.scope().sourceAppId().equals(owner.scope().sourceAppId())
                        && file.side().name().equals(owner.side().name()) && file.rootCode().equals(owner.rootCode()) && file.planDigest().equals(owner.sidePlanDigest())
                        && file.sourceRequestId().equals(anchor.requestId()) && file.sourceArtifactId().equals(anchor.artifactId()) && file.sourceDigest().equals(anchor.checksumSha256()));
                if(!file.role().image() && !file.role().nativeContent())continue;
            } else require(Set.of(FileParseArtifactRole.INPUT,FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRole.NATIVE_TEXT,FileParseArtifactRole.ARCHIVE_MEMBER).contains(anchor.artifactRole()));
            grouped.computeIfAbsent(anchor.artifactId(),ignored->new java.util.ArrayList<>()).add(source);
        }
        var json=JsonContractSupport.strictMapper();var result=json.createObjectNode();var target=json.valueToTree(Map.of("debugRunId",owner.runId().toString(),"runCaseId",owner.runCaseId().toString(),
                "side",owner.side().name(),"rootCode",root.rootCode(),"targetDigest",targetDigest));result.set("target",target);var pages=result.putArray("pages");
        for(var group:grouped.values()) {
            var images=group.stream().filter(source->source.contentType().startsWith("image/")).toList();
            if(images.stream().anyMatch(source->source.derived()!=null))images=images.stream().filter(source->source.derived()!=null).toList();
            var texts=group.stream().filter(FileParseDebugFlowPages::nativeContent).toList();
            var primaries=!images.isEmpty()?images:!texts.isEmpty()?texts:List.copyOf(group);
            for(var source:primaries) {
                require(pages.size()<10000);int page=page(source);String prefix=source.derived()==null?"artifact:":"debug-file:";
                Long id=source.derived()==null?source.original().artifactId():source.derived().id();
                var row=pages.addObject().put("itemKey",prefix+id+"/page:"+page).put("order",pages.size()-1).put("pageIndex",page);
                row.set("source",json.valueToTree(source.reference()));row.set("target",target);
                if(source.derived()!=null)row.set("sourceAnchor",json.valueToTree(Map.of("artifactId",source.original().artifactId().toString(),"checksumSha256",source.original().checksumSha256())));
                var compatible=texts.stream().filter(text->page(text)==page && sameTextFrame(source,text,nativeFrames)).toList();require(compatible.size()<=1);
                if(compatible.isEmpty())row.put("nativeTextLength",0);
                else {
                    var text=compatible.getFirst();row.set("nativeText",json.valueToTree(text.reference()));
                    Object measured;
                    if(text.derived()==null)measured=text.original().safeSummary().get("textLength");
                    else {var length=nativeMetadata(frame(text.derived(),nativeFrames)).path("textLength");measured=length.isMissingNode() || length.isNull()?null:length.isNumber()?length.numberValue():length.asString();}
                    if(measured!=null) {require(measured instanceof Number);int length=new java.math.BigDecimal(measured.toString()).intValueExact();require(length>=0 && length<=67108864);row.put("nativeTextLength",length);}
                }
            }
        }
        require(!pages.isEmpty());return result;
    }
    private static boolean nativeContent(Source source) {
        return source.derived()!=null?source.derived().role().nativeContent():source.original().artifactRole()==FileParseArtifactRole.NATIVE_TEXT
                || Set.of("text/plain","text/csv","application/json").contains(source.contentType());
    }
    private static boolean sameTextFrame(Source page,Source text,Function<Long,NativeFrame> nativeFrames) {
        if(page.reference().equals(text.reference()))return true;
        if(page.derived()==null || text.derived()==null || !page.derived().role().image())return false;
        var coordinates=page.derived().media().frame();
        if(coordinates==null || coordinates.kind()!=io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.PDF_PAGE
                || !Objects.equals(coordinates.pageIndex(),page.pageIndex()))return false;
        var nativeText=frame(text.derived(),nativeFrames);
        if(!operation(nativeText).equals("pdfbox.native-text"))return false;
        var current=frame(page.derived(),nativeFrames);var visited=new java.util.HashSet<Long>();
        while(visited.size()<64 && visited.add(current.file().id())) {
            var file=current.file();require(file.scope().equals(text.derived().scope()) && file.side()==text.derived().side()
                    && file.planDigest().equals(text.derived().planDigest()) && file.rootCode().equals(text.derived().rootCode())
                    && file.sourceRequestId().equals(text.derived().sourceRequestId()) && file.sourceArtifactId().equals(text.derived().sourceArtifactId())
                    && file.sourceDigest().equals(text.derived().sourceDigest()) && Objects.equals(file.pageIndex(),text.derived().pageIndex()));
            if(operation(current).equals("pdfbox.render"))return Objects.equals(file.parentTechnicalFileId(),text.derived().parentTechnicalFileId())
                    && file.inputDigest().equals(text.derived().inputDigest());
            if(!operation(current).equals("local.image-normalize") || file.parentTechnicalFileId()==null)return false;
            var parent=nativeFrames.apply(file.parentTechnicalFileId());require(parent!=null);
            require(parent.file().id().equals(file.parentTechnicalFileId()) && parent.file().digest().equals(file.inputDigest()));current=parent;
        }
        throw new IllegalArgumentException("DEBUG_FLOW_PREPROCESS_EXPORT_INVALID");
    }
    private static NativeFrame frame(FileParseDebugTechnicalFile file,Function<Long,NativeFrame> frames) {
        var fact=frames.apply(file.id());require(fact!=null && fact.file().equals(file));return fact;
    }
    private static String operation(NativeFrame frame) {return JsonContractSupport.strictMapper().valueToTree(frame.metadata().attributes().get("operation")).path("code").asString();}
    private static JsonNode nativeMetadata(NativeFrame frame) {return JsonContractSupport.strictMapper().valueToTree(frame.metadata().attributes().get("nativeMetadata"));}
    private static int page(Source source) {return Objects.requireNonNullElse(source.pageIndex(),0);}
    private static void require(boolean valid) {if(!valid)throw new IllegalArgumentException("DEBUG_FLOW_PREPROCESS_EXPORT_INVALID");}
}
