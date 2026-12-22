package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugAuthorization;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugService;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Artifact;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Run;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.State;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/file-parsing/tool-debug")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public final class ToolDebugController {
    private final ObjectProvider<ToolDebugService> services;
    private final java.time.Clock clock;
    public ToolDebugController(ObjectProvider<ToolDebugService> services,java.time.Clock clock){this.services=services;this.clock=clock;}
    @GetMapping("/capabilities")
    @RequirePermission(permissionCode=ToolDebugAuthorization.CATALOG,resourceCode="file-parsing:profile",scope=DataScopeType.ALL)
    public WebResponse<CapabilityView> capability(@RequestParam String toolCode,@RequestParam String toolVersion){return WebResponse.success(CapabilityView.of(service().capability(current(),toolCode,toolVersion)));}
    @GetMapping("/targets")
    @RequirePermission(permissionCode=ToolDebugAuthorization.CATALOG,resourceCode="file-parsing:profile",scope=DataScopeType.ALL)
    public WebResponse<TargetPage> targets(@RequestParam String kind,@RequestParam(defaultValue="1") int pageNo,@RequestParam(defaultValue="20") int pageSize){
        if(pageNo<1||pageSize<1||pageSize>100)throw new IllegalArgumentException("TOOL_DEBUG_PAGE_INVALID");var all=service().targets(current(),kind);if(all.size()>1000)throw new IllegalStateException("TOOL_DEBUG_TARGET_CATALOG_LIMIT");long start=(long)(pageNo-1)*pageSize;
        return WebResponse.success(new TargetPage(start>=all.size()?List.of():all.subList((int)start,Math.min(all.size(),(int)start+pageSize)),pageNo,pageSize,Integer.toString(all.size())));
    }
    @PostMapping(value="/sessions",consumes=MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission(permissionCode=ToolDebugAuthorization.EXECUTE,resourceCode="file-parsing:tool-debug",scope=DataScopeType.ALL)
    public WebResponse<SessionView> session(jakarta.servlet.http.HttpServletRequest request){var value=contract(request,Set.of("toolCode","toolVersion","implementationDigest"));var session=service().createSession(current(),text(value,"toolCode"),text(value,"toolVersion"),text(value,"implementationDigest"));return WebResponse.success(new SessionView(session.id().toString(),session.toolCode(),session.toolVersion(),session.implementationDigest(),session.expiresAt(),new UploadBinding("file_parse_tool_debug","FILE_PARSE_TOOL_DEBUG_SESSION",session.id().toString(),"INPUT")));}
    @PostMapping(value="/sessions/{sessionId}/files",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequirePermission(permissionCode=ToolDebugAuthorization.EXECUTE,resourceCode="file-parsing:tool-debug",scope=DataScopeType.ALL)
    public WebResponse<UploadView> upload(@PathVariable String sessionId,@RequestPart("file") MultipartFile file){
        if(file.getSize()>20L*1024*1024)throw new IllegalArgumentException("TOOL_DEBUG_INPUT_TOO_LARGE");
        try(var stream=file.getInputStream()){
            byte[] bytes=stream.readNBytes(20*1024*1024+1);if(bytes.length!=file.getSize())throw new IllegalArgumentException("TOOL_DEBUG_INPUT_SIZE_INVALID");
            var uploaded=service().upload(current(),id(sessionId),file.getOriginalFilename(),file.getContentType(),bytes);var a=uploaded.file();
            return WebResponse.success(new UploadView(a.fileCode(),a.originalFilename(),a.contentType(),a.extension(),a.sizeBytes().toString(),a.checksumSha256(),a.uploadMode().name(),a.status().name(),a.sensitivityLevel().name(),a.uploadExpiresAt(),a.createdAt(),a.updatedAt()));
        }catch(IOException failure){throw new IllegalStateException("TOOL_DEBUG_UPLOAD_FAILED");}
    }
    @PostMapping(value="/sessions/{sessionId}/runs",consumes=MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission(permissionCode=ToolDebugAuthorization.EXECUTE,resourceCode="file-parsing:tool-debug",scope=DataScopeType.ALL)
    public ResponseEntity<WebResponse<RunView>> submit(@PathVariable String sessionId,jakarta.servlet.http.HttpServletRequest request){var value=contract(request,Set.of("idempotencyKey","fileCode","inputArtifactId","input","parameters","execution"));var code=value.path("fileCode");if(!code.isNull()&&!code.isMissingNode()&&!code.isTextual())throw new IllegalArgumentException("TOOL_DEBUG_FILE_CODE_INVALID");var run=service().submit(current(),id(sessionId),new ToolDebugService.Submit(text(value,"idempotencyKey"),code.isTextual()?code.asString():null,value.get("input"),value.get("parameters"),value.get("execution"),value.path("inputArtifactId").isNull()||value.path("inputArtifactId").isMissingNode()?null:id(text(value,"inputArtifactId"))));return noStore(WebResponse.success(RunView.accepted(run)));}
    @GetMapping("/runs/{runId}")
    @RequirePermission(permissionCode=ToolDebugAuthorization.READ,resourceCode="file-parsing:tool-debug",scope=DataScopeType.ALL)
    public ResponseEntity<WebResponse<RunView>> run(@PathVariable String runId){var run=service().query(current(),id(runId));var artifacts=service().artifacts(current(),run.id(),0,100);return noStore(WebResponse.success(RunView.of(run,artifacts,run.state()==State.SUCCEEDED&&run.referencesReleasedAt()==null,clock.instant())));}
    @GetMapping("/runs/{runId}/output")
    @RequirePermission(permissionCode=ToolDebugAuthorization.READ,resourceCode="file-parsing:tool-debug",scope=DataScopeType.ALL)
    public ResponseEntity<byte[]> output(@PathVariable String runId){return ResponseEntity.ok().headers(privateHeaders()).contentType(MediaType.APPLICATION_JSON).body(service().output(current(),id(runId)));}
    @GetMapping("/runs/{runId}/artifacts")
    @RequirePermission(permissionCode=ToolDebugAuthorization.READ,resourceCode="file-parsing:tool-debug",scope=DataScopeType.ALL)
    public ResponseEntity<WebResponse<List<ArtifactView>>> artifacts(@PathVariable String runId,@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="100") int limit){return noStore(WebResponse.success(service().artifacts(current(),id(runId),offset,limit).stream().map(ArtifactView::of).toList()));}
    @GetMapping("/runs/{runId}/artifacts/{artifactId}/content")
    @RequirePermission(permissionCode=ToolDebugAuthorization.READ,resourceCode="file-parsing:tool-debug",scope=DataScopeType.ALL)
    public ResponseEntity<byte[]> artifact(@PathVariable String runId,@PathVariable String artifactId){Long run=id(runId);Long artifact=id(artifactId);var metadata=service().artifactMetadata(current(),run,artifact);byte[] content=service().artifactContent(current(),run,artifact);var headers=privateHeaders();headers.setContentDisposition(ContentDisposition.inline().filename(metadata.filename(),StandardCharsets.UTF_8).build());return ResponseEntity.ok().headers(headers).contentType(MediaType.parseMediaType(metadata.contentType())).body(content);}
    @org.springframework.web.bind.annotation.ExceptionHandler(SecurityException.class)
    public ResponseEntity<WebResponse<Void>> accessDenied(SecurityException failure){return ResponseEntity.status(403).headers(privateHeaders()).body(WebResponse.failure("TOOL_DEBUG_ACCESS_DENIED","此调试会话或运行不可访问。"));}
    @org.springframework.web.bind.annotation.ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<WebResponse<Void>> stateConflict(IllegalStateException failure){String code=failure.getMessage();if(code==null||!code.matches("TOOL_DEBUG_[A-Z0-9_]{1,117}"))code="TOOL_DEBUG_OPERATION_UNAVAILABLE";return ResponseEntity.status(409).headers(privateHeaders()).body(WebResponse.failure(code,"调试状态已变化，请刷新后重试。"));}
    public record CapabilityView(String toolCode,String toolVersion,String implementationDigest,boolean supported,String unavailableReason,String inputKind,Set<String> contentTypes,String maximumInputBytes,JsonNode inputSchema,JsonNode parameterSchema,boolean requiresOutputSchema,Set<String> targetKinds){static CapabilityView of(ToolDebugOperation.Capability c){return new CapabilityView(c.toolCode(),c.toolVersion(),c.implementationDigest(),c.supported(),c.unavailableReason(),c.inputKind(),c.contentTypes(),Long.toString(c.maximumInputBytes()),c.inputSchema(),c.parameterSchema(),c.requiresOutputSchema(),c.targetKinds());}}
    public record TargetPage(List<ToolDebugOperation.Target> items,int pageNo,int pageSize,String total){ }
    public record UploadBinding(String filePurpose,String bizType,String bizId,String bizRole){ }
    public record SessionView(String sessionId,String toolCode,String toolVersion,String implementationDigest,Instant expiresAt,UploadBinding upload){ }
    public record UploadView(String fileCode,String originalFilename,String contentType,String extension,String sizeBytes,String checksumSha256,String uploadMode,String status,String sensitivityLevel,Instant uploadExpiresAt,Instant createdAt,Instant updatedAt){ }
    public record ArtifactView(String artifactId,String role,String filename,String contentType,String sizeBytes,String checksumSha256){static ArtifactView of(Artifact a){return new ArtifactView(a.id().toString(),a.role(),a.filename(),a.contentType(),Long.toString(a.sizeBytes()),a.digest());}}
    public record RunView(String runId,String sessionId,String asyncJobId,String toolCode,String toolVersion,State state,Instant createdAt,Instant startedAt,Instant finishedAt,Integer elapsedMillis,boolean resultAvailable,String errorCode,String errorMessage,List<ArtifactView> artifacts){
        static RunView accepted(Run r){return new RunView(r.id().toString(),r.sessionId().toString(),r.asyncJobId().toString(),r.toolCode(),r.toolVersion(),r.state(),r.createdAt(),null,null,null,false,null,null,List.of());}
        static RunView of(Run r,List<Artifact> artifacts,boolean available,Instant now){Integer elapsed=r.startedAt()==null?null:(int)Math.min(Integer.MAX_VALUE,Math.max(0,Duration.between(r.startedAt(),r.finishedAt()==null?now:r.finishedAt()).toMillis()));return new RunView(r.id().toString(),r.sessionId().toString(),r.asyncJobId().toString(),r.toolCode(),r.toolVersion(),r.state(),r.createdAt(),r.startedAt(),r.finishedAt(),elapsed,available,r.errorCode(),r.errorCode()==null?null:r.state()==State.UNKNOWN?"调用结果未知，已停止自动重试。":"调试未完成，请检查输入或执行目标。",artifacts.stream().map(ArtifactView::of).toList());}}
    private static JsonNode contract(jakarta.servlet.http.HttpServletRequest request,Set<String> fields){
        try {
            byte[] bytes=request.getInputStream().readNBytes(262145);
            if(bytes.length>262144)throw new IllegalArgumentException("TOOL_DEBUG_COMMAND_BUDGET_EXCEEDED");
            var node=JsonContractSupport.strictMapper().readTree(bytes);
            if(node==null)throw new IllegalArgumentException("TOOL_DEBUG_JSON_INVALID");
            io.saasforge.fileparsing.core.tooldebug.ToolDebugJson.canonicalBytes(node,262144);
            if(!node.isObject()||node.properties().stream().anyMatch(e->!fields.contains(e.getKey())))throw new IllegalArgumentException("TOOL_DEBUG_CONTRACT_FIELDS_INVALID");
            return node;
        }catch(IOException|tools.jackson.core.JacksonException rejected){throw new IllegalArgumentException("TOOL_DEBUG_JSON_INVALID");}
    }

    private static String text(JsonNode node,String name){var value=node.path(name);if(!value.isTextual()||value.asString().isBlank())throw new IllegalArgumentException("TOOL_DEBUG_CONTRACT_TEXT_REQUIRED");return value.asString();}
    private static Long id(String value){try{if(value==null||!value.matches("[1-9][0-9]{0,18}"))throw new NumberFormatException();return Long.valueOf(value);}catch(NumberFormatException invalid){throw new IllegalArgumentException("TOOL_DEBUG_ID_INVALID");}}
    private static io.saasforge.security.SecurityContext current(){return SecurityContextHolder.requireContext();}
    private ToolDebugService service(){var value=services.getIfAvailable();if(value==null)throw new IllegalStateException("TOOL_DEBUG_UNAVAILABLE");return value;}
    private static HttpHeaders privateHeaders(){var headers=new HttpHeaders();headers.setCacheControl("no-store");headers.set("X-Content-Type-Options","nosniff");return headers;}
    private static <T> ResponseEntity<T> noStore(T value){return ResponseEntity.ok().headers(privateHeaders()).body(value);}
}
