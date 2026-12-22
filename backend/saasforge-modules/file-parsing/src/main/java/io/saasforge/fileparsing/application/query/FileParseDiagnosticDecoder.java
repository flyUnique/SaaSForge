package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.layout.LayoutDiagnostics;
import io.saasforge.fileparsing.core.layout.OcrLayoutBounds;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import io.saasforge.ocr.domain.OcrProviderResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Version 2 only. Does not reinterpret the older candidate/translation-only v1 evidence as trusted proof. */
final class FileParseDiagnosticDecoder {
    private final ObjectMapper json;
    FileParseDiagnosticDecoder(ObjectMapper json) { this.json = json; }
    List<FileParseDiagnosticViews.Entry> decode(JsonNode document, Long evidenceId, FileParseVerifiedDebugSource source,
            OcrProviderResult raw, JsonNode rules, FileParseDebugTechnicalFile technical, List<FileParseDebugTechnicalFile> files) {
        QualityJsonBounds.requireBounded(document,64,200_000,20*1024*1024);
        if (!document.path("version").isIntegralNumber() || document.path("version").intValue()!=2
                || !"layout-diagnostics-v2".equals(document.path("schema").asText()) || !document.path("entries").isArray()
                || document.path("entries").size()>1000 || !document.path("truncated").isBoolean() || !document.path("truncatedRules").isArray()
                || document.path("truncatedRules").size()>128 || raw.layout()==null || raw.nativeEvidence()==null) throw invalid();
        Long inputId=id(document,"sourceArtifactId");
        var input = FileParseDiagnosticGeometry.artifact(source,inputId);
        Long rawId = technical==null?id(document,"rawArtifactId"):null;
        Long rawFileId = technical==null?null:id(document,"debugRawFileId");
        if (technical!=null && (!technical.fileId().equals(rawFileId) || !technical.sourceArtifactId().equals(inputId))) throw invalid();
        var nativePayload=json.readTree(raw.nativeEvidence().payload());
        QualityJsonBounds.requireBounded(nativePayload,64,200_000,20*1024*1024);
        var result=new ArrayList<FileParseDiagnosticViews.Entry>();
        for (var node:document.path("entries")) {
            var entry=json.treeToValue(node,LayoutDiagnostics.Entry.class);
            if (entry.rulePath()==null || !entry.rulePath().matches("/(fields|tables)/[0-9]{1,3}") || entry.layer()==null || entry.reason()==null
                    || rules.at(entry.rulePath()).isMissingNode() || !CanonicalJson.sha256Hex(rules.at(entry.rulePath())).equals(entry.ruleDigest())
                    || !rules.at(entry.rulePath()).path("target").asText().equals(entry.target())) throw invalid();
            var page=entry.pageIndex()==null?null: entry.pageIndex()>=0 && entry.pageIndex()<raw.layout().pages().size()?raw.layout().pages().get(entry.pageIndex()):null;
            if (entry.pageIndex()!=null && (page==null || !page.id().equals(entry.pageId()))) throw invalid();
            var block=entry.source();
            if (block!=null) {
                if (page==null || !page.id().equals(block.pageId()) || block.providerPath()==null || !block.providerPath().startsWith("/")
                        || nativePayload.at(block.providerPath()).isMissingNode()) throw invalid();
                var original=page.blocks().stream().filter(value -> value.id().equals(block.blockId()) && value.providerPath().equals(block.providerPath())
                        && Objects.equals(value.region(),block.region()) && Objects.equals(value.confidence(),block.confidence())).findFirst().orElseThrow(FileParseDiagnosticDecoder::invalid);
                if (!Objects.equals(OcrLayoutBounds.from(page,original.region()).orElse(null),entry.bounds())) throw invalid();
            } else if (entry.bounds()!=null && entry.layer()!=LayoutDiagnostics.Layer.SCOPE) throw invalid();
            var geometry=FileParseDiagnosticGeometry.project(source,input,page==null?null:page.width(),page==null?null:page.height(),entry.bounds(),technical,files);
            if(entry.reason()==LayoutDiagnostics.Reason.INVALID_SCOPE) geometry=new FileParseDiagnosticViews.Geometry(geometry.space(),geometry.artifactId(),geometry.pageIndex(),
                    geometry.width(),geometry.height(),List.of(),geometry.chain(),"SCOPE_OUT_OF_BOUNDS");
            result.add(new FileParseDiagnosticViews.Entry(evidenceId,inputId,rawId,rawFileId,entry.rulePath(),entry.ruleDigest(),entry.target(),entry.layer(),entry.reason(),
                    entry.pageId(),entry.pageIndex(),block==null?null:block.blockId(),block==null?null:block.providerPath(),entry.bounds(),geometry,document.path("context").path("rootCode").asText(null),document.path("context").path("location").asText(null),
                    document.path("context").path("state").asText(null),document.path("context").path("errorCode").asText(null)));
        }
        return List.copyOf(result);
    }
    static Long id(JsonNode node,String key) {
        var value=node.path(key);
        if (!value.isString()) throw invalid();
        return io.saasforge.common.json.LongValueContract.positiveString(value.asText(), key);
    }
    private static IllegalArgumentException invalid() { return FileParseDiagnosticGeometry.invalid(); }
}
