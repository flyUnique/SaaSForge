package io.saasforge.fileparsing.adapter.toolflow.debug;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.capability.FileParseNativeContent;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAtomicPageProjection;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.ocr.domain.OcrProviderResult;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Pure projection of actual saved Debug files, using the shared native parsing algorithms. */
public final class DebugPageProjection {
    private final ObjectMapper json;
    public DebugPageProjection(ObjectMapper json) { this.json=Objects.requireNonNull(json); }
    public static String implementationDigest() {
        return Sha256Digests.framed(FileParseImplementationDigests.of(DebugPageProjection.class,FileParseNativeContent.class),
                FileParseSavedOcrProjection.implementationDigest(),FileParseAtomicPageProjection.implementationDigest());
    }
    public FileParseAtomicPageProjection.Result nativeText(FileParseArtifact original,FileParseDebugTechnicalFile text,byte[] bytes) {
        if(text==null)return new FileParseAtomicPageProjection(json).nativeText(original,bytes);
        source(original,text);
        require(text.role().nativeContent(),"DEBUG_FLOW_PROJECTION_ROLE_DRIFT");
        body(text,bytes);
        var candidate=FileParseNativeContent.candidate(text.role().contentType(),bytes);
        candidate.putArray("sourceReferences").add(json.valueToTree(reference(text)));
        return result(original,text,null,candidate,List.of(),Map.of(),json.createObjectNode());
    }
    public FileParseAtomicPageProjection.Result ocr(FileParseArtifact original,FileParseDebugTechnicalFile input,
            FileParseDebugTechnicalFile rawFile,OcrProviderResult raw) {
        raw(original,input,rawFile,Role.OCR_RAW,raw);
        var candidate=new FileParseSavedOcrProjection(json).nativePage(raw,ocrSource(original,input,rawFile));
        return result(original,input,rawFile,candidate,List.of(),Map.of(),json.createObjectNode());
    }
    public FileParseAtomicPageProjection.Result layout(FileParseArtifact original,FileParseDebugTechnicalFile input,
            FileParseDebugTechnicalFile rawFile,OcrProviderResult raw,JsonNode rules) {
        raw(original,input,rawFile,Role.OCR_RAW,raw);
        io.saasforge.fileparsing.core.layout.FileParseLayoutContentPolicy.requireVerifiedSource(raw,json);
        var saved=new FileParseSavedOcrProjection(json).layout(raw,ocrSource(original,input,rawFile),rules);
        var failure=FileParseAtomicPageProjection.contentFailure(raw,saved.issues(),json);
        return result(original,input,rawFile,saved.value(),saved.evidence(),saved.diagnostics(),rules,failure);
    }
    public FileParseAtomicPageProjection.Result ai(FileParseArtifact original,FileParseDebugTechnicalFile input,
            FileParseDebugTechnicalFile rawFile,AiModelResponse raw,JsonNode schema) {
        raw(original,input,rawFile,Role.AI_RAW,raw);
        var candidate=raw.output();
        require(candidate.isObject() && SchemaRegistry.withDialect(Draft202012.getInstance()).getSchema(schema).validate(candidate).isEmpty(),
                "FLOW_AI_OUTPUT_SCHEMA_INVALID");
        return result(original,input,rawFile,candidate,List.of(),Map.of(),schema);
    }
    private static FileParseSavedOcrProjection.DebugSource ocrSource(FileParseArtifact original,FileParseDebugTechnicalFile input,
            FileParseDebugTechnicalFile raw) {
        var geometry=input==null?null:input.geometry();
        return new FileParseSavedOcrProjection.DebugSource(original.artifactId(),input==null?null:input.fileId(),raw.fileId(),raw.pageIndex(),
                input==null?original.width():input.media().width(),input==null?original.height():input.media().height(),geometry,
                input==null?null:input.media().coordinateFileId(input.fileId()));
    }
    private void raw(FileParseArtifact original,FileParseDebugTechnicalFile input,FileParseDebugTechnicalFile rawFile,Role role,Object raw) {
        source(original,rawFile); require(rawFile.role()==role,"DEBUG_FLOW_PROJECTION_ROLE_DRIFT");
        if(input!=null) {
            source(original,input);
            require(input.scope().equals(rawFile.scope()) && input.runId().equals(rawFile.runId()) && input.runCaseId().equals(rawFile.runCaseId())
                    && input.side()==rawFile.side() && input.planDigest().equals(rawFile.planDigest()) && input.rootCode().equals(rawFile.rootCode())
                    && Objects.equals(rawFile.parentTechnicalFileId(),input.id()) && input.digest().equals(rawFile.inputDigest())
                    && Objects.equals(input.pageIndex(),rawFile.pageIndex()),"DEBUG_FLOW_PROJECTION_OWNER_DRIFT");
        } else require(rawFile.parentTechnicalFileId()==null && rawFile.inputDigest().equals(original.checksumSha256()),"DEBUG_FLOW_PROJECTION_OWNER_DRIFT");
        body(rawFile,JsonContractSupport.canonicalJson(json.valueToTree(raw)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    private static void source(FileParseArtifact original,FileParseDebugTechnicalFile file) {
        require(file.scope().tenantId().equals(original.tenantId()) && file.scope().sourceAppId().equals(original.sourceAppId())
                && file.sourceRequestId().equals(original.requestId()) && file.sourceArtifactId().equals(original.artifactId())
                && file.sourceDigest().equals(original.checksumSha256()),"DEBUG_FLOW_PROJECTION_OWNER_DRIFT");
    }
    private static void body(FileParseDebugTechnicalFile file,byte[] bytes) {
        require(bytes!=null && file.sizeBytes()==bytes.length && file.digest().equals(Sha256Digests.bytes(bytes)),"DEBUG_FLOW_PROJECTION_BODY_DRIFT");
    }
    private FileParseAtomicPageProjection.Result result(FileParseArtifact original,FileParseDebugTechnicalFile input,
            FileParseDebugTechnicalFile raw,JsonNode candidate,List<Map<String,Object>> evidence,Map<String,Object> diagnostics,JsonNode parameters) {
        return result(original,input,raw,candidate,evidence,diagnostics,parameters,null);
    }
    private FileParseAtomicPageProjection.Result result(FileParseArtifact original,FileParseDebugTechnicalFile input,
            FileParseDebugTechnicalFile raw,JsonNode candidate,List<Map<String,Object>> evidence,Map<String,Object> diagnostics,JsonNode parameters,
            FileParseAtomicPageProjection.ContentFailure failure) {
        var material=json.createObjectNode().put("implementation",implementationDigest());
        material.set("source",json.valueToTree(Map.of("artifactId",original.artifactId().toString(),"checksumSha256",original.checksumSha256())));
        if(input!=null)material.set("input",json.valueToTree(reference(input)));
        if(raw!=null)material.set("raw",json.valueToTree(reference(raw)));
        material.set("parameters",parameters); material.set("candidate",candidate); material.set("fieldEvidence",json.valueToTree(evidence));
        material.set("diagnostics",json.valueToTree(diagnostics));
        if(failure!=null) {
            var problem=material.putObject("failure").put("code",failure.code());
            var reasons=problem.putArray("contentReasons");failure.contentReasons().stream().map(Enum::name).sorted().forEach(reasons::add);
        }
        return new FileParseAtomicPageProjection.Result(candidate,evidence,diagnostics,failure,CanonicalJson.sha256Hex(material));
    }
    private static Map<String,Object> reference(FileParseDebugTechnicalFile file) {
        return Map.of("debugTechnicalFileId",file.id().toString(),"checksumSha256",file.digest());
    }
    private static void require(boolean valid,String code) { if(!valid)throw new IllegalArgumentException(code); }
}
