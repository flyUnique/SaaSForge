package io.saasforge.fileparsing.adapter.toolflow.extract;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.fileparsing.adapter.capability.FileParseNativeContent;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.layout.FileParseLayoutContentPolicy;
import io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection;
import io.saasforge.fileparsing.core.layout.LayoutDiagnostics;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.ocr.domain.OcrProviderResult;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Pure projection of one actual saved source, with no provider, File or strategy-loop access. */
public final class FileParseAtomicPageProjection {
    public record ContentFailure(String code,Set<FileParseContentFailureReason> contentReasons) {
        public ContentFailure {contentReasons=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.orderedEnums(contentReasons);if(contentReasons.isEmpty())throw new IllegalArgumentException("actual content problems required");}
    }
    public record Result(JsonNode candidate,List<Map<String,Object>> fieldEvidence,Map<String,Object> diagnostics,ContentFailure failure,String digest) {
        public Result {
            candidate=candidate.deepCopy();fieldEvidence=fieldEvidence.stream().map(value -> io.saasforge.common.json.JsonValues.immutableJsonMap(value,"field evidence")).toList();
            diagnostics=io.saasforge.common.json.JsonValues.immutableJsonMap(diagnostics,"projection diagnostics");
        }
        @Override public JsonNode candidate() {return candidate.deepCopy();}
    }
    private final ObjectMapper json;
    public FileParseAtomicPageProjection(ObjectMapper json) {this.json=Objects.requireNonNull(json);}
    public static String implementationDigest() {
        return io.saasforge.common.crypto.Sha256Digests.framed(FileParseImplementationDigests.of(FileParseAtomicPageProjection.class,FileParseNativeContent.class,
                FileParseLayoutContentPolicy.class,LayoutFieldExtractionEngine.class),FileParseSavedOcrProjection.implementationDigest());
    }
    public Result nativeText(FileParseArtifact source,byte[] content) {
        if(!Set.of(FileParseArtifactRole.NATIVE_TEXT,FileParseArtifactRole.INPUT,FileParseArtifactRole.ARCHIVE_MEMBER).contains(source.artifactRole())
                || content.length!=source.sizeBytes() || !io.saasforge.common.crypto.Sha256Digests.bytes(content).equals(source.checksumSha256()))throw invalid("FLOW_EXTRACTION_NATIVE_SOURCE_DRIFT");
        var ref=json.createObjectNode().put("artifactId",source.artifactId().toString()).put("checksumSha256",source.checksumSha256());
        var candidate=nativeCandidate(source.contentType(),content,ref);
        return result(candidate,List.of(),Map.of(),null,source,source,json.createObjectNode());
    }
    public Result ocr(OcrProviderResult raw,FileParseArtifact source,FileParseArtifact rawArtifact) {
        sameSource(source,rawArtifact,FileParseArtifactRole.OCR_RAW);
        return result(new FileParseSavedOcrProjection(json).nativePage(raw,source,rawArtifact.artifactId()),List.of(),Map.of(),null,source,rawArtifact,json.createObjectNode());
    }
    public Result layout(OcrProviderResult raw,FileParseArtifact source,FileParseArtifact rawArtifact,JsonNode rules) {
        sameSource(source,rawArtifact,FileParseArtifactRole.OCR_RAW);
        FileParseLayoutContentPolicy.requireVerifiedSource(raw,json);
        var extracted=new LayoutFieldExtractionEngine().extract(raw.layout(),rules,new LayoutDiagnostics.Session());
        var saved=new FileParseSavedOcrProjection(json).project(raw,source,rawArtifact.artifactId(),extracted);
        ContentFailure failure=contentFailure(raw,extracted.issues(),json);
        return result(saved.value(),saved.evidence(),saved.diagnostics(),failure,source,rawArtifact,rules);
    }
    public Result toolDebugNative(String contentType,byte[] content,FileParseSavedOcrProjection.ToolDebugSource source) {
        if(!io.saasforge.common.crypto.Sha256Digests.bytes(content).equals(source.raw().path("checksumSha256").asString()))throw invalid("TOOL_DEBUG_NATIVE_SOURCE_DRIFT");
        return standaloneResult(nativeCandidate(contentType,content,source.source()),List.of(),Map.of(),null,source,json.createObjectNode());
    }
    public Result toolDebugOcr(OcrProviderResult raw,FileParseSavedOcrProjection.ToolDebugSource source) {
        return standaloneResult(new FileParseSavedOcrProjection(json).nativePage(raw,source),List.of(),Map.of(),null,source,json.createObjectNode());
    }
    public Result toolDebugLayout(OcrProviderResult raw,FileParseSavedOcrProjection.ToolDebugSource source,JsonNode rules) {
        FileParseLayoutContentPolicy.requireVerifiedSource(raw,json);
        var extracted=new LayoutFieldExtractionEngine().extract(raw.layout(),rules,new LayoutDiagnostics.Session());
        var saved=new FileParseSavedOcrProjection(json).project(raw,source,extracted);
        return standaloneResult(saved.value(),saved.evidence(),saved.diagnostics(),contentFailure(raw,extracted.issues(),json),source,rules);
    }
    public Result toolDebugAi(AiModelResponse raw,FileParseSavedOcrProjection.ToolDebugSource source,JsonNode outputSchema) {
        var candidate=raw.output();if(!candidate.isObject() || !SchemaRegistry.withDialect(Draft202012.getInstance()).getSchema(outputSchema).validate(candidate).isEmpty())throw invalid("FLOW_AI_OUTPUT_SCHEMA_INVALID");
        return standaloneResult(candidate,List.of(),Map.of(),null,source,outputSchema);
    }
    private tools.jackson.databind.node.ObjectNode nativeCandidate(String contentType,byte[] content,JsonNode source) {
        var candidate=FileParseNativeContent.candidate(contentType,content);candidate.putArray("sourceReferences").add(source.deepCopy());return candidate;
    }
    private Result standaloneResult(JsonNode candidate,List<Map<String,Object>> evidence,Map<String,Object> diagnostics,ContentFailure failure,
            FileParseSavedOcrProjection.ToolDebugSource source,JsonNode parameters) {
        var material=json.createObjectNode().put("contract","tool-debug-page-projection/v1").put("implementation",implementationDigest());
        material.set("source",json.valueToTree(source));material.set("parameters",parameters);material.set("candidate",candidate);
        material.set("fieldEvidence",json.valueToTree(evidence));material.set("diagnostics",json.valueToTree(diagnostics));
        if(failure!=null)material.set("failure",json.valueToTree(failure));
        return new Result(candidate,evidence,diagnostics,failure,CanonicalJson.sha256Hex(material));
    }
    /** Shared closed fallback classification; hard layout/source errors never become content failures. */
    public static ContentFailure contentFailure(OcrProviderResult raw,List<LayoutFieldExtractionEngine.Issue> issues,ObjectMapper json) {
        if(issues.stream().anyMatch(LayoutFieldExtractionEngine.Issue::blocking)) {
            var problems=FileParseLayoutContentPolicy.classify(raw,issues,json);
            String code="FILE_PARSE_LAYOUT_"+FileParseLayoutContentPolicy.primaryIssue(issues).code();
            if(problems.isEmpty())throw invalid(code);
            return new ContentFailure(code,problems.orElseThrow().stream().map(io.saasforge.fileparsing.core.quality.FileParseContentProblem::reason).collect(Collectors.toSet()));
        }
        return null;
    }
    public Result ai(AiModelResponse raw,FileParseArtifact source,FileParseArtifact rawArtifact,JsonNode outputSchema) {
        sameSource(source,rawArtifact,FileParseArtifactRole.AI_RAW);var candidate=raw.output();
        if(!candidate.isObject() || !SchemaRegistry.withDialect(Draft202012.getInstance()).getSchema(outputSchema).validate(candidate).isEmpty())throw invalid("FLOW_AI_OUTPUT_SCHEMA_INVALID");
        return result(candidate,List.of(),Map.of(),null,source,rawArtifact,outputSchema);
    }
    private Result result(JsonNode candidate,List<Map<String,Object>> evidence,Map<String,Object> diagnostics,ContentFailure failure,
            FileParseArtifact source,FileParseArtifact raw,JsonNode parameters) {
        var material=json.createObjectNode();material.put("implementation",implementationDigest());material.put("sourceId",source.artifactId().toString());material.put("sourceDigest",source.checksumSha256());
        material.put("rawId",raw.artifactId().toString());material.put("rawDigest",raw.checksumSha256());material.set("parameters",parameters);material.set("candidate",candidate);
        material.set("fieldEvidence",json.valueToTree(evidence));material.set("diagnostics",json.valueToTree(diagnostics));
        if(failure!=null) {var failed=material.putObject("failure");failed.put("code",failure.code());var reasons=failed.putArray("contentReasons");failure.contentReasons().stream().map(Enum::name).sorted().forEach(reasons::add);}
        return new Result(candidate,evidence,diagnostics,failure,CanonicalJson.sha256Hex(material));
    }
    private static void sameSource(FileParseArtifact source,FileParseArtifact raw,FileParseArtifactRole role) {
        if(!source.tenantId().equals(raw.tenantId()) || !source.sourceAppId().equals(raw.sourceAppId()) || !source.requestId().equals(raw.requestId())
                || !Objects.equals(source.pageIndex(),raw.pageIndex()) || raw.artifactRole()!=role || !"application/json".equals(raw.contentType()))throw invalid("FLOW_EXTRACTION_RAW_SOURCE_DRIFT");
    }
    private static IllegalArgumentException invalid(String code) {return new IllegalArgumentException(code);}
}
