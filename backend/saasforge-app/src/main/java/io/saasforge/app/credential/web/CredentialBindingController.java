package io.saasforge.app.credential.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialBinding;
import io.swagger.v3.oas.annotations.media.Schema;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/credential-bindings")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequirePermission(permissionCode="credential:binding:write",resourceCode="credential:binding",scope=DataScopeType.ALL)
public class CredentialBindingController {
    private final CredentialConsoleService service;
    public CredentialBindingController(CredentialConsoleService service){this.service=service;}
    @PostMapping public WebResponse<CredentialBinding> bind(@RequestBody Bind input){
        var context=service.context("credential:binding:write");
        // Consumer-owned references must change atomically through their owning API.
        if (!"OAUTH_CLIENT_REGISTRATION".equals(input.consumerType())) {
            throw new io.saasforge.credential.core.service.CredentialException(
                    io.saasforge.error.ErrorType.FORBIDDEN, "CREDENTIAL_BIND_THROUGH_CONSUMER_API");
        }
        return WebResponse.success(service.bindingService().bind(context,new io.saasforge.credential.core.service.BindCredentialCommand(
                service.scope(context),LongValueContract.positiveString(input.credentialId(),"credentialId"),
                new io.saasforge.credential.core.model.CredentialConsumerRef(input.consumerType(),LongValueContract.positiveString(input.consumerId(),"consumerId")),
                input.purpose(),java.net.URI.create(input.target()),input.scheme(),input.oauthConnectionId()==null?null:LongValueContract.positiveString(input.oauthConnectionId(),"oauthConnectionId"),
                input.scopes()==null?java.util.Set.of():input.scopes(),input.audience())));
    }
    @Schema(name="CredentialBindingRequest")
    public record Bind(@Schema(type="string",pattern="[1-9][0-9]*",requiredMode=Schema.RequiredMode.REQUIRED) Object credentialId,String consumerType,
            @Schema(type="string",pattern="[1-9][0-9]*",requiredMode=Schema.RequiredMode.REQUIRED) Object consumerId,String purpose,String target,
            io.saasforge.credential.core.model.CredentialAuthenticationScheme scheme,@Schema(type="string",pattern="[1-9][0-9]*") Object oauthConnectionId,java.util.Set<String> scopes,String audience){
        public Bind {if(consumerType==null || purpose==null || target==null || scheme==null)throw new IllegalArgumentException("CREDENTIAL_BINDING_REQUIRED");}
        @com.fasterxml.jackson.annotation.JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("CREDENTIAL_BINDING_UNKNOWN_FIELD");}
    }
    @DeleteMapping("/{id}") public WebResponse<CredentialBinding> unbind(@PathVariable Long id,@RequestBody CredentialController.Version input){
        var context=service.context("credential:binding:write");return WebResponse.success(service.bindingService().unbind(context,service.scope(context),id,LongValueContract.nonNegativeString(input.versionNo(),"versionNo")));
    }
}
