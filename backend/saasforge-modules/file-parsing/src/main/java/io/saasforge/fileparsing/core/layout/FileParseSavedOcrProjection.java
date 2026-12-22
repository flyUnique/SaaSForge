package io.saasforge.fileparsing.core.layout;

import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.ocr.domain.OcrProviderResult;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Pure projection of saved native OCR. Neither an execution receipt nor an acceptance proof. */
public final class FileParseSavedOcrProjection {
    private final ObjectMapper mapper;
    private final LayoutDiagnostics.Session diagnostics;
    private final LayoutFieldExtractionEngine engine = new LayoutFieldExtractionEngine();
    public FileParseSavedOcrProjection(ObjectMapper mapper) { this(mapper, null); }
    public FileParseSavedOcrProjection(ObjectMapper mapper, LayoutDiagnostics.Session diagnostics) {
        this.mapper = Objects.requireNonNull(mapper); this.diagnostics = diagnostics;
    }

    public static String implementationDigest() {
        return io.saasforge.fileparsing.core.transform.FileParseImplementationDigests.of(FileParseSavedOcrProjection.class,
                LayoutFieldExtractionEngine.class, LayoutRules.class, LayoutScopeSelector.class, LayoutTableExtractor.class,
                OcrLayoutBounds.class, LayoutDiagnostics.class, io.saasforge.fileparsing.core.transform.FileParseBuiltinNormalization.class);
    }
    public record Result(JsonNode value, List<Map<String, Object>> evidence, List<LayoutFieldExtractionEngine.Issue> issues, Map<String,Object> diagnostics) {
        public Result { value = value.deepCopy(); evidence = evidence.stream().map(item -> io.saasforge.common.json.JsonValues.immutableMap(item,"field evidence")).toList(); issues = List.copyOf(issues); diagnostics = io.saasforge.common.json.JsonValues.immutableMap(diagnostics,"layout diagnostics"); }
        @Override public JsonNode value() { return value.deepCopy(); }
    }
    public Result layout(OcrProviderResult raw, FileParseArtifact source, Long rawArtifactId, JsonNode rules) {
        if (raw.layout() == null) throw new IllegalArgumentException("FILE_PARSE_LAYOUT_UNAVAILABLE");
        if (raw.nativeEvidence() == null) throw new IllegalArgumentException("FILE_PARSE_LAYOUT_NATIVE_EVIDENCE_UNAVAILABLE");
        return project(raw,source,rawArtifactId,engine.extract(raw.layout(), rules, diagnostics == null ? new LayoutDiagnostics.Session() : diagnostics));
    }
    /** Production passes its already classified extraction result; do not evaluate expensive layout rules twice. */
    public Result project(OcrProviderResult raw, FileParseArtifact source, Long rawArtifactId, LayoutFieldExtractionEngine.Result result) {
        return project(raw,Map.of("sourceArtifactId",source.artifactId().toString(),"rawArtifactId",rawArtifactId.toString()),
                Map.of("sourceArtifactId",source.artifactId().toString(),"ocrArtifactId",rawArtifactId.toString()),result);
    }
    /** Pure debug descriptor; no invented production artifact or receipt identity. */
    public record DebugSource(Long sourceArtifactId, Long inputFileId, Long rawFileId, Integer pageIndex,
            Integer width, Integer height, io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry geometry,Long coordinateFrameFileId) {
        public DebugSource(Long sourceArtifactId,Long inputFileId,Long rawFileId,Integer pageIndex,Integer width,Integer height,
                io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry geometry) {
            this(sourceArtifactId,inputFileId,rawFileId,pageIndex,width,height,geometry,null);
        }
        public DebugSource { if(sourceArtifactId==null || sourceArtifactId<1 || rawFileId==null || rawFileId<1) throw new IllegalArgumentException("debug source identity required"); }
        Map<String,Object> references(ObjectMapper mapper) {
            var result=new LinkedHashMap<String,Object>(); result.put("sourceArtifactId",sourceArtifactId.toString());
            result.put("debugRawFileId",rawFileId.toString());
            if(inputFileId!=null) result.put("debugInputFileId",inputFileId.toString());
            if(coordinateFrameFileId!=null) result.put("debugCoordinateFrameFileId",coordinateFrameFileId.toString());
            if(pageIndex!=null) result.put("pageIndex",pageIndex);
            if(width!=null) result.put("width",width); if(height!=null) result.put("height",height);
            if(geometry!=null) result.put("outputToSource",mapper.valueToTree(geometry)); return Map.copyOf(result);
        }
    }
    public Result layout(OcrProviderResult raw, DebugSource source, JsonNode rules) {
        if(raw.layout()==null || raw.nativeEvidence()==null) throw new IllegalArgumentException("FILE_PARSE_LAYOUT_NATIVE_EVIDENCE_UNAVAILABLE");
        return project(raw,source.references(mapper),source.references(mapper),engine.extract(raw.layout(),rules, diagnostics == null ? new LayoutDiagnostics.Session() : diagnostics));
    }
    public JsonNode nativePage(OcrProviderResult raw, DebugSource source) {
        var result=(tools.jackson.databind.node.ObjectNode)nativeCandidate(raw);
        result.set("ocrSource",mapper.valueToTree(source.references(mapper))); return result;
    }
    /** Standalone references identify only immutable Tool Debug artifacts. */
    public record ToolDebugSource(Long sessionId,Long runId,JsonNode source,JsonNode raw,Integer pageIndex,Integer width,Integer height) {
        public ToolDebugSource {
            io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(sessionId);
            io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(runId);
            requireReference(source);requireReference(raw);source=source.deepCopy();raw=raw.deepCopy();
            if(pageIndex!=null && (pageIndex<0 || pageIndex>9999) || width!=null && width<1 || height!=null && height<1)
                throw new IllegalArgumentException("TOOL_DEBUG_SOURCE_FRAME_INVALID");
        }
        @Override public JsonNode source(){return source.deepCopy();}
        @Override public JsonNode raw(){return raw.deepCopy();}
        private static void requireReference(JsonNode value) {
            if(value==null || !value.isObject() || value.size()!=2 || !value.path("toolDebugArtifactId").isString() || !value.path("checksumSha256").isString())
                throw new IllegalArgumentException("TOOL_DEBUG_SOURCE_REFERENCE_INVALID");
            io.saasforge.common.id.InternalIdStrings.requirePositive(value.path("toolDebugArtifactId").asString());
            io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.digest(value.path("checksumSha256").asString());
        }
        Map<String,Object> references() {
            var refs=new LinkedHashMap<String,Object>();refs.put("toolDebugSessionId",sessionId.toString());refs.put("toolDebugRunId",runId.toString());
            refs.put("toolDebugSource",source());refs.put("toolDebugRaw",raw());if(pageIndex!=null)refs.put("pageIndex",pageIndex);
            if(width!=null)refs.put("width",width);if(height!=null)refs.put("height",height);return Map.copyOf(refs);
        }
    }
    public JsonNode nativePage(OcrProviderResult raw,ToolDebugSource source) {
        var value=(tools.jackson.databind.node.ObjectNode)nativeCandidate(raw);value.set("ocrSource",mapper.valueToTree(source.references()));return value;
    }
    public Result project(OcrProviderResult raw,ToolDebugSource source,LayoutFieldExtractionEngine.Result result) {
        return project(raw,source.references(),source.references(),result);
    }
    private Result project(OcrProviderResult raw,Map<String,Object> fieldRefs,Map<String,Object> sourceRefs,LayoutFieldExtractionEngine.Result result) {
        JsonNode nativePayload = mapper.readTree(raw.nativeEvidence().payload());
        QualityJsonBounds.requireBounded(nativePayload,64,200_000,20 * 1024 * 1024);
        List<Map<String, Object>> evidence = new ArrayList<>();
        for (var field : result.evidence()) {
            for (var block : java.util.stream.Stream.concat(field.anchors().stream(), field.sources().stream()).toList())
                if (nativePayload.at(block.providerPath()).isMissingNode()) throw new IllegalArgumentException("FILE_PARSE_LAYOUT_SOURCE_PATH_INVALID");
            Map<String,Object> item = mapper.convertValue(field,new TypeReference<>() { });
            item.putAll(fieldRefs);
            evidence.add(Map.copyOf(item));
        }
        Map<String,Object> diagnostics = mapper.convertValue(result.diagnostics(),new TypeReference<>() { });
        for (var entry : result.diagnostics().entries()) {
            if (entry.source() == null) continue;
            var block = entry.source();
            if (entry.pageIndex() == null || entry.pageIndex() < 0 || entry.pageIndex() >= raw.layout().pages().size())
                throw new IllegalArgumentException("FILE_PARSE_LAYOUT_DIAGNOSTIC_FRAME_INVALID");
            var page = raw.layout().pages().get(entry.pageIndex());
            var nativeBlock = page.blocks().stream().filter(item -> item.id().equals(block.blockId())
                    && item.providerPath().equals(block.providerPath()) && Objects.equals(item.region(),block.region())).findFirst().orElseThrow(
                            () -> new IllegalArgumentException("FILE_PARSE_LAYOUT_DIAGNOSTIC_SOURCE_INVALID"));
            if (!page.id().equals(entry.pageId()) || !page.id().equals(block.pageId())
                    || !Objects.equals(OcrLayoutBounds.from(page,nativeBlock.region()).orElse(null),entry.bounds())
                    || nativePayload.at(block.providerPath()).isMissingNode())
                throw new IllegalArgumentException("FILE_PARSE_LAYOUT_DIAGNOSTIC_SOURCE_INVALID");
        }
        diagnostics.putAll(fieldRefs);
        diagnostics.put("schema", "layout-diagnostics-v2");
        var value = mapper.createObjectNode();
        value.set("fields",mapper.valueToTree(result.fields())); value.set("fieldEvidence",mapper.valueToTree(evidence));
        value.set("layout",mapper.valueToTree(raw.layout())); value.set("warnings",mapper.valueToTree(raw.warnings()));
        value.set("layoutIssues",mapper.valueToTree(result.issues()));
        value.set("ocrSource",mapper.valueToTree(sourceRefs));
        return new Result(value,evidence,result.issues(),diagnostics);
    }
    public JsonNode nativeCandidate(OcrProviderResult raw) {
        var value = mapper.createObjectNode();
        if (raw.providerRequestId() != null && !raw.providerRequestId().isBlank()) value.put("providerRequestId",raw.providerRequestId());
        if (raw.documentType() != null && !raw.documentType().isBlank()) value.put("documentType",raw.documentType());
        var fields = value.putObject("fields"); raw.fields().forEach(field -> fields.set(field.key(),mapper.valueToTree(field.value())));
        value.set("textBlocks",mapper.valueToTree(raw.textBlocks().stream().map(block -> block.text()).toList()));
        value.set("tables",mapper.valueToTree(raw.tables().stream().map(table -> table.rows()).toList()));
        value.set("warnings",mapper.valueToTree(raw.warnings()));
        if (raw.layout() != null) value.set("layout",mapper.valueToTree(raw.layout()));
        return value;
    }
    public JsonNode nativePage(OcrProviderResult raw, FileParseArtifact source, Long rawArtifactId) {
        var value = (tools.jackson.databind.node.ObjectNode) nativeCandidate(raw);
        Map<String,Object> refs = new LinkedHashMap<>();
        refs.put("sourceArtifactId",source.artifactId().toString()); refs.put("ocrArtifactId",rawArtifactId.toString());
        if (source.pageIndex() != null) refs.put("pageIndex",source.pageIndex());
        if (source.pageLabel() != null) refs.put("pageLabel",source.pageLabel());
        if (source.width() != null) refs.put("width",source.width());
        if (source.height() != null) refs.put("height",source.height());
        value.set("ocrSource",mapper.valueToTree(refs)); return value;
    }
    public JsonNode group(List<JsonNode> pages, boolean layout) {
        if (pages.isEmpty()) throw new IllegalArgumentException("saved OCR requires pages");
        if (pages.size() == 1) return pages.getFirst().deepCopy();
        var value = mapper.createObjectNode(); value.set("pages",mapper.valueToTree(pages));
        if (!layout) for (String key : List.of("textBlocks","tables","warnings")) {
            var all = value.putArray(key); pages.forEach(page -> page.path(key).forEach(item -> all.add(item.deepCopy())));
        }
        return value;
    }
}
