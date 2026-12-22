package io.saasforge.app.httpclient.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpEndpointProfilePageQuery;
import io.saasforge.httpclient.core.model.HttpEndpointProfileStatus;
import io.saasforge.app.credential.http.HttpProfileCredentialService;
import io.saasforge.app.credential.http.HttpCredentialSelection;
import io.saasforge.app.credential.http.SaveHttpProfileCommand;
import io.saasforge.httpclient.core.model.HttpAuthOptions;
import io.saasforge.httpclient.core.service.UpdateHttpEndpointProfileCommand;
import io.saasforge.httpclient.core.service.HttpEndpointProfileService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/http-endpoint-profiles")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class HttpEndpointProfileController {
    private static final String RESOURCE = "http-client:profile";
    private final HttpEndpointProfileService profiles;
    private final HttpProfileCredentialService credentials;

    public HttpEndpointProfileController(HttpEndpointProfileService profiles, HttpProfileCredentialService credentials) { this.profiles = profiles; this.credentials = credentials; }

    @GetMapping
    @RequirePermission(permissionCode="http-client:profile:read", resourceCode=RESOURCE, scope=DataScopeType.ALL)
    public WebResponse<PageResult<ProfileView>> page(
            @RequestParam(required=false) HttpEndpointProfileStatus status,
            @RequestParam(required=false) String keyword,
            @RequestParam(required=false) Integer pageNo,
            @RequestParam(required=false) Integer pageSize) {
        var context = SecurityContextHolder.requireContext();
        var pagination = PageRequest.of(pageNo, pageSize);
        var page = profiles.page(new HttpEndpointProfilePageQuery(context.appId(),context.tenantId(),status,keyword,pagination.pageNo(),pagination.pageSize()));
        return WebResponse.success(PageResult.of(page.items().stream().map(this::view).toList(),page.total(),pagination));
    }

    @GetMapping("/{profileId}")
    @RequirePermission(permissionCode="http-client:profile:read", resourceCode=RESOURCE, scope=DataScopeType.ALL)
    public WebResponse<ProfileView> get(@PathVariable Long profileId) {
        var context = SecurityContextHolder.requireContext();
        return WebResponse.success(view(profiles.get(context.appId(),context.tenantId(),profileId)));
    }

    @PostMapping
    @RequirePermission(permissionCode="http-client:profile:write", resourceCode=RESOURCE, scope=DataScopeType.ALL)
    public WebResponse<ProfileView> create(@RequestBody ProfileRequest request) {
        var context = maintainer();
        requirePrivateNetworkPermission(context,request.allowPrivateNetwork());
        return WebResponse.success(view(credentials.create(context, request.command(null))));
    }

    @PutMapping("/{profileId}")
    @RequirePermission(permissionCode="http-client:profile:write", resourceCode=RESOURCE, scope=DataScopeType.ALL)
    public WebResponse<ProfileView> update(@PathVariable Long profileId,@RequestBody ProfileRequest request) {
        var context = maintainer();
        requirePrivateNetworkPermission(context,request.allowPrivateNetwork());
        return WebResponse.success(view(credentials.update(context, profileId, request.command(LongValueContract.nonNegativeString(request.versionNo(),"versionNo")))));
    }

    @PostMapping("/{profileId}/activate")
    @RequirePermission(permissionCode="http-client:profile:write", resourceCode=RESOURCE, scope=DataScopeType.ALL)
    public WebResponse<ProfileView> activate(@PathVariable Long profileId,@RequestBody VersionRequest request) {
        var context=maintainer();
        long version=request.version();
        return WebResponse.success(view(profiles.activate(context,context.appId(),context.tenantId(),profileId,version,context.actor().actorId())));
    }

    @PostMapping("/{profileId}/disable")
    @RequirePermission(permissionCode="http-client:profile:write", resourceCode=RESOURCE, scope=DataScopeType.ALL)
    public WebResponse<ProfileView> disable(@PathVariable Long profileId,@RequestBody VersionRequest request) {
        var context=maintainer();
        return WebResponse.success(view(profiles.disable(context,context.appId(),context.tenantId(),profileId,request.version(),context.actor().actorId())));
    }

    private static URI baseUri(String text) {
        try { return URI.create(text); }
        catch(RuntimeException invalid) { throw new IllegalArgumentException("HTTP_BASE_URL_INVALID"); }
    }
    private static SecurityContext maintainer() {
        var context=SecurityContextHolder.requireContext();
        if(context.actor().actorType()!=PrincipalType.SYS_USER) throw new ApplicationException(ErrorType.FORBIDDEN,"HTTP_PROFILE_MAINTAINER_REQUIRED","HTTP_PROFILE_MAINTAINER_REQUIRED");
        return context;
    }
    private static void requirePrivateNetworkPermission(SecurityContext context,boolean requested) {
        if(requested&&!context.hasPermission("http-client:profile:private-network"))
            throw new ApplicationException(ErrorType.FORBIDDEN,"HTTP_PROFILE_PRIVATE_NETWORK_FORBIDDEN","HTTP_PROFILE_PRIVATE_NETWORK_FORBIDDEN");
    }

    private record VersionRequest(@Schema(type="string", pattern="0|[1-9][0-9]*", requiredMode=Schema.RequiredMode.REQUIRED) Object versionNo) {
        long version() { return LongValueContract.nonNegativeString(versionNo,"versionNo"); }
        @JsonAnySetter public void rejectUnknown(String name,Object value) { throw new IllegalArgumentException("HTTP_PROFILE_UNKNOWN_FIELD"); }
    }
    private record ProfileRequest(String profileCode,String profileName,String baseUrl,List<String> allowedPathPatterns,
            Set<String> allowedMethods,Set<String> allowedHeaderNames,boolean allowPrivateNetwork,HttpAuthType authType,
            @Schema(type="string") Object credentialId, @Schema(type="string") Object tlsCredentialId,
            @Schema(type="string") Object oauthConnectionId, Set<String> scopes, String audience, AuthOptionsRequest authOptions,
            Integer timeoutSeconds,@Schema(type="string", pattern="0|[1-9][0-9]*") Object versionNo) {
        SaveHttpProfileCommand command(Long expectedVersion) {
            if(timeoutSeconds==null) throw new IllegalArgumentException("HTTP_PROFILE_TIMEOUT_REQUIRED");
            return new SaveHttpProfileCommand(profileCode,profileName,baseUri(baseUrl),allowedPathPatterns,allowedMethods,
                    allowedHeaderNames,allowPrivateNetwork,authType,authOptions==null?HttpAuthOptions.empty():authOptions.value(),
                    new HttpCredentialSelection(optionalId(credentialId,"credentialId"),optionalId(tlsCredentialId,"tlsCredentialId"),
                            optionalId(oauthConnectionId,"oauthConnectionId"),scopes,audience),Duration.ofSeconds(timeoutSeconds),expectedVersion);
        }
        @JsonAnySetter public void rejectUnknown(String name,Object value) { throw new IllegalArgumentException("HTTP_PROFILE_UNKNOWN_FIELD"); }
    }
    private record AuthOptionsRequest(String apiKeyHeader,String signingKeyId,List<String> signedComponents,String awsRegion,String awsService) {
        HttpAuthOptions value() { return new HttpAuthOptions(apiKeyHeader,signingKeyId,signedComponents,awsRegion,awsService); }
        @JsonAnySetter public void rejectUnknown(String name,Object value) { throw new IllegalArgumentException("HTTP_PROFILE_UNKNOWN_FIELD"); }
    }
    private static Long optionalId(Object value,String name) { return value==null?null:LongValueContract.positiveString(value,name); }
    private ProfileView view(HttpEndpointProfile profile) { return ProfileView.from(profile,credentials.selection(profile)); }
    private record ProfileView(Long id,String profileCode,String profileName,String baseUrl,List<String> allowedPathPatterns,
            List<String> allowedMethods,List<String> allowedHeaderNames,boolean allowPrivateNetwork,HttpAuthType authType,
            boolean enabled,Long credentialBindingId,Long tlsBindingId,Long credentialId,Long tlsCredentialId,Long oauthConnectionId,
            Set<String> scopes,String audience,HttpAuthOptions authOptions,long timeoutSeconds,long versionNo,
            Instant createdAt,Instant updatedAt,Long createdBy,Long updatedBy) {
        static ProfileView from(HttpEndpointProfile profile,HttpCredentialSelection selection) {
            return new ProfileView(profile.id(),profile.profileCode(),profile.profileName(),profile.baseUrl().toString(),profile.allowedPathPatterns(),
                    profile.allowedMethods().stream().sorted().toList(),profile.allowedHeaderNames().stream().sorted().toList(),profile.allowPrivateNetwork(),
                    profile.authType(),profile.status()==HttpEndpointProfileStatus.ACTIVE,profile.authentication().credentialBindingId(),
                    profile.authentication().tlsBindingId(),selection.credentialId(),selection.tlsCredentialId(),selection.oauthConnectionId(),
                    selection.scopes(),selection.audience(),profile.authentication().options(),profile.timeout().toSeconds(),profile.versionNo(),
                    profile.createdAt(),profile.updatedAt(),profile.createdBy(),profile.updatedBy());
        }
    }
}
