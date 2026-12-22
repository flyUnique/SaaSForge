package io.saasforge.app.ai.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.saasforge.ai.application.AiGatewayModelSyncService;
import io.saasforge.ai.application.AiModelCatalogApplicationService;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiModelProfileRevision;
import io.saasforge.ai.core.AiModelProfileSettings;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.RequestParameters;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/ai/models")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AiModelCatalogController {
    private static final String RESOURCE = "ai:model";
    private final ObjectProvider<AiModelCatalogApplicationService> provider;
    private final ObjectProvider<AiGatewayModelSyncService> syncProvider;

    public AiModelCatalogController(ObjectProvider<AiModelCatalogApplicationService> provider,
            ObjectProvider<AiGatewayModelSyncService> syncProvider) {
        this.provider = provider;
        this.syncProvider = syncProvider;
    }

    @GetMapping
    @RequirePermission(permissionCode="ai:model:read",resourceCode=RESOURCE,scope=DataScopeType.ALL)
    public WebResponse<PageResult<ModelResponse>> list(@RequestParam(required=false) Integer pageNo,
            @RequestParam(required=false) Integer pageSize, @RequestParam(required=false) String search, HttpServletRequest request) {
        RequestParameters.requireAllowed(request,Set.of("pageNo","pageSize","search"));
        var page=PageRequest.of(pageNo,pageSize);
        var result=service().list(SecurityContextHolder.requireContext(),page.pageNo(),page.pageSize(),search);
        return WebResponse.success(PageResult.of(result.items().stream().map(ModelResponse::from).toList(),result.total(),page));
    }
    @GetMapping("/deployment-defaults")
    @RequirePermission(permissionCode="ai:model:read",resourceCode=RESOURCE,scope=DataScopeType.ALL)
    public WebResponse<List<CatalogProfileResponse>> defaults(HttpServletRequest request) {
        RequestParameters.requireAllowed(request,Set.of());
        return WebResponse.success(service().deploymentDefaults(SecurityContextHolder.requireContext()).stream()
                .map(CatalogProfileResponse::from).toList());
    }

    @GetMapping("/gateway")
    @RequirePermission(permissionCode = "ai:model:read", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<CatalogProfileResponse>> gatewayModels(@RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize, HttpServletRequest request) {
        RequestParameters.requireAllowed(request, Set.of("pageNo", "pageSize"));
        var page = PageRequest.of(pageNo, pageSize);
        var result = service().gatewayModels(SecurityContextHolder.requireContext(), page.pageNo(), page.pageSize());
        return WebResponse.success(PageResult.of(result.items().stream().map(CatalogProfileResponse::from).toList(),
                result.total(), page));
    }

    @PostMapping("/gateway/sync")
    @RequirePermission(permissionCode = "ai:model:write", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<AiModelCatalogApplicationService.GatewaySyncResult> syncGatewayModels(HttpServletRequest request,
            @RequestBody(required = false) Map<String, Object> body) {
        RequestParameters.requireAllowed(request, Set.of());
        if (body != null && !body.isEmpty()) throw new IllegalArgumentException("Gateway sync does not accept request fields");
        var sync = FeatureAvailability.require(syncProvider, "AI_FEATURE_UNAVAILABLE", "AI model catalog is not configured");
        return WebResponse.success(sync.sync(SecurityContextHolder.requireContext()));
    }
    @PostMapping
    @RequirePermission(permissionCode="ai:model:write",resourceCode=RESOURCE,scope=DataScopeType.ALL)
    public WebResponse<ModelResponse> create(@RequestBody CreateRequest request) {
        return WebResponse.success(ModelResponse.from(service().create(SecurityContextHolder.requireContext(),request.code(),
                request.settings(),required(request.enabled(),"enabled"))));
    }
    @PutMapping("/{code}")
    @RequirePermission(permissionCode="ai:model:write",resourceCode=RESOURCE,scope=DataScopeType.ALL)
    public WebResponse<ModelResponse> update(@PathVariable String code,@RequestBody UpdateRequest request) {
        return WebResponse.success(ModelResponse.from(service().update(SecurityContextHolder.requireContext(),code,
                request.settings(),required(request.enabled(),"enabled"),version(request.expectedVersionNo()))));
    }
    @PostMapping("/{code}/enable")
    @RequirePermission(permissionCode="ai:model:write",resourceCode=RESOURCE,scope=DataScopeType.ALL)
    public WebResponse<ModelResponse> enable(@PathVariable String code,@RequestBody VersionRequest request) {
        return WebResponse.success(ModelResponse.from(service().setEnabled(SecurityContextHolder.requireContext(),code,true,version(request.expectedVersionNo()))));
    }
    @PostMapping("/{code}/disable")
    @RequirePermission(permissionCode="ai:model:disable",resourceCode=RESOURCE,scope=DataScopeType.ALL)
    public WebResponse<ModelResponse> disable(@PathVariable String code,@RequestBody VersionRequest request) {
        return WebResponse.success(ModelResponse.from(service().setEnabled(SecurityContextHolder.requireContext(),code,false,version(request.expectedVersionNo()))));
    }
    @GetMapping("/{code}/revisions")
    @RequirePermission(permissionCode="ai:model:read",resourceCode=RESOURCE,scope=DataScopeType.ALL)
    public WebResponse<PageResult<RevisionResponse>> revisions(@PathVariable String code,@RequestParam(required=false) Integer pageNo,
            @RequestParam(required=false) Integer pageSize,HttpServletRequest request) {
        RequestParameters.requireAllowed(request,Set.of("pageNo","pageSize"));
        var page=PageRequest.of(pageNo,pageSize);
        var result=service().revisions(SecurityContextHolder.requireContext(),code,page.pageNo(),page.pageSize());
        return WebResponse.success(PageResult.of(result.items().stream().map(RevisionResponse::from).toList(),result.total(),page));
    }
    private AiModelCatalogApplicationService service() {
        return FeatureAvailability.require(provider,"AI_FEATURE_UNAVAILABLE","AI model catalog is not configured");
    }
    private interface StrictRequest {
        @JsonAnySetter default void unknown(String name,Object value) { throw new IllegalArgumentException("Unknown AI model request property: "+name); }
    }
    private record CreateRequest(String code,String modelName,Integer maxInputTokens,Integer maxOutputTokens,
            Set<AiInputModality> inputModalities,Integer imageInputTokenReserve,Integer audioInputTokenReserve,Boolean enabled) implements StrictRequest {
        private AiModelProfileSettings settings() { return configuration(modelName,maxInputTokens,maxOutputTokens,inputModalities,imageInputTokenReserve,audioInputTokenReserve); }
    }
    private record UpdateRequest(String modelName,Integer maxInputTokens,Integer maxOutputTokens,
            Set<AiInputModality> inputModalities,Integer imageInputTokenReserve,Integer audioInputTokenReserve,Boolean enabled,Long expectedVersionNo) implements StrictRequest {
        private AiModelProfileSettings settings() { return configuration(modelName,maxInputTokens,maxOutputTokens,inputModalities,imageInputTokenReserve,audioInputTokenReserve); }
    }
    private record VersionRequest(Long expectedVersionNo) implements StrictRequest { }
    private static AiModelProfileSettings configuration(String modelName,Integer input,Integer output,Set<AiInputModality> modalities,Integer image,Integer audio) {
        return new AiModelProfileSettings(modelName,required(input,"maxInputTokens"),required(output,"maxOutputTokens"),
                required(modalities,"inputModalities"),required(image,"imageInputTokenReserve"),required(audio,"audioInputTokenReserve"));
    }
    private static <T> T required(T value,String field) {
        if(value==null) throw new IllegalArgumentException(field+" is required"); return value;
    }
    private static long version(Long value) {
        if(value==null || value<0) throw new IllegalArgumentException("expectedVersionNo is required and must not be negative"); return value;
    }
    private record ModelResponse(String code,String modelName,int maxInputTokens,int maxOutputTokens,List<AiInputModality> inputModalities,
            int imageInputTokenReserve,int audioInputTokenReserve,boolean enabled,Long versionNo,Instant createdAt,Instant updatedAt) {
        private static ModelResponse from(AiManagedModelProfile p) {
            var s=p.settings(); return new ModelResponse(p.code(),s.modelName(),s.maxInputTokens(),s.maxOutputTokens(),s.inputModalities().stream().sorted().toList(),
                    s.imageInputTokenReserve(),s.audioInputTokenReserve(),p.enabled(),p.versionNo(),p.createdAt(),p.updatedAt());
        }
    }
    private record RevisionResponse(String code,String modelName,int maxInputTokens,int maxOutputTokens,List<AiInputModality> inputModalities,
            int imageInputTokenReserve,int audioInputTokenReserve,boolean enabled,Long versionNo,Instant createdAt,Instant updatedAt,
            AiModelProfileRevision.Action action,Long actorId,Instant occurredAt) {
        private static RevisionResponse from(AiModelProfileRevision r) {
            var p=r.profile(); var s=p.settings(); return new RevisionResponse(p.code(),s.modelName(),s.maxInputTokens(),s.maxOutputTokens(),
                    s.inputModalities().stream().sorted().toList(),s.imageInputTokenReserve(),s.audioInputTokenReserve(),p.enabled(),p.versionNo(),
                    p.createdAt(),p.updatedAt(),r.action(),r.actorId(),r.occurredAt());
        }
    }
    private record CatalogProfileResponse(String code,String providerCode,String modelName,List<AiInputModality> inputModalities,
            int maxInputTokens,int maxOutputTokens,int imageInputTokenReserve,int audioInputTokenReserve) {
        private static CatalogProfileResponse from(AiModelProfile p) {
            return new CatalogProfileResponse(p.code(),p.providerCode(),p.modelName(),p.inputModalities().stream().sorted().toList(),
                    p.maxInputTokens(),p.maxOutputTokens(),p.imageInputTokenReserve(),p.audioInputTokenReserve());
        }
    }
}
