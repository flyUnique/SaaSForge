package io.saasforge.app.credential.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialQuery;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.Set;
import java.util.List;
import io.swagger.v3.oas.annotations.media.Schema;
import io.saasforge.credential.core.model.CredentialVersion;
import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/credentials")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequirePermission(permissionCode="credential:record:read",resourceCode="credential:record",scope=DataScopeType.ALL)
public class CredentialController {
    private final CredentialConsoleService service;
    private final io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy browser;
    private final CredentialBindingReferences bindingReferences;
    public CredentialController(CredentialConsoleService service,io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy browser,
            CredentialBindingReferences bindingReferences) {this.service=service;this.browser=browser;this.bindingReferences=bindingReferences;}
    @GetMapping public WebResponse<PageResult<View>> page(@RequestParam(defaultValue="1") int pageNo,@RequestParam(defaultValue="20") int pageSize,
            @RequestParam(required=false) CredentialKind kind,@RequestParam(required=false) CredentialStatus status,@RequestParam(required=false) String keyword,
            @RequestParam(required=false) CredentialMaterial.CloudVendor cloudVendor) {
        var c=service.context("credential:record:read");var page=service.records().page(new CredentialQuery(service.scope(c),kind,status,keyword,pageNo,pageSize,cloudVendor));
        return WebResponse.success(PageResult.of(page.items().stream().map(View::from).toList(),page.total(),PageRequest.of(page.pageNo(),page.pageSize())));
    }
    @GetMapping("/{id}") public WebResponse<View> get(@PathVariable Long id) {return WebResponse.success(View.from(service.read(id)));}
    @PostMapping public WebResponse<View> create(@RequestBody Create input) {
        var c=service.context("credential:record:write");return WebResponse.success(View.from(service.records().create(c,new CreateCredentialCommand(service.scope(c),input.code(),input.name(),input.material().material(),input.expiresAt()))));
    }
    @PutMapping("/{id}") public WebResponse<View> rename(@PathVariable Long id,@RequestBody Rename input) {
        var c=service.context("credential:record:write");return WebResponse.success(View.from(service.records().rename(c,service.scope(c),id,cas(input.versionNo()),input.name())));
    }
    @PostMapping("/{id}/versions") public WebResponse<View> rotate(@PathVariable Long id,@RequestBody Replace input) {
        var c=service.context("credential:record:rotate");return WebResponse.success(View.from(service.records().rotate(c,new RotateCredentialCommand(service.scope(c),id,cas(input.versionNo()),input.material().material(),input.expiresAt()))));
    }
    @PostMapping("/{id}/activate") public WebResponse<View> activate(@PathVariable Long id,@RequestBody Version input) {return change(id,input,CredentialStatus.ACTIVE);}
    @PostMapping("/{id}/disable") public WebResponse<View> disable(@PathVariable Long id,@RequestBody Version input) {return change(id,input,CredentialStatus.DISABLED);}
    @PostMapping("/{id}/revoke") public WebResponse<View> revoke(@PathVariable Long id,@RequestBody Version input) {return change(id,input,CredentialStatus.REVOKED);}
    private WebResponse<View> change(Long id,Version input,CredentialStatus status) {var c=service.context(status==CredentialStatus.REVOKED?"credential:record:revoke":"credential:record:disable");return WebResponse.success(View.from(service.records().changeStatus(c,service.scope(c),id,cas(input.versionNo()),status)));}
    @GetMapping("/{id}/versions") public WebResponse<List<CredentialVersion>> versions(@PathVariable Long id) {var r=service.read(id);return WebResponse.success(service.repository().versions(r.scope(),id));}
    @GetMapping("/{id}/actions") public WebResponse<List<CredentialAction>> actions(@PathVariable Long id) {var r=service.read(id);return WebResponse.success(service.repository().actions(r.scope(),id));}
    @GetMapping("/{id}/bindings") public WebResponse<List<CredentialBinding>> bindings(@PathVariable Long id) {
        var context = service.context("credential:record:read");
        var record = service.records().get(service.scope(context), id);
        return WebResponse.success(bindingReferences.visible(context, service.bindings().forCredential(record.scope(), id)));
    }
    @GetMapping("/{id}/oauth-registration") public WebResponse<RegistrationView> registration(@PathVariable Long id) {var r=service.read(id);return WebResponse.success(service.oauth().registration(r.scope(),id,false).map(this::registrationView).orElse(null));}
    @PutMapping("/{id}/oauth-registration") public WebResponse<RegistrationView> saveRegistration(@PathVariable Long id,@RequestBody Registration input) {
        var c=service.context("credential:record:write");var r=service.oauthManagement().saveRegistration(c,service.scope(c),id,cas(input.versionNo()),cas(input.registrationVersionNo()),registrationId->input.configuration().value(browser,registrationId));
        return WebResponse.success(registrationView(r));
    }
    @GetMapping("/{id}/oauth-connections") public WebResponse<List<OAuthConnection>> connections(@PathVariable Long id) {var r=service.read(id);return WebResponse.success(service.oauth().connections(r.scope(),id));}
    @PostMapping("/{id}/oauth-connections") public WebResponse<OAuthConnection> createConnection(@PathVariable Long id,@RequestBody Connection input) {
        var c=service.context("credential:record:write");return WebResponse.success(service.oauthManagement().createConnection(c,service.scope(c),id,input.code(),input.scopes(),input.audiences(),input.primaryAudience()));
    }
    private RegistrationView registrationView(io.saasforge.credential.core.oauth.model.OAuthClientRegistration r) {String callback=null;try{callback=browser.callbackUri(r.id()).toString();}catch(IllegalStateException unconfigured){/* Operators configure the public HTTPS origin separately. */}return new RegistrationView(r.id(),r.versionNo(),r.policyGeneration(),r.configuration(),callback);}
    private static long cas(Object value) {return LongValueContract.nonNegativeString(value,"versionNo");}
    @Schema(name="CredentialRecordView")
    public record View(Long id,String code,String name,CredentialKind kind,CredentialStatus status,long currentVersion,long policyGeneration,long versionNo,Instant expiresAt,Instant createdAt,Instant updatedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) CredentialMaterial.CloudVendor cloudVendor) {
        public static View from(CredentialRecord r){return new View(r.id(),r.code(),r.name(),r.kind(),r.status(),r.currentVersion(),r.policyGeneration(),r.versionNo(),r.expiresAt(),r.createdAt(),r.updatedAt(),r.cloudVendor());}
    }
    @Schema(name="CredentialOAuthRegistrationView")
    public record RegistrationView(Long id,long versionNo,long policyGeneration,OAuthClientConfiguration configuration,String callbackUri) { }
    @Schema(name="CredentialCreateRequest")
    public record Create(String code,String name,CredentialMaterialInput material,Instant expiresAt) { public Create {if(material==null)throw new IllegalArgumentException("CREDENTIAL_MATERIAL_REQUIRED");} @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("CREDENTIAL_UNKNOWN_FIELD");} }
    @Schema(name="CredentialMaterialReplacementRequest")
    public record Replace(@Schema(type="string",pattern="0|[1-9][0-9]*",requiredMode=Schema.RequiredMode.REQUIRED) Object versionNo,CredentialMaterialInput material,Instant expiresAt) { public Replace {if(material==null)throw new IllegalArgumentException("CREDENTIAL_MATERIAL_REQUIRED");} @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("CREDENTIAL_UNKNOWN_FIELD");} }
    @Schema(name="CredentialRenameRequest")
    public record Rename(@Schema(type="string",pattern="0|[1-9][0-9]*",requiredMode=Schema.RequiredMode.REQUIRED) Object versionNo,String name) { @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("CREDENTIAL_UNKNOWN_FIELD");} }
    @Schema(name="CredentialVersionRequest")
    public record Version(@Schema(type="string",pattern="0|[1-9][0-9]*",requiredMode=Schema.RequiredMode.REQUIRED) Object versionNo) { @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("CREDENTIAL_UNKNOWN_FIELD");} }
    @Schema(name="CredentialOAuthRegistrationRequest")
    public record Registration(@Schema(type="string",pattern="0|[1-9][0-9]*",requiredMode=Schema.RequiredMode.REQUIRED) Object versionNo,@Schema(type="string",pattern="0|[1-9][0-9]*",requiredMode=Schema.RequiredMode.REQUIRED) Object registrationVersionNo,ConfigurationInput configuration) { public Registration {if(configuration==null)throw new IllegalArgumentException("OAUTH_CONFIGURATION_REQUIRED");} @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("CREDENTIAL_UNKNOWN_FIELD");} }
    @Schema(name="CredentialOAuthConfigurationInput")
    public record ConfigurationInput(java.net.URI issuer,String clientId,OAuthClientConfiguration.GrantType grantType,
            io.saasforge.credential.core.model.CredentialMaterial.ClientAuthentication clientAuthentication,
            OAuthClientConfiguration.Endpoints endpoints,Set<String> allowedScopes,Set<String> allowedAudiences,
            OAuthClientConfiguration.TokenPolicy tokenPolicy,OAuthClientConfiguration.AuthorizationPolicy authorizationPolicy) {
        public ConfigurationInput {
            if(issuer==null || clientId==null || grantType==null || clientAuthentication==null || endpoints==null || tokenPolicy==null || authorizationPolicy==null)
                throw new IllegalArgumentException("OAUTH_CONFIGURATION_REQUIRED");
            allowedScopes=allowedScopes==null?Set.of():Set.copyOf(allowedScopes);
            allowedAudiences=allowedAudiences==null?Set.of():Set.copyOf(allowedAudiences);
        }
        public OAuthClientConfiguration value(io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy browser,Long registrationId) {
            var redirect=grantType==OAuthClientConfiguration.GrantType.AUTHORIZATION_CODE?browser.callbackUri(registrationId):null;
            return new OAuthClientConfiguration(issuer,clientId,grantType,clientAuthentication,
                    new OAuthClientConfiguration.Endpoints(endpoints.authorization(),endpoints.token(),endpoints.revocation(),redirect),
                    allowedScopes,allowedAudiences,tokenPolicy,authorizationPolicy);
        }
        @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("OAUTH_CONFIGURATION_UNKNOWN_FIELD");}
    }
    @Schema(name="CredentialOAuthConnectionRequest")
    public record Connection(String code,Set<String> scopes,Set<String> audiences,String primaryAudience) { public Connection {scopes=scopes==null?Set.of():Set.copyOf(scopes);audiences=audiences==null?Set.of():Set.copyOf(audiences);} @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("CREDENTIAL_UNKNOWN_FIELD");} }
}
