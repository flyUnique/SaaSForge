package io.saasforge.app.credential.payment;

import com.wechat.pay.java.core.http.HostName;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.security.RequireTenantType;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import static io.saasforge.app.credential.payment.WechatMerchantManagement.BINDING;
import static io.saasforge.app.credential.payment.WechatMerchantManagement.RECORD;

@RestController
@RequestMapping("/api/v1/credential-wechat-merchants")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequireTenantType("ADMIN")
@ConditionalOnProperty(prefix = "saasforge.payment.wechat", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "saasforge.payment.wechat", name = "credential-mode", havingValue = "VAULT")
public class WechatMerchantController {
    private final WechatMerchantManagement merchants;

    WechatMerchantController(WechatMerchantManagement merchants) {
        this.merchants = merchants;
    }

    @Schema(name = "WechatMerchantRegistration")
    public record Registration(String merchantId, String providerAppId, HostName endpoint, String notifyUrl,
            String merchantSerial, String providerSerial, String providerPublicKeyBase64, Instant aesOverlapUntil) { }
    @Schema(name = "WechatMerchantGrant")
    public record Grant(String appId, String merchantProfileCode) { }
    @Schema(name = "WechatMerchantBinding")
    public record Binding(String credentialId) { }
    @Schema(name = "WechatMerchantSelectionRequest")
    public record SelectionRequest(String revisionId, String expectedCurrentRevisionId, String selectionVersion,
            Instant previousCallbackUntil) { }
    @Schema(name = "WechatMerchantSelectionView")
    public record SelectionView(String revisionId, String version) { }
    @Schema(name = "WechatMerchantBindingView")
    public record BindingView(String id, String credentialId, String version) { }
    @Schema(name = "WechatMerchantRevisionView")
    public record RevisionView(String id, String merchantId, String providerAppId, String endpoint, String notifyUrl,
            String merchantSerial, String providerSerial, Instant aesOverlapUntil, boolean selected) { }
    @Schema(name = "WechatMerchantCatalog")
    public record Catalog(List<RevisionView> revisions, SelectionView selection) { }

    @GetMapping
    @RequirePermission(permissionCode = RECORD + ":read", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<Catalog> list() {
        var user = SecurityContextHolder.requireContext();
        var revisions = merchants.list(user).stream().map(row -> new RevisionView(row.id().toString(),
                row.merchantId(), row.providerAppId(), row.endpoint(), row.notifyUrl(),
                row.merchantSerial(), row.providerSerial(), row.overlapUntil(), row.selected())).toList();
        return WebResponse.success(new Catalog(revisions, selection(merchants.selection(user))));
    }

    @PostMapping
    @RequirePermission(permissionCode = RECORD + ":write", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<RevisionView> register(@RequestBody Registration input) {
        var target = merchants.register(SecurityContextHolder.requireContext(), input.merchantId(), input.providerAppId(),
                input.endpoint(), publicUrl(input.notifyUrl()), input.merchantSerial(), input.providerSerial(),
                input.providerPublicKeyBase64(), input.aesOverlapUntil());
        return WebResponse.success(new RevisionView(target.id().toString(), target.merchantId(), target.providerAppId(),
                target.host().name(), target.notifyUrl().toASCIIString(), target.merchantSerial(), target.providerSerial(),
                target.aesOverlapUntil(), false));
    }

    @PostMapping("/{revisionId}/app-grants")
    @RequirePermission(permissionCode = RECORD + ":write", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<Void> grant(@PathVariable String revisionId, @RequestBody Grant input) {
        merchants.grant(SecurityContextHolder.requireContext(), id(revisionId, "revisionId"),
                id(input.appId(), "appId"), input.merchantProfileCode());
        return WebResponse.success(null);
    }

    @PutMapping("/{revisionId}/bindings/{purpose}")
    @RequirePermission(permissionCode = BINDING + ":write", resourceCode = BINDING, scope = DataScopeType.ALL)
    public WebResponse<BindingView> bind(@PathVariable String revisionId, @PathVariable WechatMerchantTarget.Use purpose,
            @RequestBody Binding input) {
        var binding = merchants.bind(SecurityContextHolder.requireContext(), id(revisionId, "revisionId"),
                purpose, id(input.credentialId(), "credentialId"));
        return WebResponse.success(new BindingView(binding.id().toString(), binding.credentialId().toString(),
                Long.toString(binding.versionNo())));
    }

    @PutMapping("/selection")
    @RequirePermission(permissionCode = RECORD + ":write", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<SelectionView> select(@RequestBody SelectionRequest input) {
        Long expected = input.expectedCurrentRevisionId() == null ? null : id(input.expectedCurrentRevisionId(), "expectedCurrentRevisionId");
        return WebResponse.success(selection(merchants.select(SecurityContextHolder.requireContext(),
                id(input.revisionId(), "revisionId"), expected, LongValueContract.nonNegativeString(input.selectionVersion(), "selectionVersion"),
                input.previousCallbackUntil())));
    }

    private static SelectionView selection(WechatMerchantManagement.Selection selection) {
        return new SelectionView(selection.revisionId() == null ? null : selection.revisionId().toString(),
                Long.toString(selection.version()));
    }

    private static URI publicUrl(String value) {
        try {
            return URI.create(value);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "WECHAT_PAYMENT_CALLBACK_TARGET_INVALID");
        }
    }

    private static Long id(String value, String field) {
        return LongValueContract.positiveString(value, field);
    }
}
